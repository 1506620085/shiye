<script setup lang="ts">
import {computed,ref,watch,onMounted} from 'vue'
import {ArrowDown,ArrowUp,CloudUpload,Clock3,X} from 'lucide-vue-next'
import {api,ApiError,message,upload,reasons,matchParts,reconnect,type Upload,type Detail} from './api'
import {forgetDraft,storeDraft,type Draft} from './drafts'
import AttachmentPreview from './AttachmentPreview.vue'
import {labels,type Kind} from './api'
import {daysBetween,serviceText} from './lifecycle'
import {useLibrary} from './library'
import Modal from './Modal.vue'
import Picker from './Picker.vue'

const emit=defineEmits<{close:[];saved:[]}>()
const props=defineProps<{initial?:Detail;draft?:Draft}>()
const original=ref(props.initial)
const newer=ref<Detail>()
const store=useLibrary()
const today=computed(()=>store.settings!.today)
const files=ref<Upload[]>([]),cover=ref<Upload>(),busy=ref(false),error=ref('')
const current=ref(''),ended=ref(false),selectedRetirement=ref(''),reason=ref('')
// 未选日期时跟随业务日，手动选择的日期和历史退役记录保持不变。
const retired=computed({get:()=>selectedRetirement.value||today.value,set:(value:string)=>selectedRetirement.value=value})
const life=computed({get:()=>ended.value?'ended':'active',set:(v:string)=>{ended.value=v==='ended'}})
const states=[{id:'active',name:'在役'},{id:'ended',name:'已退役'}]
const bought=ref(''),price=ref(''),warranty=ref('')
const name=ref(''),category=ref(store.category||store.categories[0].id),brand=ref(''),model=ref('')
const picker=ref<HTMLInputElement>(),coverPicker=ref<HTMLInputElement>()
const allowed='.pdf,.jpg,.jpeg,.webp,.png,.mp4,.webm'
const days=computed(()=>daysBetween(bought.value,ended.value?retired.value:today.value))
const failedId=ref(''),dragging=ref(false)
const rows=computed(()=>{
  const counts={pdf:0,photo:0,video:0}
  return files.value.map(entry=>{
    const kind:Kind=/\.pdf$/i.test(entry.name)?'pdf':/\.(mp4|webm)$/i.test(entry.name)?'video':'photo'
    return {entry,kind,number:++counts[kind]}
  })
})
const shownCover=computed(()=>cover.value??rows.value.find(row=>row.kind==='photo')?.entry)
const total=computed(()=>[...files.value,...(cover.value?[cover.value]:[])])
const local=computed(()=>total.value.filter(f=>f.localSize))
const missing=computed(()=>local.value.filter(f=>!f.file&&!f.assetId))
const progress=computed(()=>{
  const size=local.value.reduce((s,f)=>s+(f.localSize??0),0)
  return size?Math.floor(local.value.reduce((s,f)=>s+f.done,0)/size*100):100
})
// 内网开发地址可能不是安全上下文，使用 getRandomValues 生成草稿 ID。
function id(){
  const bytes=crypto.getRandomValues(new Uint8Array(16))
  bytes[6]=(bytes[6]&15)|64
  bytes[8]=(bytes[8]&63)|128
  const hex=Array.from(bytes,b=>b.toString(16).padStart(2,'0')).join('')
  return [hex.slice(0,8),hex.slice(8,12),hex.slice(12,16),hex.slice(16,20),hex.slice(20)].join('-')
}
const draftId=props.draft?.id??props.initial?.item.id??id()
const draftKey=props.draft?.key??id()
const submitted=ref(props.draft?.submitted??false)
const canStore=ref(true),syncError=ref(false),syncing=ref(false)
let finished=false
let controller:AbortController|undefined

