import { ref, watch, type Ref } from 'vue'
import { http } from '@/api/http'
import type { TaskExecution } from '@/types'
import type { PatrolProgress } from '@/utils/route/monitorPlan'

export function usePatrolProgress(execution: Ref<TaskExecution | undefined>, allowed: () => boolean) {
  const progress = ref<PatrolProgress>()
  watch([allowed, () => execution.value?.status, () => execution.value?.executionId], (_, __, cleanup) => {
    progress.value = undefined
    const item = execution.value
    if (item?.status !== 'RUNNING' || !allowed()) return
    const controller = new AbortController()
    let timer: number | undefined
    cleanup(() => { controller.abort(); window.clearTimeout(timer) })
    async function poll(robotId: string, executionId: string) {
      const result = await http.get<{ patrolProgress?: PatrolProgress }>(
        `/robots/${encodeURIComponent(robotId)}/operations?active=true`, { signal: controller.signal },
      ).catch(() => null)
      if (controller.signal.aborted) return
      progress.value = result?.patrolProgress?.executionId === executionId ? result.patrolProgress : undefined
      timer = window.setTimeout(() => poll(robotId, executionId), 2000)
    }
    void poll(item.robotId, item.executionId)
  }, { immediate: true })
  return progress
}
