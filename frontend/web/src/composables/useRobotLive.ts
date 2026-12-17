import { ref, shallowRef, watch, type Ref } from 'vue'
import { readFailure } from './useRobotRead'
import { http } from '@/api/http'
import type { RouteMapSnapshot } from '@/types/routeExecutor'

export interface LiveState {
  scan: [number, number][]
  navigation?: {
    gridSha256: string
    lifecycle: Record<string, string>
    amclStamp: number | null
    localizationIssue?: string
  }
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
  const updated = ref(0),
    error = ref(''),
    attempt = ref(0)
  watch(
    [robotId, attempt],
    ([id], previous, onCleanup) => {
      const controller = new AbortController()
      if (previous?.[0] !== id) updated.value = 0
      error.value = ''
      let active = true
      let timer: number
      let revision = ''
      state.value = undefined
      snapshot.value = undefined
      unavailable.value = false
      if (!id) return
      async function poll() {
        try {
          const result = await http.get<LiveState>(`/robots/${encodeURIComponent(id)}/live?known=${revision}`, {
            signal: AbortSignal.any([controller.signal, AbortSignal.timeout(6000)]),
          })
          if (!active) return
          if (result.revision !== revision) snapshot.value = result.snapshot
          revision = result.revision
          updated.value = Date.now()
          error.value = ''
          state.value = result
          unavailable.value = false
        } catch (e) {
          if (active) {
            revision = ''
            snapshot.value = undefined
            state.value = undefined
            error.value = readFailure(e)
            unavailable.value = true
          }
        } finally {
          if (active) timer = window.setTimeout(poll, 1000)
        }
      }
      void poll()
      onCleanup(() => {
        active = false
        controller.abort()
        window.clearTimeout(timer)
      })
    },
    { immediate: true }
  )
  return { state, snapshot, unavailable, updated, error, retry: () => attempt.value++ }
}
