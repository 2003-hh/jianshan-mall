"""商城正式售后。收集资料、买家确认、商家审核与后续状态各自独立等待。"""
from __future__ import annotations

import re
from typing import Any, TypedDict
from uuid import uuid4

from fastapi import HTTPException
from langgraph.graph import StateGraph, START, END
from langgraph.types import Command, interrupt
from pydantic import BaseModel
from redis.exceptions import LockError

from integrations.ecommerce_client import ecommerce_get
from observability.trace import trace_store
from rag.knowledge import MIN_EVIDENCE_SCORE, retrieve_knowledge
from state.session_state import client
from tools.tool_runtime import sale_status_label
from workflows.sale_events import SaleEvent, SaleNotification, notification, validate_transition
from workflows.support_checkpoint import SupportSaver


class Draft(BaseModel):
    order_no: str
    type: str
    reason_code: str
    note: str | None = None


class State(TypedDict, total=False):
    workflow_id: str
    conversation_id: int
    round_no: int
    order_no: str
    sale_type: str
    reason_code: str
    note: str | None
    policy_id: str
    answer: str
    status: str
    request_id: str | None
    receipts: dict
    closed: bool
    turn: dict
    hint: str


POLICIES = {
    "REFUND_ONLY": ("未发货仅退款", "refund_request", "refund_before_shipping"),
    "INTERCEPT_REFUND": ("已发货未收到申请拦截退款", "faq_query", "order_intercept"),
    "RETURN_REFUND": ("已收货退货退款寄回", "return_request", "return_after_delivery"),
}
ALIASES = {
    "WRONG_PURCHASE": ("买错", "选错", "拍错"),
    "UNWANTED": ("不想要", "不需要", "无理由"),
    "PRICE_CHANGE": ("买贵", "降价"),
    "DUPLICATE_ORDER": ("重复下单", "多买"),
    "SLOW_DISPATCH": ("发货慢", "迟迟不发货"),
    "NOT_RECEIVED": ("没收到", "没有收到", "未收到", "没拿到"),
    "LOGISTICS_STALLED": ("不更新", "物流停滞"),
    "REFUSED_DELIVERY": ("拒收",),
    "DAMAGED": ("破损", "碎了"),
    "QUALITY_ISSUE": ("质量", "故障", "坏了", "不能用"),
    "WRONG_ITEM": ("发错",),
    "NOT_AS_DESCRIBED": ("货不对板", "描述不符"),
    "MISSING_ITEMS": ("少件", "少发", "漏发"),
    "OTHER": ("其他", "其它"),
}


def prepare(state: State):
    turn = state["turn"]
    number, text = turn["order"], turn["text"]
    result = {"turn": {}, "order_no": number, "hint": ""}
    if not number:
        return {**result, "hint": text, "status": "ORDER", "answer": "请发送要申请售后的订单卡片或完整订单号。"}
    options = {o["type"]: o["reasons"] for o in turn["options"] if o["type"] in POLICIES}
    if turn.get("existing"):
        sale = turn["existing"]
        return {**result, "closed": True, "status": "EXISTING",
                "answer": f"该订单已有售后单 {sale['requestId']}，{sale_status_label(sale['status'])}，无需重复提交。"}
    if not options:
        return {**result, "closed": True, "status": "UNAVAILABLE",
                "answer": "当前订单暂无可申请的售后类型，请在订单详情核实付款状态和售后期限。"}
    kind = state.get("sale_type", "")
    if len(options) == 1:
        kind = next(iter(options))
    elif re.search("未收到|没收到|没有收到|还没拿到|拒收|拦截", text):
        kind = "INTERCEPT_REFUND"
    elif re.search("已收到|已经收到|收到了|已拿到|已收货|签收了", text):
        kind = "RETURN_REFUND"
    if kind not in options:
        return {**result, "hint": text, "status": "RECEIPT", "answer": "这笔订单您实际收到商品了吗？请回复“已收到”或“未收到”。"}
    result["sale_type"] = kind
    reasons = options[kind]
    found = [r for r in reasons if any(word in text for word in (r["label"], *ALIASES.get(r["code"], ())))]
    if len(found) > 1:
        found = [r for r in found if r["code"] != "NOT_RECEIVED"]
    if state["status"] == "NOTE" and state.get("sale_type") == kind:
        found = [r for r in reasons if r["code"] == state.get("reason_code")]
    if len(found) != 1:
        labels = "、".join(r["label"] for r in reasons)
        return {**result, "status": "REASON", "answer": f"请选择一项申请原因：{labels}。"}
    reason = found[0]
    result["reason_code"] = reason["code"]
    note = None
    if reason.get("requiresNote"):
        note = turn["latest"] if state["status"] == "NOTE" else re.sub(
            r"^.*?(?:其他|其它)(?:原因)?[：:，, ]*", "", turn["latest"]).strip("。！ ")
        if not note or len(note) > 1000 or note in {"其他", "其它", "确认", "提交"}:
            return {**result, "status": "NOTE", "answer": "请补充具体原因，最多 1000 字。"}
    query, intent, policy = POLICIES[kind]
    hits = retrieve_knowledge(query, intent, top_k=5).citations
    citation = next((c for c in hits if (c.metadata or {}).get("policy_id") == policy
                     and c.score >= MIN_EVIDENCE_SCORE), None)
    explanation = citation.snippet + " " if citation else ""
    return {**result, "note": note, "policy_id": policy if citation else "", "status": "DRAFT",
            "answer": explanation + "请核对下方申请信息。点击确认提交后，由商城创建售后单并交给商家审核。"}


