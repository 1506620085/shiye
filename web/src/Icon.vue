<script setup lang="ts">
import {computed} from 'vue'
import { Folder,CookingPot,WashingMachine,Camera,Headphones,Wrench,Box,
  Coffee,Refrigerator,Microwave,Fan,AirVent,Lightbulb,Plug,Tv,Laptop,Smartphone,
  Printer,Gamepad2,Watch,Volume2,House,Sofa,Shirt,Scissors,Hammer,Car,Bike,
  HeartPulse,Baby,PawPrint,Flower2,BookOpen,Package,Star } from 'lucide-vue-next'
const icons={Folder,CookingPot,WashingMachine,Camera,Headphones,Wrench,Box,
  Coffee,Refrigerator,Microwave,Fan,AirVent,Lightbulb,Plug,Tv,Laptop,Smartphone,
  Printer,Gamepad2,Watch,Volume2,House,Sofa,Shirt,Scissors,Hammer,Car,Bike,
  HeartPulse,Baby,PawPrint,Flower2,BookOpen,Package,Star}
const props=defineProps<{name:string}>()
const glyph=computed(()=>icons[props.name as keyof typeof icons]||Folder)
</script>
<template><component :is="glyph" class="icon" aria-hidden="true" /></template>
