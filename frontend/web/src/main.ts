import { createApp } from 'vue'
import { createPinia } from 'pinia'
import ElementPlus from 'element-plus'
import zhCn from 'element-plus/es/locale/lang/zh-cn'
import * as ElementPlusIconsVue from '@element-plus/icons-vue'
import 'element-plus/dist/index.css'
import 'leaflet/dist/leaflet.css'

import App from './App.vue'
import { setPermissionDeniedHandler, setSessionExpiredHandler } from './api/http'
import router from './router'
import { setRealtimeAccessChanged } from './api/realtime'
import { setupRouterGuards } from './router/guards'
import { useAuthStore } from './stores/auth'
import { loadAppData } from './stores/bootstrap'
import { loadRouteData } from './stores/pageLoader'
import './style.css'

const app = createApp(App)
const pinia = createPinia()

for (const [key, component] of Object.entries(ElementPlusIconsVue)) {
  app.component(key, component)
}

app.use(pinia)

const authStore = useAuthStore()
setSessionExpiredHandler(() => {
  authStore.clearSession()
  const current = router.currentRoute.value
  if (current.path === '/login' || current.meta.public === true) return
  void router.replace({ path: '/login', query: { redirect: current.fullPath } })
})
async function refreshCurrentAccess() {
  if (!authStore.isLoggedIn) return
  await authStore.refreshMe().then(() => {
    const path = router.currentRoute.value
    if (!authStore.isLoggedIn || !authStore.ready || path.meta.public) return
    if (path.matched.some(({ meta }) => meta.permissions?.some(code => !authStore.permissions.includes(code)))) {
      void router.replace(authStore.landingPath === path.path ? '/403' : authStore.landingPath)
    }
  })
}
setPermissionDeniedHandler(refreshCurrentAccess)
setRealtimeAccessChanged(refreshCurrentAccess)
document.addEventListener('visibilitychange', () => {
  if (document.visibilityState === 'visible') refreshCurrentAccess()
})
authStore.restoreSession()
if (authStore.isLoggedIn) {
  void loadAppData()
}

setupRouterGuards(router)
app.use(router)
router.afterEach((to) => {
  if (to.name !== 'Routes' && to.matched.some((record) => record.meta.requiresAuth) && authStore.isLoggedIn) {
    void loadRouteData(to.name, to.params, typeof to.query.robotId === 'string' ? to.query.robotId : undefined).catch(() => {})
  }
})

app.use(ElementPlus, { locale: zhCn })

app.mount('#app')
