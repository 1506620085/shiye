import { defineConfig } from 'vite'
import vue from '@vitejs/plugin-vue'
import { viteStaticCopy } from 'vite-plugin-static-copy'

export default defineConfig({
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