def collect(state: State):
    return {"turn": interrupt({"step": state["status"], "reply": state["answer"]})}


def wait_event(state: State):
    raw = interrupt({"step": state["status"], "workflow_id": state["workflow_id"]})
    event = SaleEvent.model_validate(raw)
    validate_transition(state, event)
    reply = notification(state["workflow_id"], event)
    receipt = {"event": raw, "response": reply.model_dump()}
    return {"receipts": {**state["receipts"], event.event_id: receipt},
            "request_id": event.request_id, "status": event.request_status or event.event_type,
            "closed": event.request_status in {None, "REJECTED", "REFUNDED"}}


def next_step(state: State):
    if state.get("closed"):
        return END
    if state["status"] == "DRAFT":
        return "buyer_confirmation"
    if state["status"] in {"ORDER", "RECEIPT", "REASON", "NOTE"}:
        return "collect"
    if state["status"] == "PENDING_REVIEW":
        return "human_review"
    return "after_sale_progress"


def build_graph():
    graph = StateGraph(State)
    graph.add_node("prepare_application", prepare)
    graph.add_node("collect", collect)
    graph.add_edge(START, "prepare_application")
    graph.add_edge("collect", "prepare_application")
    graph.add_conditional_edges("prepare_application", next_step)
    for step in ("buyer_confirmation", "human_review", "after_sale_progress"):
        graph.add_node(step, wait_event)
        graph.add_conditional_edges(step, next_step)
    return graph.compile(checkpointer=SupportSaver())


GRAPH = build_graph()


def config(workflow_id):
    return {"configurable": {"thread_id": workflow_id}}


def resume_event(workflow_id: str, event: SaleEvent) -> SaleNotification:
    cfg = config(workflow_id)
    try:
        with client.lock("jianshan:agent:sale:lock:" + workflow_id, timeout=20, blocking_timeout=2):
            state = GRAPH.get_state(cfg).values
            if not state:
                raise HTTPException(404, "工作流不存在")
            raw = event.model_dump()
            receipt = state["receipts"].get(event.event_id)
            if receipt:
                if receipt["event"] != raw:
                    raise HTTPException(409, "事件编号已用于不同内容")
                return SaleNotification(**receipt["response"])
            validate_transition(state, event)
            updated = GRAPH.invoke(Command(resume=raw), cfg, durability="sync")
            return SaleNotification(**updated["receipts"][event.event_id]["response"])
    except LockError:
        raise HTTPException(503, "工作流正在处理，请稍后重试") from None

