<script setup lang="ts">
import {computed,ref,onUnmounted,nextTick,useId} from 'vue'
import {CalendarDays,Check,ChevronDown,Tag} from 'lucide-vue-next'
import Icon from './Icon.vue'
import Calendar from './Calendar.vue'

type Choice={id:string;name:string;icon?:string}
const props=defineProps<{
  label:string;options?:Choice[];compact?:boolean
  today?:string;min?:string;max?:string;required?:boolean
}>()
const value=defineModel<string>({required:true})
const emit=defineEmits<{change:[]}>()
const trigger=ref<HTMLButtonElement>(),panel=ref<HTMLDivElement>()
const open=ref(false)
const nativePopover=typeof HTMLElement.prototype.showPopover==='function'
const panelId=useId()
const choice=computed(()=>props.options?.find(o=>o.id===value.value))
const text=computed(()=>props.options?choice.value?.name||'请选择':value.value.replaceAll('-','/')||'选择日期')
const invalid=computed(()=>!value.value?props.required:!props.options&&
  (value.value<(props.min||'0001-01-01')||value.value>(props.max||'9999-12-31')))

function place(){
  if(!trigger.value||!panel.value||!open.value)return
  const rect=trigger.value.getBoundingClientRect()
  const el=panel.value
  if(props.options)el.style.width=Math.min(innerWidth-20,Math.max(182,rect.width))+'px'
  el.style.maxHeight=Math.min(innerHeight-20,props.options?330:420)+'px'
  const height=el.offsetHeight
  const above=rect.top-8-height
  const y=rect.bottom+8+height<=innerHeight-10?rect.bottom+8:above
  el.style.top=Math.max(10,y)+'px'
  el.style.left=Math.max(10,Math.min(rect.left,innerWidth-10-el.offsetWidth))+'px'
}
function hide(){
  if(nativePopover)panel.value?.hidePopover()
  else {open.value=false;detach()}
}
function outside(e:Event){
  if(e.target instanceof Node&&!trigger.value?.contains(e.target)&&!panel.value?.contains(e.target))hide()
}
function dismiss(){
  hide()
  trigger.value?.focus({preventScroll:true})
}
function scroll(e:Event){
  if(e.target instanceof Node&&panel.value?.contains(e.target))return
  hide()
}
function detach(){
  window.removeEventListener('resize',place)
  document.removeEventListener('scroll',scroll,true)
  document.removeEventListener('pointerdown',outside,true)
  document.removeEventListener('focusin',outside,true)
}
onUnmounted(detach)
async function toggle(){
  open.value=nativePopover?!!panel.value?.matches(':popover-open'):!open.value
  if(!open.value){detach();return}
  if(!nativePopover){
    document.addEventListener('pointerdown',outside,true)
    document.addEventListener('focusin',outside,true)
  }
  window.addEventListener('resize',place)
  document.addEventListener('scroll',scroll,true)
  await nextTick()
  place()
  const el=panel.value
  if(!el)return
  const selected=el.querySelector<HTMLButtonElement>('.chosen:enabled,.cal-grid button[tabindex="0"]')||
    el.querySelector<HTMLButtonElement>('.choice:enabled')
  selected?.focus({preventScroll:true})
  if(selected)el.scrollTop=Math.max(0,selected.offsetTop-el.clientHeight/2)
}
function select(id:string){
  value.value=id
  dismiss()
  emit('change')
}
function keys(e:KeyboardEvent){
  if(e.key==='Escape'){e.preventDefault();dismiss();return}
  const el=panel.value!
  if(e.key==='Tab'&&props.options){dismiss();return}
  const columns=props.options?1:el.querySelector('.days')?7:3
  const delta:Record<string,number>={ArrowUp:-columns,ArrowDown:columns,ArrowLeft:-1,ArrowRight:1}
  if(!delta[e.key])return
  e.preventDefault()
  const buttons=Array.from(el.querySelectorAll<HTMLButtonElement>('.choice:enabled,.cal-grid button:enabled'))
  const index=buttons.indexOf(e.target as HTMLButtonElement)
  buttons[Math.max(0,Math.min(buttons.length-1,index+delta[e.key]))]?.focus({preventScroll:true})
  const target=document.activeElement as HTMLElement
  if(target.offsetTop<el.scrollTop||target.offsetTop+target.offsetHeight>el.scrollTop+el.clientHeight)
    el.scrollTop=Math.max(0,target.offsetTop-el.clientHeight/2)
}
</script>
<template>
  <div :class="compact?'compact-picker':'form-picker'">
    <span v-if="!compact">{{label}}</span>
    <button type="button" ref="trigger" :class="[compact?'select':'pick-trigger field',{bad:invalid,blank:!value}]"
      :aria-label="label+'，'+text" :aria-expanded="open" aria-haspopup="dialog" :aria-invalid="!!invalid"
      :popovertarget="nativePopover?panelId:undefined" @click="!nativePopover&&toggle()">
      <CalendarDays v-if="!options" class="icon"/>
      <Icon v-else-if="choice?.icon" :name="choice.icon"/>
      <Tag v-else-if="!compact" class="icon"/>
      <span class="truncate">{{text}}</span><ChevronDown class="icon arrow"/>
    </button>
    <div :id="panelId" ref="panel" v-show="nativePopover||open" popover="auto" role="dialog" :aria-label="label" class="picker" :class="options?'choices':'calendar'"
      @toggle="toggle" @keydown="keys">
      <template v-if="options">
        <button v-for="o in options" :key="o.id" class="choice" type="button" :class="{chosen:value===o.id}"
          :aria-pressed="value===o.id" @click="select(o.id)">
          <Icon v-if="o.icon" :name="o.icon"/><span class="truncate">{{o.name}}</span><Check v-if="value===o.id" class="icon tick"/>
        </button>
      </template>
      <Calendar v-else-if="open&&today" :value="value" :today="today" :min="min" :max="max" :required="required" @select="select" @resize="place"/>
    </div>
  </div>
</template>
