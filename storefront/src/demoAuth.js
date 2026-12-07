export const DEMO_USER = '123'
const accounts = new Map([[DEMO_USER, '123']])
const sessionKey = 'jianshan-demo-session'
const sessionDuration = 8 * 60 * 60 * 1000
const publicRoutes = ['home', 'catalog', 'product']

export function authenticate(username, password, register) {
  if (register) {
    if (accounts.has(username)) return '用户名已存在，请直接登录。'
    accounts.set(username, password)
  } else if (accounts.get(username) !== password) {
    return '用户名或密码错误。'
  }
  return ''
}

export function restoreDemoState(store) {
  try {
    const saved = JSON.parse(sessionStorage.getItem(sessionKey) || 'null')
    if (saved?.user && saved.expiresAt > Date.now()) store.$patch(saved)
    else if (!saved?.user && saved?.pendingPurchase) {
      store.$patch({ pendingPurchase: saved.pendingPurchase })
    } else if (saved) {
      sessionStorage.removeItem(sessionKey)
    }

    store.$subscribe((_, state) => {
      const snapshot = state.user ? state : { pendingPurchase: state.pendingPurchase }
      try {
        sessionStorage.setItem(sessionKey, JSON.stringify(snapshot))
      } catch {
        // Keep the active session usable if storage is full or disabled.
      }
    }, { detached: true, flush: 'sync' })
  } catch {
    // The mock session can still run in memory when browser storage is unavailable.
  }
}

export function openDemoSession(store, user) {
  store.$patch({ user, expiresAt: Date.now() + sessionDuration })
}

export function returnTarget(router, value, publicOnly = false) {
  if (typeof value !== 'string' || !/^\/(?!\/)/.test(value) || value.includes('\\')) return null
  const route = router.resolve(value)
  if (!publicRoutes.includes(route.name) && (publicOnly || !route.meta.requiresAuth)) return null
  return route.fullPath
}