# 只对明确的办理意图生成草稿。咨询、查进度和普通对话仍走原客服入口。
APPLY = re.compile(r"(?:我要|我想|帮我|给我|请|想要|需要|麻烦|申请|办理|发起|提交|现在想).{0,24}(?:退款|退货|退钱|退掉|退了|拦截|申请售后)|^(?:退款|退货退款|退货|仅退款|拦截退款)[！。 ]*$")
QUESTION = re.compile(r"怎么|如何|是否|可以吗|能不能|能退吗|吗[？?。 ]*$|[？?]|进度|退款状态|提交了|已提交|申请已|申请过|已申请|已经申请|不想退|不要退|不退了|取消退款|申请记录")
CANCEL = re.compile(r"^(?:取消|取消申请|不办了|不退了|算了|退出)[。！ ]*$")


def collecting_order(session: str):
    workflow = client.get("jianshan:agent:sale:collect:" + session)
    if workflow:
        return GRAPH.get_state(config(workflow)).values.get("order_no")


def application_turn(msg, session: str, order: str | None, user_id: str):
    key = "jianshan:agent:sale:collect:" + session
    text = msg.user_message.strip()
    card_key = "jianshan:agent:sale:card:" + session
    prior = client.get(key)
    if not prior and re.fullmatch(r"(?:确认|确定|取消|提交|确认提交|确认申请|取消申请|确定提交)[。！ ]*", text):
        card = client.get(card_key)
        if card and GRAPH.get_state(config(card)).values.get("status") == "DRAFT":
            return {"reply": "请在售后确认卡上点击「确认提交」或「取消」。聊天文字不会提交或取消申请。",
                    "workflow_id": card}
    if prior and CANCEL.fullmatch(text):
        client.delete(key)
        return {"reply": "已停止填写，本次没有提交售后申请。", "workflow_id": prior}
    if msg.after_sale_request_id or QUESTION.search(text):
        return None
    start = bool(APPLY.search(text))
    if not prior and not start:
        return None
    if not text and not msg.order_no:
        return None
    old = GRAPH.get_state(config(prior)).values if prior else {}
    if prior and (old.get("status") not in {"ORDER", "RECEIPT", "REASON", "NOTE"}
                  or (order and old.get("order_no") and order != old["order_no"])):
        client.delete(key)
        prior, old = None, {}
        if not start:
            return None
    if prior and not start and old.get("status") != "NOTE" and not msg.order_no and not (old["status"] == "ORDER" and order) and not re.search(
        "收到|收货|拿到|拒收|拦截|寄回|签收|" + "|".join(w for words in ALIASES.values() for w in words), text
    ):
        return None
    number = order or old.get("order_no") or ""
    turn = {"order": number, "latest": text, "text": text, "options": []}
    if number:
        if not re.fullmatch(r"[A-Za-z0-9_-]{1,128}", number):
            raise HTTPException(422, "订单号格式不正确")
        facts = ecommerce_get(f"/api/agent/private/orders/{number}/after-sale-facts")
        if not facts or facts.get("userId") != user_id or facts.get("orderNo") != number:
            raise HTTPException(503, "无法核实售后资格")
        turn.update(options=facts["afterSaleOptions"], existing=facts.get("activeAfterSale"))
    if prior and old["status"] in {"ORDER", "RECEIPT"}:
        # 先说原因再选卡片或补充收货情况时，沿用本次申请中买家已经提供的原因。
        turn["text"] = (old.get("hint", "") + " " + text).strip()[-2000:]
    workflow = prior or "wf-" + uuid4().hex
    payload = Command(resume=turn) if prior else {
        "workflow_id": workflow, "conversation_id": msg.conversation_id, "round_no": msg.round_no,
        "turn": turn, "status": "START", "receipts": {}, "closed": False,
    }
    state = GRAPH.invoke(payload, config(workflow), durability="sync")
    result = {"reply": state["answer"], "workflow_id": workflow}
    if state["status"] == "DRAFT":
        client.set(card_key, workflow, ex=900)
        result["after_sale_draft"] = Draft(order_no=number, type=state["sale_type"],
                                           reason_code=state["reason_code"], note=state.get("note"))
    if state["status"] == "DRAFT" or state["closed"]:
        client.delete(key)
    else:
        client.set(key, workflow, ex=900)
    trace_store.add(session, "workflow_node_finished", {
        "workflow_id": workflow, "order_id": number, "status": state["status"],
        "node": next_step(state), "policy_id": state.get("policy_id"),
        "message_seq": msg.message_seq,
    })
    return result
