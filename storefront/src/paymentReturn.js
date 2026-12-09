const markerPrefix = userId => 'jianshan-payment-return:' + encodeURIComponent(userId) + ':'
const markerKey = (userId, orderNo) => markerPrefix(userId) + encodeURIComponent(orderNo)
const tabKey = userId => 'jianshan-payment-tab:' + encodeURIComponent(userId)
const markerLifetime = 24 * 60 * 60 * 1000

export function trackPayment(userId, orderNo) {
  if (!userId) return
  const time = Date.now()
  try { sessionStorage.setItem(tabKey(userId), JSON.stringify({ orderNo, time })) }
  catch { /* The browser-wide marker can still locate the latest attempt. */ }
  try { localStorage.setItem(markerKey(userId, orderNo), String(time)) }
  catch { /* Order detail still checks on every visit. */ }
}

export function forgetPayment(userId, orderNo) {
  if (!userId) return
  try {
    if (JSON.parse(sessionStorage.getItem(tabKey(userId)))?.orderNo === orderNo) sessionStorage.removeItem(tabKey(userId))
  } catch { /* Storage is optional. */ }
  try { localStorage.removeItem(markerKey(userId, orderNo)) }
  catch { /* Storage is optional. */ }
}

export function hasPaymentMarker(userId, orderNo) {
  if (!userId || !orderNo) return false
  try { return Number(localStorage.getItem(markerKey(userId, orderNo))) > Date.now() - markerLifetime }
  catch { return false }
}

export function latestPayment(userId) {
  if (!userId) return ''
  try {
    const tab = JSON.parse(sessionStorage.getItem(tabKey(userId)))
    if (tab?.time > Date.now() - markerLifetime) return tab.orderNo
  } catch { /* Fall back to the account's latest marker. */ }
  const prefix = markerPrefix(userId)
  try {
    let recent = Date.now() - markerLifetime
    let order = ''
    for (const key of Object.keys(localStorage)) {
      if (!key.startsWith(prefix)) continue
      const time = Number(localStorage.getItem(key))
      if (time > recent) {
        recent = time
        order = decodeURIComponent(key.slice(prefix.length))
      }
    }
    return order
  } catch { return '' }
}

export function paymentMarkerChanged(event, userId, orderNo) {
  if (!userId || !event.key?.startsWith(markerPrefix(userId))) return false
  return !orderNo || event.key === markerKey(userId, orderNo)
}

export function resolvePaymentAction(data, hasMarker) {
  const order = data?.order
  if (order?.paymentStatus === 'PAID') return 'NONE'
  if (!order) return 'CHECK'
  if (['CHECK', 'NONE'].includes(data.paymentAction)) return data.paymentAction
  if (['START', 'CONTINUE'].includes(data.paymentAction)) return order.canPay ? data.paymentAction : 'NONE'
  if (data.status === 'NOT_STARTED' && !data.paymentNo && !hasMarker) return order.canPay ? 'START' : 'NONE'
  if (['CANCELLED', 'CREATE_FAILED'].includes(order.status)) return 'NONE'
  return 'CHECK'
}
