import { defineConfig } from 'vite'
import vue from '@vitejs/plugin-vue'
import { existsSync } from 'node:fs'
const gateway = process.env.JIANSHAN_GATEWAY_URL || 'http://127.0.0.1:8081'
const products = process.env.JIANSHAN_PRODUCT_URL || gateway

export default defineConfig({
  plugins: [vue()],
  server: {
    proxy: {
      '/api/mall/seckill/notifications/ws': { target: gateway, ws: true },
      '/api/mall/support/ws': { target: gateway, ws: true },

      '^/api/mall/products(?:[/?]|$)': products,
      '^/api/mall/product-categories(?:[?]|$)': products,
      '/api/mall': gateway,
      '^/products/.+\\.[a-zA-Z0-9]+(?:[?].*)?$': {
        target: gateway,
        bypass(req) {
          const path = req.url.split('?')[0]
          if (/^\/products\/[\w.-]+$/.test(path) && existsSync(new URL('./public' + path, import.meta.url))) {
            return req.url
          }
        },
      },
    },
  },
})
