<script setup lang="ts">
import {ref,onMounted,onUnmounted,watch,shallowRef} from 'vue'
import {ChevronLeft,ChevronRight,ZoomIn,ZoomOut} from 'lucide-vue-next'
import {getDocument,GlobalWorkerOptions,type PDFDocumentProxy,type RenderTask} from 'pdfjs-dist'
import worker from 'pdfjs-dist/build/pdf.worker.min.mjs?url'

GlobalWorkerOptions.workerSrc=worker
const props=defineProps<{url:string;initialPage?:number}>()
const emit=defineEmits<{failed:[];page:[n:number]}>()
const stage=ref<HTMLDivElement>(),canvas=ref<HTMLCanvasElement>()
const documentRef=shallowRef<PDFDocumentProxy>()
const page=ref(props.initialPage??1),zoom=ref(1),loading=ref(true),width=ref(0)
let job:ReturnType<typeof getDocument>|undefined
let rendering:RenderTask|undefined,observer:ResizeObserver|undefined
let sequence=0,closed=false

function jump(n:number){
  if(!documentRef.value||!Number.isInteger(n)||n<1||n>documentRef.value.numPages)return
  page.value=n
  emit('page',n)
}
function input(e:Event){
  const field=e.target as HTMLInputElement
  jump(Number(field.value))
  field.value=String(page.value)
}
function keys(e:KeyboardEvent){
  if(e.target instanceof HTMLInputElement||e.altKey||e.metaKey||e.ctrlKey)return
  if(e.key==='ArrowLeft'||e.key==='ArrowRight'){
    e.preventDefault()
    jump(page.value+(e.key==='ArrowLeft'?-1:1))
  }
}

async function draw(){
  const pdf=documentRef.value
  if(!pdf||!canvas.value||!stage.value||!width.value)return
  const current=++sequence
  loading.value=true
  rendering?.cancel()
  try{
    const sheet=await pdf.getPage(page.value)
    if(current!==sequence)return
    const unit=sheet.getViewport({scale:1})
    const cssWidth=Math.max(1,width.value-28)*zoom.value
    // 限制高分屏和长页的画布面积，放大后仍可滚动浏览。
    const scale=Math.min(cssWidth/unit.width*Math.min(2,devicePixelRatio),
      Math.sqrt(8000000/(unit.width*unit.height)),8192/Math.max(unit.width,unit.height))
    const viewport=sheet.getViewport({scale})
    const el=canvas.value
    el.width=Math.max(1,Math.ceil(viewport.width))
    el.height=Math.max(1,Math.ceil(viewport.height))
    el.style.width=cssWidth+'px'
    rendering=sheet.render({canvas:el,viewport})
    await rendering.promise
    if(current===sequence)loading.value=false
  }catch{
    if(current===sequence&&!closed)emit('failed')
  }
}
watch([page,zoom,width,documentRef],draw,{flush:'post'})
watch(page,()=>stage.value?.scrollTo(0,0))
onMounted(async()=>{
  window.addEventListener('keydown',keys)
  observer=new ResizeObserver(()=>{width.value=stage.value?.clientWidth||0})
  observer.observe(stage.value!)
  try{
    job=getDocument({url:props.url,disableStream:true,disableAutoFetch:true,rangeChunkSize:262144,
      isEvalSupported:false,cMapUrl:'/pdfjs/cmaps/',cMapPacked:true,
      standardFontDataUrl:'/pdfjs/standard_fonts/',wasmUrl:'/pdfjs/wasm/'})
    const pdf=await job.promise
    if(!closed)documentRef.value=pdf
  }catch{if(!closed)emit('failed')}
})
onUnmounted(()=>{
  closed=true
  sequence++
  observer?.disconnect()
  window.removeEventListener('keydown',keys)
  rendering?.cancel()
  void job?.destroy()
})
</script>
<template>
  <div class="pdf-stage" ref="stage" :aria-busy="loading">
    <p v-if="loading" class="pdf-status" role="status">正在载入第 {{page}} 页…</p>
    <canvas ref="canvas" :style="{visibility:loading?'hidden':'visible'}" :aria-label="'PDF 第 '+page+' 页'"/>
  </div>
  <div class="pdf-controls" v-if="documentRef">
    <div class="row">
      <button class="square" aria-label="上一页" :disabled="page<=1" @click="jump(page-1)"><ChevronLeft/></button>
      <input :value="page" inputmode="numeric" aria-label="跳转到页码" @change="input" @keydown.enter.prevent="input">
      <span>/ {{documentRef.numPages}}</span>
      <button class="square" aria-label="下一页" :disabled="page>=documentRef.numPages" @click="jump(page+1)"><ChevronRight/></button>
    </div>
    <div class="row">
      <button class="square" aria-label="缩小" :disabled="zoom<=.5" @click="zoom-=.25"><ZoomOut/></button>
      <button title="适合页宽" @click="zoom=1">{{zoom*100}}%</button>
      <button class="square" aria-label="放大" :disabled="zoom>=4" @click="zoom+=.25"><ZoomIn/></button>
    </div>
  </div>
</template>
