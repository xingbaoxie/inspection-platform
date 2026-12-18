import { describe, expect, it } from 'vitest'
import type { RouteExecutorDocumentV2 } from '@/types/routeExecutor'
import { monitorPlan } from './monitorPlan'
import { START } from './guidePoints'

const pose = { x: 0, y: 0, yaw: 0 }
const back = { id: 'back', name: '', from_id: 'b', to_id: START, auto_yaw: true, pose }
const out = { ...back, id: 'out', from_id: 'a', to_id: 'b' }
const route = { id: 'r', name: '', target_ids: ['a', 'b'], return_to_start: true }
function doc(guides = [back], returning = true): RouteExecutorDocumentV2 {
  return {
    version: 2, frame_id: 'map', active_route_id: 'r', schedules: [],
    start_pose: { name: '起点', pose },
    targets: ['b', 'a'].map(id => ({ id, name: id, pose })),
    routes: [{ ...route, id: 'unused' }, { ...route, guide_points: guides, return_to_start: returning }],
  }
}
const status = { taskProgress: 99, activeTargetId: 'b', alarmCheckpointIds: [], routeAbnormal: false }

describe('任务与实时监控路线', () => {
  it('取消后仍标出返航失败点和进入该点的路段', () => {
    const plan = monitorPlan(doc(), { ...status, executionError: '引导点 G1 · NAV_ABORTED' })!
    expect(plan.targets.map(t => t.id)).toEqual(['a', 'b'])
    expect(plan.segments.map(s => [s.from.id, s.to.id, s.state])).toEqual([
      [START, 'a', 'completed'], ['a', 'b', 'completed'],
      ['b', 'back', 'abnormal'], ['back', START, 'pending'],
    ])
  })
  it('按行驶顺序标记多个引导点，实时进度优先于上一个目标', () => {
    const patrolProgress = { executionId: 'e', completed: 1, total: 2, returning: false, guideNumber: 2 }
    const plan = monitorPlan(doc([back, out, { ...out, id: 'next' }]), { ...status, patrolProgress })!
    expect(plan.segments.map(s => s.guide)).toEqual([0, 1, 2, 0, 3, 0])
    expect(plan.segments.map(s => s.state)).toEqual(['completed', 'completed', 'active', 'pending', 'pending', 'pending'])
  })
  it('不画关闭的返航段，完成后无残留高亮', () => {
    expect(monitorPlan(doc([back], false), { ...status, taskProgress: 100 })!.segments.map(s => s.state))
      .toEqual(['completed', 'completed'])
  })
  it('兼容旧路线和巡检点告警', () => {
    const legacy = doc()
    delete legacy.routes[1].guide_points
    expect(monitorPlan(legacy, { ...status, alarmCheckpointIds: ['a'] })!.segments.map(s => s.state))
      .toEqual(['abnormal', 'active', 'pending'])
  })
})
