import { defineConfig } from 'vite'
import vue from '@vitejs/plugin-vue'

// PixGo 前端：固定 15173 端口，/api 全部转发给后端 8080（图片也走这里，避免跨域 + Referer 问题）
export default defineConfig({
  plugins: [vue()],
  server: {
    host: '0.0.0.0',
    port: 15173,
    strictPort: true,
    allowedHosts: [
      'colleges-appliances-rebel-lodging.trycloudflare.com'
    ],
    proxy: {
      '/api': {
        target: 'http://127.0.0.1:8080',
        changeOrigin: true,
        timeout: 180000,
        proxyTimeout: 180000,
      },
    },
  },
  preview: {
    host: '127.0.0.1',
    port: 15173,
    strictPort: true,
  },
})
