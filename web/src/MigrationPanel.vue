<script setup lang="ts">
import {computed,onMounted,ref,shallowRef} from 'vue'
import {ArchiveRestore,Download,FolderOpen,History} from 'lucide-vue-next'
import Modal from './Modal.vue'
import Picker from './Picker.vue'
import {api,message} from './api'
import {readBundle,applyRow,supplement,supplyOriginal,type Bundle,type Preview,type Choice,type Report,
  type Line,type Difference,type Summary,type Entry} from './migration'

const emit=defineEmits<{close:[]}>()
const root='/migrations'
const input=ref<HTMLInputElement>(),bundle=shallowRef<Bundle>()
const history=ref<Summary[]>([]),report=ref<Report>()
const preview=ref<Preview[]>([]),choices=ref<Choice[]>([])
const diffs=ref<Difference[]>(),busy=ref(false),notice=ref(''),error=ref('')
const filter=ref('all'),page=ref(0)
let controller:AbortController|undefined
const pausable=ref(false)
const labels:Record<string,string>={new:'新增',review:'待确认',match:'内容相同',conflict:'同名冲突',duplicate:'已存在',
  changed:'来源已变化',invalid:'无法导入',missing:'缺失资料',pending:'待处理',failed:'失败',created:'已新增',merged:'已合并',
  category:'分类已处理',reverted:'已回退',protected:'已保留',skipped:'已跳过',cancelled:'已取消'}
