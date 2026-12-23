import type {Detail,Upload} from './api'

// 每个标签页单独保留编辑快照，避免在本机再存一份原件。
const prefix='shiye:editor:v1:'
export type Draft={
  key:string;id:string;initial?:Detail;updated:number
  name:string;brand:string;model:string;category:string;price:string
  bought:string;warranty:string;ended:boolean;retired:string;reason:string
  files:Upload[];cover?:Upload;submitted:boolean
}
export function listDrafts():Draft[]{
  const result:Draft[]=[]
  try{
    for(const key of Object.keys(sessionStorage)){
      if(!key.startsWith(prefix))continue
      try{
        const draft=JSON.parse(sessionStorage.getItem(key)!) as Draft
        if(draft?.key&&prefix+draft.key===key&&Array.isArray(draft.files))result.push(draft)
      }catch{ /* 单个损坏的草稿不影响其他草稿 */ }
    }
  }catch{ /* 浏览器禁用会话存储时仍可使用编辑器 */ }
  return result.sort((a,b)=>b.updated-a.updated)
}
export function storeDraft(draft:Draft){
  try{
    sessionStorage.setItem(prefix+draft.key,JSON.stringify(draft))
    return true
  }catch{return false}
}
export function forgetDraft(key:string){
  try{ sessionStorage.removeItem(prefix+key) }catch{ /* 会话存储不可用 */ }
}
