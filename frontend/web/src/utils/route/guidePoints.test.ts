import { describe, expect, it } from 'vitest'
import { guidePlan, readGuides, START } from './guidePoints'

const start = { id: START, name: '起点', x: 0, y: 0, yaw: 0 }
const end = { ...start, id: 'p', x: 1, y: 1 }
const turn = { id: 'back', name: '返航', from_id: 'p', to_id: START, auto_yaw: true, pose: { x: 1, y: 0, yaw: 0 } }
const out = { ...turn, id: 'out', from_id: START, to_id: 'p', pose: { x: 0, y: 1, yaw: 1 }, auto_yaw: false }

describe('引导点路段', () => {
  it('兼容没有引导点的路线', () => {
    expect(guidePlan(start, [end], true, readGuides(undefined)).steps).toEqual([start, end, start])
  })
  it('按行驶顺序编号，自动朝向下一个引导点或终点，手动方向保持不变', () => {
    const mid = { ...turn, id: 'turn', pose: { x: 1, y: 0.5, yaw: 0 } }
    const plan = guidePlan(start, [end], true, readGuides([mid, turn, out]))
    expect(plan.steps.map(p => p.id)).toEqual([START, 'out', 'p', 'turn', 'back', START])
    expect(plan.guides.map(p => p.pose.yaw)).toEqual([1, -Math.PI / 2, Math.PI])
    expect(plan.legs[1].points.map(p => p.mark)).toEqual(['2', '3'])
    expect(turn.pose.yaw).toBe(0)
  })
  it('关闭返航或更换相邻点后保留待处理引导点，不套用到其他路段', () => {
    expect(guidePlan(start, [end], false, [turn]).orphans).toEqual([turn])
    const plan = guidePlan(start, [end, { ...end, id: 'q' }], true, [turn])
    expect(plan.orphans).toEqual([turn])
    expect(plan.steps.map(p => p.id)).toEqual([START, 'p', 'q', START])
  })
  it('行驶模式属于入段，返航独立于出发，关闭返航不追加固定段', () => {
    const guide = { ...turn, travel_mode: 'fixed' as const }
    const plan = guidePlan(start, [end], true, [guide], 'fixed')
    expect(plan.steps.map(p => p.travelMode)).toEqual([undefined, undefined, 'fixed', 'fixed'])
    expect(guidePlan(start, [end], false, [], 'fixed').steps).toEqual([start, end])
  })
  it('拒绝重复引导点 ID 和无效坐标', () => {
    expect(() => readGuides([turn, turn])).toThrow()
    expect(() => readGuides([{ ...turn, pose: { ...turn.pose, x: NaN } }])).toThrow()
  })
})
