<script setup lang="ts">
import {computed,ref} from 'vue'
import {Pencil,Archive,RotateCcw,Trash2} from 'lucide-vue-next'
import {api,ApiError,message,reasons,type Item,type Detail} from './api'
import Modal from './Modal.vue'
import Picker from './Picker.vue'
import {serviceText} from './lifecycle'

const props=defineProps<{item:Item;today:string}>()
const emit=defineEmits<{close:[];edit:[detail:Detail];changed:[notice:string]}>()
const titles={menu:'管理说明书',restore:'还原说明书',remove:'移入回收站',retire:'设置退役',reactivate:'恢复在役'}
const notices={restore:'已还原到原分类',remove:'已移入回收站',retire:'已设置退役',reactivate:'已恢复在役'}
const mode=ref<keyof typeof titles>(props.item.deletedAt?'restore':'menu')
const selectedDate=ref(''),reason=ref(''),error=ref(''),busy=ref(false),stale=ref(false)
const date=computed({get:()=>selectedDate.value||props.today,set:(value:string)=>selectedDate.value=value})
const url='/items/'+props.item.id
function close(){
  if(busy.value)return
  if(stale.value)emit('changed','正在刷新资料库')
  else emit('close')
}
async function submit(){
  if(busy.value||stale.value)return
  busy.value=true
  error.value=''
  const action=mode.value
  const version=props.item.version
  try{
    if(action==='menu'){
      emit('edit',await api<Detail>(url))
      return
    }
    if(action==='remove')await api(url+'?version='+version,'DELETE')
    else await api(url+'/'+action,'POST',action==='retire'
      ?{version,retiredOn:date.value,retireReason:reason.value||null}:{version})
    emit('changed',notices[action])
  }catch(e){
    stale.value=e instanceof ApiError&&(e.code==='STALE_ITEM'||e.status===404)
    error.value=message(e)
  }finally{busy.value=false}
}
</script>
<template>
  <Modal :title="titles[mode]" @close="close">
    <template #subtitle><p>{{item.name}}</p></template>
    <form @submit.prevent="submit">
      <fieldset class="content item-actions" :disabled="busy||stale">
        <template v-if="mode==='menu'">
          <button class="btn outline"><Pencil/>编辑资料与附件</button>
          <button v-if="item.retiredOn" class="btn outline" type="button" @click="mode='reactivate'"><RotateCcw/>恢复在役</button>
          <button v-else class="btn outline" type="button" @click="mode='retire'"><Archive/>设置退役</button>
          <button class="btn outline danger" type="button" @click="mode='remove'"><Trash2/>移入回收站</button>
        </template>
        <template v-else-if="mode==='retire'">
          <Picker label="退役日期" v-model="date" :today="today" :min="item.purchasedOn||undefined" :max="today" required/>
          <Picker label="退役原因" v-model="reason" :options="reasons"/>
          <div class="service-preview">{{serviceText(item.purchasedOn,date,today)}}</div>
          <p class="muted">服役天数计算至所选日期，说明书和视频仍可查看。</p>
        </template>
        <template v-else-if="mode==='reactivate'">
          <p>上次退役于 {{item.retiredOn}}{{item.retireReason?'（'+item.retireReason+'）':''}}。恢复后将清除退役日期和原因，服役天数包含退役期间。</p>
          <div class="service-preview">恢复后 · {{serviceText(item.purchasedOn,null,today)}}</div>
        </template>
        <p v-else-if="mode==='remove'">说明书和附件将从资料库隐藏。可在回收站还原，原分类和服役状态会保留。</p>
        <p v-else>将说明书和全部附件还原到原分类，保留原有的收藏和服役状态。</p>
      </fieldset>
      <div v-if="mode!=='menu'||error" class="actions">
        <span v-if="error" class="feedback grow" role="alert">{{error}}</span>
        <button type="button" class="btn outline" :disabled="busy" @click="close">{{stale?'关闭并刷新':'取消'}}</button>
        <button v-if="mode!=='menu'&&!stale" class="btn" :class="mode==='remove'?'red':'primary'" :disabled="busy">{{titles[mode]}}</button>
      </div>
    </form>
  </Modal>
</template>
