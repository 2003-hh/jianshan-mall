import { createRouter, createWebHistory } from 'vue-router'
import { loginPrompt, requestLogin } from './loginPrompt.js'
import { returnTarget } from './navigation.js'
import { useStore } from './store.js'

const shop = () => import('./pages/Shop.vue')
const checkout = () => import('./pages/Checkout.vue')
const account = () => import('./pages/Account.vue')
const orders = () => import('./pages/Orders.vue')
const support = () => import('./pages/Support.vue')

const privatePage = { requiresAuth: true }
const router = createRouter({
  history: createWebHistory(import.meta.env.BASE_URL),
  scrollBehavior: (to, from, saved) => saved || { top: 0 },
  routes: [
    { path: '/', name: 'home', component: shop },
    { path: '/seckill/:id?', name: 'seckill', component: () => import('./pages/Seckill.vue') },
    { path: '/products', name: 'catalog', component: shop },
    { path: '/products/:id', name: 'product', component: shop },
    { path: '/cart', name: 'cart', component: checkout, meta: privatePage },
    { path: '/checkout', name: 'checkout', component: checkout, meta: privatePage },
    { path: '/payment/:id', redirect: to => ({ name: 'order', params: { id: to.params.id }, query: {} }) },
    { path: '/payment/:id/result', redirect: to => ({ name: 'order', params: { id: to.params.id }, query: {} }) },
    { path: '/login', name: 'login', component: account },
    { path: '/register', name: 'register', component: account },
    { path: '/subscriptions', name: 'subscriptions', component: () => import('./pages/SaleInbox.vue'), meta: privatePage },
    { path: '/notifications', name: 'notifications', component: () => import('./pages/SaleInbox.vue'), meta: privatePage },
    { path: '/account', name: 'account', component: account, meta: privatePage },
    { path: '/addresses', name: 'addresses', component: account, meta: privatePage },
    { path: '/addresses/edit/:id?', name: 'address', component: account, meta: privatePage },
    { path: '/orders', name: 'orders', component: orders, meta: privatePage },
    { path: '/order-support', name: 'order-support', component: support, meta: privatePage },
    { path: '/orders/:id', name: 'order', component: orders, meta: privatePage },
    { path: '/orders/:id/logistics', name: 'logistics', component: orders, meta: privatePage },
    { path: '/orders/:id/support', name: 'chat', component: support, meta: privatePage },
    { path: '/orders/:id/after-sale', name: 'request', component: support, meta: privatePage },
    { path: '/after-sales', name: 'cases', component: support, meta: privatePage },
    { path: '/after-sales/:id', name: 'case', component: support, meta: privatePage },
    { path: '/after-sales/:id/materials', redirect: to => ({ name: 'case', params: { id: to.params.id } }) },
    { path: '/:pathMatch(.*)*', redirect: '/' },
  ],
})

let lastPublicPage = '/'
const titles = {
  cart: '查看购物车', checkout: '继续结算',
  subscriptions: '查看我的预约', notifications: '查看站内消息',
  account: '查看我的账户', addresses: '查看收货地址', address: '管理收货地址',
  orders: '查看我的订单', order: '查看订单详情', logistics: '查看订单物流',
  'order-support': '联系人工客服', chat: '联系人工客服', request: '申请售后',
  cases: '查看我的售后', case: '查看售后详情',
}

export function privateReminder(to, from, expired = false, offline = false) {
  const source = from.name && returnTarget(router, from.fullPath, true) || lastPublicPage
  requestLogin({
    source, next: to.fullPath, offline,
    title: expired ? '登录已过期' : '登录后' + titles[to.name],
    detail: expired ? '请重新登录，再继续刚才的操作。' : '',
  })
  return source
}

let navigationId = 0
router.beforeEach(async (to, from) => {
  const id = ++navigationId
  const store = useStore()
  if (to.meta.requiresAuth) {
    let offline = false
    let user
    try {
      user = await store.checkSession(true)
    } catch {
      offline = true
    }
    if (id !== navigationId) return false
    if (!user) {
      const source = privateReminder(to, from, Boolean(from.meta.requiresAuth && !offline), offline)
      if (from.name && from.fullPath === source) return false
      const { path, query, hash } = router.resolve(source)
      return { path, query, hash, replace: true }
    }
  } else if (store.sessionState !== 'signed-out') {
    void store.checkSession().catch(() => {})
  }

  if (store.user && ['login', 'register'].includes(to.name)) {
    return returnTarget(router, to.query.next) || '/account'
  }

  if (!store.user && ['login', 'register'].includes(from.name) && returnTarget(router, to.fullPath, true)) {
    store.pendingPurchase = null
  }
})

router.afterEach((to, _, failure) => {
  if (!failure && loginPrompt.value && loginPrompt.value.source !== to.fullPath) loginPrompt.value = null
  if (!failure && returnTarget(router, to.fullPath, true)) lastPublicPage = to.fullPath
})

export default router
