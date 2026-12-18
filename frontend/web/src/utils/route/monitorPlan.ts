import type { RouteExecutorDocument, RouteTarget } from '@/types/routeExecutor'
import { guidePlan, START } from './guidePoints'

export type SegmentState = 'completed' | 'pending' | 'active' | 'abnormal'
export interface PatrolProgress {
  executionId: string
  completed: number
  total: number
  returning: boolean
  guideNumber?: number | null
  guideName?: string | null
}

interface Status {
  taskProgress: number
  activeTargetId?: string | null
  alarmCheckpointIds: string[]
  routeAbnormal: boolean
  patrolProgress?: PatrolProgress
  executionError?: string | null
}

export function monitorPlan(doc: RouteExecutorDocument, status: Status) {
  const route = doc.routes.find(item => item.id === doc.active_route_id) ?? doc.routes[0]
  const byId = new Map(doc.targets.map(target => [target.id, target]))
  const targets = route?.target_ids?.length
    ? route.target_ids.map(id => byId.get(id)).filter((target): target is RouteTarget => Boolean(target))
    : doc.targets
  const start = doc.start_pose?.pose
  if (!start || !targets.length) return null
  const plan = guidePlan(
    { ...start, id: START, name: '起点' },
    targets.map(t => ({ ...t.pose, id: t.id, name: t.name })),
    !!route?.return_to_start, route?.guide_points ?? [],
  )
  const steps = plan.legs.flatMap((leg, legIndex) => [
    ...leg.points.map(point => ({ point, legIndex, guide: Number(point.mark) })),
    { point: leg.to, legIndex, guide: 0 },
  ])
  // The last checkpoint ID can remain set during return, including after cancellation.
  const failed = Number(status.executionError?.match(/引导点\s*G(\d+)\b/i)?.[1])
  const progress = status.patrolProgress
  const guide = failed || progress?.guideNumber
  let active = guide ? steps.findIndex(step => step.guide === guide) : -1
  if (active < 0 && progress) {
    active = steps.findIndex(step => !step.guide && step.legIndex === progress.completed)
    if (active < 0 && progress.completed >= targets.length) active = steps.length
  }
  if (active < 0 && status.taskProgress >= 100) active = steps.length
  if (active < 0) active = steps.findIndex(step => step.point.id === status.activeTargetId)
  if (active < 0) {
    const leg = Math.floor(Math.max(0, status.taskProgress) / 100 * targets.length)
    active = steps.findIndex(step => step.legIndex === leg)
  }
  const segments = steps.map(({ point, guide }, index) => {
    const alarm = !guide && status.alarmCheckpointIds.includes(point.id)
    const abnormal = alarm || (index === active && (status.routeAbnormal || guide === failed))
    const state: SegmentState = abnormal ? 'abnormal' : index < active ? 'completed'
      : index === active ? 'active' : 'pending'
    return { from: plan.steps[index], to: point, guide, state }
  })
  return { start, targets, segments }
}
