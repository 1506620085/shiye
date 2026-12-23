// Only invoked explicitly by dev.ps1. Never part of Spring startup.
import {readFile} from 'node:fs/promises'
const base='http://127.0.0.1:8080'
const itemId='2b619367-4bc0-44fb-bb50-f57fd94491ea'
async function request(path,method='GET',data){
  const binary=Buffer.isBuffer(data)
  const headers=method==='GET'?{}:{
    Origin:base,'X-Shiye-Write':'1','Content-Type':binary?'application/octet-stream':'application/json'
  }
  const res=await fetch(base+'/api/v1'+path,{method,headers,redirect:'error',body:binary?data:JSON.stringify(data)})
  if(!res.ok){
    if(res.status===404&&path==='/items/'+itemId)return null
    throw new Error(method+' '+path+' HTTP '+res.status)
  }
  const text=await res.text()
  return text?JSON.parse(text):null
}
async function seed(){
  if(await request('/items/'+itemId))return console.log('演示物品已经存在。')
  let cursor=''
  do{
    const page=await request('/items?scope=trash&limit=100&cursor='+encodeURIComponent(cursor))
    if(page.items.some(item=>item.id===itemId))return console.log('演示物品已在回收站中，请通过还原功能恢复。')
    cursor=page.nextCursor
  }while(cursor)
  const categories=await request('/categories')
  const category=categories.find(c=>c.name==='其他')??categories[0]
  const files=[]
  for(const name of ['page-1.jpg','page-2.jpg','page-3.jpg','demo.mp4']){
    const body=await readFile(new URL('../assets/demo/'+name,import.meta.url))
    const id='6959d176-a9ee-4d54-a184-7598df523ea'+files.length
    const task=await request('/uploads','POST',{id,name,size:body.length})
    for(let i=0,n=1;i<body.length;i+=task.partSize,n++){
      if(!task.parts.includes(n))await request('/uploads/'+id+'/parts/'+n,'PUT',body.subarray(i,i+task.partSize))
    }
    files.push((await request('/uploads/'+id+'/complete','POST')).assetId)
  }
  await request('/items','POST',{id:itemId,categoryId:category.id,name:'拾页使用指南（演示）',brand:'拾页',model:'DEMO',files})
  console.log('已添加一件演示物品。')
}
await seed()
