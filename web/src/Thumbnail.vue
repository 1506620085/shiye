<script setup lang="ts">
import {onMounted,onUnmounted,ref,watch} from 'vue'
const props=defineProps<{id:string;alt?:string}>()
const host=ref<HTMLSpanElement>(),url=ref(''),near=ref(false)
let observer:IntersectionObserver|undefined
onMounted(()=>{
  if(!('IntersectionObserver' in window)){near.value=true;return}
  observer=new IntersectionObserver(([entry])=>{near.value=entry.isIntersecting},{rootMargin:'160px'})
  observer.observe(host.value!)
})
onUnmounted(()=>observer?.disconnect())
function broken(){
  URL.revokeObjectURL(url.value)
  url.value=''
}

watch([()=>props.id,near],([id,visible],_,cleanup)=>{
  if(!visible||!id)return
  const controller=new AbortController()
  let timer:number,attempts=0
  cleanup(()=>{
    clearTimeout(timer)
    controller.abort()
    if(url.value)URL.revokeObjectURL(url.value)
    url.value=''
  })
  async function load(){
    try{
      const response=await fetch('/api/v1/assets/'+id+'/thumbnail',{signal:controller.signal})
      if(response.status===200){
        const data=await response.blob()
        if(!controller.signal.aborted)url.value=URL.createObjectURL(data)
        return
      }
      if(response.status!==202&&response.status<500)return
    }catch{ /* 暂时离线，保留占位内容 */ }
    if(!controller.signal.aborted&&attempts<5){
      timer=window.setTimeout(load,[3000,6000,12000,24000,45000][attempts++])
    }
  }
  void load()
})
</script>
<template>
  <span class="thumbnail" ref="host">
    <img v-if="url" :src="url" :alt="alt||''" decoding="async" @error="broken">
    <slot v-else/>
  </span>
</template>
