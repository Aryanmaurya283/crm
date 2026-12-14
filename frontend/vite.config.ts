import tailwindcss from '@tailwindcss/vite'
import react from '@vitejs/plugin-react'
import { defineConfig, loadEnv } from 'vite'

// In development the API and WebSocket are proxied to the Spring Boot backend, on :8080 unless
// BACKEND says otherwise (e.g. BACKEND=http://localhost:8082 npm run dev)
export default defineConfig(({ mode }) => {
  const backend = loadEnv(mode, '.', '').BACKEND || 'http://localhost:8080'
  return {
    plugins: [react(), tailwindcss()],
    server: {
      port: 5173,
      proxy: {
        '/api': backend,
        '/ws': { target: backend.replace(/^http/, 'ws'), ws: true },
      },
    },
  }
})
