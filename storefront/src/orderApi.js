export const orderStatuses = {
  REFUNDED: '已退款', CREATING: '创建中', CREATE_FAILED: '创建失败', PENDING_PAYMENT: '待付款',
  CLOSING: '取消处理中', CANCELLED: '已取消', PAID_PENDING_SHIPMENT: '待发货',
  PENDING_SHIPMENT: '待发货', SHIPPED: '待收货', DELIVERED: '已完成', COMPLETED: '已完成',
}

export function checkoutIntent(query) {
  const body = { mode: query.mode === 'BUY_NOW' ? 'BUY_NOW' : 'CART' }
  if (body.mode === 'BUY_NOW') {
    const productId = Number(query.productId)
    const quantity = Number(query.quantity)
    if (!Number.isSafeInteger(productId) || productId < 1 ||
        !Number.isInteger(quantity) || quantity < 1 || quantity > 99) return null
    Object.assign(body, { productId, quantity })
  }
  if (query.addressId) body.addressId = Number(query.addressId)
  return body
}

const attemptKey = userId => 'jianshan-order-attempt:' + userId
export function pendingOrder(userId) {
  if (!userId) return null
  try { return JSON.parse(sessionStorage.getItem(attemptKey(userId))) }
  catch { return null }
}

export function savePendingOrder(userId, attempt) {
  try {
    if (attempt) sessionStorage.setItem(attemptKey(userId), JSON.stringify(attempt))
    else sessionStorage.removeItem(attemptKey(userId))
  } catch { /* Keep in-memory retry available when storage is restricted. */ }
}

export function beginOrderPayment(store, orderNo) {
  return store.privateRequest('/orders/' + encodeURIComponent(orderNo) + '/payments', { method: 'POST' })
}

export function queryOrderPayment(store, orderNo) {
  return store.privateRequest('/orders/' + encodeURIComponent(orderNo) + '/payments/query', { method: 'POST' })
}
