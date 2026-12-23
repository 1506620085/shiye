<script setup lang="ts">
import {computed,ref,onMounted,onUnmounted} from 'vue'
import {Archive,RefreshCw,ShieldCheck,Clock3} from 'lucide-vue-next'
import {api,message} from './api'
import Modal from './Modal.vue'

type Job={
  id:string;operation:'backup'|'verify'|'rebuild';batchId:string|null;state:string;phase:string
  processed:number;total:number;copiedBytes:number;errorCode:string|null;cancelRequested:boolean
  scheduledFor:string|null;requestedAt:string;startedAt:string|null;finishedAt:string|null
}
type Status={enabled:boolean;schedule:boolean;time:string;zone:string;prune:boolean;days:number;weeks:number;includesJar:boolean;jobs:Job[]}
type Batch={id:string;created:number;schema:string;version:string;jar:boolean;pinned:boolean;files:number;bytes:number;copiedBytes:number}
const emit=defineEmits<{close:[];back:[]}>()
const names={backup:'配套备份',verify:'核对备份',rebuild:'重建缩略图'}
const states:Record<string,string>={queued:'等待中',running:'执行中',failed:'失败',success:'已完成',cancelled:'已取消'}
const data=ref<Status>(),archives=ref<Batch[]>([]),busy=ref(false),error=ref('')
const tab=ref<'history'|'batches'>('batches')
const running=computed(()=>data.value?.jobs.find(j=>['queued','running'].includes(j.state)))
const disabled=computed(()=>busy.value||!!running.value)
const when=(v:string|number)=>new Date(v).toLocaleString('zh-CN',{hour12:false})
const size=(n:number)=>n>=1073741824?(n/1073741824).toFixed(2)+' GiB':n>=1048576?(n/1048576).toFixed(2)+' MiB':n.toLocaleString('zh-CN')+' B'
const root='/backups'
let timer:number,closed=false
async function refresh(){
  data.value=await api<Status>(root)
  if(!data.value.enabled)archives.value=[]
  else if(!running.value){
    archives.value=[]
    archives.value=await api<Batch[]>(root+'/batches')
  }
}
async function send(path?:string){
  if(busy.value)return
  clearTimeout(timer)
  busy.value=true
  error.value=''
  try{
    if(path!==undefined){
      await api(root+path,'POST')
      tab.value='history'
    }
    await refresh()
  }catch(e){error.value=message(e)}
  finally{
    busy.value=false
    if(!closed)timer=window.setTimeout(()=>send(),running.value?3000:30000)
  }
}
function execute(action:Job['operation'],batch?:string){
  if(disabled.value)return
  const prompts={
    backup:'将归档数据库、创建临时隔离库并读取原件。备份期间暂停回收站永久清理。确认开始？',
    verify:'将重新读取这一批次的归档和备份原件，可能需要较长时间。确认开始？',
    rebuild:'将所有已绑定的图片重新加入缩略图生成队列，不改动原件。确认开始？'
  }
  if(confirm(prompts[action]))void send(action==='backup'?'':action==='rebuild'?'/rebuild-thumbnails':'/'+batch+'/verify')
}
function cancel(job:Job){
  if(confirm('请求停止本次任务？正在处理的文件或数据库命令可能需要先结束。'))void send('/jobs/'+job.id+'/cancel')
}
onMounted(()=>send())
onUnmounted(()=>{closed=true;clearTimeout(timer)})
</script>
<template>
  <Modal class="backup-panel" title="备份与恢复" @close="emit('close')">
    <template #subtitle><p>PostgreSQL 归档与 RustFS 原件按同一批次保存</p></template>
    <div class="content">
      <p v-if="error" class="feedback" role="alert">{{error}}</p>
      <p v-if="!data&&busy">正在读取任务…</p>
      <template v-if="data">
        <section class="backup-schedule">
          <div class="row"><Clock3/><strong>{{!data.enabled?'备份尚未启用':data.schedule?'每日 '+data.time+' · '+data.zone:'手动备份'}}</strong></div>
          <p v-if="!data.enabled">请先在服务器初始化独立备份目录并启用配套备份。现有的原件和数据库不会在此自动归档。</p>
          <template v-else>
            <p>{{data.prune?'保留最近 '+data.days+' 个备份日、'+data.weeks+' 个备份周的最新批次及固定批次。':'自动清理已关闭，保留所有已提交批次。'}}</p>
            <p>{{data.includesJar?'本次配置包含应用 JAR，支持按批次回退版本。':'未指定应用 JAR，备份将只包含数据与原件。'}}</p>
          </template>
        </section>
        <div class="row backup-buttons">
          <button class="btn primary" :disabled="disabled||!data.enabled" @click="execute('backup')"><Archive/>立即备份</button>
          <button class="btn outline" :disabled="disabled" @click="execute('rebuild')">重建缩略图</button>
          <button class="square" :disabled="busy" @click="send()" aria-label="刷新"><RefreshCw/></button>
        </div>
        <section v-if="running" class="backup-now" role="status">
          <div class="row">
            <strong class="grow">{{names[running.operation]}} · {{running.phase}}</strong>
            <button v-if="running.operation!=='rebuild'&&running.phase!=='提交批次'" class="btn outline" :disabled="busy||running.cancelRequested" @click="cancel(running)">{{running.cancelRequested?'正在停止':'停止'}}</button>
          </div>
          <progress :max="running.total||1" :value="running.total?running.processed:undefined"></progress>
          <p v-if="running.total">{{running.processed}} / {{running.total}} 个原件 · 新复制 {{size(running.copiedBytes)}}</p>
          <small>关闭窗口后，服务器将继续处理。</small>
        </section>
        <div class="tabs">
          <button :class="{active:tab==='batches'}" @click="tab='batches'">可用批次</button>
          <button :class="{active:tab==='history'}" @click="tab='history'">任务记录</button>
        </div>
        <template v-if="tab==='batches'">
          <p v-if="running" class="muted">任务结束后会刷新可用批次。</p>
          <p v-else-if="!archives.length&&!error" class="muted">尚无已提交的批次。</p>
          <article v-for="b in archives" :key="b.id" class="backup-entry">
            <div class="row">
              <b class="grow">{{when(b.created)}} {{b.pinned?' · 已固定':''}}</b>
              <button class="btn outline" :disabled="disabled" @click="execute('verify',b.id)"><ShieldCheck/>核对</button>
            </div>
            <code>{{b.id}}</code>
            <p>{{b.files}} 个原件 · {{size(b.bytes)}} · 新复制 {{size(b.copiedBytes)}}</p>
            <small>Flyway {{b.schema}} · {{b.version}} · {{b.jar?'含应用 JAR':'仅数据'}}</small>
          </article>
        </template>
        <template v-else>
          <p v-if="!data.jobs.length" class="muted">尚无任务记录。</p>
          <article v-for="job in data.jobs" :key="job.id" class="backup-entry">
            <div class="row">
              <b class="grow">{{job.scheduledFor?'定时':'手动'}}{{names[job.operation]}} · {{states[job.state]}}</b>
              <button v-if="job.state==='failed'" class="btn outline" :disabled="disabled||(job.operation!=='rebuild'&&!data.enabled)" @click="execute(job.operation,job.batchId||undefined)">重试</button>
            </div>
            <p :class="{feedback:job.errorCode}">{{job.phase}} {{job.errorCode||''}}</p>
            <small>{{when(job.requestedAt)}}{{job.startedAt&&job.finishedAt?' · 耗时 '+Math.round((Date.parse(job.finishedAt)-Date.parse(job.startedAt))/1000)+' 秒':''}}</small>
            <code v-if="job.batchId">{{job.batchId}}</code>
          </article>
        </template>
        <details>
          <summary>如何恢复或回退版本</summary>
          <p>记录批次编号，使用服务器上的 deploy/recovery.ps1 将资料恢复到新数据库和新桶。版本回退需要同一批次的应用 JAR。请保留原环境和故障后的新增资料，详见《备份与恢复》。</p>
        </details>
      </template>
    </div>
    <div class="actions">
      <button class="btn outline" @click="emit('back')">返回存储信息</button>
      <button class="btn primary" @click="emit('close')">关闭</button>
    </div>
  </Modal>
</template>
<style scoped>
.backup-panel{width:min(640px,95vw)}
.backup-schedule,.backup-now{padding:16px;border-radius:14px;background:var(--mint);color:var(--deep)}
.backup-schedule p,.backup-now p,.backup-entry p,details p{margin-top:7px;font-size:13px}
.backup-buttons{margin:16px 0;flex-wrap:wrap}
.backup-buttons .btn,.backup-entry .btn{gap:6px}
.backup-now{margin-bottom:16px;background:#f2f6f3}
progress{width:100%;accent-color:var(--green)}
.backup-entry{padding:14px 0;border-bottom:1px solid var(--line)}
.backup-entry code,.backup-entry small{display:block;overflow-wrap:anywhere;color:var(--sub);font-size:12px}
details{margin-top:18px}
summary{color:var(--green);cursor:pointer}
@media(max-width:420px){.backup-panel .btn{padding-inline:10px;font-size:13px}}
</style>