const allowed=['new','review','match','conflict']
const pending=(r:Line)=>r.state==='failed'||r.state==='pending'
const left=computed(()=>report.value?.rows.filter(pending).length??0)
const picked=computed(()=>choices.value.filter(c=>c.action!=='skip').length)
const fields=computed(()=>bundle.value?.manifest)
const changed=computed(()=>new Map((diffs.value??[]).map(d=>[d.seq,d])))
const totals=computed(()=>{
  const data=diffs.value??[]
  return {
    expectedCategories:new Set(data.map(d=>d.category)).size,
    actualCategories:new Set(data.map(d=>d.actualCategory).filter(Boolean)).size,
    expectedItems:data.filter(d=>d.expectedItem).length,actualItems:data.filter(d=>d.actualItem).length,
    expectedFiles:data.reduce((s,d)=>s+d.expectedFiles,0),actualFiles:data.reduce((s,d)=>s+d.actualFiles,0),
    expectedBytes:data.reduce((s,d)=>s+d.expectedBytes,0),actualBytes:data.reduce((s,d)=>s+d.actualBytes,0),
    differences:data.filter(d=>d.differences.length).length
  }
})
const rows=computed(()=>{
  if(report.value)return report.value.rows.map(r=>({seq:r.seq,e:r.plan.entry,status:r.state,
    note:[r.plan.note,r.message].filter((v,i,a)=>v&&a.indexOf(v)===i).join(' · ')}))
  return preview.value.map(p=>({seq:p.seq,e:fields.value!.rows[p.seq],status:p.status,note:p.message}))
})
const counts=computed(()=>{
  const counts=new Map<string,number>()
  for(const r of rows.value)counts.set(r.status,(counts.get(r.status)??0)+1)
  return counts
})
const filtered=computed(()=>rows.value.filter(r=>filter.value==='all'||filter.value===r.status))
const visible=computed(()=>filtered.value.slice(page.value*20,page.value*20+20))
function pickFilter(key='all'){filter.value=key;page.value=0}
function options(status:string){
  const actions=[{id:'skip',name:'跳过'},{id:'create',name:status==='new'?'新增':'单独新增'}]
  if(status==='match')actions.push({id:'merge',name:'仅合并活动'})
  return actions
}
function chooseNew(){
  choices.value.forEach(c=>c.action=c.status==='new'?'create':'skip')
}
function announce(text:string){notice.value=text}
function close(){
  if(!busy.value)emit('close')
}
async function run(fn:(signal:AbortSignal)=>Promise<void>,allowPause=false){
  if(busy.value)return
  const local=new AbortController()
  controller=local
  busy.value=true
  pausable.value=allowPause
  error.value=''
  notice.value=''
  try{await fn(local.signal)}
  catch(e){
    if(local.signal.aborted)notice.value='操作已暂停。已提交的记录会保留。'
    else {error.value=message(e);notice.value=''}
  }finally{busy.value=false;pausable.value=false;controller=undefined}
}
async function loadHistory(){
  history.value=await api<Summary[]>(root)
}
function reset(){
  report.value=undefined
  preview.value=[]
  choices.value=[]
  bundle.value=undefined
  diffs.value=undefined
  pickFilter()
}
async function openReport(id:string){
  const value=await api<Report>(root+'/'+id)
  if(bundle.value?.manifest.id!==id)bundle.value=undefined
  report.value=value
  diffs.value=undefined
  pickFilter()
}
async function review(signal:AbortSignal){
  const result=await api<Preview[]>(root+'/preview','POST',fields.value,signal)
  preview.value=result
  choices.value=result.map(p=>({action:p.status==='new'?'create':'skip',status:p.status,target:p.target,version:p.version}))
  pickFilter()
  announce('预演完成，尚未上传文件或写入正式库。')
}
async function importFiles(event:Event){
  const el=event.target as HTMLInputElement
  const files=Array.from(el.files??[])
  el.value=''
  if(!files.length)return
  await run(async signal=>{
    const pack=await readBundle(files,signal,announce)
    signal.throwIfAborted()
    if(report.value&&pack.manifest.id!==report.value.batch.id)throw new Error('请选择当前批次的原始清单和分卷')
    reset()
    bundle.value=pack
    await loadHistory()
    if(history.value.some(b=>b.id===pack.manifest.id)){
      await openReport(pack.manifest.id)
      announce('已载入该批次，成功的记录不会重复提交。')
    }else await review(signal)
  },true)
}
async function extra(event:Event,entry:Entry){
  const el=event.target as HTMLInputElement,file=el.files?.[0]
  el.value=''
  if(!file||!bundle.value)return
  await run(async signal=>{
    await supplement(entry,file,bundle.value!,signal)
    await review(signal)
  },true)
}
async function supply(event:Event,row:Line){
  const el=event.target as HTMLInputElement,file=el.files?.[0]
  el.value=''
  if(!file||!bundle.value)return
  await run(async signal=>{
    announce('正在比对原件…')
    await supplyOriginal(row,file,bundle.value!,signal)
    announce('已关联原件，可继续处理此项。')
  },true)
}
async function audit(){
  if(!report.value)return
  diffs.value=await api<Difference[]>(root+'/'+report.value.batch.id+'/differences')
  announce('已生成差异报告。')
}
async function process(signal:AbortSignal,one?:number){
  const current=report.value!
  const id=current.batch.id
  if(!bundle.value&&current.rows.some(row=>pending(row)&&row.plan.uploads.length&&(one===undefined||one===row.seq))){
    throw new Error('请先载入原清单与分卷，再继续上传。')
  }
  diffs.value=undefined
  pickFilter()
  for(const row of current.rows){
    if(!pending(row)||(one!==undefined&&one!==row.seq))continue
    signal.throwIfAborted()
    announce('正在处理 · '+row.plan.entry.name)
    try{
      current.rows[row.seq]=await applyRow(id,row,bundle.value,signal,announce)
    }catch(e){
      signal.throwIfAborted()
      const reason=message(e).slice(0,500)
      try{
        current.rows[row.seq]=await api<Line>(root+'/'+id+'/rows/'+row.seq+'/failure','POST',{message:reason})
      }catch{
        throw new Error('提交状态待确认，请重新打开批次。'+reason)
      }
    }
  }
  signal.throwIfAborted()
  await openReport(id)
  await loadHistory()
  await audit()
}
function begin(){
  if(!fields.value||!picked.value)return
  const merges=choices.value.filter(c=>c.action==='merge').length
  if(!confirm('确认处理 '+picked.value+' 条记录，其中 '+merges+' 条仅合并收藏和最近查看？本批跳过的记录需重新导出后再选择。'))return
  void run(async signal=>{
    announce('正在登记迁移批次…')
    report.value=await api<Report>(root,'POST',{manifest:fields.value,choices:choices.value})
    await process(signal)
  },true)
}
function rollback(){
  if(!report.value||!confirm('将本批新增且未修改的物品移入回收站，并移除本批创建且未使用的空分类？已合并的活动、后续修改和其他批次的记录会保留。未完成项将取消。'))return
  void run(async()=>{
    report.value=await api<Report>(root+'/'+report.value!.batch.id+'/rollback','POST')
    diffs.value=undefined
    pickFilter()
    await loadHistory()
    announce('回退处理完成，请查看各项结果。')
  })
}
function download(){
  const id=report.value?.batch.id??fields.value!.id
  const data=report.value?{...report.value,totals:diffs.value?totals.value:null,differences:diffs.value??null}:
    {manifest:fields.value,preview:preview.value,choices:choices.value,skipped:bundle.value?.skipped}
  const url=URL.createObjectURL(new Blob([JSON.stringify(data,null,2)],{type:'application/json'}))
  const a=document.createElement('a')
  a.href=url
  a.download='shiye-'+id+(report.value?'-report':'-preview')+'.json'
  a.click()
  setTimeout(()=>URL.revokeObjectURL(url),30000)
}
onMounted(()=>run(loadHistory))
</script>
<template>
  <Modal class="migration" title="迁移原型资料" @close="close">
    <template #subtitle><p>原型导出 · 只读预演 · 分批导入 · 差异报告</p></template>
    <div class="content">
      <input hidden multiple type="file" ref="input" accept=".json,.shiye" @change="importFiles">
      <section v-if="!report&&!preview.length" class="migration-start">
        <FolderOpen/>
        <b>从原浏览器带回说明书</b>
        <p>在原型的「存储信息」中选择「准备导出」。同时选择一份 JSON 清单和它的全部 .shiye 分卷。</p>
        <button class="btn primary" :disabled="busy" @click="input?.click()">选择文件并预演</button>
      </section>
      <template v-if="!report&&!preview.length">
        <div class="row migration-heading"><History/><b class="grow">迁移批次</b><button class="btn outline" :disabled="busy" @click="run(loadHistory)">刷新</button></div>
        <p v-if="!history.length" class="muted">尚无迁移批次</p>
        <button v-for="b in history" :key="b.id" :disabled="busy" class="history-entry" @click="run(()=>openReport(b.id))">
          <span><b>{{b.sourceName}}</b> · {{new Date(b.startedAt).toLocaleString('zh-CN')}}<small>{{b.id}}</small></span>
          <span>{{b.rolledBackAt?'已回退':'已处理 '+b.applied+' · 待处理 '+b.pending+' · 失败 '+b.failed}}</span>
        </button>
      </template>
      <template v-else>
        <div class="row migration-heading">
          <b class="grow">{{report?.batch.sourceName||fields?.source}}</b>
          <button class="btn outline" :disabled="busy" @click="reset();run(loadHistory)">返回批次</button>
        </div>
        <p class="muted">{{report?.batch.id||fields?.id}} · 跳过纯样例 {{report?.batch.skippedSamples??fields?.skipped}} 件</p>
        <template v-if="!report">
          <p class="muted">默认仅新增无冲突的记录。内容相同可单独新增，也可仅合并收藏和最近查看，保留已有原件。改过的样例需要逐件确认。重新预演会重置选择。</p>
          <div class="row migration-tools">
            <button class="btn outline" :disabled="busy" @click="chooseNew">仅选新增</button>
            <button class="btn outline" :disabled="busy" @click="choices.forEach(c=>c.action='skip')">全部跳过</button>
            <button class="btn outline" :disabled="busy" @click="run(review)">重新预演</button>
            <button class="btn outline" :disabled="busy" @click="input?.click()">重新选文件</button>
          </div>
        </template>
        <template v-else>
          <p class="muted" v-if="left">待处理及失败共 {{left}} 项。重新打开批次后，请重新选择原清单和分卷。完成项将自动跳过。</p>
          <div class="row migration-tools">
            <button v-if="left" class="btn outline" :disabled="busy" @click="input?.click()">载入原清单与分卷</button>
            <button class="btn outline" :disabled="busy" @click="run(audit)">生成差异报告</button>
            <button v-if="!report.batch.rolledBackAt" class="btn outline danger" :disabled="busy" @click="rollback"><ArchiveRestore/>回退本批</button>
          </div>
          <div v-if="diffs" class="migration-stats">
            <b>已提交记录中有 {{totals.differences}} 条差异</b>
            <p>清单 / 正式库 · 分类 {{totals.expectedCategories}} / {{totals.actualCategories}} · 物品 {{totals.expectedItems}} / {{totals.actualItems}}</p>
            <p>原件 {{totals.expectedFiles}} / {{totals.actualFiles}} 个 · {{totals.expectedBytes}} / {{totals.actualBytes}} 字节。合并按来源逐条统计，失败和跳过项另列。</p>
          </div>
          <details v-if="report.categories.length"><summary>本批新增分类（{{report.categories.length}}）</summary>
            <p v-for="c in report.categories" :key="c.categoryId">{{c.name}} · {{c.result==='removed'?'已移除':c.result==='kept'?'保留':'已新增'}}</p>
          </details>
        </template>
        <div class="row migration-filters">
          <button :aria-pressed="filter==='all'" @click="pickFilter()">全部 {{rows.length}}</button>
          <button v-for="[state,n] in counts" :key="state" :aria-pressed="filter===state" @click="pickFilter(state)">{{labels[state]}} {{n}}</button>
        </div>
        <fieldset class="migration-list" :disabled="busy">
          <article v-for="r in visible" :key="r.seq" class="migration-row">
            <div>
              <b>{{r.seq+1}} · {{r.e.name||'无名称'}}</b><span>{{labels[r.status]}}</span>
              <p>{{r.e.category}} · {{r.e.categoryOnly?'独立分类':r.e.files.length+' 份资料'+(r.e.cover?' + 自选封面':'')}}</p>
              <p>{{r.note}}</p>
              <p v-for="note in r.e.notes" :key="note">{{note}}</p>
              <p v-for="diff in changed.get(r.seq)?.differences" :key="diff" class="feedback">{{diff}}</p>
              <details v-if="!r.e.categoryOnly"><summary>物品与附件明细</summary>
                <p>{{[r.e.brand,r.e.model,r.e.purchasedOn,r.e.priceFen==null?'':'¥'+(r.e.priceFen/100).toFixed(2),r.e.warrantyUntil,r.e.retiredOn,r.e.retireReason].filter(Boolean).join(' · ')}}</p>
                <p v-for="(f,n) in r.e.files" :key="n">{{n+1}}. {{f.name}} · {{f.size}} 字节</p>
                <p v-if="r.e.cover">自选封面 · {{r.e.cover.name}}</p>
                <p v-if="report?.rows[r.seq].itemId">目标 · {{report.rows[r.seq].itemId}}</p>
                <p v-else-if="!report&&preview[r.seq].target">匹配目标 · {{preview[r.seq].target}}</p>
              </details>
            </div>
            <template v-if="!report">
              <Picker v-if="allowed.includes(r.status)" compact label="导入方式" :options="options(r.status)" v-model="choices[r.seq].action"/>
              <label v-else-if="r.e.sample&&!r.e.files.length&&!r.e.errors.length" class="migration-extra">补选真实资料<input type="file" accept=".pdf,.jpg,.jpeg,.webp,.png,.mp4,.webm" @change="extra($event,r.e)"></label>
            </template>
            <div v-else-if="pending(report.rows[r.seq])" class="row migration-tools">
              <label v-if="bundle&&report.rows[r.seq].plan.uploads.length" class="migration-extra">补选原件<input type="file" @change="supply($event,report!.rows[r.seq])"></label>
              <button class="btn outline" @click="run(signal=>process(signal,r.seq),true)">继续此项</button>
            </div>
          </article>
        </fieldset>
        <div class="pagination" v-if="filtered.length>20||page">
          <button class="btn outline" :disabled="page===0" @click="page--">上一页</button>{{page+1}}
          <button class="btn outline" :disabled="(page+1)*20>=filtered.length" @click="page++">下一页</button>
        </div>
      </template>
    </div>
    <div class="actions">
      <span class="grow" :class="{feedback:error}" role="status">{{error||notice}}</span>
      <button v-if="busy&&pausable" class="btn outline" @click="controller?.abort()">暂停</button>
      <template v-if="!busy">
        <button v-if="report||preview.length" class="btn outline" @click="download"><Download/>下载{{report?'报告':'预演清单'}}</button>
        <button v-if="!report&&preview.length" class="btn primary" :disabled="!picked" @click="begin">确认导入 {{picked}} 项</button>
        <button v-else-if="report&&left" class="btn primary" @click="run(signal=>process(signal),true)">继续及重试</button>
        <button v-else class="btn outline" @click="close">关闭</button>
      </template>
    </div>
  </Modal>
