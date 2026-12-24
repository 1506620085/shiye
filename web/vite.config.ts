import { defineConfig } from 'vite'
import vue from '@vitejs/plugin-vue'
import { viteStaticCopy } from 'vite-plugin-static-copy'

export default defineConfig({
  // 首次打开阅读器时避免 Vite 新发现 PDF.js 依赖后刷新整个页面。
  optimizeDeps: {include:['pdfjs-dist/legacy/build/pdf.mjs']},
  plugins: [vue(),viteStaticCopy({
    targets: ['cmaps','standard_fonts','wasm'].map(name=>({
      src:'node_modules/pdfjs-dist/'+name+'/*',dest:'pdfjs/'+name
    }))
  })],
  server: {
    host: '127.0.0.1',
    port: 5173,
    strictPort: true,
    proxy: { '/api': 'http://127.0.0.1:8080' }
  }
})
