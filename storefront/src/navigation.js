const publicRoutes = ['home', 'catalog', 'product', 'seckill']

export function returnTarget(router, value, publicOnly = false) {
  if (typeof value !== 'string' || !/^\/(?!\/)/.test(value) || value.includes('\\')) return null
  const route = router.resolve(value)
  if (!publicRoutes.includes(route.name) && (publicOnly || !route.meta.requiresAuth)) return null
  return route.fullPath
}

export function restorePurchaseIntent(store) {
  const key = 'jianshan-purchase-intent'
  try {
    sessionStorage.removeItem('jianshan-demo-session')
    const pending = JSON.parse(sessionStorage.getItem(key) || 'null')
    if (pending?.expiresAt > Date.now()) store.pendingPurchase = pending
    else sessionStorage.removeItem(key)
  } catch { /* Storage is optional for the purchase intent. */ }
  store.$subscribe((_, state) => {
    try {
      if (state.pendingPurchase) sessionStorage.setItem(key, JSON.stringify(state.pendingPurchase))
      else sessionStorage.removeItem(key)
    } catch { /* Keep the current-tab flow usable without persistence. */ }
  }, { detached: true, flush: 'sync' })
}
