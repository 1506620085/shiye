import {defineStore} from 'pinia'
import {computed,ref} from 'vue'
import {api,message,type Category,type Page,type Settings} from './api'

export const useLibrary = defineStore('library',()=>{
  const categories=ref<Category[]>([])
  const settings=ref<Settings>()
  const page=ref<Page>({items:[],total:0,nextCursor:null})
  const scope=ref('all'),category=ref(''),kind=ref('all'),sort=ref('added'),query=ref('')
  const cursors=ref(['']),limit=24
  const pageNumber=computed(()=>cursors.value.length)
  let filterKey=''
  const view=ref(localStorage.getItem('shiye-view')==='list'?'list':'grid')
  const error=ref(''),loading=ref(false)
  const selected=computed(()=>categories.value.find(c=>c.id===category.value))
  const title=computed(()=>selected.value?.name || (scope.value==='trash'?'回收站':scope.value==='fav'?'我的收藏':
    scope.value==='recent'?'最近查看':'全部说明书'))
  let pending:AbortController|undefined

  async function refresh(full=true):Promise<void>{
    pending?.abort()
    const request=new AbortController()
    pending=request
    loading.value=true
    error.value=''
    try {
      if(full || !settings.value){
        const [config,cats]=await Promise.all([
          api<Settings>('/settings','GET',undefined,request.signal),
          api<Category[]>('/categories','GET',undefined,request.signal)
        ])
        if(request.signal.aborted)return
        settings.value=config
        categories.value=cats
        if(!selected.value)category.value=''
      }
      const params=new URLSearchParams({
        scope:scope.value,kind:kind.value,sort:sort.value,q:query.value.trim(),
        limit:String(limit)
      })
      if(category.value)params.set('category',category.value)
      if(params.toString()!==filterKey){
        cursors.value=['']
        filterKey=params.toString()
      }
      const cursor=cursors.value.at(-1)
      if(cursor)params.set('cursor',cursor)
      const next=await api<Page>('/items?'+params,'GET',undefined,request.signal)
      if(request.signal.aborted)return
      if(!next.items.length&&pageNumber.value>1){
        cursors.value.pop()
        await refresh(false)
      }else page.value=next
    }catch(e){
      if(!request.signal.aborted)error.value=message(e)
    }finally{
      if(!request.signal.aborted)loading.value=false
    }
  }

  function go(next:string,cat=''){
    category.value=cat
    scope.value=next
    kind.value='all'
    sort.value=next==='recent'?'seen':'added'
    query.value=''
    cursors.value=['']
    void refresh()
  }
  function filter(){
    cursors.value=['']
    void refresh(false)
  }
  async function turn(direction:-1|1){
    if(loading.value||error.value)return
    if(direction===1&&page.value.nextCursor)cursors.value.push(page.value.nextCursor)
    else if(direction===-1&&pageNumber.value>1)cursors.value.pop()
    else return
    await refresh(false)
    document.querySelector('.tools')?.scrollIntoView({block:'start'})
  }
  function switchView(next:'grid'|'list'){
    view.value=next
    localStorage.setItem('shiye-view',next)
  }
  return {categories,settings,page,scope,category,kind,sort,query,pageNumber,view,
    error,loading,title,selected,refresh,go,filter,turn,switchView}
})
