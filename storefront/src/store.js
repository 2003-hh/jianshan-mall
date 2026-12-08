import { defineStore } from 'pinia'
import { clearCsrf, mall, mallCsrf, resetMallRequests } from './mallApi.js'

let sessionProbe
let cartRequest = 0

export const useStore = defineStore('storefront', {
  state: () => ({
    cartPage: null,
    addresses: [],
    orders: [],
    cases: [],
    user: null,
    sessionState: 'unknown',
    pendingPurchase: null,
  }),

  getters: {
    cartCount: state => state.cartPage?.summary.totalQuantity ?? 0,
    address: state => state.addresses.find(item => item.primary) || state.addresses[0],
  },

  actions: {
    setSession(user, { keepIntent = false } = {}) {
      const pending = keepIntent ? this.pendingPurchase : null
      if (this.user?.userId !== user?.userId) {
        cartRequest++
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
      cartRequest++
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

    async loadCart(page = 1) {
      const request = ++cartRequest
      const data = await this.privateRequest('/cart/items?page=' + page + '&size=10')
      if (request !== cartRequest) return
      this.cartPage = data
      return data
    },

    async cartLine(productId) {
      try {
        return await this.privateRequest('/cart/items/' + productId)
      } catch (error) {
        if (error.code === 'CART_ITEM_NOT_FOUND') return null
        throw error
      }
    },

    putCartLine(productId, quantity, line) {
      return this.privateRequest('/cart/items/' + productId, {
        method: 'PUT', body: line ? { id: line.id, version: line.version, quantity } : { quantity },
      })
    },

    async addToCart(productId, quantity) {
      const existing = await this.cartLine(productId)
      const target = (existing?.quantity ?? 0) + quantity
      if (target > 99) throw Object.assign(new Error(), { code: 'CART_QUANTITY_LIMIT' })
      try {
        await this.putCartLine(productId, target, existing)
      } catch (error) {
        if (error.code !== 'VERSION_CONFLICT') throw error
        const actual = await this.cartLine(productId)
        if (actual?.quantity !== target) {
          await this.loadCart().catch(() => {})
          throw error
        }
      }
      await this.loadCart().catch(() => {})
    },

  },
})
