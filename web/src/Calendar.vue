<script setup lang="ts">
import {computed,nextTick,ref,watch} from 'vue'
import {ChevronDown,ChevronLeft,ChevronRight} from 'lucide-vue-next'

const props=defineProps<{value:string;today:string;min?:string;max?:string;required?:boolean}>()
const emit=defineEmits<{select:[value:string];resize:[]}>()
const low=computed(()=>props.min||'0001-01-01')
const high=computed(()=>props.max||'9999-12-31')
const seed=props.value||props.today
const start=seed<low.value?low.value:seed>high.value?high.value:seed
const year=ref(Number(start.slice(0,4))),month=ref(Number(start.slice(5,7)))
const mode=ref<'days'|'months'|'years'>('days')
const block=computed(()=>Math.floor((year.value-1)/12)*12+1)
const grid=ref<HTMLDivElement>()
const pad=(n:number,digits=2)=>String(n).padStart(digits,'0')
const key=(y:number,m:number)=>pad(y,4)+'-'+pad(m)
const first=computed(()=>key(year.value,month.value))
const weekOffset=computed(()=>(new Date(first.value+'-01T00:00:00Z').getUTCDay()+6)%7)
function allowed(prefix:string){
  return prefix>=low.value.slice(0,prefix.length)&&prefix<=high.value.slice(0,prefix.length)
}
const cells=computed(()=>{
  if(mode.value==='years')return Array.from({length:12},(_,i)=>{
    const y=block.value+i
    return {label:String(y),id:pad(y,4),active:y===year.value,number:y}
  }).filter(c=>c.number<=9999)
  if(mode.value==='months')return Array.from({length:12},(_,i)=>({
    label:(i+1)+'月',id:key(year.value,i+1),active:i+1===month.value,number:i+1
  }))
  const end=new Date(first.value+'-01T00:00:00Z')
  end.setUTCMonth(end.getUTCMonth()+1,0)
  return Array.from({length:end.getUTCDate()},(_,i)=>{
    const id=first.value+'-'+pad(i+1)
    return {label:String(i+1),id,active:id===props.value,number:i+1}
  })
})
const tabStop=computed(()=>cells.value.find(c=>c.active&&allowed(c.id))?.id||
  cells.value.find(c=>c.id===props.today&&allowed(c.id))?.id||cells.value.find(c=>allowed(c.id))?.id)
function pick(id:string,n:number){
  if(mode.value==='days')emit('select',id)
  else if(mode.value==='years'){year.value=n;mode.value='months'}
  else{month.value=n;mode.value='days'}
}
function step(delta:number,apply=false){
  let y=year.value,m=month.value
  if(mode.value==='days'){
    m+=delta
    if(m===0){m=12;y--}
    if(m===13){m=1;y++}
  }else if(mode.value==='months')y+=delta
  else y=block.value+12*delta
  if(y<1||y>9999)return false
  if(mode.value==='years'){
    if(y+11<Number(low.value.slice(0,4))||y>Number(high.value.slice(0,4)))return false
  }else if(!allowed(mode.value==='days'?key(y,m):pad(y,4)))return false
  if(apply){year.value=y;month.value=m}
  return true
}
watch([mode,month,year],async()=>{
  await nextTick()
  emit('resize')
  grid.value?.querySelector<HTMLButtonElement>('button[tabindex="0"]')?.focus({preventScroll:true})
})
</script>
<template>
  <div class="cal-head">
    <button type="button" class="prev" aria-label="上一页" :disabled="!step(-1)" @click="step(-1,true)"><ChevronLeft/></button>
    <div>
      <button type="button" @click="mode=mode==='years'?'months':'years'">
        {{mode==='years'?block+'–'+Math.min(9999,block+11):year+'年'}}<ChevronDown class="icon"/>
      </button>
      <button v-if="mode==='days'" type="button" @click="mode='months'">{{month}}月<ChevronDown class="icon"/></button>
    </div>
    <button type="button" class="next" aria-label="下一页" :disabled="!step(1)" @click="step(1,true)"><ChevronRight/></button>
  </div>
  <div v-if="mode==='days'" class="week"><span v-for="day in '一二三四五六日'" :key="day">{{day}}</span></div>
  <div ref="grid" class="cal-grid" :class="mode==='days'?'days':'periods'">
    <template v-if="mode==='days'"><span v-for="n in weekOffset" :key="n"/></template>
    <button v-for="c in cells" :key="c.id" type="button" :class="{chosen:c.active}" :tabindex="c.id===tabStop?0:-1"
      :disabled="!allowed(c.id)" :aria-label="c.id" :aria-pressed="c.active" :aria-current="c.id===today?'date':undefined"
      @click="pick(c.id,c.number)">{{c.label}}</button>
  </div>
  <div class="cal-foot">
    <button type="button" :disabled="required" @click="emit('select','')">清空</button>
    <button type="button" class="today" :disabled="!allowed(today)" @click="emit('select',today)">今天</button>
  </div>
</template>
