"""只陈述当前会话已完成的操作。资格、审批与实际提交是不同的状态。"""

from typing import Any

from tools.runtime_context import logistics_status_from_order, order_status


_RETURN_BLOCKS = {
    "order_not_received": "订单尚未签收，签收后才能申请退货。",
    "product_not_returnable": "商品不支持无理由退货。如有质量问题，请联系人工客服核实。",
    "product_returnability_unknown": "暂未核实商品的可退属性，请联系人工客服确认。",
    "signed_time_missing": "缺少可信的签收时间，请先核实签收记录。",
    "signed_time_in_future": "签收时间晚于当前业务日期，请先核实签收记录。",
    "deadline_missing": "缺少商城确认的售后截止时间，请查看订单详情中的售后入口或联系人工客服核实。",
    "order_not_eligible": "当前订单不满足售后条件，请核实支付或已有售后记录。",
    "return_window_expired": "已超过商城售后截止时间。已受理的申请可继续处理，其他问题请联系人工客服。",
    "return_reason_missing": "还需要补充退货原因。请问您为什么想退货？",
}

_UNVERIFIED = "暂时无法核实当前售后状态，请联系人工客服确认。"


def return_answer(workflow: dict[str, Any], *, order_id: str | None) -> str:
    """签收退货图只做资格判断，停在提交之前。"""
    if not order_id or workflow.get("workflow_type") != "received_return":
        return _UNVERIFIED
    state = (workflow.get("status"), workflow.get("pending_action"), workflow.get("eligibility_status"))
    reason = workflow.get("eligibility_reason")
    if state == ("paused", "prepare_return_application", "eligible_for_application") and reason == "eligible_for_application":
        return (
            f"订单 {order_id} 符合退货申请条件，可以准备退货申请。"
            "申请尚未提交，后续是否成功还要看人工审核结果。"
        )
    if state == ("blocked", "explain_boundary", "not_eligible") and reason in _RETURN_BLOCKS:
        return f"订单 {order_id} 暂不能申请退货。{_RETURN_BLOCKS[reason]}"
    return _UNVERIFIED


def refund_answer(workflow: dict[str, Any]) -> str:
    """检查点只表示等待审批，不能作为提交或退款凭据。"""
    if (workflow.get("workflow_type") == "unshipped_refund"
            and workflow.get("status") == "paused"
            and workflow.get("pending_action") == "require_approval"
            and workflow.get("order_id")):
        return (
            f"订单 {workflow['order_id']} 符合未发货退款条件，当前在等待人工审批。"
            "尚未向业务系统提交退款申请，也未执行退款。"
        )
    return _UNVERIFIED


def blocked_refund_answer(order: dict[str, Any] | None, reason: str) -> str:
    """未通过资格校验时还没有工作流，不能把所有拒绝原因都归为已发货。"""
    if reason == "payment_not_paid":
        return "订单未处于已支付状态，不能进入未发货退款审批。待付款订单请在订单详情查看取消选项。"
    if order and reason == "order_already_shipped_or_not_eligible":
        shipped = {"SHIPPED", "IN_TRANSIT", "DELIVERED", "SIGNED"}
        if order_status(order).upper() in shipped or logistics_status_from_order(order).upper() in shipped:
            return "订单已经发货，不能进入未发货退款审批。未收到商品可查看拦截退款入口，已收到可查看退货退款选项。"
    return "暂时无法确认订单符合未发货退款条件，未创建退款审批，请联系人工客服核实。"
