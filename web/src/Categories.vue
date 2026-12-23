<script setup lang="ts">
import {ref} from 'vue'
import {Pencil,Trash2} from 'lucide-vue-next'
import Modal from './Modal.vue'
import Icon from './Icon.vue'
import {api,message,type Category} from './api'
import {useLibrary} from './library'
const emit=defineEmits<{close:[]}>()
const store=useLibrary()
const editing=ref<Category>(),name=ref(''),icon=ref('Folder'),busy=ref(false),error=ref('')
const input=ref<HTMLInputElement>()
function edit(c?:Category){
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
  <Modal title="管理分类" @close="emit('close')">
    <div class="content">
      <form @submit.prevent="submit()">
        <div class="row">
          <input class="field" ref="input" v-model="name" required autofocus maxlength="32" placeholder="分类名称" aria-label="分类名称">
          <button class="primary btn" :disabled="busy">{{editing?'保存分类':'添加分类'}}</button>
          <button v-if="editing" type="button" class="btn" @click="edit()">取消</button>
        </div>
        <div class="icon-picker">
          <label v-for="key in store.settings?.icons" :key="key" :title="key">
            <input type="radio" name="icon" v-model="icon" :value="key" :aria-label="key">
            <Icon :name="key"/>
          </label>
        </div>
      </form>
      <p v-if="error" class="feedback" role="alert">{{error}}</p>
      <div class="cat-list">
        <div class="row" v-for="c in store.categories" :key="c.id">
          <button class="square" @click="edit(c)" aria-label="修改图标"><Icon :name="c.icon"/></button>
          <span class="grow truncate">{{c.name}}</span><small>{{c.count}} 份</small>
          <button class="square" @click="edit(c)" aria-label="编辑分类"><Pencil/></button>
          <button class="square danger" @click="submit(c)" :disabled="busy||c.count>0||store.categories.length===1" aria-label="移除分类"><Trash2/></button>
        </div>
      </div>
      <p class="muted">至少保留一个分类。回收站里仍有物品的分类也会保留。</p>
    </div>
  </Modal>
</template>
