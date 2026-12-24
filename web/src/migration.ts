import {sha256} from '@noble/hashes/sha256'
import {bytesToHex} from '@noble/hashes/utils'
import {api,upload,type Kind,type Upload} from './api'

export type Part={name:string;kind:Kind;size:number;digest:string}
export type Entry={
  key:string;categoryOnly:boolean;sample:boolean;name:string;brand:string;model:string
  category:string;icon:string;priceFen:number|null;purchasedOn:string|null;warrantyUntil:string|null
  retiredOn:string|null;retireReason:string|null;favorite:boolean;seen:number;added:number
  files:Part[];cover:Part|null;errors:string[];notes:string[]
}
export type Manifest={id:string;sourceId:string;source:string;skipped:number;rows:Entry[]}
export type Preview={seq:number;status:string;message:string;target:string|null;version:number|null}
export type Choice=Pick<Preview,'status'|'target'|'version'>&{action:string}
export type Line={seq:number;state:string;message:string;itemId:string|null;
  plan:{entry:Entry;choice:Choice;uploads:string[];note:string}}
export type Batch={id:string;sourceName:string;startedAt:string;rolledBackAt:string|null}
export type Report={batch:Batch&{sourceId:string;skippedSamples:number};rows:Line[];
  categories:{categoryId:string;name:string;result:string}[]}
export type Summary=Batch&{total:number;applied:number;failed:number;pending:number}
export type Difference={seq:number;category:string;actualCategory:string|null;expectedItem:boolean;actualItem:boolean;
  expectedBytes:number;actualBytes:number;expectedFiles:number;
  actualFiles:number;differences:string[]}
export type Bundle={manifest:Manifest;files:Map<string,File>;skipped:{id:number;name:string}[]}
type RawFile=Part&{offset:number}
type Category={id:number;name:string;icon:string}
type RawItem={id:number;name:string;brand:string;model:string;category:number;bought?:string;warranty?:string
  retired?:string;reason?:string;price?:string;seen:number;added:number;fav:boolean;sample:boolean
  files:RawFile[];cover:RawFile|null;issues:string[];omitted:string[]}
type Source={format:string;version:number;sourceId:string;source:string;batchId:string;bytes:number;volumeSize:number;
  volumes:{name:string;size:number}[];categories:Category[];items:RawItem[];skipped:Bundle['skipped']}
const uuid=/^[0-9a-f]{8}-(?:[0-9a-f]{4}-){3}[0-9a-f]{12}$/i
const clean=(v:unknown)=>typeof v==='string'?v.trim():''
const validNumber=(v:number)=>Number.isSafeInteger(v)&&v>=0
function money(value:unknown,errors:string[]){
  if(value==null||value==='')return null
  const s=String(value).trim()
  if(!/^\d{1,10}(\.\d{1,2})?$/.test(s)){errors.push('购买价格格式异常');return null}
  const [yuan,fen='']=s.split('.')
  return Number(yuan)*100+Number(fen.padEnd(2,'0'))
}
function date(v:unknown,label:string,errors:string[]){
  if(v==null||v==='')return null
  const s=clean(v)
  if(!/^\d{4}-\d\d-\d\d$/.test(s)||s.startsWith('0000-')||!Number.isFinite(Date.parse(s))||new Date(s).toISOString().slice(0,10)!==s){
    errors.push(label+'无效');return null
  }
  return s
}
function fileAt(desc:RawFile,source:Source,parts:Map<string,File>){
  if(!validNumber(desc.offset)||!validNumber(desc.size)||!desc.size||desc.size>2147483648||
    desc.offset+desc.size>source.bytes||!clean(desc.name)||!(/^[a-f0-9]{64}$/.test(desc.digest)))
    throw new Error('文件范围、大小或摘要无效')
  const blobs:Blob[]=[]
  for(let offset=desc.offset;offset<desc.offset+desc.size;){
    const index=Math.floor(offset/source.volumeSize)
    const volume=source.volumes[index]
    const part=parts.get(volume.name)
    if(!part||part.size!==volume.size)throw new Error('缺失或长度异常的分卷 '+(index+1))
    const start=offset%source.volumeSize
    const count=Math.min(part.size-start,desc.offset+desc.size-offset)
    if(count<=0)throw new Error('分卷偏移异常')
    blobs.push(part.slice(start,start+count))
    offset+=count
  }
  return new File(blobs,desc.name)
}
async function digest(file:File,signal:AbortSignal){
  const hash=sha256.create()
  for(let pos=0;pos<file.size;pos+=4194304){
    signal.throwIfAborted()
    hash.update(new Uint8Array(await file.slice(pos,pos+4194304).arrayBuffer()))
  }
  return bytesToHex(hash.digest())
}

