import { defineStore } from 'pinia'
import { clearCsrf, mall, mallCsrf, resetMallRequests } from './mallApi.js'

let sessionProbe

export const useStore = defineStore('storefront', {
  state: () => ({
    cart: [],
    addresses: [],
    orders: [],
    cases: [],
    user: null,
    sessionState: 'unknown',
    pendingPurchase: null,
    purchase: null,
  }),

  getters: {
    cartCount: state => state.cart.reduce((sum, item) => sum + item.quantity, 0),
    selected: state => state.cart.filter(item => item.selected),
    address: state => state.addresses.find(item => item.primary) || state.addresses[0],
  },

  actions: {
    setSession(user, { keepIntent = false } = {}) {
      const pending = keepIntent ? this.pendingPurchase : null
      if (this.user?.userId !== user?.userId) {
        resetMallRequests()
        sessionProbe = undefined
        this.$reset()
        this.pendingPurchase = pending
      }
      this.user = user
      this.sessionState = user ? 'ready' : 'guest'
    },

    checkSession(force = false) {
      if (sessionProbe) return sessionProbe
      if (!force && ['ready', 'guest'].includes(this.sessionState)) return Promise.resolve(this.user)
      const request = mall('/auth/me').then(user => {
        this.setSession(user, { keepIntent: !this.user })
        return user
      }).catch(error => {
        if (error.status !== 401) throw error
        this.setSession(null)
        return null
      }).finally(() => {
        if (sessionProbe === request) sessionProbe = undefined
      })
      sessionProbe = request
      return request
    },

    async signIn(body, register) {
      let created = false
      try {
        if (register) {
          await mall('/auth/register', { method: 'POST', body })
          created = true
        }
        const user = await mall('/auth/login', { method: 'POST', body })
        this.setSession(user, { keepIntent: true })
      } catch (error) {
        if (error.code === 'INVALID_CSRF_TOKEN') clearCsrf()
        error.accountCreated = created
        throw error
      }
      clearCsrf()
      await mallCsrf().catch(() => {})
    },

    async signOut() {
      await this.privateRequest('/auth/logout', { method: 'POST' })
      resetMallRequests()
      sessionProbe = undefined
      this.$reset()
      this.sessionState = 'signed-out'
    },

    async privateRequest(path, options) {
      try {
        return await mall(path, options)
      } catch (error) {
        if (error.status === 401) this.setSession(null)
        if (error.code === 'INVALID_CSRF_TOKEN') {
          clearCsrf()
          if (await this.checkSession(true)) await mallCsrf()
        }
        throw error
      }
    },

    async loadAddresses() {
      this.addresses = await this.privateRequest('/addresses')
    },

    takePendingPurchase(productId) {
      const pending = this.pendingPurchase
      if (pending?.productId !== productId) return null
      this.pendingPurchase = null
      return pending
    },

    add(product, quantity) {
      const line = this.cart.find(item => item.id === product.id)
      if (line) {
        line.quantity = Math.min(99, product.stock, line.quantity + quantity)
      } else {
        this.cart.push({ ...product, quantity, selected: true })
      }
    },

    submit(address) {
      const lines = this.purchase ? [this.purchase] : this.selected
      if (!lines.length) return

      const order = {
        id: 'DEMO-' + Date.now().toString(36).toUpperCase(),
        lines: lines.map(item => ({ ...item })),
        total: lines.reduce((n, item) => n + item.price * item.quantity, 0),
        status: '待付款',
        address: { ...address },
      }

      this.orders.unshift(order)
      if (!this.purchase) this.cart = this.cart.filter(item => !item.selected)
      this.purchase = null
      return order
    },

  },
})
