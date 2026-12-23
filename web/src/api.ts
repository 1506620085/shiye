export type Kind = 'pdf' | 'photo' | 'video'
export const labels: Record<Kind,string> = { pdf:'PDF', photo:'图片', video:'视频' }
export const kinds = Object.keys(labels) as Kind[]
export const reasons=['','卖出','送人','丢失','损坏报废','以旧换新','闲置','其他'].map(id=>({id,name:id||'选填'}))
export type Category = { id:string; name:string; icon:string; count:number; version:number }
export type Settings = { zone:string; today:string; icons:string[]; maxBytes:number }
export type Item = {
  id:string; categoryId:string; name:string; brand:string; model:string; version:number
  priceFen:number|null; purchasedOn:string|null; warrantyUntil:string|null
  retiredOn:string|null; retireReason:string|null; coverAssetId:string|null
  favorite:boolean; pdf:number; photo:number; video:number; customCover:boolean; deletedAt:string|null
}
export type Detail = {
  item:Item
  files:{id:string;kind:Kind;name:string;size:number}[]
}
export type Page = {items:Item[];total:number;nextCursor:string|null}
export type Upload = {
  id:string; name:string; file?:File; done:number; started?:boolean; assetId?:string
  localSize?:number
}
type Progress = { id:string; state:string; partSize:number; parts:number[]; checksums:Record<number,string|null> }
export const content = (id:string) => '/api/v1/assets/'+id+'/content'
export const message = (error:unknown) => error instanceof Error ? error.message : '操作失败，请重试'

export class ApiError extends Error {
  constructor(public status:number, text:string,public code?:string){ super(text) }
}

export function api<T=void>(path:string, method?:string, data?:unknown, signal?:AbortSignal):Promise<T>
export async function api(path:string, method='GET', data?:unknown, signal?:AbortSignal):Promise<unknown> {
  const headers = new Headers()
  if(method!=='GET')headers.set('X-Shiye-Write','1')
  const binary = data instanceof Blob
  if(data!==undefined)headers.set('Content-Type',binary?'application/octet-stream':'application/json')
  const response = await fetch('/api/v1'+path,{
    method,headers,signal,body:binary?data:JSON.stringify(data)
  }).catch(error=>{
    if(signal?.aborted)throw error
    throw new ApiError(0,'无法连接拾页服务，请检查网络后重试')
  })
  const text = await response.text()
  if(!response.ok){
    let detail
    try { detail=JSON.parse(text) } catch { /* 代理可能返回 HTML */ }
    throw new ApiError(response.status, detail?.message || '服务请求失败（'+response.status+'）',detail?.code)
  }
  return text ? JSON.parse(text) : undefined
}

// 刷新后重新获取服务端任务状态。附件本身只由用户重新选择，不写入网页存储。
export async function reconnect(entry:Upload){
  if(!entry.localSize||!entry.started)return
  try{
    const job=await api<Progress>('/uploads/'+entry.id)
    entry.assetId=job.state==='ready'?entry.id:undefined
    entry.done=job.parts.reduce((sum,n)=>sum+Math.min(job.partSize,entry.localSize!-(n-1)*job.partSize),0)
    if(job.state==='pending'&&entry.done===entry.localSize){
      const finished=await api<{assetId:string}>('/uploads/'+entry.id+'/complete','POST')
      entry.assetId=finished.assetId
    }
  }catch(e){
    if(!(e instanceof ApiError)||e.status!==404)throw e
    entry.assetId=undefined
    entry.started=false
    entry.done=0
  }
}

// 先比对所有已接收的分片，再继续写入，避免同名等长文件串页。
export async function matchParts(entry:Upload,file:File,signal:AbortSignal){
  if(file.name!==entry.name||file.size!==entry.localSize)throw new Error('请重新选择原文件「'+entry.name+'」')
  if(!entry.started)return
  await reconnect(entry)
  if(entry.assetId||!entry.started)return
  const job=await api<Progress>('/uploads/'+entry.id,'GET',undefined,signal)
  const {sha256}=await import('@noble/hashes/sha256')
  const {bytesToHex}=await import('@noble/hashes/utils')
  for(const n of job.parts){
    signal.throwIfAborted()
    const data=await file.slice((n-1)*job.partSize,n*job.partSize).arrayBuffer()
    if(!job.checksums[n]||bytesToHex(sha256(new Uint8Array(data)))!==job.checksums[n]){
      throw new Error('文件内容不匹配或旧任务缺少摘要，请选择原文件，或移除此项并重新添加')
    }
  }
}

export async function upload(entry:Upload, signal:AbortSignal,onProcessing:()=>void) {
  if(entry.assetId)return
  const {id,file}=entry
  if(!file)throw new Error('缺少本地文件，请重新选择')
  entry.started=true
  const job=await api<Progress>('/uploads','POST',{id,name:file.name,size:file.size},signal)
  const base='/uploads/'+id
  const received=new Set(job.parts)
  for(let start=0,n=1;start<file.size;start+=job.partSize,n++){
    const end=Math.min(start+job.partSize,file.size)
    if(job.state!=='ready'&&!received.has(n)){
      await api(base+'/parts/'+n,'PUT',file.slice(start,end),signal)
    }
    entry.done=end
  }
  onProcessing()
  const result=await api<{assetId:string}>(base+'/complete','POST',undefined,signal)
  entry.assetId=result.assetId
}