export async function readBundle(selected:File[],signal:AbortSignal,progress:(text:string)=>void):Promise<Bundle>{
  const json=selected.filter(f=>/\.json$/i.test(f.name))
  if(json.length!==1||json[0].size>32*1024*1024)throw new Error('请选择一份不超过 32 MiB 的清单及其全部分卷')
  const source=JSON.parse(await json[0].text()) as Source
  if(source.format!=='shiye-prototype'||source.version!==1||!uuid.test(source.batchId)||!uuid.test(source.sourceId)
    ||!Array.isArray(source.volumes)||!Array.isArray(source.categories)||!Array.isArray(source.items)||!Array.isArray(source.skipped)
    ||source.volumeSize!==134217728||!validNumber(source.bytes)||source.volumes.length!==Math.ceil(source.bytes/source.volumeSize)
    ||source.volumes.some((v,n)=>v.size!==Math.min(source.volumeSize,source.bytes-n*source.volumeSize))
    ||new Set(source.volumes.map(v=>v.name)).size!==source.volumes.length)
    throw new Error('不支持的清单版本或分卷信息不完整')
  const parts=new Map(selected.map(f=>[f.name,f]))
  if(parts.size!==selected.length)throw new Error('所选文件存在重名分卷，请仅选择同一批次')
  if(selected.some(f=>f!==json[0]&&!source.volumes.some(v=>v.name===f.name)))
    throw new Error('所选文件里包含其他批次或已改名的分卷，请保留分卷原名')
  const manifest:Manifest={id:source.batchId,sourceId:source.sourceId,source:source.source,
    skipped:source.skipped.length,rows:[]}
  const files=new Map<string,File>()
  const categories=new Map(source.categories.map(c=>[c.id,c]))
  if(categories.size!==source.categories.length)throw new Error('分类编号重复，需检查原型资料')
  const used=new Set<number>()
  const empty=(c:Category|undefined):Entry=>({
    key:'c:'+c?.id,categoryOnly:true,sample:false,name:clean(c?.name),brand:'',model:'',
    category:clean(c?.name),icon:clean(c?.icon),priceFen:null,purchasedOn:null,warrantyUntil:null,
    retiredOn:null,retireReason:null,favorite:false,seen:0,added:0,files:[],cover:null,errors:[],notes:[]
  })
  for(const raw of source.items){
    signal.throwIfAborted()
    const cat=categories.get(raw.category)
    used.add(raw.category)
    const e=empty(cat)
    const errors=e.errors
    if(!validNumber(raw.id)||!cat)errors.push('来源编号或分类无效')
    if(!Array.isArray(raw.files)||!Array.isArray(raw.issues)||!Array.isArray(raw.omitted))
      throw new Error('无法解析原型附件信息')
    errors.push(...raw.issues.map(v=>clean(v).slice(0,500)))
    if(raw.omitted.length)e.notes.push('排除 '+raw.omitted.length+' 份内置演示资料')
    if(raw.sample)e.notes.push('原型样例曾被编辑')
    if(raw.seen&&(!validNumber(raw.seen)||raw.seen>Date.now()+86400000))e.notes.push('忽略无效查看时间')
    Object.assign(e,{key:'i:'+raw.id,categoryOnly:false,sample:!!raw.sample,name:clean(raw.name),
      brand:clean(raw.brand),model:clean(raw.model),favorite:!!raw.fav,
      seen:validNumber(raw.seen)&&raw.seen<=Date.now()+86400000?raw.seen:0,
      added:validNumber(raw.added)&&raw.added>1000?raw.added:0,
      purchasedOn:date(raw.bought,'购买日期',errors),retiredOn:date(raw.retired,'退役日期',errors),
      warrantyUntil:date(raw.warranty,'保修日期',errors),retireReason:clean(raw.reason)||null,
      priceFen:money(raw.price,errors)})
    const refs=raw.cover?[...raw.files,raw.cover]:raw.files
    if(raw.files.length>200)errors.push('原件数量超过 200 份')
    else for(const [n,ref] of refs.entries()){
      const {name,kind,size,digest:expected}=ref
      const part={name,kind,size,digest:expected}
      if(n===raw.files.length)e.cover=part
      else e.files.push(part)
      try{
        progress('读取 '+e.name+' · '+name)
        const file=fileAt(ref,source,parts)
        if(await digest(file,signal)!==expected)throw new Error('文件摘要不一致')
        files.set(expected,file)
      }catch(error){
        signal.throwIfAborted()
        errors.push((name+' · '+(error instanceof Error?error.message:'原件无法读取')).slice(0,500))
      }
    }
    if(!e.files.length&&!e.sample)errors.push('缺少说明资料')
    if(errors.length>99)errors.splice(99,errors.length,'其他异常已省略')
    manifest.rows.push(e)
  }
  for(const c of source.categories)if(!used.has(c.id))manifest.rows.push(empty(c))
  if(!manifest.rows.length)throw new Error('没有可迁移的物品或分类，请检查来源')
  return {manifest,files,skipped:source.skipped}
}