function stored(assetId:string,label:string):Upload{
  return {id:assetId,name:label,assetId,done:0}
}
function load(detail:Detail){
  const item=detail.item
  name.value=item.name
  brand.value=item.brand
  model.value=item.model
  category.value=item.categoryId
  price.value=item.priceFen==null?'':(item.priceFen/100).toFixed(2)
  bought.value=item.purchasedOn??''
  warranty.value=item.warrantyUntil??''
  ended.value=!!item.retiredOn
  retired.value=item.retiredOn??''
  reason.value=item.retireReason??''
  files.value=detail.files.map(f=>stored(f.id,f.name))
  cover.value=item.customCover&&item.coverAssetId?stored(item.coverAssetId,'当前自选封面'):undefined
}
if(props.draft){
  const d=props.draft
  name.value=d.name
  brand.value=d.brand
  model.value=d.model
  category.value=d.category
  bought.value=d.bought
  price.value=d.price
  warranty.value=d.warranty
  ended.value=d.ended
  retired.value=d.retired
  reason.value=d.reason
  files.value=d.files.map(f=>({...f}))
  cover.value=d.cover?{...d.cover}:undefined
}else if(props.initial)load(props.initial)

function metadata(f:Upload):Upload{
  return {id:f.id,name:f.name,localSize:f.localSize,done:0,started:f.started,assetId:f.assetId}
}
function snapshot():Draft{
  return {key:draftKey,id:draftId,initial:original.value,updated:Date.now(),submitted:submitted.value,
    name:name.value,brand:brand.value,model:model.value,category:category.value,price:price.value,
    bought:bought.value,warranty:warranty.value,ended:ended.value,retired:selectedRetirement.value,reason:reason.value,
    files:files.value.map(metadata),cover:cover.value?metadata(cover.value):undefined}
}
function persist(){
  if(!finished)canStore.value=storeDraft(snapshot())
}
watch(snapshot,persist)
function keep(){
  persist()
  if(canStore.value)emit('close')
}
function finish(){
  finished=true
  forgetDraft(draftKey)
}
function fields(){
  const amount=String(price.value).trim()
  const [yuan,cents='']=amount.split('.')
  const priceFen=!amount?null:/^\d{1,10}(\.\d{1,2})?$/.test(amount)
    ?Number(yuan)*100+Number(cents.padEnd(2,'0')):undefined
  return {
    name:name.value.trim(),categoryId:category.value,brand:brand.value.trim(),model:model.value.trim(),
    priceFen,purchasedOn:bought.value||null,warrantyUntil:warranty.value||null,
    retiredOn:ended.value?retired.value:null,retireReason:ended.value?reason.value||null:null,
    files:files.value.map(f=>f.assetId),coverAssetId:cover.value?cover.value.assetId:null
  }
}
function matchesSubmission(latest:Detail){
  const {files:ids,coverAssetId,...values}=fields()
  const item=latest.item
  return (Object.keys(values) as (keyof typeof values)[]).every(key=>values[key]===item[key])
    &&coverAssetId===(item.customCover?item.coverAssetId:null)
    &&ids.length===latest.files.length&&ids.every((id,i)=>id===latest.files[i].id)
}
async function synchronize(){
  syncing.value=true
  busy.value=true
  syncError.value=false
  error.value=''
  current.value='恢复上传任务'
  try{
    // 断网时最后一次提交可能已落库，先查物品，不能将已绑定附件当作过期任务。
    if(submitted.value||original.value){
      let latest:Detail|undefined
      try{latest=await api<Detail>('/items/'+draftId)}
      catch(e){
        if(original.value||!(e instanceof ApiError&&e.status===404))throw e
      }
      if(latest){
        // 提交响应可能在落库后丢失。仅当当前草稿与已保存内容完全相同时结束编辑。
        if(submitted.value&&latest.item.version>(original.value?.item.version??0)&&matchesSubmission(latest)){
          finish()
          emit('saved')
          return
        }
        const attached=new Set(latest.files.map(f=>f.id))
        if(latest.item.customCover&&latest.item.coverAssetId)attached.add(latest.item.coverAssetId)
        for(const entry of local.value){
          if(attached.has(entry.id)){
            entry.assetId=entry.id
            entry.started=false
            entry.localSize=undefined
          }
        }
        if(!original.value){
          original.value=latest
          error.value='上次提交已建档，继续保存将更新这件物品。'
        }else if(latest.item.version!==original.value.item.version)newer.value=latest
      }
    }
    for(const entry of local.value)await reconnect(entry)
    submitted.value=false
  }catch(e){
    syncError.value=true
    error.value=message(e)
  }finally{
    syncing.value=false
    busy.value=false
  }
}
onMounted(()=>{if(props.draft)void synchronize()})

