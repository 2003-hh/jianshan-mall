"""商城服务端接待协议。会话归属、消息投递和坐席分配由交易服务管理。"""
from __future__ import annotations

import hmac
import logging
import os
import re
from typing import Literal

import httpx
from fastapi import APIRouter, Header, HTTPException
from pydantic import BaseModel, Field, PositiveInt, model_validator

from api.schemas import ChatRequest, ChatResponse, HistoryMessage
from config.settings import load_agent_env
from integrations.ecommerce_client import ecommerce_get, mall_grant, selected_sale
from observability.trace import trace_store
from tools.planning import mentioned_orders
from tools.tool_runtime import sale_status_label
from workflows.sale_events import SaleEvent, SaleNotification
from workflows.support_sale import Draft, application_turn, collecting_order, resume_event

log = logging.getLogger(__name__)
ID = r"^[A-Za-z0-9_-]{1,128}$"
SALE_RE = re.compile(r"(?<![a-zA-Z0-9_-])AS-[a-f0-9]{32}(?![a-zA-Z0-9_-])", re.I)
HANDOFF = {
    "USER_REQUEST": "好的，正在为您转接人工客服。",
    "LOW_CONFIDENCE": "暂时没有查到能确认这一问题的政策，正在为您转接人工客服。",
    "HIGH_RISK_OPERATION": "这项业务需要人工审核，正在为您转接客服。尚未提交退款申请或执行退款。",
    "POLICY_EXCEPTION": "这个情况需要人工核实，正在为您转接客服。",
    "BUSINESS_UNAVAILABLE": "暂时无法核实商城信息，正在为您转接人工客服。",
}


class Card(BaseModel):
    order_no: str | None = Field(None, pattern=ID)
    after_sale_request_id: str | None = Field(None, pattern=ID)


class History(Card):
    seq: PositiveInt
    role: Literal["user", "assistant"]
    content: str = Field(max_length=2000)


class SupportRequest(Card):
    conversation_id: PositiveInt
    round_no: PositiveInt
    message_seq: PositiveInt
    user_message: str = Field(max_length=2000)
    history_messages: list[History] = Field(max_length=10)

    @model_validator(mode="after")
    def check_turn(self):
        if not (self.user_message.strip() or self.order_no or self.after_sale_request_id):
            raise ValueError("消息或卡片不能为空")
        previous = 0
        for item in self.history_messages:
            if not previous < item.seq < self.message_seq:
                raise ValueError("历史消息必须按序排列且早于当前消息")
            previous = item.seq
        return self


class SupportReply(BaseModel):
    reply: str = Field(min_length=1, max_length=2000)
    intent: str
    action: Literal["REPLY", "TRANSFER_TO_HUMAN", "SHOW_AFTER_SALE_CONFIRMATION"]
    after_sale_draft: Draft | None = None
    handoff_reason: str | None
    trace_id: str
    workflow_id: str | None


def decision(result: ChatResponse) -> str | None:
    state = result.session_state
    if state.get("needs_human_approval") or (state.get("workflow") or {}).get("pending_action") == "require_approval":
        return "HIGH_RISK_OPERATION"
    if result.clarification or state.get("next_action") == "ask_clarification":
        return None
    if any(t.status == "error" and t.next_action == "transfer_to_human" for t in result.tool_calls):
        return "BUSINESS_UNAVAILABLE"
    if (state.get("rag") or {}).get("low_confidence"):
        return "LOW_CONFIDENCE"
    if state.get("next_action") == "transfer_to_human":
        return "POLICY_EXCEPTION"
    return None