</template>
<style scoped>
.migration{width:min(800px,95vw)}
.migration-start,.migration-stats{padding:20px;border-radius:16px;background:var(--mint);color:var(--deep)}
.migration-start{display:grid;justify-items:center;gap:10px;text-align:center}
.migration-start .lucide{width:34px;height:34px;color:var(--green)}
.migration-heading{margin:14px 0 6px}
.migration-heading b{min-width:0;font-size:16px}
.migration-tools,.migration-filters{margin:16px 0;flex-wrap:wrap}
.migration-tools .btn,.actions .btn{gap:6px}
.history-entry,.migration-row{border-top:1px solid var(--line);border-radius:0;padding:14px 0;display:flex;gap:12px;justify-content:space-between;align-items:center;text-align:left;width:100%}
.history-entry small{display:block;color:var(--sub);overflow-wrap:anywhere}
.history-entry span,.migration-row>div:first-child{min-width:0}
.migration-list{padding:0;margin:0;min-width:0;border:none}
.migration-row p,.migration-stats p{font-size:13px}
.migration-row p:not(.feedback){color:var(--sub)}
.migration-row b+span,.migration-filters button{display:inline-block;padding:4px 9px;background:#f1f6f2;border-radius:9px;font-size:12px;color:var(--deep)}
.migration-row b+span{margin-left:8px}
.migration-filters [aria-pressed=true]{color:white;background:var(--green)}
.migration-extra{display:block;position:relative;overflow:hidden;cursor:pointer;flex:none}
.migration-extra input{position:absolute;inset:0;opacity:0;cursor:pointer}
summary,.migration-extra{color:var(--green);font-size:13px;cursor:pointer}
.actions .grow{overflow-wrap:anywhere;max-height:6em;overflow:auto}
@media(max-width:560px){
  .history-entry,.migration-row{flex-direction:column;align-items:stretch}
  .actions .btn,.migration-tools .btn{font-size:12px;padding-inline:10px}
}
</style>
