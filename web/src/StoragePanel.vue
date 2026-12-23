<script setup lang="ts">
import {computed,ref,onMounted,onUnmounted} from 'vue'
import {HardDrive,RefreshCw} from 'lucide-vue-next'
import {api,message} from './api'
import Modal from './Modal.vue'

type Overview={
  counts:{files:number;bytes:number;pending:number;issues:number;detached:number}
  scan:{requestedAt:string|null;finishedAt:string|null;lastError:boolean}
  problems:{name:string;reason:string}[]
}
defineProps<{status:string}>()
const emit=defineEmits<{close:[];refresh:[];migrate:[];backups:[]}>()
const data=ref<Overview>(),busy=ref(false),error=ref('')
const running=computed(()=>!!data.value?.scan.requestedAt&&!data.value.scan.finishedAt)
let timer:number,closed=false
async function load(scan=false,automatic=false){
  if(busy.value)return
  clearTimeout(timer)
  busy.value=true
  error.value=''
  try{
    if(!automatic)emit('refresh')
    if(scan)await api('/storage/scan','POST')
    data.value=await api<Overview>('/storage/overview')
    if(!closed&&(running.value||data.value.counts.pending))timer=window.setTimeout(()=>load(false,true),5000)
  }catch(e){error.value=message(e)}
  finally{busy.value=false}
}
onMounted(()=>load())
onUnmounted(()=>{closed=true;clearTimeout(timer)})
</script>
<template>
  <Modal title="存储信息" @close="emit('close')">
    <div class="content">
      <div class="callout"><HardDrive/><b>RustFS · {{status}}</b></div>
      <template v-if="data">
        <div class="stat"><span>原件及自选封面</span><b>{{data.counts.files}} 个</b></div>
        <div class="stat"><span>原件大小（含回收站）</span><b>{{(data.counts.bytes/1048576).toFixed(2)}} MiB</b></div>
        <div class="stat"><span>待核对原件</span><b>{{data.counts.pending}}</b></div>
        <div class="stat"><span>原件异常 / 未关联对象</span><b>{{data.counts.issues}} / {{data.counts.detached}}</b></div>
        <p class="muted" role="status">{{running?'正在列举存储对象…':data.scan.lastError?'列举失败，保留上次清单。请检查存储连接和列举权限。':data.scan.finishedAt?'上次列举完成于 '+new Date(data.scan.finishedAt).toLocaleString('zh-CN'):'尚未列举存储对象'}}</p>
        <details v-if="data.problems.length" class="storage-issues">
          <summary>查看异常（最多 30 条）</summary>
          <p v-for="(p,i) in data.problems" :key="i">{{p.name}} · {{p.reason}}</p>
        </details>
        <p class="muted">核对会在后台读取全部原件并比对摘要，可能占用较多带宽。缺少摘要的旧文件会建立基线。未关联的桶对象仅记录，不自动删除。</p>
      </template>
      <p v-if="error" class="feedback" role="alert">{{error}}</p>
    </div>
    <div class="actions">
      <button class="btn outline" @click="emit('backups')">备份与恢复</button>
      <button class="btn outline" @click="emit('migrate')">迁移原型资料</button>
      <button class="btn outline" :disabled="busy" @click="load()"><RefreshCw/>刷新</button>
      <button class="btn primary" :disabled="busy||running||!data||!!data.counts.pending" @click="load(true)">核对原件与存储清单</button>
    </div>
  </Modal>
</template>