async function relink(entry:Upload,event:Event){
  const input=event.target as HTMLInputElement
  const file=input.files?.[0]
  input.value=''
  if(!file||busy.value)return
  error.value=''
  busy.value=true
  controller=new AbortController()
  current.value='比对 '+entry.name
  try{
    await matchParts(entry,file,controller.signal)
    if(!controller.signal.aborted&&!entry.assetId)entry.file=file
  }catch(e){error.value=controller.signal.aborted?'已暂停比对':message(e)}
  finally{busy.value=false;controller=undefined}
}

// 冲突时只保留本地改动。远端已删除的原件不能通过过期草稿重新绑定。
function rebase(latest:Detail,keep:boolean){
  const base=original.value!
  const old=base.item
  const changed={
    name:name.value!==old.name, brand:brand.value!==old.brand, model:model.value!==old.model,
    category:category.value!==old.categoryId,
    price:price.value!==(old.priceFen==null?'':(old.priceFen/100).toFixed(2)),
    bought:bought.value!==(old.purchasedOn??''),warranty:warranty.value!==(old.warrantyUntil??''),
    life:ended.value!==!!old.retiredOn||(ended.value&&(retired.value!==old.retiredOn||reason.value!==(old.retireReason??''))),
    cover:cover.value?.id!==(old.customCover?old.coverAssetId:undefined),
    files:files.value.map(f=>f.id).join()!==base.files.map(f=>f.id).join()
  }
  const draft={name:name.value,brand:brand.value,model:model.value,category:category.value,
    bought:bought.value,warranty:warranty.value,price:price.value,ended:ended.value,retired:selectedRetirement.value,
    reason:reason.value,files:files.value,cover:cover.value}
  if(!keep){
    if(!confirm('放弃本次编辑并加载最新版本？'))return
    local.value.forEach(release)
  }
  load(latest)
  if(keep){
    if(changed.name)name.value=draft.name
    if(changed.brand)brand.value=draft.brand
    if(changed.model)model.value=draft.model
    if(changed.category)category.value=draft.category
    if(changed.price)price.value=draft.price
    if(changed.bought)bought.value=draft.bought
    if(changed.warranty)warranty.value=draft.warranty
    if(changed.life){
      ended.value=draft.ended
      retired.value=draft.retired
      reason.value=draft.reason
    }
    if(changed.cover)cover.value=draft.cover
    if(changed.files){
      const available=new Set(latest.files.map(f=>f.id))
      const prior=new Set(base.files.map(f=>f.id))
      const localIds=new Set(draft.files.map(f=>f.id))
      const additions=files.value.filter(f=>!prior.has(f.id)&&!localIds.has(f.id))
      files.value=[...draft.files.filter(f=>f.localSize||available.has(f.id)),...additions]
    }
  }
  original.value=latest
  newer.value=undefined
  error.value=keep?'草稿已合并，请复核字段和页序，再点击保存。':'已载入最新内容。'
}

