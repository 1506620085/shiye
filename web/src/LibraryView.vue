<script setup lang="ts">
import {ref,onMounted,onUnmounted} from 'vue'
import {Plus,LibraryBig,Star,History,Menu,HardDrive,Search,LayoutGrid,List,SearchX,RefreshCw,ChevronLeft,ChevronRight,Trash2} from 'lucide-vue-next'
import {api,kinds,labels,message,type Detail,type Item,type Kind,type Settings} from './api'
import {useLibrary} from './library'
import Icon from './Icon.vue'
import ItemCard from './ItemCard.vue'
import Categories from './Categories.vue'
import ItemEditor from './ItemEditor.vue'
import {listDrafts,type Draft} from './drafts'
import ItemActions from './ItemActions.vue'
import Picker from './Picker.vue'
import MediaReader from './MediaReader.vue'
import StoragePanel from './StoragePanel.vue'
import MigrationPanel from './MigrationPanel.vue'
import BackupPanel from './BackupPanel.vue'
import logo from './assets/logo.svg'

const store=useLibrary()
const formats=[{id:'all',name:'全部格式'},...kinds.map(id=>({id,name:labels[id]}))]
const links=[{id:'all',name:'全部说明书',icon:LibraryBig},{id:'fav',name:'我的收藏',icon:Star},{id:'recent',name:'最近查看',icon:History},{id:'trash',name:'回收站',icon:Trash2}]
const actions=ref<Item>(),editing=ref<Detail>()
const drafts=ref(listDrafts()),resuming=ref<Draft>()
const search=ref<HTMLInputElement>(),panel=ref<'categories'|'editor'|'storage'|'migration'|'backups'>()
const reader=ref<{detail:Detail;kind?:Kind}>()
const notice=ref(''),storage=ref('读取状态'),opening=ref(false)
let debounce:number,notifyTimer:number,dayTimer:number
function notify(text:string){
  notice.value=text
  clearTimeout(notifyTimer)
  notifyTimer=window.setTimeout(()=>notice.value='',4000)
}
async function status(){
  storage.value='读取状态'
  try{
    const answer=await api<{available:boolean}>('/storage/status')
    storage.value=answer.available?'存储可用':'暂不可用'
  }catch{storage.value='服务不可达'}
}
function menu(open:boolean){document.body.classList.toggle('nav-open',open)}
function show(target:'categories'|'editor'){
  menu(false)
  if(opening.value)return
  if(!store.settings||!store.categories.length)return notify('请先连接后端并加载分类')
  panel.value=target
}
function changed(text:string){
  actions.value=undefined
  notify(text)
  void store.refresh()
}
function edit(detail:Detail){
  reader.value=undefined
  actions.value=undefined
  editing.value=detail
  panel.value='editor'
}
function closeEditor(){
  panel.value=undefined
  editing.value=undefined
  resuming.value=undefined
  drafts.value=listDrafts()
}
function resume(draft:Draft){
  if(opening.value||!store.settings||!store.categories.length)return
  resuming.value=draft
  editing.value=draft.initial
  panel.value='editor'
}
function saved(){
  const edited=!!editing.value
  closeEditor()
  if(edited){
    changed('已保存修改')
  }else{
    navigate('all')
    notify('已添加说明书')
  }
}
function navigate(scope:string,category=''){
  menu(false)
  store.go(scope,category)
  window.scrollTo(0,0)
}
function searchLater(event:Event){
  clearTimeout(debounce)
  if((event as InputEvent).isComposing)return
  debounce=window.setTimeout(()=>store.filter(),240)
}
function hotkey(e:KeyboardEvent){
  if(e.isComposing||e.ctrlKey||e.metaKey||e.altKey)return
  if(e.key==='Escape')menu(false)
  if(e.key==='/'&&!panel.value&&!reader.value&&!actions.value&&e.target!==search.value){
    e.preventDefault()
    search.value?.focus()
  }
}
async function favorite(item:Item){
  try {
    await api('/items/'+item.id+'/favorite','PUT',{value:!item.favorite})
    void store.refresh(false)
  } catch(e){notify(message(e))}
}
async function read(item:Item,kind?:Kind){
  if(opening.value)return
  opening.value=true
  try{
    const detail=await api<Detail>('/items/'+item.id)
    reader.value={detail,kind:kind??(store.kind==='all'?undefined:store.kind as Kind)}
    await api('/items/'+item.id+'/viewed','PUT')
  }catch(e){notify(message(e))}
  finally{opening.value=false}
}
function reload(){
  if(!panel.value&&!reader.value&&!actions.value){void store.refresh();void status()}
}
async function refreshDay(){
  if(document.hidden||!store.settings)return
  const before=store.settings.today
  try{
    const settings=await api<Settings>('/settings')
    if(store.settings?.today===before&&settings.today!==before)store.settings=settings
  }catch{ /* 断网时沿用最近一次服务端日期 */ }
}
onMounted(()=>{
  reload()
  dayTimer=window.setInterval(refreshDay,60000)
  document.addEventListener('visibilitychange',refreshDay)
  window.addEventListener('keydown',hotkey)
  window.addEventListener('focus',reload)
})
onUnmounted(()=>{
  clearInterval(dayTimer)
  document.removeEventListener('visibilitychange',refreshDay)
  clearTimeout(debounce)
  clearTimeout(notifyTimer)
  window.removeEventListener('keydown',hotkey)
  window.removeEventListener('focus',reload)
})
</script>
<template>
  <div class="mobile-top">
    <button aria-label="展开侧栏" @click="menu(true)"><Menu/></button>
    <button class="brand" @click="navigate('all')"><img :src="logo" alt="">拾页</button>
    <button class="primary" aria-label="添加说明书" @click="show('editor')"><Plus/></button>
  </div>
  <div id="veil" @click="menu(false)"></div>
  <aside>
    <button class="brand" @click="navigate('all')"><img :src="logo" alt="">拾页<span>说明书库</span></button>
    <button class="primary add" @click="show('editor')"><Plus/>添加说明书</button>
    <nav aria-label="资料导航">
      <button v-for="l in links" :key="l.id" :class="{active:!store.category&&store.scope===l.id}" @click="navigate(l.id)">
        <component :is="l.icon" class="icon"/><span>{{l.name}}</span>
        <small v-if="l.id==='all'">{{store.categories.reduce((sum,c)=>sum+c.count,0)}}</small>
      </button>
    </nav>
    <div class="cat-head">物品分类<button aria-label="管理分类" @click="show('categories')"><Plus class="icon"/></button></div>
    <nav id="categories" aria-label="分类">
      <button v-for="c in store.categories" :key="c.id" :class="{active:store.category===c.id}" @click="navigate('all',c.id)">
        <Icon :name="c.icon"/><span>{{c.name}}</span><small>{{c.count}}</small>
      </button>
    </nav>
    <footer><button class="storage" title="查看存储信息" @click="menu(false);panel='storage'" :disabled="opening">
      <i><HardDrive/></i><span>RustFS 存储<small>{{storage}}</small></span><i><RefreshCw/></i>
    </button></footer>
  </aside>
  <main>
    <section class="hero">
      <div class="hero-art"></div>
      <h1>我的说明书库<svg viewBox="0 0 42 38" aria-hidden="true"><path d="M5 21Q-1 12 6 4Q13 6 14 18Z" fill="#f4b643"/><path d="M17 22Q21 3 37 5Q36 22 17 22" fill="#72b076"/><path d="M19 27Q31 22 37 31Q27 37 19 27" fill="#9bc779"/></svg></h1>
      <p>收好每一份说明，<span>让生活更简单。</span></p>
      <label class="search"><Search/><input type="search" ref="search" maxlength="128" placeholder="搜索说明书、品牌或型号…" v-model="store.query" @input="searchLater"><kbd v-if="!store.query">/</kbd><button v-else type="button" aria-label="清空搜索" @click.prevent="store.query='';store.filter();search?.focus()">×</button></label>
    </section>
    <div class="draft-notice" v-for="draft in drafts" :key="draft.key">
      <div class="grow"><b class="truncate">{{draft.name||'未命名说明书'}}</b>
        <small>本页草稿 · {{draft.files.length}} 份资料 · {{new Date(draft.updated).toLocaleString('zh-CN')}}</small>
      </div>
      <button class="btn outline" :disabled="!store.settings||!store.categories.length" @click="resume(draft)">继续编辑</button>
    </div>
    <div class="tools">
      <h2><span class="truncate">{{store.query?'搜索结果':store.title}}</span><small>{{store.page.total}}</small></h2>
      <div class="controls">
        <Picker compact label="格式" v-model="store.kind" :options="formats" @change="store.filter()"/>
        <Picker compact label="排序" v-model="store.sort" @change="store.filter()" :options="[
          {id:'added',name:store.scope==='trash'?'最近移入':'最近添加'},{id:'name',name:'名称排序'},{id:'seen',name:'最近查看'}]"/>
        <div class="switch">
          <button :class="{active:store.view==='grid'}" @click="store.switchView('grid')" aria-label="卡片视图"><LayoutGrid/></button>
          <button :class="{active:store.view==='list'}" @click="store.switchView('list')" aria-label="列表视图"><List/></button>
        </div>
      </div>
    </div>
    <section v-if="store.error" class="empty" role="alert">
      <h3>暂时无法读取资料库</h3><p>{{store.error}}</p><button class="btn outline" @click="reload">重新连接</button>
    </section>
    <section v-else id="shelf" :class="store.view" :aria-busy="store.loading">
      <div v-if="store.page.items.length===0" class="empty">
        <SearchX class="icon"/>
        <h3>{{store.loading?'正在加载…':'暂无符合条件的说明书'}}</h3>
        <button v-if="!store.loading" class="btn outline" @click="navigate('all')">查看全部</button>
      </div>
      <ItemCard v-for="item in store.page.items" :item="item" :key="item.id" :list="store.view==='list'"
        :day="store.settings?.today||''" :icon="store.categories.find(c=>c.id===item.categoryId)?.icon||'Folder'"
        :category="store.categories.find(c=>c.id===item.categoryId)?.name||''"
        @open="read(item,$event)" @favorite="favorite(item)" @more="!opening&&(actions=item)"/>
    </section>
    <div v-if="!store.error&&(store.pageNumber>1||store.page.nextCursor)" class="pagination">
      <button class="btn outline" :disabled="store.loading||store.pageNumber===1" @click="store.turn(-1)"><ChevronLeft/>上一页</button>
      <span aria-live="polite">第 {{store.pageNumber}} 页</span>
      <button class="btn outline" :disabled="store.loading||!store.page.nextCursor" @click="store.turn(1)">下一页<ChevronRight/></button>
    </div>
  </main>
  <Categories v-if="panel==='categories'" @close="panel=undefined"/>
  <ItemActions v-if="actions&&store.settings" :item="actions" :today="store.settings.today" @close="actions=undefined" @edit="edit" @changed="changed"/>
  <ItemEditor v-if="panel==='editor'" :initial="editing" :draft="resuming" @close="closeEditor" @saved="saved"/>
  <StoragePanel v-if="panel==='storage'" :status="storage" @refresh="status" @close="panel=undefined" @migrate="panel='migration'" @backups="panel='backups'"/>
  <BackupPanel v-if="panel==='backups'" @close="panel=undefined" @back="panel='storage'"/>
  <MigrationPanel v-if="panel==='migration'" @close="panel=undefined;reload()"/>
  <MediaReader v-if="reader" :detail="reader.detail" :initial="reader.kind" @edit="edit" @close="reader=undefined;store.refresh()"/>
  <div id="toast" :class="{show:notice||opening}" role="status">{{opening?'正在打开…':notice}}</div>
</template>
