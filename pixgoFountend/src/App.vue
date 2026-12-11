<script setup>
import { computed, onMounted, onUnmounted, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { api } from './api/index.js'

const route = useRoute()
const router = useRouter()

const health = ref(null)
const healthError = ref('')
let timer = null

const navs = [
  { path: '/gallery', label: '画廊', desc: '拉图 / 看图' },
  { path: '/settings', label: '设置', desc: '关键词 / 分级 / 网络' },
]

const dbState = computed(() => {
  if (healthError.value) return { text: '后端未连接', type: 'danger' }
  if (!health.value) return { text: '连接中…', type: 'info' }
  if (!health.value.db) return { text: '存储异常', type: 'danger' }
  return { text: '服务正常', type: 'success' }
})

async function refreshHealth() {
  try {
    health.value = await api.health(false)
    healthError.value = ''
  } catch (e) {
    health.value = null
    healthError.value = e.message
  }
}

onMounted(() => {
  refreshHealth()
  timer = setInterval(refreshHealth, 20000)
})

onUnmounted(() => {
  if (timer) clearInterval(timer)
})

defineExpose({ health })
</script>

<template>
  <div class="shell">
    <header class="topbar">
      <div class="brand" @click="router.push('/gallery')">
        <div class="logo">P</div>
        <div class="brand-text">
          <strong>PixGo</strong>
          <span>Pixiv 来张图（自建）</span>
        </div>
      </div>

      <nav class="navs">
        <button
          v-for="n in navs"
          :key="n.path"
          class="nav-btn"
          :class="{ active: route.path === n.path }"
          @click="router.push(n.path)"
        >
          <span class="nav-label">{{ n.label }}</span>
          <span class="nav-desc">{{ n.desc }}</span>
        </button>
      </nav>

      <div class="status">
        <span class="dot" :class="dbState.type" />
        <span class="status-text">{{ dbState.text }}</span>
        <span v-if="health" class="status-sub">已推 {{ health.seen ?? 0 }} 张</span>
      </div>
    </header>

    <main class="main">
      <router-view v-slot="{ Component }">
        <keep-alive include="GalleryView">
          <component :is="Component" />
        </keep-alive>
      </router-view>
    </main>
  </div>
</template>

<style scoped>
.shell {
  min-height: 100%;
  display: flex;
  flex-direction: column;
}

.topbar {
  position: sticky;
  top: 0;
  z-index: 20;
  display: flex;
  align-items: center;
  gap: 22px;
  padding: 14px 26px;
  background: rgba(11, 14, 20, 0.82);
  border-bottom: 1px solid var(--pg-border);
  backdrop-filter: blur(14px);
}

.brand {
  display: flex;
  align-items: center;
  gap: 12px;
  cursor: pointer;
  user-select: none;
}

.logo {
  width: 38px;
  height: 38px;
  border-radius: 12px;
  background: linear-gradient(135deg, #0096fa, #a855f7);
  display: grid;
  place-items: center;
  font-weight: 800;
  font-size: 20px;
  color: #fff;
  box-shadow: 0 6px 18px rgba(0, 150, 250, 0.35);
}

.brand-text {
  display: flex;
  flex-direction: column;
  line-height: 1.25;
}

.brand-text strong {
  font-size: 17px;
  letter-spacing: 0.02em;
}

.brand-text span {
  font-size: 11px;
  color: var(--pg-text-dim);
}

.navs {
  display: flex;
  gap: 8px;
}

.nav-btn {
  display: flex;
  flex-direction: column;
  gap: 2px;
  padding: 8px 16px;
  border-radius: 10px;
  border: 1px solid transparent;
  background: transparent;
  color: var(--pg-text-dim);
  cursor: pointer;
  transition: all 0.18s ease;
  text-align: left;
}

.nav-btn:hover {
  background: rgba(255, 255, 255, 0.05);
  color: var(--pg-text);
}

.nav-btn.active {
  background: var(--pg-primary-soft);
  border-color: rgba(0, 150, 250, 0.42);
  color: #dceaff;
}

.nav-label {
  font-size: 14px;
  font-weight: 600;
}

.nav-desc {
  font-size: 11px;
  opacity: 0.7;
}

.status {
  margin-left: auto;
  display: flex;
  align-items: center;
  gap: 8px;
  font-size: 12px;
  color: var(--pg-text-dim);
  padding: 6px 14px;
  border-radius: 999px;
  border: 1px solid var(--pg-border);
  background: rgba(255, 255, 255, 0.03);
}

.dot {
  width: 8px;
  height: 8px;
  border-radius: 50%;
  background: #6b7280;
}

.dot.success {
  background: #22c55e;
  box-shadow: 0 0 10px rgba(34, 197, 94, 0.8);
}

.dot.danger {
  background: var(--pg-danger);
  box-shadow: 0 0 10px rgba(255, 84, 112, 0.8);
}

.dot.info {
  background: #3b82f6;
}

.status-text {
  color: var(--pg-text);
}

.status-sub {
  padding-left: 8px;
  border-left: 1px solid var(--pg-border);
}

.main {
  flex: 1;
  width: 100%;
  max-width: 1500px;
  margin: 0 auto;
  padding: 22px 26px 60px;
}

@media (max-width: 820px) {
  .topbar {
    flex-wrap: wrap;
    gap: 12px;
    padding: 12px 16px;
  }
  .status {
    margin-left: 0;
  }
  .main {
    padding: 14px 14px 50px;
  }
}
</style>