def resolve_cards(msg: SupportRequest, session: str):
    """只在当前消息没有明确目标时沿用本轮买家选过的唯一目标。"""
    text = msg.user_message
    orders = mentioned_orders(text)
    sales = set(SALE_RE.findall(text))
    if msg.order_no:
        orders.add(msg.order_no)
    if msg.after_sale_request_id:
        sales.add(msg.after_sale_request_id)
    if not orders and not sales and re.search("收到|收货|签收|拒收|拦截|退货|退款|寄回|售后", text):
        pending = collecting_order(session)
        if pending:
            orders.add(pending)
    if not orders and not sales and re.search(
        r"订单|物流|快递|签收|发货|到哪|退货|退款|售后|进度|这单|这笔|能退|怎么退|到货|单号|寄回|处理到|怎么样了|通过了吗|查一下|什么时候到|审核|到账", text
    ):
        for item in msg.history_messages:
            if item.role != "user":
                continue
            orders.update(mentioned_orders(item.content))
            sales.update(SALE_RE.findall(item.content))
            if item.order_no:
                orders.add(item.order_no)
            if item.after_sale_request_id:
                sales.add(item.after_sale_request_id)
    if len(orders) > 1 or len(sales) > 1:
        return None, None, "涉及多笔订单或售后单，请选择要查询的一张卡片。"
    order = next(iter(orders), None)
    if not sales:
        return order, None, None
    request_id = next(iter(sales))
    sale = ecommerce_get(f"/api/agent/private/after-sales/{request_id}")
    if not sale or sale.get("requestId") != request_id or not sale.get("orderNo"):
        raise HTTPException(503, "售后信息暂不可用")
    if order and sale["orderNo"] != order:
        return None, None, "订单和售后单不匹配，请重新选择需要咨询的卡片。"
    return sale["orderNo"], sale, None


def handle_turn(agent, msg: SupportRequest, identity: dict, session: str, trace_id: str):
    def finish(text="", intent="unknown", reason=None, workflow=None):
        if reason:
            text = HANDOFF[reason]
        return SupportReply(
            reply=text.strip()[:2000], intent=intent or "unknown",
            action="TRANSFER_TO_HUMAN" if reason else "REPLY",
            handoff_reason=reason, trace_id=trace_id, workflow_id=workflow,
        )

    text = msg.user_message.strip()
    if re.fullmatch(r"(?:请|麻烦|帮我|给我|我要|我想|想要|请帮我|现在)*(?:转接?|找|联系|接入|换)?人工(?:客服|服务|坐席)?[吧。！!\s]*", text):
        return finish(reason="USER_REQUEST")
    if re.fullmatch(r"(?:请问)?(?:怎么|如何|在哪|怎样)(?:转接?|联系|找)?人工(?:客服|服务)?[？?。]*", text):
        return finish("点击聊天窗口的「转人工客服」，或直接发送「转人工」即可。", "handoff_help")
    order, sale, clarify = resolve_cards(msg, session)
    if clarify:
        return finish(clarify, "clarification")
    if not sale:
        stage = application_turn(msg, session, order, identity["userId"])
        if stage:
            draft = stage.get("after_sale_draft")
            return SupportReply(**stage, intent="return_request" if draft and draft.type == "RETURN_REFUND" else "refund_request",
                                action="SHOW_AFTER_SALE_CONFIRMATION" if draft else "REPLY",
                                handoff_reason=None, trace_id=trace_id)
    if not text:
        return finish("已收到售后单，您想了解处理进度还是其他问题？" if sale else
                      "已收到订单，您想查询物流、订单状态还是咨询售后？", "clarification")
    if sale:
        selected_sale.set(sale)
        if re.search(r"进度|状态|处理|结果|到账|通过|查一下|怎么样|办好|审核", text) and not re.search(r"物流|快递|发起退款|帮我退|我要申请", text):
            label = sale_status_label(sale.get("status") or "")
            trace_store.add(session, "tool_finished", {"tool_name": "get_refund_status",
                            "status": "success", "trace_id": trace_id, "fact_source": "trade-service"})
            return finish(f"售后单 {sale['requestId']} 当前状态为{label}。", "refund_status_query")
    context = {"currentPage": "MALL_SUPPORT", "currentUserOrders": identity["orders"],
               "currentUserOrdersTruncated": identity["truncated"]}
    if order:
        context["relatedOrderNo"] = order
        if not mentioned_orders(text) and not sale:
            text = f"订单 {order}，{text}"
    history = [HistoryMessage(role=h.role, content=h.content or "已发送业务卡片")
               for h in msg.history_messages]
    result = agent.chat(ChatRequest(session_id=session, runtime_user_id=identity["userId"],
                        runtime_nickname=identity.get("nickname"), runtime_context=context,
                        user_message=text, history_messages=history, debug=False))
    state = result.session_state
    reason = decision(result)
    answer = result.answer.replace("**", "").strip()
    if not reason and not answer:
        raise HTTPException(503, "客服暂不可用")
    return finish(answer, state.get("intent"), reason, (state.get("workflow") or {}).get("workflow_id"))