function release(f:Upload){
  // 失败时仍有服务端过期清理，已绑定原件不会被取消。
  if(f.started)void api('/uploads/'+f.id,'DELETE').catch(()=>{})
}
function remove(i:number){
  if(i<0){
    if(cover.value)release(cover.value)
    cover.value=undefined
  }else release(files.value.splice(i,1)[0])
}
function add(list:FileList|null|undefined,asCover=false){
  if(!list||busy.value)return
  error.value=''
  for(const file of list){
    if(!file.size||file.size>store.settings!.maxBytes||!(/\.(pdf|jpe?g|webp|png|mp4|webm)$/i.test(file.name))
       ||(asCover&&!/\.(jpe?g|webp|png)$/i.test(file.name))){
      error.value='不支持的格式、空文件或超过 2 GiB，已跳过 '+file.name
      continue
    }
    const job={id:id(),name:file.name,file,localSize:file.size,done:0}
    if(asCover){remove(-1);cover.value=job}
    else if(files.value.length<200)files.value.push(job)
    else {error.value='每件物品最多上传 200 份资料';break}
  }
  if(picker.value)picker.value.value=''
  if(coverPicker.value)coverPicker.value.value=''
}
function move(i:number,delta:number){
  files.value.splice(i+delta,0,files.value.splice(i,1)[0])
}
function close(){
  if(busy.value){
    if(current.value!=='保存物品信息')controller?.abort()
    return
  }
  if((props.draft||files.value.length||cover.value||name.value)&&!confirm('放弃未保存的资料和本页草稿？'))return
  finish()
  total.value.forEach(release)
  emit('close')
}
async function save(){
  if(busy.value||newer.value||syncError.value)return
  if(submitted.value){
    await synchronize()
    if(finished||syncError.value||newer.value)return
  }
  if(missing.value.length){error.value='请重新选择待续传的原文件，或从草稿中移除';return}
  error.value=''
  if(!name.value.trim()||!files.value.length){error.value='请填写名称并添加至少一份资料';return}
  if(!store.categories.some(c=>c.id===category.value)){error.value='请重新选择分类';return}
  if(bought.value>today.value||(warranty.value&&warranty.value<bought.value)){
    error.value='购买日期不能晚于今天或保修到期日';return
  }
  if(ended.value&&(!retired.value||retired.value<bought.value||retired.value>today.value)){
    error.value='请选择购买日至今天之间的退役日期';return
  }
  if(fields().priceFen===undefined){error.value='价格最多保留两位小数';return}
  controller=new AbortController()
  busy.value=true
  failedId.value=''
  let uploading:Upload|undefined
  try{
    for(const job of local.value){
      uploading=job
      current.value='上传 '+job.name
      await upload(job,controller.signal,()=>{current.value='处理原件 '+job.name})
    }
    uploading=undefined
    if(controller.signal.aborted)throw new Error('已暂停')
    current.value='保存物品信息'
    const target=original.value?.item
    submitted.value=true
    persist()
    await api(target?'/items/'+draftId:'/items',target?'PATCH':'POST',{
      ...(target?{version:target.version}:{id:draftId}),
      ...fields()
    })
    finish()
    emit('saved')
  }catch(e){
    if(uploading&&!controller.signal.aborted)failedId.value=uploading.id
    error.value=controller.signal.aborted?'上传已暂停，重新保存可继续':
      (uploading?'「'+uploading.name+'」上传失败，':'')+message(e)
    if(e instanceof ApiError&&e.code==='STALE_ITEM'){
      submitted.value=false
      try{
        newer.value=await api<Detail>('/items/'+draftId)
        void store.refresh()
      }
      catch(readError){error.value=message(readError)}
    }
  }finally{busy.value=false;controller=undefined}
}
</script>
<template>
  <Modal :title="original?'编辑说明书':'添加说明书'" class="edit-dialog" @close="close">
    <form @submit.prevent="save">
      <fieldset class="content" :disabled="busy">
        <div v-if="draft||local.length||!canStore" class="draft-help">
          <p v-if="!canStore" class="feedback">无法保存本页草稿，请在关闭或刷新前提交。</p>
          <p v-else>刷新后可在本标签页恢复草稿。关闭标签页可能丢失草稿。未传完的文件需重新选择，上传任务约 24 小时后过期。</p>
          <div v-for="entry in missing" :key="entry.id" class="row resume-file">
            <span class="grow truncate">{{entry.name}} · {{Math.floor(entry.done*100/(entry.localSize||1))}}%</span>
            <label class="btn outline">重选原件<input type="file" :accept="allowed" @change="relink(entry,$event)"></label>
          </div>
        </div>
        <div class="form-grid">
          <label>物品名称 <em>*</em><input v-model="name" class="field" required autofocus maxlength="64" placeholder="例如，意式咖啡机"></label>
          <Picker label="物品分类" v-model="category" :options="store.categories" required/>
          <label>品牌<input v-model="brand" class="field" maxlength="48" placeholder="选填"></label>
          <label>型号<input v-model="model" class="field" maxlength="64" placeholder="选填"></label>
        </div>
        <section class="life-fields">
          <div class="row"><b>购买与保修</b><small>选填</small></div>
          <div class="form-grid">
            <Picker label="购买日期" v-model="bought" :today="today" :max="today"/>
            <label>购买价格（元）<input v-model="price" class="field" inputmode="decimal" placeholder="0.00"></label>
            <Picker label="保修到期日期" v-model="warranty" :today="today" :min="bought"/>
            <Picker label="使用状态" v-model="life" :options="states"/>
            <template v-if="ended">
              <Picker label="退役日期" v-model="retired" :today="today" :min="bought" :max="today" required/>
              <Picker label="退役原因" v-model="reason" :options="reasons"/>
            </template>
          </div>
          <div class="service-preview"><Clock3 class="icon"/>{{days===null?'填写购买日期后自动计算服役天数':days>=0?serviceText(bought,ended?retired:null,today):'请检查日期顺序'}}</div>
        </section>
        <div class="row cover-edit">
          <input hidden type="file" ref="coverPicker" accept=".jpg,.jpeg,.png,.webp" @change="add(coverPicker?.files,true)">
          <button type="button" class="btn outline" @click="coverPicker?.click()">选择封面</button>
          <span class="truncate grow">{{cover?.name||'默认使用第一张图片'}}</span>
          <AttachmentPreview v-if="shownCover" :entry="shownCover" kind="photo"/>
          <button v-if="cover" type="button" @click="remove(-1)" aria-label="移除封面"><X/></button>
        </div>
        <b>说明资料 <em>*</em></b>
        <input hidden type="file" multiple :accept="allowed" ref="picker" @change="add(picker?.files)">
        <button type="button" id="drop" :class="{drag:dragging}" @click="picker?.click()" @dragover.prevent="dragging=true" @dragleave="dragging=false" @drop.prevent="dragging=false;add($event.dataTransfer?.files)">
          <CloudUpload class="icon"/>点击选择或拖放文件到这里
          <small>PDF、JPEG、PNG、WebP、MP4、WebM</small>
        </button>
        <div v-for="({entry:f,kind,number},i) in rows" :key="f.id" class="row file-row" :class="{failed:failedId===f.id}">
          <AttachmentPreview :entry="f" :kind="kind"/>
          <div class="grow file-label">
            <span class="truncate" :title="f.name">{{f.name}}</span>
            <small>{{labels[kind]}} {{number}} · {{failedId===f.id?'上传失败':f.assetId?(f.localSize?'已上传':'已保存'):f.file?Math.floor(100*f.done/f.file.size)+'%':'待重选'}}</small>
          </div>
          <button class="square" type="button" :disabled="i===0" aria-label="上移" @click="move(i,-1)"><ArrowUp/></button>
          <button class="square" type="button" :disabled="i===files.length-1" aria-label="下移" @click="move(i,1)"><ArrowDown/></button>
          <button class="square danger" type="button" aria-label="移除" @click="remove(i)"><X/></button>
        </div>
      </fieldset>
      <div class="actions">
        <section v-if="newer" class="conflict">
          <b>其他页面已保存版本 {{newer.item.version}}</b>
          <p>最新记录为「{{newer.item.name}}」，共 {{newer.files.length}} 个附件。合并时同一字段以本次输入为准，保留对方新增的附件，排除对方已移除的附件。</p>
          <button type="button" class="btn outline" @click="rebase(newer,false)">加载最新版本</button>
          <button type="button" class="btn primary" @click="rebase(newer,true)">合并后复核</button>
        </section>
        <span v-if="busy" class="grow truncate">{{syncing?'':progress+'% · '}}{{current}}</span>
        <span v-if="error" class="feedback grow" role="alert">{{error}}</span>
        <button v-if="!busy&&canStore" type="button" class="btn outline" @click="keep">暂存草稿</button>
        <button type="button" class="btn outline" @click="close" :disabled="syncing||(busy&&current==='保存物品信息')">{{busy?'暂停':draft?'放弃草稿':'取消'}}</button>
        <button v-if="syncError" type="button" class="btn primary" @click="synchronize">重新连接</button>
        <button v-else class="btn primary" :disabled="busy||!!newer">{{original?'保存修改':'保存说明书'}}</button>
      </div>
    </form>
  </Modal>
</template>
