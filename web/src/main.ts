import { createApp, h } from 'vue'
import { createPinia } from 'pinia'
import { createRouter, createWebHashHistory, RouterView } from 'vue-router'
import LibraryView from './LibraryView.vue'
import './styles.css'
import './controls.css'
import './theme.css'

const router = createRouter({
  history: createWebHashHistory(),
  routes: [{ path: '/', component: LibraryView }, {path: '/:pathMatch(.*)*', redirect: '/'}]
})
createApp({render: () => h(RouterView)}).use(createPinia()).use(router).mount('#app')
