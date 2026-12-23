<script setup lang="ts">
import {computed} from 'vue'
import {Star,Clock3,FileText,Image,Video,Ellipsis,RotateCcw} from 'lucide-vue-next'
import {kinds,labels,type Item,type Kind} from './api'
import Thumbnail from './Thumbnail.vue'
import Icon from './Icon.vue'
import {lifeDetails,serviceText} from './lifecycle'
const props=defineProps<{item:Item;day:string;icon:string;category:string;list:boolean}>()
const emit=defineEmits<{open:[kind?:Kind];favorite:[];more:[]}>()
function open(kind?:Kind){
  if(props.item.deletedAt)emit('more')
  else emit('open',kind)
}
const symbols={pdf:FileText,photo:Image,video:Video}
const status=computed(()=>{
  if(props.item.deletedAt)return '移入于 '+new Date(props.item.deletedAt).toLocaleDateString('zh-CN')
  const {purchasedOn,retiredOn,warrantyUntil}=props.item
  const text:string[]=[]
  if(retiredOn||purchasedOn)text.push(serviceText(purchasedOn,retiredOn,props.day))
  if(warrantyUntil&&!retiredOn)text.push(warrantyUntil<props.day?'已过保':'保修中')
  return text.join(' · ')
})
</script>
<template>
  <article class="card" tabindex="0" :aria-label="(item.deletedAt?'还原':'查看')+item.name" @click="open()" @keydown.enter.self="open()">
    <div class="cover">
      <Thumbnail v-if="!item.deletedAt&&item.coverAssetId" :id="item.coverAssetId"><Icon :name="icon"/></Thumbnail>
      <Icon v-else :name="icon"/>
      <span v-if="status&&!list" class="life-badge" :class="{ended:item.retiredOn}" :title="item.deletedAt?status:lifeDetails(item,day)"><Clock3 class="icon"/><span class="truncate">{{status}}</span></span>
    </div>
    <button v-if="!item.deletedAt" class="favorite" :class="{on:item.favorite}" :aria-label="item.favorite?'取消收藏':'收藏'" @click.stop="emit('favorite')"><Star class="icon"/></button>
    <div class="info">
      <div class="card-title">
        <h3 class="truncate" :title="item.name">{{item.name}}</h3>
        <button class="more" :aria-label="(item.deletedAt?'还原':'管理')+item.name" @click.stop="emit('more')">
          <RotateCcw v-if="item.deletedAt" class="icon"/><Ellipsis v-else class="icon"/>
        </button>
      </div>
      <p class="meta"><span class="truncate">{{[item.brand,item.model].filter(Boolean).join(' · ')||category}}</span>
        <span v-if="status&&list" class="life-badge" :class="{ended:item.retiredOn}" :title="item.deletedAt?status:lifeDetails(item,day)"><span class="truncate">{{status}}</span></span>
      </p>
      <div class="tags">
        <template v-for="k in kinds" :key="k">
          <button v-if="item[k]" class="tag" :class="k" @click.stop="open(k)">
            <component :is="symbols[k]" class="icon"/>{{labels[k]}}{{item[k]>1?' '+item[k]:''}}
          </button>
        </template>
      </div>
    </div>
  </article>
</template>
