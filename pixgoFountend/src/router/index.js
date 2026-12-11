import { createRouter, createWebHistory } from 'vue-router'

const routes = [
  { path: '/', redirect: '/gallery' },
  { path: '/gallery', name: 'gallery', component: () => import('../views/Gallery.vue'), meta: { title: '画廊' } },
  { path: '/settings', name: 'settings', component: () => import('../views/Settings.vue'), meta: { title: '设置' } },
]

export default createRouter({
  history: createWebHistory(),
  routes,
})
