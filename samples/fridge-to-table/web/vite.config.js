import { defineConfig } from 'vite'
import react from '@vitejs/plugin-react'

// The page is built into the Spring Boot app's static resources, so one `java -jar` serves both.
// `npm run dev` serves it on its own and passes /api to the app on port 8080.
export default defineConfig({
  plugins: [react()],
  build: {
    outDir: '../src/main/resources/static',
    emptyOutDir: true,
    chunkSizeWarningLimit: 1500, // Ionic's components, in one chunk: about 300 kB gzipped
  },
  server: {
    proxy: { '/api': 'http://127.0.0.1:8080' },
  },
  test: {
    environment: 'jsdom',
    include: ['src/**/*.test.{js,jsx}'],
    setupFiles: ['src/test/media.js'],
  },
})
