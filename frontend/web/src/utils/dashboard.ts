import type { DetectionRun, InspectionTask, TaskStatus } from '@/types'
import type { PageResult } from '@/types/pagination'

const date = new Intl.DateTimeFormat('sv-SE', { timeZone: 'Asia/Shanghai' })
export function dayKey(value: string | number) {
  const time = new Date(value)
  return Number.isFinite(time.getTime()) ? date.format(time) : ''
}

export function weekDays(now: number) {
  return Array.from({ length: 7 }, (_, i) => dayKey(now - (6 - i) * 86400000))
}

// Both endpoints return newest first. Stop at the first page crossing the date boundary.
export async function readWeek<T extends { createdAt?: string }>(
  load: (page: number) => Promise<PageResult<T>>,
  firstDay: string
) {
  const rows: T[] = []
  for (let page = 0; ; page++) {
    const { items, hasMore } = await load(page)
    for (const item of items) {
      const key = dayKey(item.createdAt ?? '')
      if (!key) continue
      if (key < firstDay) return rows
      rows.push(item)
    }
    if (!hasMore || !items.length) return rows
  }
}

export const failedStates: TaskStatus[] = ['FAILED', 'ESTOPPED', 'START_FAILED', 'DISCONNECTED']
export function taskSummary(tasks: InspectionTask[], days: string[]) {
  const counts = days.map((day) => tasks.filter((t) => dayKey(t.createdAt) === day).length)
  const today = tasks.filter((t) => dayKey(t.createdAt) === days[6])
  const completed = today.filter((t) => t.status === 'COMPLETED').length
  return {
    counts,
    today,
    completed,
    rate: today.length ? Math.round((100 * completed) / today.length) + '%' : '—',
  }
}

export function detectionSummary(runs: DetectionRun[]) {
  const counts = { clear: 0, alarm: 0, failed: 0, pending: 0 }
  for (const run of runs) {
    if (run.status === 'FAILED') counts.failed++
    else if (run.status !== 'SUCCEEDED') counts.pending++
    else if (run.alarmCount > 0) counts.alarm++
    else counts.clear++
  }
  return counts
}
