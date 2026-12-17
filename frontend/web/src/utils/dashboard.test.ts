import { describe, expect, it } from 'vitest'
import { dayKey, detectionSummary, readWeek, taskSummary, weekDays } from './dashboard'
import type { DetectionRun, InspectionTask } from '@/types'

describe('dashboard', () => {
  const days = weekDays(Date.parse('2026-12-14T16:01:00Z'))
  it('uses Shanghai midnight and excludes older tasks from today', () => {
    expect(days[0]).toBe('2026-12-09')
    expect(dayKey('2026-12-14T16:00:00Z')).toBe('2026-12-15')
    const rows = [
      { createdAt: '2026-12-14T15:59:59Z', status: 'COMPLETED' },
      { createdAt: '2026-12-14T16:00:00Z', status: 'CREATED' },
    ] as InspectionTask[]
    expect(taskSummary(rows, days)).toMatchObject({ completed: 0, rate: '0%', counts: [0, 0, 0, 0, 0, 1, 1] })
    expect(taskSummary([], days).rate).toBe('—')
  })
  it('reads all relevant pages and stops at the previous week', async () => {
    const times = ['2026-12-15', '2026-12-09', '2026-12-08', '2026-12-07']
    const rows = await readWeek(
      async (page) => ({
        items: [{ createdAt: times[page] }],
        hasMore: page < 3,
        page,
        size: 1,
        total: 4,
      }),
      days[0]!
    )
    expect(rows).toHaveLength(2)
  })
  it('does not count failed or unfinished detections as clear', () => {
    expect(
      detectionSummary([
        { status: 'SUCCEEDED', alarmCount: 0 },
        { status: 'SUCCEEDED', alarmCount: 3 },
        { status: 'FAILED' },
        { status: 'ALARM_PENDING' },
        { status: 'RUNNING' },
      ] as DetectionRun[])
    ).toEqual({ clear: 1, alarm: 1, failed: 1, pending: 2 })
  })
})
