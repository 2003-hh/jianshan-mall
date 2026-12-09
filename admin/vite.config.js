import { defineConfig } from 'vite'
import vue from '@vitejs/plugin-vue'

const gateway = process.env.JIANSHAN_GATEWAY_URL || 'http://127.0.0.1:8081'
const products = process.env.JIANSHAN_PRODUCT_URL || gateway

export default defineConfig({
  plugins: [vue()],
  server: {
    proxy: {
      '^/api/mall/products(?:[/?]|$)': products,
      '^/api/mall/product-categories(?:[?]|$)': products,
      '/api/admin/orders': gateway,
      '/api/admin': products,
      '/api/mall': gateway,
      '^/products/.+\\.[a-zA-Z0-9]+(?:[?].*)?$': gateway,
    },
  },
})
