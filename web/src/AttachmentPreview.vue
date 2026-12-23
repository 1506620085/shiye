<script setup lang="ts">
import {ref,watch} from 'vue'
import {FileText,Image,Video} from 'lucide-vue-next'
import type {Upload,Kind} from './api'
import Thumbnail from './Thumbnail.vue'

const props=defineProps<{entry:Upload;kind:Kind}>()
const url=ref(''),failed=ref(false)
watch(()=>props.entry.file,(file,_,cleanup)=>{
  failed.value=false
  url.value=''
  if(!file||props.kind!=='photo')return
  const preview=URL.createObjectURL(file)
  url.value=preview
  cleanup(()=>URL.revokeObjectURL(preview))
},{immediate:true})
</script>
<template>
  <span class="attachment-preview" aria-hidden="true">
    <FileText v-if="kind==='pdf'"/>
    <Video v-else-if="kind==='video'"/>
    <img v-else-if="url&&!failed" loading="lazy" decoding="async" :src="url" alt="" @error="failed=true">
    <Thumbnail v-else-if="entry.assetId&&!entry.localSize" :id="entry.assetId"><Image/></Thumbnail>
    <Image v-else/>
  </span>
</template>
