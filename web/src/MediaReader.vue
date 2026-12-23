<script setup lang="ts">
import {computed,ref,onMounted,onUnmounted,defineAsyncComponent,watch} from 'vue'
import {ChevronLeft,ChevronRight,Download,ZoomIn,ZoomOut,Pencil} from 'lucide-vue-next'
import {useLibrary} from './library'
import {lifeDetails} from './lifecycle'
import {content,kinds,labels,type Detail,type Kind} from './api'
import Modal from './Modal.vue'
import Thumbnail from './Thumbnail.vue'
const PdfReader=defineAsyncComponent({
  loader:()=>import('./PdfReader.vue'),
  onError(_error,_retry,fail){failed.value=true;fail()}
})
const props=defineProps<{detail:Detail;initial?:Kind}>()
const emit=defineEmits<{close:[];edit:[detail:Detail]}>()
const store=useLibrary()
const item=props.detail.item
const category=computed(()=>store.categories.find(c=>c.id===item.categoryId)?.name)
const positions:Record<Kind,number>={pdf:0,video:0,photo:0}
const pdfPages=ref<Record<string,number>>({})
const times:Record<string,number>={}
function resumeVideo(event:Event){
  const player=event.target as HTMLVideoElement
  const time=times[file.value.id]
  if(time&&time<player.duration)player.currentTime=time
}
function trackVideo(event:Event){
  const player=event.target as HTMLVideoElement
  if(player.dataset.id)times[player.dataset.id]=player.ended?0:player.currentTime
}
const active=ref(props.detail.files.find(f=>f.kind===props.initial)?.kind??props.detail.files[0].kind)
const files=computed(()=>props.detail.files.filter(f=>f.kind===active.value))
const page=ref(0),zoom=ref(1),failed=ref(false)
const file=computed(()=>files.value[page.value])
const url=computed(()=>content(file.value.id))
const thumbs=ref<HTMLElement>(),paper=ref<HTMLElement>()
const attempt=ref(0)
const brokenPhotos=ref(new Set<string>())
const photos=computed(()=>files.value.filter((f,n)=>n===page.value||
  (Math.abs(n-page.value)===1&&f.size<=12*1024*1024)))
function photoFailed(id:string){
  brokenPhotos.value.add(id)
  if(file.value.id===id)failed.value=true
}
watch(file,()=>{
  if(brokenPhotos.value.has(file.value.id))failed.value=true
  paper.value?.scrollTo(0,0)
  thumbs.value?.querySelector('.active')?.scrollIntoView({block:'nearest',inline:'nearest'})
},{flush:'post'})
function retry(){
  attempt.value++
  brokenPhotos.value.delete(file.value.id)
  failed.value=false
}
function switchTo(k:Kind){
  if(active.value===k)return
  positions[active.value]=page.value
  active.value=k
  select(positions[k])
}
function select(n:number){
  if(n<0||n>=files.value.length)return
  page.value=n
  zoom.value=1
  failed.value=false
}
function key(e:KeyboardEvent){
  if(active.value!=='photo'||e.isComposing||e.altKey||e.ctrlKey||e.metaKey)return
  if(e.key==='ArrowLeft')select(page.value-1)
  if(e.key==='ArrowRight')select(page.value+1)
  if(e.key==='+'||e.key==='=')zoom.value=Math.min(4,zoom.value+.25)
  if(e.key==='-')zoom.value=Math.max(.5,zoom.value-.25)
  if(e.key==='0')zoom.value=1
}
onMounted(()=>window.addEventListener('keydown',key))
onUnmounted(()=>window.removeEventListener('keydown',key))
let start:Touch|undefined
function swipe(e:TouchEvent){
  const from=start,to=e.changedTouches[0]
  start=undefined
  if(!from||!to||zoom.value!==1||e.touches.length)return
  const delta=to.clientX-from.clientX
  if(Math.abs(delta)>Math.max(60,Math.abs(to.clientY-from.clientY)*1.5))select(page.value+(delta<0?1:-1))
}
</script>
<template>
  <Modal class="reader" :title="item.name" @close="emit('close')">
    <template #subtitle>
      <p>{{[item.brand,item.model,category,lifeDetails(item,store.settings!.today)].filter(Boolean).join(' / ')}}</p>
    </template>
    <div class="reader-bar">
      <div class="tabs">
        <template v-for="k in kinds" :key="k">
          <button v-if="item[k]" :class="{active:k===active}" :aria-pressed="k===active" @click="switchTo(k)">{{labels[k]}} {{item[k]}}</button>
        </template>
      </div>
      <div class="row">
        <button class="square" aria-label="编辑说明书" title="编辑说明书" @click="emit('edit',detail)"><Pencil/></button>
        <a :href="url+'?download=true'" :download="file.name" class="square" aria-label="下载当前文件" title="下载当前文件"><Download/></a>
      </div>
    </div>
    <div id="stage">
      <div v-if="failed" class="reader-error" role="alert">
        <b>暂时无法预览这份资料</b>
        <p>请检查网络连接，或用本机应用打开原件。</p>
        <div class="row">
          <button class="btn outline" @click="retry">重新加载</button>
          <a class="btn primary" :href="url+'?download=true'" :download="file.name">下载原件</a>
        </div>
      </div>
      <div v-else-if="active==='photo'" id="paper" ref="paper" @touchstart="start=$event.touches.length===1?$event.touches[0]:undefined" @touchend="swipe" @touchcancel="start=undefined">
        <img v-for="photo in photos" :key="photo.id" v-show="photo.id===file.id" :src="content(photo.id)" :alt="photo.name"
          :fetchpriority="photo.id===file.id?'high':'low'" :style="{width:zoom*100+'%',height:zoom*100+'%'}"
          @error="photoFailed(photo.id)">
      </div>
      <PdfReader v-else-if="active==='pdf'" :key="file.id+attempt" :url="url" :initial-page="pdfPages[file.id]" @page="pdfPages[file.id]=$event" @failed="failed=true"/>
      <video v-else :key="file.id" :src="url" :data-id="file.id" controls playsinline preload="metadata"
        @loadedmetadata="resumeVideo" @timeupdate="trackVideo" @ended="trackVideo" @error="failed=true"></video>
      <div class="thumbs" ref="thumbs" v-if="active==='photo'">
        <button v-for="(f,n) in files" :key="f.id" :class="{active:n===page}" :aria-label="'第 '+(n+1)+' 页'" @click="select(n)">
          <Thumbnail :id="f.id">{{n+1}}</Thumbnail>
        </button>
      </div>
    </div>
    <div id="pager">
      <div class="row file-info"><span class="truncate">{{file.name}}</span></div>
      <div class="row pages" v-if="files.length>1">
        <button class="square" :disabled="page===0" @click="select(page-1)" aria-label="上一份"><ChevronLeft/></button>
        {{page+1}} / {{files.length}}
        <button class="square" :disabled="page===files.length-1" @click="select(page+1)" aria-label="下一份"><ChevronRight/></button>
      </div>
      <div class="row zoom" v-if="active==='photo'">
        <button class="square" aria-label="缩小" @click="zoom=Math.max(.5,zoom-.25)"><ZoomOut/></button>
        <button @click="zoom=1">{{zoom*100}}%</button>
        <button class="square" aria-label="放大" @click="zoom=Math.min(4,zoom+.25)"><ZoomIn/></button>
      </div>
    </div>
  </Modal>
</template>
