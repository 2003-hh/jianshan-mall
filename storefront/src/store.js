import { defineStore } from 'pinia'

export const useStore = defineStore('storefront', {
  state: () => ({
    cart: [],
    addresses: [],
    orders: [],
    cases: [],
    user: '',
    expiresAt: 0,
    pendingPurchase: null,
    purchase: null,
  }),

  getters: {
    cartCount: state => state.cart.reduce((sum, item) => sum + item.quantity, 0),
    selected: state => state.cart.filter(item => item.selected),
    address: state => state.addresses.find(item => item.primary) || state.addresses[0],
  },

  actions: {
    takePendingPurchase(productId) {
      const pending = this.pendingPurchase
      if (pending?.productId !== productId) return null
      this.pendingPurchase = null
      return pending
    },

    add(product, quantity) {
      const line = this.cart.find(item => item.id === product.id)
      if (line) {
        line.quantity = Math.min(99, line.quantity + quantity)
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

    saveAddress(value) {
      if (value.primary || !this.addresses.length) {
        this.addresses.forEach(item => {
          item.primary = false
        })
        value.primary = true
      }

      const index = this.addresses.findIndex(item => item.id === value.id)
      if (index < 0) {
        this.addresses.push({ ...value, id: Date.now() })
      } else {
        this.addresses.splice(index, 1, { ...value })
      }
    },
  },
})
