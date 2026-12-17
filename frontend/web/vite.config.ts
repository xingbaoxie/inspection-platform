import { defineConfig } from 'vite'
import vue from '@vitejs/plugin-vue'
import { fileURLToPath, URL } from 'node:url'

export default defineConfig({
  plugins: [vue()],
  resolve: {
    alias: {
      '@': fileURLToPath(new URL('./src', import.meta.url)),
    },
  },
  server: {
    port: 5173,
    host: true,
    proxy: {
      '/api': {
        target: process.env.INSPECTION_DEV_BACKEND || process.env.ROSORIN_DEV_BACKEND || 'http://127.0.0.1:8080',
        changeOrigin: true,
      },
      '/ws': {
        target: process.env.INSPECTION_DEV_BACKEND || process.env.ROSORIN_DEV_BACKEND || 'ws://127.0.0.1:8080',
        ws: true,
      },
    },
  },
})
