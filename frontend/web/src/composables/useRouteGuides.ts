import { computed, ref, shallowRef, type ShallowRef } from 'vue'
import { operationRequestId } from '@/utils/operationRequestId'
import { guidePlan, readGuides, START } from '@/utils/route/guidePoints'
import type { GuidePoint } from '@/types/routeExecutor'
import type { RouteExecutorTarget, RouteFormState } from '@/utils/routeExecutorJson'

export function useRouteGuides(form: RouteFormState, targets: ShallowRef<RouteExecutorTarget[]>,
  change: () => void, draw: () => void, show: () => void) {
  const raw = shallowRef<GuidePoint[]>([])
  const selectedId = ref('')
  const legId = ref(START)
  const plan = computed(() => guidePlan({
    id: START, name: '起点', x: form.startX, y: form.startY, yaw: form.startYaw,
  }, targets.value, form.returnToStart, raw.value, form.returnTravelMode))
  const leg = computed(() => plan.value.legs.find(l => l.to.id === legId.value) ?? plan.value.legs[plan.value.legs.length - 1])
  const selected = computed(() => plan.value.guides.find(g => g.id === selectedId.value))
  const error = computed(() => {
    if (plan.value.orphans.length) return '路线顺序已改变，请在「引导点」中删除失效路段的引导点'
    const pts = plan.value.steps
    const ids = new Set(raw.value.map(g => g.id))
    for (let i = 1; i < pts.length; i++) {
      if ((ids.has(pts[i].id) || ids.has(pts[i-1].id)) &&
          Math.hypot(pts[i].x-pts[i-1].x, pts[i].y-pts[i-1].y) < 0.001)
        return '引导点不能与相邻点重合'
    }
    return ''
  })
  function load(data?: GuidePoint[]) {
    raw.value = readGuides(data)
    if (!selected.value) selectedId.value = ''
    legId.value = selected.value?.to_id ?? START
  }
  function choose(id: string, guideId = '') {
    legId.value = id
    selectedId.value = guideId
    show()
    draw()
  }
  function commit(data: GuidePoint[], emit = true) {
    raw.value = data
    if (emit) change()
    draw()
  }
  function add(x: number, y: number) {
    if (!leg.value) return
    const id = 'guide_' + operationRequestId()
    selectedId.value = id
    legId.value = leg.value.to.id
    let n = 1
    while (raw.value.some(g => g.name === '引导点 ' + n)) n++
    commit([...raw.value, { id, from_id: leg.value.from.id, to_id: leg.value.to.id,
      name: '引导点 ' + n, auto_yaw: true, pose: { x, y, yaw: 0 } }])
    show()
  }
  function update(fields: Partial<Pick<GuidePoint, 'name' | 'travel_mode' | 'auto_yaw' | 'pose'>>, emit = true) {
    const point = selected.value
    if (point) commit(raw.value.map(g => g.id === point.id ? { ...point, ...fields } : g), emit)
  }
  function move(id: string, delta: number) {
    const points = leg.value?.points ?? []
    const from = points.findIndex(g => g.id === id)
    if (from < 0 || !points[from + delta]) return
    const data = [...plan.value.guides]
    const i = data.findIndex(g => g.id === id)
    ;[data[i], data[i + delta]] = [data[i + delta], data[i]]
    selectedId.value = id
    commit(data)
  }
  function remove(id: string) {
    if (selectedId.value === id) selectedId.value = ''
    commit(raw.value.filter(g => g.id !== id))
  }
  return { plan, leg, selected, selectedId, error, load, choose, add, update, move, remove }
}
