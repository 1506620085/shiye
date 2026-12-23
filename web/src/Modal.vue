<script setup lang="ts">
import {onMounted,ref} from 'vue'
import {X} from 'lucide-vue-next'
defineProps<{title:string}>()
const emit=defineEmits<{close:[]}>()
const dialog=ref<HTMLDialogElement>()
onMounted(()=>dialog.value?.showModal())
</script>
<template>
  <dialog ref="dialog" :aria-label="title" @cancel.prevent="emit('close')">
    <header class="dialog-top">
      <div><h2>{{title}}</h2><slot name="subtitle"/></div>
      <button class="square" type="button" aria-label="关闭" @click="emit('close')"><X/></button>
    </header>
    <slot/>
  </dialog>
</template>
