export const refundStatuses = {
  PENDING_REVIEW: '待审核', NEEDS_INFO: '待补充', WAITING_RETURN: '等待寄回',
  RETURN_IN_TRANSIT: '待商家验收', WAITING_INTERCEPT: '待核实退回',
  REJECTED: '已驳回', REFUNDING: '退款处理中', NEEDS_REVIEW: '待核对', REFUNDED: '已退款',
}
export const refundTypes = {
  REFUND_ONLY: '仅退款', INTERCEPT_REFUND: '拦截或拒收退回后退款', RETURN_REFUND: '退货退款',
}
export const reasonNames = {
  UNWANTED: '不想要了', WRONG_PURCHASE: '买错了', PRICE_CHANGE: '买贵了或价格变化',
  DUPLICATE_ORDER: '重复下单', SLOW_DISPATCH: '发货慢', NOT_RECEIVED: '未收到商品',
  LOGISTICS_STALLED: '物流停滞', REFUSED_DELIVERY: '已拒收', DAMAGED: '商品破损',
  QUALITY_ISSUE: '质量问题', WRONG_ITEM: '发错商品', NOT_AS_DESCRIBED: '货不对板',
  MISSING_ITEMS: '少件', OTHER: '其他',
}
export const unavailableNames = {
  AFTER_SALE_EXPIRED: '已超过售后申请期限。',
  AFTER_SALE_IN_PROGRESS: '已有售后申请，请查看进度。',
  ORDER_NOT_PAID: '订单尚未付款。',
  PAYMENT_NOT_REFUNDABLE: '暂无可核对的原付款记录。',
  ORDER_NOT_ELIGIBLE: '当前订单状态不支持申请售后。',
}
export const refundLabel = status => refundStatuses[String(status).toUpperCase()] || status || '—'
export const localTime = time => time ? new Date(time).toLocaleString('zh-CN', { hour12: false }) : '—'