def support_router(agent) -> APIRouter:
    router = APIRouter()

    def authorize(x_support_agent_token):
        load_agent_env()
        secret = os.getenv("SUPPORT_AGENT_TOKEN", "")
        if not secret.strip() or not hmac.compare_digest(secret.encode(), x_support_agent_token.encode()):
            raise HTTPException(403, "服务未授权")

    @router.post("/internal/support/workflows/{workflow_id}/resume",
                 response_model=SaleNotification, include_in_schema=False)
    def resume(workflow_id: str, event: SaleEvent, x_support_agent_token: str = Header(default="")):
        authorize(x_support_agent_token)
        if not re.fullmatch(r"wf-[0-9a-f]{32}", workflow_id):
            raise HTTPException(404, "工作流不存在")
        result = resume_event(workflow_id, event)
        log.info("support_event workflow_id=%s event_id=%s seq=%s status=%s",
                 workflow_id, event.event_id, event.event_seq, event.request_status)
        return result

    @router.post("/internal/support/chat", response_model=SupportReply, include_in_schema=False)
    def support_chat(msg: SupportRequest, x_support_agent_token: str = Header(default=""),
                     x_agent_grant: str = Header(default="")) -> SupportReply:
        authorize(x_support_agent_token)
        if not x_agent_grant:
            raise HTTPException(401, "缺少用户委托")
        trace_id = f"support-{msg.conversation_id}-{msg.round_no}-{msg.message_seq}"
        grant_token = mall_grant.set(x_agent_grant)
        sale_token = selected_sale.set(None)
        try:
            identity = ecommerce_get("/api/agent/private/context")
            if not identity or not identity.get("userId"):
                raise HTTPException(503, "无法获取商城会话")
            session = f"support-{identity['userId'].encode().hex()}-{msg.conversation_id}-{msg.round_no}"
            trace_store.add(session, "support_turn_started", {"trace_id": trace_id, "message_seq": msg.message_seq})
            log.info("support_turn trace_id=%s session_id=%s", trace_id, session)
            reply = handle_turn(agent, msg, identity, session, trace_id)
            trace_store.add(session, "support_turn_finished", {
                "trace_id": trace_id, "action": reply.action, "intent": reply.intent,
                "handoff_reason": reply.handoff_reason, "workflow_id": reply.workflow_id,
            })
            return reply
        except HTTPException:
            raise
        except httpx.HTTPStatusError as exc:
            status = exc.response.status_code
            if status == 401:
                raise HTTPException(401, "用户委托已失效") from None
            if status == 403:
                raise HTTPException(403, "业务服务未授权") from None
            if status == 404:
                return SupportReply(reply="没有查到当前账号下的这笔记录，请核对订单或售后卡片。",
                                    intent="clarification", action="REPLY", handoff_reason=None,
                                    trace_id=trace_id, workflow_id=None)
            raise HTTPException(503, "商城服务暂不可用") from None
        except httpx.RequestError:
            raise HTTPException(503, "商城连接暂不可用") from None
        except Exception as exc:
            log.error("support_turn_failed trace_id=%s error=%s", trace_id, type(exc).__name__)
            raise HTTPException(503, "智能客服暂不可用") from None
        finally:
            selected_sale.reset(sale_token)
            mall_grant.reset(grant_token)

    return router
