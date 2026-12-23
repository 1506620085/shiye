<script setup lang="ts">
import {nextTick,ref} from 'vue'
import {ChevronDown,Pencil,Trash2} from 'lucide-vue-next'
import Modal from './Modal.vue'
import Icon from './Icon.vue'
import {api,message,type Category} from './api'
import {useLibrary} from './library'
const emit=defineEmits<{close:[]}>()
const store=useLibrary()
const editing=ref<Category>(),name=ref(''),icon=ref('Folder'),busy=ref(false),error=ref('')
const input=ref<HTMLInputElement>()
const picker=ref<HTMLDivElement>(),trigger=ref<HTMLButtonElement>()
const open=ref(false)
async function toggleIcons(){
  open.value=!open.value
  if(!open.value)return
  await nextTick()
  const selected=picker.value?.querySelector<HTMLButtonElement>('[aria-pressed="true"]')
  selected?.focus({preventScroll:true})
  selected?.scrollIntoView({block:'nearest'})
}
function dismissOutside(event:Event){
  if(!picker.value?.contains(event.target as Node))open.value=false
}
function escape(event:KeyboardEvent){
  if(!open.value)return
  event.preventDefault()
  event.stopPropagation()
  open.value=false
  trigger.value?.focus()
}
function choose(key:string){
  icon.value=key
  open.value=false
  input.value?.focus()
}
function edit(c?:Category){
  open.value=false
  editing.value=c
  name.value=c?.name??''
  icon.value=c?.icon??'Folder'
  error.value=''
  input.value?.focus()
}
async function submit(remove?:Category){
  if(busy.value)return
  if(remove&&!window.confirm('移除分类「'+remove.name+'」？'))return
  busy.value=true
  error.value=''
  try {
    const target=editing.value
    if(remove)await api('/categories/'+remove.id+'?version='+remove.version,'DELETE')
    else await api('/categories'+(target?'/'+target.id:''),target?'PATCH':'POST',{
      name:name.value.trim(),icon:icon.value,version:target?.version
    })
    edit()
    await store.refresh()
    error.value=store.error
  }catch(e){error.value=message(e)}
  finally{busy.value=false}
}
</script>
<template>
  <Modal class="category-dialog" title="管理分类" @close="emit('close')"
    @pointerdown.capture="dismissOutside" @focusin="dismissOutside" @keydown.esc="escape">
    <div class="content">
      <form @submit.prevent="submit()">
        <div class="row">
          <div ref="picker" class="icon-field">
            <button ref="trigger" type="button" class="icon-trigger" aria-label="选择分类图标"
              title="选择分类图标" :aria-expanded="open" aria-controls="category-icons" @click="toggleIcons">
              <Icon :name="icon"/><ChevronDown :size="14"/>
            </button>
            <div v-if="open" id="category-icons" class="icon-picker" role="group" aria-label="分类图标">
              <button v-for="key in store.settings?.icons" :key="key" type="button"
                :aria-label="key" :title="key" :aria-pressed="icon===key" @click="choose(key)">
                <Icon :name="key"/>
              </button>
            </div>
          </div>
          <input class="field" ref="input" v-model="name" required autofocus maxlength="32" placeholder="分类名称" aria-label="分类名称">
          <button class="primary btn" :disabled="busy">{{editing?'保存分类':'添加分类'}}</button>
          <button v-if="editing" type="button" class="btn" @click="edit()">取消</button>
        </div>
      </form>
      <p v-if="error" class="feedback" role="alert">{{error}}</p>
      <div class="cat-list" role="region" aria-label="分类列表" tabindex="0">
        <div class="row" v-for="c in store.categories" :key="c.id">
          <button class="square" @click="edit(c);toggleIcons()" aria-label="修改图标"><Icon :name="c.icon"/></button>
          <span class="grow truncate">{{c.name}}</span><small>{{c.count}} 份</small>
          <button class="square" @click="edit(c)" aria-label="编辑分类"><Pencil/></button>
          <button class="square danger" @click="submit(c)" :disabled="busy||c.count>0||store.categories.length===1" aria-label="移除分类"><Trash2/></button>
        </div>
      </div>
      <p class="muted">至少保留一个分类。回收站里仍有物品的分类也会保留。</p>
    </div>
  </Modal>
</template>
<style scoped>
.category-dialog[open] {display:flex;flex-direction:column;height:min(760px,91dvh);overflow:clip}
.category-dialog :deep(.dialog-top),form,.feedback,.muted {flex:none}
.content {display:flex;flex-direction:column;flex:1;min-height:0}
.cat-list {flex:1;min-height:0;overflow-y:auto;overscroll-behavior:contain;scrollbar-gutter:stable;padding-right:4px}
.feedback {margin-top:8px}
form {position:relative}
.icon-field {flex:none;display:flex}
.icon-trigger {height:41px;padding:0 8px;gap:4px;border:1px solid #d8e2da;background:#eff6ef;color:var(--green)}
.icon-trigger :deep(.icon) {width:20px;height:20px}
.icon-trigger:hover,.icon-trigger[aria-expanded="true"] {background:var(--mint);border-color:#6aa98e}
.icon-trigger:focus-visible,.cat-list:focus-visible {outline:2px solid var(--thumb);outline-offset:2px}
.icon-picker {position:absolute;top:calc(100% + 8px);left:0;z-index:2;width:min(100%,350px);
  max-height:max(64px,calc(91dvh - 170px));overflow-y:auto;overscroll-behavior:contain;
  border:1px solid var(--line);box-shadow:0 8px 28px #193f2926}
@media(max-width:420px){
  form .row {gap:5px}
  form .btn,form .field {padding-inline:7px;font-size:13px}
  .icon-trigger {padding-inline:5px;gap:1px}
}
@media(max-height:400px){
  .category-dialog :deep(.dialog-top),.content {padding-block:8px}
  .muted {margin-top:4px;font-size:12px}
  .icon-picker {max-height:calc(91dvh - 125px)}
}
</style>
