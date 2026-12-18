import type { GuidePoint, Pose2D, TravelMode } from '@/types/routeExecutor'

type Endpoint = { travelMode?: TravelMode; id: string; name: string; x: number; y: number; yaw: number }
export const START = 'start_pose'

/** Anchor each leg by both endpoint IDs. A changed itinerary must not silently relocate a guide. */
export function guidePlan(start: Endpoint, targets: Endpoint[], returnToStart: boolean, input: GuidePoint[], returnMode?: TravelMode) {
  const ends = [start, ...targets]
  if (returnToStart && targets.length) ends.push({ ...start, travelMode: returnMode })
  const ordered: GuidePoint[] = []
  const used = new Set<string>()
  const steps: Endpoint[] = [start]
  const legs = ends.slice(1).map((to, index) => {
    const from = ends[index]
    const guides = input.filter(g => g.from_id === from.id && g.to_id === to.id)
    const points = guides.map((g, j) => {
      const next = guides[j + 1]?.pose ?? to
      const pose: Pose2D = { ...g.pose }
      if (g.auto_yaw) pose.yaw = Math.atan2(next.y - pose.y, next.x - pose.x)
      // Keep sub-milliradian noise out of the Java/Python revision hash.
      if (Math.abs(pose.yaw) < 0.001) pose.yaw = 0
      ordered.push({ ...g, pose })
      used.add(g.id)
      const mark = String(ordered.length)
      const point = { ...pose, travelMode: g.travel_mode, id: g.id, name: g.name || '引导点 ' + mark }
      steps.push(point)
      return { ...point, mark }
    })
    steps.push(to)
    return { from, to, points, label: (to.id === START ? '返航 · ' : '') + from.name + ' → ' + to.name }
  })
  const orphans = input.filter(g => !used.has(g.id))
  return { legs, steps, guides: [...ordered, ...orphans], orphans }
}

export function readGuides(input: GuidePoint[] | undefined) {
  if (input === undefined) return []
  const ids = new Set<string>()
  if (!Array.isArray(input)) throw new Error('引导点列表格式错误')
  return input.map((g, i) => {
    if (!g?.id || ids.has(g.id) || !g.from_id || !g.to_id || typeof g.name !== 'string' ||
        typeof g.auto_yaw !== 'boolean' || ![g.pose?.x, g.pose?.y, g.pose?.yaw].every(Number.isFinite))
      throw new Error('引导点 G' + (i + 1) + ' 数据不完整或 ID 重复')
    ids.add(g.id)
    return { ...g, pose: { ...g.pose } }
  })
}
