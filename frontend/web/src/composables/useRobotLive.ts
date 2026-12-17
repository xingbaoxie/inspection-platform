import { ref, shallowRef, watch, type Ref } from 'vue'
import { http } from '@/api/http'
import type { RouteMapSnapshot } from '@/types/routeExecutor'

export interface LiveState {
  scan: [number, number][]
  navigation?: { gridSha256: string; lifecycle: Record<string, string>; amclStamp: number | null; localizationIssue?: string }
  revision: string
  stamp: number | null
  snapshot?: RouteMapSnapshot
  pose: { x: number; y: number; yaw: number; ageSec: number } | null
  health: {
    topics: Record<string, { ageMs: number; sourceStampNs: number }>
    battery?: { ageMs: number; millivolts: number }
    drivers?: { role: string; pid: number; parentPid: number; launchPid?: number; launch?: string }[]
    launches?: { mode: string; pid: number }[]
  }
}

export function useRobotLive(robotId: Ref<string>) {
  const state = shallowRef<LiveState>()
  const snapshot = shallowRef<RouteMapSnapshot>()
  const unavailable = ref(false)
  watch(robotId, (id, _, onCleanup) => {
    let active = true
    let timer: number
    let revision = ''
    state.value = undefined
    snapshot.value = undefined
    unavailable.value = false
    if (!id) return
    async function poll() {
      try {
        const result = await http.get<LiveState>(`/robots/${encodeURIComponent(id)}/live?known=${revision}`)
        if (!active) return
        if (result.revision !== revision) snapshot.value = result.snapshot
        revision = result.revision
        state.value = result
        unavailable.value = false
      } catch {
        if (active) {
          revision = ''
          snapshot.value = undefined
          state.value = undefined
          unavailable.value = true
        }
      } finally {
        if (active) timer = window.setTimeout(poll, 1000)
      }
    }
    void poll()
    onCleanup(() => { active = false; window.clearTimeout(timer) })
  }, { immediate: true })
  return { state, snapshot, unavailable }
}
