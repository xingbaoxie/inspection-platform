import { ref, shallowRef, watch, onUnmounted, type Ref } from 'vue'
import { ApiError } from '@/api/http'

export function readFailure(error: unknown) {
  if (error instanceof ApiError) {
    if (error.status === 403) return '无权限'
    if (error.status === 404) return '未配置'
    if (error.status === 503 && error.message.includes('未启用')) return '未启用'
  }
  return '连接中断'
}

export function useVisiblePage() {
  const visible = ref(!document.hidden)
  function update() {
    visible.value = !document.hidden
  }
  document.addEventListener('visibilitychange', update)
  onUnmounted(() => document.removeEventListener('visibilitychange', update))
  return visible
}

// Separate loops so a delayed job read never stalls heartbeats or live samples.
export function useRobotRead<T>(
  id: Ref<string>,
  interval: number,
  read: (id: string, signal: AbortSignal) => Promise<T>
) {
  const value = shallowRef<T>(),
    error = ref(''),
    updated = ref(0),
    attempt = ref(0)
  watch(
    [id, attempt],
    ([key], prev, onCleanup) => {
      if (key !== prev?.[0]) updated.value = 0
      value.value = undefined
      error.value = ''
      if (!key) return
      let stopped = false
      let timer: number
      const controller = new AbortController()
      onCleanup(() => {
        stopped = true
        controller.abort()
        window.clearTimeout(timer)
      })
      async function poll() {
        try {
          const result = await read(key, AbortSignal.any([controller.signal, AbortSignal.timeout(9000)]))
          if (stopped) return
          value.value = result
          updated.value = Date.now()
          error.value = ''
        } catch (e) {
          if (stopped) return
          value.value = undefined
          error.value = readFailure(e)
        }
        if (!stopped && interval) timer = window.setTimeout(poll, interval)
      }
      void poll()
    },
    { immediate: true }
  )
  return { value, error, updated, retry: () => attempt.value++ }
}

// Age is reported at the car. Advance it if the next response is delayed.
export function useSampleAge(updated: Ref<number>) {
  const elapsed = ref(0)
  watch(updated, (stamp, _, cleanup) => {
    elapsed.value = 0
    if (!stamp) return
    const timer = window.setInterval(() => {
      elapsed.value = Date.now() - stamp
    }, 1250)
    cleanup(() => window.clearInterval(timer))
  })
  return elapsed
}
