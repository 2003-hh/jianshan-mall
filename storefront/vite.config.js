import { defineConfig } from 'vite'
import vue from '@vitejs/plugin-vue'
export default defineConfig({
  plugins: [vue()],
  server: {
    proxy: { '/api/mall': 'http://127.0.0.1:8081', '^/products/.+\\.[a-zA-Z0-9]+$': 'http://127.0.0.1:8081' },
  },
})

