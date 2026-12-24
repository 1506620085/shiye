<script setup lang="ts">
import {ref,onMounted,onBeforeUnmount,watch,nextTick} from 'vue'
import {ZoomIn,ZoomOut} from 'lucide-vue-next'
// 兼容缺少 Promise.withResolvers 等新 API 的移动浏览器，主线程和 worker 使用同一构建。
import {getDocument,GlobalWorkerOptions,type PDFDocumentProxy,type RenderTask} from 'pdfjs-dist/legacy/build/pdf.mjs'
import worker from 'pdfjs-dist/legacy/build/pdf.worker.min.mjs?url'

GlobalWorkerOptions.workerSrc=worker
const props=defineProps<{url:string;initialPage?:number}>()
const emit=defineEmits<{failed:[];page:[n:number]}>()
const stage=ref<HTMLDivElement>(),stack=ref<HTMLDivElement>()
const page=ref(1),total=ref(0),zoom=ref(1)
let job:ReturnType<typeof getDocument>|undefined
let pdf:PDFDocumentProxy|undefined,observer:ResizeObserver|undefined
let frame=0,closed=false,width=0,busy=0,ready=false
type Tile={canvas?:HTMLCanvasElement;task?:RenderTask;failed?:boolean}
const active=new Map<number,Tile>()
let wanted:number[]=[],first=1,last=1

