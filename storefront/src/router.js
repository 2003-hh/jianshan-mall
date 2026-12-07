import { createRouter, createWebHistory } from 'vue-router'
import { returnTarget } from './demoAuth.js'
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
    { path: '/products', name: 'catalog', component: shop },
    { path: '/products/:id', name: 'product', component: shop },
    { path: '/cart', name: 'cart', component: checkout, meta: privatePage },
    { path: '/checkout', name: 'checkout', component: checkout, meta: privatePage },
    { path: '/payment/:id', name: 'payment', component: checkout, meta: privatePage },
    { path: '/payment/:id/result', name: 'result', component: checkout, meta: privatePage },
    { path: '/login', name: 'login', component: account },
    { path: '/register', name: 'register', component: account },
    { path: '/account', name: 'account', component: account, meta: privatePage },
    { path: '/addresses', name: 'addresses', component: account, meta: privatePage },
    { path: '/addresses/edit/:id?', name: 'address', component: account, meta: privatePage },
    { path: '/orders', name: 'orders', component: orders, meta: privatePage },
    { path: '/order-support', name: 'order-support', component: orders, meta: privatePage },
    { path: '/orders/:id', name: 'order', component: orders, meta: privatePage },
    { path: '/orders/:id/logistics', name: 'logistics', component: orders, meta: privatePage },
    { path: '/orders/:id/support', name: 'chat', component: support, meta: privatePage },
    { path: '/orders/:id/after-sale', name: 'request', component: support, meta: privatePage },
    { path: '/after-sales', name: 'cases', component: support, meta: privatePage },
    { path: '/after-sales/:id', name: 'case', component: support, meta: privatePage },
    { path: '/after-sales/:id/materials', name: 'materials', component: support, meta: privatePage },
    { path: '/:pathMatch(.*)*', redirect: '/' },
  ],
})

let lastPublicPage = '/'
router.beforeEach((to, from) => {
  const store = useStore()
  if (store.user && store.expiresAt <= Date.now()) store.$reset()

  if (to.meta.requiresAuth && !store.user) {
    return { name: 'login', query: { next: to.fullPath, back: lastPublicPage } }
  }

  if (store.user && ['login', 'register'].includes(to.name)) {
    return returnTarget(router, to.query.next) || '/account'
  }

  if (!store.user && ['login', 'register'].includes(from.name) && returnTarget(router, to.fullPath, true)) {
    store.pendingPurchase = null
  }
})

router.afterEach((to, _, failure) => {
  if (!failure && returnTarget(router, to.fullPath, true)) lastPublicPage = to.fullPath
})

export default router