// 只为改过但仅剩演示资料的样例补选真实原件，不悄悄丢弃缺失文件。
export async function supplement(e:Entry,file:File,bundle:Bundle,signal:AbortSignal){
  if(!e.sample||e.files.length||e.errors.length||!file.size||file.size>2147483648)throw new Error('无法补选此文件')
  const kind:Kind=/\.pdf$/i.test(file.name)?'pdf':/\.(mp4|webm)$/i.test(file.name)?'video':'photo'
  const hash=await digest(file,signal)
  bundle.files.set(hash,file)
  e.files.push({name:file.name,kind,size:file.size,digest:hash})
  e.notes.push('用户补选了真实资料')
}

export async function supplyOriginal(row:Line,file:File,bundle:Bundle,signal:AbortSignal){
  const e=row.plan.entry
  const refs=e.cover?[...e.files,e.cover]:e.files
  if(!refs.some(ref=>ref.size===file.size))throw new Error('文件大小与本项不符')
  const hash=await digest(file,signal)
  if(!refs.some(ref=>ref.digest===hash))throw new Error('原件摘要与已确认的清单不符')
  bundle.files.set(hash,file)
}

export async function applyRow(id:string,row:Line,bundle:Bundle|undefined,signal:AbortSignal,progress:(s:string)=>void){
  const {entry,uploads}=row.plan
  const refs=entry.cover?[...entry.files,entry.cover]:entry.files
  for(const [n,task] of uploads.entries()){
    const part=refs[n],blob=bundle?.files.get(part.digest)
    if(!blob)throw new Error('请重选原清单与分卷，或补选原文件')
    const file=new File([blob],part.name)
    const job:Upload={id:task,name:file.name,file,done:0}
    progress('上传 '+entry.name+' · '+file.name)
    await upload(job,signal,()=>progress('处理原件 · '+file.name))
  }
  signal.throwIfAborted()
  // 建档提交是原子操作。暂停仅影响后续行，不打断已发出的提交。
  return api<Line>('/migrations/'+id+'/rows/'+row.seq,'POST')
}