// 页框只负责占位。相对书页容器二分定位，快速拖动时跳过所有中间页。
function box(n:number){return stack.value!.children[n-1] as HTMLDivElement}
function locate(y:number){
  let lo=1,hi=total.value
  while(lo<hi){
    const mid=Math.ceil((lo+hi)/2)
    if(box(mid).offsetTop<=y)lo=mid
    else hi=mid-1
  }
  return lo
}
function jump(n:number){
  if(!ready||!Number.isInteger(n)||n<1||n>total.value)return
  stage.value!.scrollTop=box(n).offsetTop
  refresh()
}
function input(e:Event){
  const field=e.target as HTMLInputElement
  jump(Number(field.value))
  field.value=String(page.value)
}
function release(n:number,tile:Tile){
  active.delete(n)
  tile.task?.cancel()
  if(tile.canvas){
    tile.canvas.remove()
    tile.canvas.width=tile.canvas.height=0
  }
}
function resize(){
  const el=stage.value
  if(!ready||!el||!el.clientWidth)return
  const next=Math.max(1,el.clientWidth-28)*zoom.value
  if(width!==next){
    const anchor=box(locate(el.scrollTop))
    const fraction=(el.scrollTop-anchor.offsetTop)/Math.max(1,anchor.offsetHeight)
    for(const [n,tile] of active)release(n,tile)
    width=next
    stack.value!.style.width=width+'px'
    el.scrollTop=anchor.offsetTop+fraction*anchor.offsetHeight
  }
  schedule()
}
function schedule(){
  if(ready&&!frame)frame=requestAnimationFrame(refresh)
}
function refresh(){
  cancelAnimationFrame(frame)
  frame=0
  if(!ready)return
  const el=stage.value!
  const top=el.scrollTop-stack.value!.offsetTop
  first=locate(top)
  last=locate(top+el.clientHeight-1)
  const current=el.scrollTop+el.clientHeight>=el.scrollHeight-1&&el.scrollTop>0
    ?total.value:locate(top+Math.min(80,el.clientHeight*.2))
  if(page.value!==current){
    page.value=current
    emit('page',current)
  }
  // 优先显示可见页，一般保留当前页与前后各一页。缩小时需覆盖全部可见页。
  const start=Math.min(first,Math.max(1,Math.min(current-1,total.value-2)))
  const end=Math.max(last,Math.min(total.value,start+2))
  wanted=[current]
  for(let n=first;n<=last;n++)if(n!==current)wanted.push(n)
  for(let n=start;n<=end;n++)if(n<first||n>last)wanted.push(n)
  for(const [n,tile] of active){
    if(n<start||n>end)release(n,tile)
    else if(tile.failed&&n>=first&&n<=last){emit('failed');return}
  }
  pump()
}
function pump(){
  if(!ready||frame)return
  for(const n of wanted){
    if(busy>=2)break
    if(active.has(n))continue
    const tile:Tile={}
    active.set(n,tile)
    busy++
    void draw(n,tile).finally(()=>{busy--;pump()})
  }
}
async function draw(n:number,tile:Tile){
  try{
    const sheet=await pdf!.getPage(n)
    try{
      if(active.get(n)!==tile)return
      const unit=sheet.getViewport({scale:1})
      const host=box(n)
      // 混合纸张尺寸按需修正。上方页框改变高度时保持当前阅读位置。
      const el=stage.value!
      const anchor=box(locate(el.scrollTop))
      const before=anchor.offsetTop
      host.style.aspectRatio=String(unit.width/unit.height)
      if(anchor.offsetTop!==before)el.scrollTop+=anchor.offsetTop-before
      schedule()
      const scale=Math.min(width/unit.width*Math.min(2,devicePixelRatio),
        Math.sqrt(8000000/(unit.width*unit.height)),8192/Math.max(unit.width,unit.height))
      const viewport=sheet.getViewport({scale})
      const canvas=tile.canvas=document.createElement('canvas')
      canvas.width=Math.max(1,Math.ceil(viewport.width))
      canvas.height=Math.max(1,Math.ceil(viewport.height))
      const task=tile.task=sheet.render({canvas,viewport})
      await task.promise
      if(active.get(n)===tile)host.appendChild(canvas)
    }finally{
      tile.task=undefined
      sheet.cleanup()
    }
  }catch{
    if(active.get(n)!==tile)return
    tile.failed=true
    if(n>=first&&n<=last)emit('failed')
  }
}
watch(zoom,resize)
onMounted(async()=>{
  try{
    job=getDocument({url:props.url,disableStream:true,disableAutoFetch:true,rangeChunkSize:262144,
      isEvalSupported:false,cMapUrl:'/pdfjs/cmaps/',cMapPacked:true,
      standardFontDataUrl:'/pdfjs/standard_fonts/',wasmUrl:'/pdfjs/wasm/'})
    pdf=await job.promise
    if(closed)return
    const initial=Math.min(pdf.numPages,Math.max(1,props.initialPage||1))
    const sheet=await pdf.getPage(initial)
    if(closed)return
    const unit=sheet.getViewport({scale:1})
    stack.value!.style.setProperty('--ratio',String(unit.width/unit.height))
    total.value=pdf.numPages
    await nextTick()
    if(closed)return
    ready=true
    resize()
    jump(initial)
    observer=new ResizeObserver(resize)
    observer.observe(stage.value!)
  }catch{if(!closed)emit('failed')}
})
onBeforeUnmount(()=>{
  closed=true
  ready=false
  cancelAnimationFrame(frame)
  observer?.disconnect()
  for(const [n,tile] of active)release(n,tile)
  void job?.destroy()
})
</script>
<template>
  <div class="pdf-stage" ref="stage" @scroll.passive="schedule" tabindex="0" aria-label="PDF 连续阅读">
    <p v-if="!total" class="pdf-status" role="status">正在载入 PDF…</p>
    <div ref="stack" class="pdf-stack">
      <div v-for="n in total" :key="n" class="pdf-sheet" role="img" :aria-label="'PDF 第 '+n+' 页'" :data-page="n"/>
    </div>
  </div>
  <div class="pdf-controls" v-if="total">
    <div class="row">
      <input :value="page" inputmode="numeric" aria-label="跳转到页码" @change="input" @keydown.enter.prevent="input">
      <span>/ {{total}} 页</span>
    </div>
    <div class="row">
      <button class="square" aria-label="缩小" :disabled="zoom<=.5" @click="zoom-=.25"><ZoomOut/></button>
      <button title="适合页宽" @click="zoom=1">{{zoom*100}}%</button>
      <button class="square" aria-label="放大" :disabled="zoom>=4" @click="zoom+=.25"><ZoomIn/></button>
    </div>
  </div>
</template>
<style scoped>
.pdf-stage {position:relative;overflow-anchor:none;overscroll-behavior:contain}
.pdf-stack {position:relative;display:grid;grid-template-columns:100%;gap:14px;margin:auto}
.pdf-sheet {position:relative;aspect-ratio:var(--ratio);width:100%;background:white;box-shadow:0 3px 12px #193f291c}
.pdf-sheet:empty::before {content:'正在载入第 ' attr(data-page) ' 页…';position:absolute;inset:0;display:grid;place-items:center;color:var(--sub);font-size:14px}
.pdf-sheet :deep(canvas) {position:absolute;inset:0;width:100%;height:100%;box-shadow:none}
</style>
