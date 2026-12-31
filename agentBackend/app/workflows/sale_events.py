"""将商城已提交的售后事件映射为工作流状态，不提供任何资金操作。"""
from typing import Literal

from fastapi import HTTPException
from pydantic import BaseModel, Field, PositiveInt


class SaleEvent(BaseModel):
    event_id: str = Field(min_length=1, max_length=128)
    event_seq: PositiveInt
    event_type: str
    conversation_id: PositiveInt
    round_no: PositiveInt
    order_no: str
    request_id: str | None = None
    request_status: str | None = None
    review_note: str | None = Field(default=None, max_length=1000)


class SaleNotification(BaseModel):
    workflow_id: str
    event_id: str
    action: Literal["NOTIFY_USER", "NOOP"]
    reply: str
    next_action: Literal["VIEW_AFTER_SALE", "SUBMIT_RETURN_SHIPMENT", "SUPPLEMENT_INFO", "NONE"]
    request_id: str | None


APPROVED = {
    "REFUND_ONLY": "REFUNDING",
    "INTERCEPT_REFUND": "WAITING_INTERCEPT",
    "RETURN_REFUND": "WAITING_RETURN",
}

# 触发事件 -> 允许的前态、唯一业务后态
STEPS = {
    "APPLICATION_SUBMITTED": ({"DRAFT"}, "PENDING_REVIEW"),
    "DRAFT_CANCELLED": ({"DRAFT"}, None),
    "DRAFT_EXPIRED": ({"DRAFT"}, None),
    "REVIEW_REJECTED": ({"PENDING_REVIEW", "NEEDS_INFO", "WAITING_RETURN",
                         "RETURN_IN_TRANSIT", "WAITING_INTERCEPT"}, "REJECTED"),
    "INFO_REQUESTED": ({"PENDING_REVIEW"}, "NEEDS_INFO"),
    "INFO_SUPPLEMENTED": ({"NEEDS_INFO"}, "PENDING_REVIEW"),
    "RETURN_SHIPPED": ({"WAITING_RETURN"}, "RETURN_IN_TRANSIT"),
    "RETURN_RECEIVED": ({"WAITING_INTERCEPT", "RETURN_IN_TRANSIT", "WAITING_RETURN"}, "REFUNDING"),
    "REFUND_NEEDS_REVIEW": ({"REFUNDING"}, "NEEDS_REVIEW"),
    "REFUND_COMPLETED": ({"REFUNDING", "NEEDS_REVIEW"}, "REFUNDED"),
}
TEXTS = {
    "PENDING_REVIEW": "已提交，正在等待商家审核。",
    "NEEDS_INFO": "需要补充说明，请在售后详情页补充后提交。",
    "REJECTED": "已被商家驳回，请查看审核说明。",
    "WAITING_RETURN": "已审核通过，请按售后详情中的地址寄回商品并填写退货物流。",
    "WAITING_INTERCEPT": "已审核通过，正在等待商家核实拦截或退回结果，尚未完成退款。",
    "RETURN_IN_TRANSIT": "已登记退货物流，正在等待商家验收。",
    "REFUNDING": "已进入退款处理，实际到账时间以支付渠道为准。",
    "NEEDS_REVIEW": "的退款结果需要商家进一步核对，暂未确认到账。",
    "REFUNDED": "已退款成功。",
}


def validate_transition(state, event: SaleEvent):
    if (event.conversation_id, event.round_no, event.order_no) != (
        state["conversation_id"], state["round_no"], state["order_no"]
    ):
        raise HTTPException(409, "会话、轮次或订单不匹配")
    step = STEPS.get(event.event_type)
    if event.event_type == "REVIEW_APPROVED":
        step = ({"PENDING_REVIEW"}, APPROVED[state["sale_type"]])
    if not step:
        raise HTTPException(422, "不支持的售后事件")
    allowed, expected = step
    if (event.event_seq != len(state["receipts"]) + 1 or state["status"] not in allowed
            or event.request_status != expected or state.get("closed")):
        raise HTTPException(409, "事件顺序或状态不匹配")
    if expected is None:
        if event.request_id is not None:
            raise HTTPException(409, "已提交的申请不能取消草稿")
    elif not event.request_id or (state.get("request_id") and state["request_id"] != event.request_id):
        raise HTTPException(409, "售后单号不匹配")


def notification(workflow_id, event: SaleEvent):
    status = event.request_status
    action = {"NEEDS_INFO": "SUPPLEMENT_INFO", "WAITING_RETURN": "SUBMIT_RETURN_SHIPMENT"}.get(
        status, "VIEW_AFTER_SALE")
    text = f"售后单 {event.request_id} {TEXTS[status]}" if status else ""
    if event.event_type == "INFO_SUPPLEMENTED":
        text = f"售后单 {event.request_id} 已收到补充说明，正在等待商家重新审核。"
    if status in {"REJECTED", "NEEDS_INFO"} and event.review_note:
        text += "商家说明：" + event.review_note
    return SaleNotification(workflow_id=workflow_id, event_id=event.event_id,
                            action="NOTIFY_USER" if status else "NOOP", reply=text,
                            next_action=action if status else "NONE", request_id=event.request_id)
