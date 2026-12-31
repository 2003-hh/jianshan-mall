"""FastAPI 路由层，只负责接入 Agent、Resume、Trace、Eval 和 Feedback。"""

from __future__ import annotations

from runtime.logging_setup import observe_operation

from typing import Any

from fastapi import FastAPI
from fastapi.middleware.cors import CORSMiddleware

from agents.customer_service_agent import AfterSalesAgent
from api.schemas import *
from api.support import support_router
from config.settings import CASES_PATH, load_agent_capabilities
from evals.runner import EvalRunner
from feedback.attribution import FailureAttributor, build_backfilled_case
from observability.trace import trace_store
from state.session_state import BACKFILLED_CASES, FEEDBACK_RECORDS

from state.session_state import client as redis_client
from redis.exceptions import RedisError
from fastapi.responses import JSONResponse

agent = AfterSalesAgent()
eval_runner = EvalRunner(agent, CASES_PATH)
eval_runner.backfilled_cases = BACKFILLED_CASES
failure_attributor = FailureAttributor()
app = FastAPI(title="青橙优选 · 智能售后服务 Agent")
app.include_router(support_router(agent))
app.add_middleware(
    CORSMiddleware,
    allow_origins=["*"],
    allow_credentials=False,
    allow_methods=["*"],
    allow_headers=["*"],
)


@app.exception_handler(RedisError)
async def redis_unavailable(request, exc):
    return JSONResponse(status_code=503, content={"detail": "青橙优选 Redis 不可用，请检查 JIANSHAN_AGENT_REDIS_URL 和容器状态。"})


@app.get("/health")
def health() -> dict[str, str]:
    """提供项目快照健康检查。"""
    redis_client.ping()
    return {"status": "ok", "service": "jianshan-customer-service", "redis": "ok"}


@app.get("/capabilities")
def capabilities() -> dict[str, Any]:
    """返回当前项目能力清单。"""
    return load_agent_capabilities()


from fastapi import Header, HTTPException
from integrations.ecommerce_client import mall_grant, ecommerce_get
import httpx


@app.exception_handler(httpx.HTTPError)
async def upstream_error(request, exc):
    status = exc.response.status_code if isinstance(exc, httpx.HTTPStatusError) else 502
    if status in (401, 403):
        return JSONResponse(status_code=403, content={"detail": "商城登录已失效或服务未获授权，请重新连接商城。"})
    return JSONResponse(status_code=502, content={"detail": "未能核实商城订单或售后信息，请稍后重试。"})


def bind_session(session_id: str, grant: str, *, orders: bool = False):
    # FastAPI 在独立请求上下文中执行同步路由。不要将委托写入对话、Trace 或 Redis。
    mall_grant.set(grant)
    if not grant:
        return "demo-" + session_id, None
    identity = ecommerce_get("/api/agent/private/context" if orders else "/api/agent/private/identity")
    if not identity or not identity.get("userId"):
        raise HTTPException(403, "商城用户身份无效")
    user = identity["userId"]
    return f"mall-{user.encode().hex()}-{session_id}", identity


@app.post("/chat", response_model=ChatResponse)
def chat(request: ChatRequest, x_agent_grant: str = Header(default="")) -> ChatResponse:
    """处理一次售后服务聊天请求。"""
    request.session_id, identity = bind_session(request.session_id, x_agent_grant, orders=True)
    if identity:
        request.runtime_user_id = identity["userId"]
        request.runtime_nickname = identity["nickname"]
        request.runtime_member_level = request.runtime_risk_level = None
        request.runtime_context = {"currentPage": "AGENT_WORKBENCH",
            "currentUserOrders": identity["orders"], "currentUserOrdersTruncated": identity["truncated"]}
    return agent.chat(request)


@app.post("/chat/resume", response_model=ChatResumeResponse)
def chat_resume(request: ChatResumeRequest, x_agent_grant: str = Header(default="")) -> ChatResumeResponse:
    """恢复一个暂停在 HITL 节点的售后 workflow。"""
    request.session_id, _ = bind_session(request.session_id, x_agent_grant)
    return agent.resume(request)


@app.get("/sessions/{session_id}/trace", response_model=list[TraceEvent])
def session_trace(session_id: str, x_agent_grant: str = Header(default="")) -> list[TraceEvent]:
    """返回指定会话的公开 Trace。"""
    scoped, _ = bind_session(session_id, x_agent_grant)
    return trace_store.list(scoped)


@app.post("/eval/run", response_model=EvalRunResponse)
def run_eval(request: EvalRunRequest) -> EvalRunResponse:
    """运行青橙优选大促售后服务回归评测。"""
    return eval_runner.run(case_id=request.case_id)


@app.post("/feedback/submit", response_model=FeedbackSubmitResponse)
@observe_operation("feedback")
def submit_feedback(request: FeedbackRequest, x_agent_grant: str = Header(default="")) -> FeedbackSubmitResponse:
    """提交反馈、生成归因并回填成临时回归 case。"""
    request.session_id, _ = bind_session(request.session_id, x_agent_grant)
    mall_grant.set("")
    eval_report = eval_runner.run(case_id=request.case_id) if request.case_id else None
    eval_result = eval_report.results[0] if eval_report and eval_report.results else None
    events = trace_store.list(request.session_id)
    attributions = failure_attributor.attribute(feedback=request, trace_events=events, eval_result=eval_result)
    base_case = next((case for case in eval_runner.load_cases() if case["case_id"] == request.case_id), None)
    backfilled_case = build_backfilled_case(request, attributions, base_case)
    BACKFILLED_CASES.append(backfilled_case)
    record = FeedbackRecord(
        feedback_id=f"fb-{len(FEEDBACK_RECORDS) + 1:03d}",
        session_id=request.session_id,
        case_id=request.case_id,
        rating=request.rating,
        user_comment=request.user_comment,
        trace_event_names=[event.event_type for event in events],
        eval_failure_categories=eval_result.failure_categories if eval_result else [],
        attributions=attributions,
        backfilled_case=backfilled_case,
    )
    FEEDBACK_RECORDS.append(record)
    return FeedbackSubmitResponse(record=record, eval_report=eval_report)
