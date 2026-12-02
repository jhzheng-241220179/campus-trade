
import vue from '@vitejs/plugin-vue'
import { defineConfig } from 'vite'

export default defineConfig({
  plugins: [vue()],
  server: {
    proxy: {
      '/api': {
        target: process.env.CAMPUSTRADE_API_TARGET || 'http://localhost:8080',
        changeOrigin: true,
      },
    },
  },
})
