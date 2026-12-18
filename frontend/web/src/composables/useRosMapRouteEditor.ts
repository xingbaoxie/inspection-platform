import { useRouteGuides } from './useRouteGuides'
import { START } from '@/utils/route/guidePoints'
import { computed, onMounted, onUnmounted, reactive, ref, shallowRef, triggerRef, watch, type Ref } from 'vue'
import type { RobotCalibration, RobotPose, RouteRobotOverlay } from '@/composables/useRouteRobotOverlay'
import type { EditableKeepoutZone, EditorMode, MapAssetIdentity, RouteExecutorDocument, RosMapState } from '@/types/routeExecutor'
import {
  createDefaultMapState,
  mapToPixel,
  parsePgm,
  parseYaml,
  pixelToMap,
  rebuildMapBitmap,
  rosMapImageFileName,
  round3,
} from '@/utils/rosMap'
import {
  buildRouteJson,
  createDefaultRouteForm,
  loadRouteJson,
  type RouteExecutorTarget,
  type RouteFormState,
} from '@/utils/routeExecutorJson'
import { parseRouteDocument } from '@/utils/route/parseRouteDocument'
import {
  applyRouteSafety,
  calculateRouteSafety,
  classifyFootprint,
  classifyMapCoordinate,
  describeMapClass,
  transformFootprint,
  validateAnnotationExport,
  type MapClass,
  type RouteSafetyPoint,
} from '@/utils/route/routeSafety'

type YawTarget = { kind: 'start'; id: null } | { kind: 'target'; id: string }
type ScreenPoint = { x: number; y: number }
type PointHit = { kind: 'start' } | { kind: 'target'; id: string } | { kind: 'zonePoint'; id: string; index: number }
type DragState =
  | { type: 'pan'; startX: number; startY: number; ox: number; oy: number }
  | { type: 'start' }
  | { type: 'target'; id: string }
  | { type: 'guide'; moved: boolean }
  | { type: 'zonePoint'; id: string; index: number }
  | { type: 'yaw'; hit: YawTarget; moved: boolean }
  | { type: 'calibration-move'; dx: number; dy: number }
  | { type: 'calibration-turn'; offset: number }

function drawRouteArrow(ctx: CanvasRenderingContext2D, from: ScreenPoint, to: ScreenPoint, color: string) {
  const dx = to.x - from.x
  const dy = to.y - from.y
  const length = Math.hypot(dx, dy)
  // Leave room for both markers when zoomed out. Offset long, overlapping return legs.
  if (length < 34) return
  const size = Math.min(5.5, (length - 26) / 2)
  const t = length >= 80 ? 0.6 : 0.5
  ctx.save()
  ctx.translate(from.x + dx * t, from.y + dy * t)
  ctx.rotate(Math.atan2(dy, dx))
  ctx.beginPath()
  ctx.moveTo(size, 0)
  ctx.lineTo(-size, -size * 0.82)
  ctx.lineTo(-size * 0.48, 0)
  ctx.lineTo(-size, size * 0.82)
  ctx.closePath()
  ctx.lineJoin = 'round'
  ctx.strokeStyle = '#fff'
  ctx.lineWidth = 2
  ctx.stroke()
  ctx.fillStyle = color
  ctx.fill()
  ctx.restore()
}

export function calculateAspectFitView(
  containerWidth: number,
  containerHeight: number,
  mapWidth: number,
  mapHeight: number,
) {
  const scale = Math.max(0.05, Math.min(containerWidth / mapWidth, containerHeight / mapHeight) * 0.96)
  return {
    scale,
    offsetX: (containerWidth - mapWidth * scale) / 2,
    offsetY: (containerHeight - mapHeight * scale) / 2,
  }
}

export function calculateAspectFillView(
  containerWidth: number,
  containerHeight: number,
  mapWidth: number,
  mapHeight: number,
) {
  const scale = Math.max(0.05, Math.max(containerWidth / mapWidth, containerHeight / mapHeight))
  return {
    scale,
    offsetX: (containerWidth - mapWidth * scale) / 2,
    offsetY: (containerHeight - mapHeight * scale) / 2,
  }
}

export function useRosMapRouteEditor(
  canvasRef: Ref<HTMLCanvasElement | null>,
  wrapRef: Ref<HTMLElement | null>,
  options?: {
    initialJson?: () => RouteExecutorDocument | null | undefined
    defaultRouteId?: string
    defaultRouteName?: string
    onSelectPoint?: (kind: 'start' | 'target' | 'guide') => void
    onChange?: (doc: RouteExecutorDocument) => void
    navigating?: () => boolean
    rosorinBase?: () => boolean
    liveOverlay?: () => RouteRobotOverlay | undefined
    calibration?: () => RobotCalibration | undefined
    onPreviewPose?: (pose: RobotPose) => void
  },
) {
  const map = reactive<RosMapState>(createDefaultMapState())
  const view = reactive({ scaleX: 1, scaleY: 1, offsetX: 0, offsetY: 0 })
  const mode = ref<EditorMode>('select')
  const targets = shallowRef<RouteExecutorTarget[]>([])
  const keepoutZones = shallowRef<EditableKeepoutZone[]>([])
  const activeZoneId = ref<string | null>(null)
  const selectedTargetId = ref<string | null>(null)
  const yawTarget = ref<YawTarget>({ kind: 'start', id: null })
  const yawPreview = ref<{ x: number; y: number } | null>(null)
  const hoverPixel = ref<{ x: number; y: number } | null>(null)
  const drag = ref<DragState | null>(null)
  const nextTargetNo = ref(1)
  const sourceTemplate = shallowRef<RouteExecutorDocument | null>(null)
  const mapIdentity = shallowRef<MapAssetIdentity>({ yaml: '', image: '', resolution: 0, origin: [0, 0, 0], width: 0, height: 0, image_sha256: '' })
  const form = reactive<RouteFormState>(createDefaultRouteForm(options?.defaultRouteId, options?.defaultRouteName))
  // (0, 0) 也可以是有效起点，不能用坐标值判断是否已标注。
  const startPlaced = ref(false)
  const startHint = computed(() => map.pixels && !startPlaced.value ? '请先在地图上设置路线起点' : '')
  const activeRouteIdSynced = ref(true)
  const cursorInfo = ref('map: -, -')
  const mapInfo = ref('等待加载地图')
  const showFootprint = ref(false)
  const showFootprintPadding = ref(false)

  const mapBitmapCanvas = document.createElement('canvas')
  let mapBitmapCtx = mapBitmapCanvas.getContext('2d')
  let wrapResizeObserver: ResizeObserver | null = null

  const guides = useRouteGuides(form, targets, emitChange, draw, () => {
    selectedTargetId.value = null
    options?.onSelectPoint?.('guide')
  })
  const jsonPreview = computed<string>(() => JSON.stringify(exportDocument() as unknown, null, 2))
  const isLegacyDraft = computed(() => sourceTemplate.value?.version === 2)

  function currentRoutePoints(): RouteSafetyPoint[] {
    const points: RouteSafetyPoint[] = [{ id: 'start_pose', label: '起点', x: form.startX, y: form.startY, yaw: form.startYaw }]
    targets.value.forEach((target, index) => {
      points.push({ id: target.id, label: `#${index + 1} ${target.name || target.id}`, x: target.x, y: target.y, yaw: target.yaw })
    })
    guides.plan.value.guides.forEach((g, i) => {
      points.push({ id: g.id, label: '引导点 G' + (i+1), ...g.pose })
    })
    return points
  }

  const rosorinBase = computed(() => options?.rosorinBase?.() ?? false)
  const annotationProblems = computed(() => {
    const issues = validateAnnotationExport(map, mapIdentity.value.image_sha256, keepoutZones.value, currentRoutePoints(), rosorinBase.value)
    if (issues.length || !map.pixels || !(map.resolution > 0)) return issues
    const steps = guides.plan.value.steps
    for (let i = 1; i < steps.length; i++) {
      const a = steps[i - 1], b = steps[i]
      if (b.travelMode !== 'fixed') continue
      const dx = b.x - a.x, dy = b.y - a.y, length = Math.hypot(dx, dy)
      const count = Math.ceil(length / (map.resolution / 2))
      const label = a.name + ' → ' + b.name
      if (!(length >= 0.12 && length <= 100) || count > 10000)
        return [label + ' 固定段长度应在 0.12～100 米之间']
      for (let j = 0; j <= count; j++) {
        const pose = { x: a.x + dx * j / count, y: a.y + dy * j / count, yaw: Math.atan2(dy, dx) }
        const kind = classifyFootprint(map, keepoutZones.value, pose, true)
        if (kind !== 'free') return [label + ' 固定段经过' + describeMapClass(kind) + '，请调整连线或更新地图']
      }
    }
    return issues
  })
  const routeSafety = computed(() => calculateRouteSafety(map, keepoutZones.value, currentRoutePoints(), rosorinBase.value))

  const targetStatus = computed(() => {
    if (startHint.value) return { text: startHint.value, kind: 'normal' as const }
    if (guides.error.value) return { text: guides.error.value, kind: 'error' as const }
    if (annotationProblems.value.length) {
      return {
        text: `保存与导出已阻止：${annotationProblems.value.join('；')}`,
        kind: 'error' as const,
      }
    }
    const label = guides.selected.value?.name || getPointLabel(getSelectedYawHit())
    if (targets.value.length) {
      return {
        text: `共 ${targets.value.length} 个巡检点，${guides.plan.value.guides.length} 个引导点。当前方向点：${label}。`,
        kind: 'normal' as const,
      }
    }
    return { text: `还没有巡检点。当前方向点：${label}。`, kind: 'normal' as const }
  })

  const zoneStatus = computed(() => keepoutZones.value.length
    ? `共 ${keepoutZones.value.length} 个禁行区，当前 ${activeZoneId.value || '无'}。`
    : '无禁行区。选择“禁行区”模式后点击地图追加 polygon 顶点。')

  function getSelectedYawHit(): YawTarget {
    if (!yawTarget.value || yawTarget.value.kind === 'start') return { kind: 'start', id: null }
    const target = targets.value.find((item) => item.id === yawTarget.value.id)
    return target ? { kind: 'target', id: target.id } : { kind: 'start', id: null }
  }

  function getPointLabel(hit: YawTarget): string {
    if (!hit || hit.kind === 'start') return '起点'
    const index = targets.value.findIndex((item) => item.id === hit.id)
    return index >= 0 ? `#${index + 1} ${targets.value[index].name}` : '巡检点'
  }

  function viewUiScale() {
    return Math.min(view.scaleX, view.scaleY)
  }

  function canvasToPixel(clientX: number, clientY: number) {
    const canvas = canvasRef.value
    if (!canvas) return { x: 0, y: 0 }
    const rect = canvas.getBoundingClientRect()
    const x = (clientX - rect.left - view.offsetX) / view.scaleX
    const y = (clientY - rect.top - view.offsetY) / view.scaleY
    return { x, y }
  }

  function getCtx() {
    return canvasRef.value?.getContext('2d') ?? null
  }

  let mapInfoDirty = true

  function updateMapInfoText() {
    if (!mapInfoDirty) return
    mapInfoDirty = false
    if (!map.width) {
      mapInfo.value = map.yamlName
        ? `${map.yamlName} 已加载（image: ${map.image}），请继续选择对应的 PGM 文件`
        : '请选择或拖入 .yaml 和 .pgm 地图文件'
      return
    }
    const wMeters = (map.width * map.resolution).toFixed(2)
    const hMeters = (map.height * map.resolution).toFixed(2)
    const minX = map.origin[0]
    const maxX = map.origin[0] + map.width * map.resolution
    const minY = map.origin[1]
    const maxY = map.origin[1] + map.height * map.resolution
    const files = [map.yamlName, map.pgmName || map.image].filter(Boolean).join(' + ')
    mapInfo.value = `${files} | ${map.width}x${map.height}px | ${wMeters}m x ${hMeters}m | origin=[${map.origin.join(', ')}] | res=${map.resolution} | x=${minX.toFixed(2)}..${maxX.toFixed(2)}, y=${minY.toFixed(2)}..${maxY.toFixed(2)}`
  }

  function mapPixelToScreen(px: number, py: number) {
    return {
      x: view.offsetX + px * view.scaleX,
      y: view.offsetY + py * view.scaleY,
    }
  }

  function drawArrowAtMapPixel(ctx: CanvasRenderingContext2D, px: number, py: number, yaw: number, color: string) {
    const start = mapPixelToScreen(px, py)
    const tipPx = px + Math.cos(-yaw) * (24 / view.scaleX)
    const tipPy = py + Math.sin(-yaw) * (24 / view.scaleY)
    const tip = mapPixelToScreen(tipPx, tipPy)
    const wingPx = px + Math.cos(-yaw) * (17 / view.scaleX) - Math.sin(-yaw) * (5 / view.scaleY)
    const wingPy = py + Math.sin(-yaw) * (17 / view.scaleY) + Math.cos(-yaw) * (5 / view.scaleX)
    const wingLeft = mapPixelToScreen(wingPx, wingPy)
    const wingPx2 = px + Math.cos(-yaw) * (17 / view.scaleX) + Math.sin(-yaw) * (5 / view.scaleY)
    const wingPy2 = py + Math.sin(-yaw) * (17 / view.scaleY) - Math.cos(-yaw) * (5 / view.scaleX)
    const wingRight = mapPixelToScreen(wingPx2, wingPy2)

    ctx.strokeStyle = color
    ctx.fillStyle = color
    ctx.lineWidth = 2
    ctx.beginPath()
    ctx.moveTo(start.x + (tip.x - start.x) * 0.42, start.y + (tip.y - start.y) * 0.42)
    ctx.lineTo(tip.x, tip.y)
    ctx.stroke()
    ctx.beginPath()
    ctx.moveTo(tip.x, tip.y)
    ctx.lineTo(wingLeft.x, wingLeft.y)
    ctx.lineTo(wingRight.x, wingRight.y)
    ctx.closePath()
    ctx.fill()
  }

  function colorWithAlpha(hex: string, alpha: number) {
    const value = Number.parseInt(hex.slice(1), 16)
    return `rgba(${(value >> 16) & 255}, ${(value >> 8) & 255}, ${value & 255}, ${alpha})`
  }

  function drawFootprint(ctx: CanvasRenderingContext2D, pose: { x: number; y: number; yaw: number }, color: string, alpha = 0.16): MapClass {
    const status = classifyFootprint(map, keepoutZones.value, pose, rosorinBase.value)
    const blocked = status === 'outside' || status === 'occupied' || status === 'keepout'
    const baseColor = blocked ? '#b42318' : status === 'unknown' ? '#b54708' : color
    const path = (points: Array<{ x: number; y: number }>) => {
      const screenPoints = points.map((point) => {
        const pixel = mapToPixel(map, point.x, point.y)
        return mapPixelToScreen(pixel.x, pixel.y)
      })
      ctx.beginPath()
      ctx.moveTo(screenPoints[0].x, screenPoints[0].y)
      for (let index = 1; index < screenPoints.length; index += 1) {
        ctx.lineTo(screenPoints[index].x, screenPoints[index].y)
      }
      ctx.closePath()
    }
    if (showFootprintPadding.value) {
      path(transformFootprint(pose, true, rosorinBase.value))
      ctx.fillStyle = colorWithAlpha(baseColor, alpha * 0.45)
      ctx.strokeStyle = colorWithAlpha(baseColor, 0.72)
      ctx.lineWidth = 1.2
      ctx.fill()
      ctx.stroke()
    }
    if (showFootprint.value || drag.value?.type === 'target' || drag.value?.type === 'start' || alpha === 0.1) {
      path(transformFootprint(pose, false, rosorinBase.value))
      ctx.fillStyle = colorWithAlpha(baseColor, alpha)
      ctx.strokeStyle = baseColor
      ctx.lineWidth = 1.4
      ctx.fill()
      ctx.stroke()
    }
    return status
  }

  function drawKeepoutZones(ctx: CanvasRenderingContext2D) {
    for (const zone of keepoutZones.value) {
      if (!zone.polygon.length) continue
      const points = zone.polygon.map((point) => {
        const pixel = mapToPixel(map, point.x, point.y)
        return mapPixelToScreen(pixel.x, pixel.y)
      })
      ctx.beginPath()
      ctx.moveTo(points[0].x, points[0].y)
      for (let index = 1; index < points.length; index += 1) ctx.lineTo(points[index].x, points[index].y)
      if (points.length >= 3) ctx.closePath()
      const active = zone.id === activeZoneId.value
      ctx.fillStyle = zone.enabled ? 'rgba(180, 35, 24, 0.22)' : 'rgba(102, 112, 133, 0.16)'
      ctx.strokeStyle = active ? '#b42318' : zone.enabled ? '#d92d20' : '#667085'
      ctx.lineWidth = active ? 3 : 2
      if (points.length >= 3) ctx.fill()
      ctx.stroke()
      points.forEach((point, index) => {
        ctx.fillStyle = active ? '#b42318' : '#d92d20'
        ctx.beginPath()
        ctx.arc(point.x, point.y, 4, 0, Math.PI * 2)
        ctx.fill()
        ctx.fillStyle = '#111827'
        ctx.font = '11px Microsoft YaHei, sans-serif'
        ctx.fillText(String(index + 1), point.x + 5, point.y - 5)
      })
      ctx.fillStyle = '#111827'
      ctx.font = '700 12px Microsoft YaHei, sans-serif'
      ctx.fillText(zone.name || zone.id, points[0].x + 10, points[0].y + 14)
    }
  }

  function drawMapOverlays(ctx: CanvasRenderingContext2D) {
    const allPoints = [
      { kind: 'start' as const, x: form.startX, y: form.startY, yaw: form.startYaw },
      ...targets.value.map((target, index) => ({ kind: 'target' as const, order: index + 1, ...target })),
    ]

    drawKeepoutZones(ctx)

    const overlay = options?.liveOverlay?.()
    const strokePath = (path: [number, number][], color: string) => {
      ctx.save()
      ctx.beginPath()
      path.forEach(([x, y], i) => {
        const pixel = mapToPixel(map, x, y)
        const pt = mapPixelToScreen(pixel.x, pixel.y)
        if (i === 0) ctx.moveTo(pt.x, pt.y)
        else ctx.lineTo(pt.x, pt.y)
      })
      ctx.lineJoin = 'round'
      ctx.lineWidth = 5
      ctx.strokeStyle = 'rgba(255,255,255,.8)'
      ctx.stroke()
      ctx.lineWidth = 3
      ctx.strokeStyle = color
      ctx.stroke()
      ctx.restore()
    }

    if (options?.navigating?.()) {
      const run = overlay?.execution
      if (!run) return
      if (run.plan) strokePath(run.plan, '#2563eb')
      const pixel = mapToPixel(map, ...run.target)
      const target = mapPixelToScreen(pixel.x, pixel.y)
      ctx.fillStyle = '#2563eb'
      ctx.strokeStyle = '#fff'
      ctx.lineWidth = 2
      ctx.beginPath()
      ctx.arc(target.x, target.y, 8, 0, Math.PI * 2)
      ctx.fill()
      ctx.stroke()
      return
    }

    if (overlay?.preview) {
      for (const segment of overlay.preview.segments) strokePath(segment, '#6946d1')
    } else if (startPlaced.value && targets.value.length > 0) {
      for (const leg of guides.plan.value.legs) {
        const returning = leg.to.id === START
        const selected = mode.value === 'guide' && !guides.selected.value && leg === guides.leg.value
        const steps = [leg.from, ...leg.points, leg.to]
        const points = steps.map(screenPoint)
        ctx.save()
        ctx.lineWidth = returning ? (selected ? 2 : 1.5) : (selected ? 3 : 2)
        for (let i = 1; i < points.length; i++) {
          const color = steps[i].travelMode === 'fixed' ? '#e17609' : returning ? '#008879' : '#2563eb'
          ctx.strokeStyle = color
          ctx.setLineDash(returning ? [6, 4] : [])
          ctx.beginPath()
          ctx.moveTo(points[i-1].x, points[i-1].y)
          ctx.lineTo(points[i].x, points[i].y)
          ctx.stroke()
          ctx.setLineDash([])
          drawRouteArrow(ctx, points[i-1], points[i], color)
        }
        ctx.restore()
      }
    }

    guides.plan.value.guides.forEach((guide, i) => {
      const pixel = mapToPixel(map, guide.pose.x, guide.pose.y)
      const pt = mapPixelToScreen(pixel.x, pixel.y)
      const chosen = guide.id === guides.selectedId.value && !options?.navigating?.()
      const safe = routeSafety.value.pointSafety[guide.id]?.validation_status !== 'unsafe'
      const color = safe ? '#00796b' : '#ba3029'
      if (chosen) {
        drawFootprint(ctx, guide.pose, color)
        if (!guide.auto_yaw || mode.value === 'yaw' || overlay?.preview) {
          drawArrowAtMapPixel(ctx, pixel.x, pixel.y, guide.pose.yaw - map.origin[2], color)
        }
      }
      const label = String(i + 1)
      const radius = (label.length > 1 ? 12 : 10) + (chosen ? 1 : 0)
      ctx.save()
      ctx.translate(pt.x, pt.y)
      ctx.lineJoin = 'round'
      ctx.beginPath()
      ctx.moveTo(0, -radius)
      ctx.lineTo(radius, 0)
      ctx.lineTo(0, radius)
      ctx.lineTo(-radius, 0)
      ctx.closePath()
      if (chosen) {
        ctx.strokeStyle = color
        ctx.lineWidth = 5
        ctx.stroke()
      }
      ctx.fillStyle = color
      ctx.fill()
      ctx.strokeStyle = '#fff'
      ctx.lineWidth = 2
      ctx.stroke()
      ctx.textAlign = 'center'
      ctx.textBaseline = 'middle'
      ctx.fillStyle = '#fff'
      ctx.font = '700 10px sans-serif'
      ctx.fillText(label, 0, 0.5, radius)
      ctx.restore()
    })

    for (const point of allPoints) {
      if (point.kind === 'start' && !startPlaced.value) continue
      const pixel = mapToPixel(map, point.x, point.y)
      const screen = mapPixelToScreen(pixel.x, pixel.y)
      const isStart = point.kind === 'start'
      const highlighted = mode.value !== 'guide' && !guides.selected.value &&
        (isStart ? yawTarget.value.kind === 'start' : selectedTargetId.value === point.id)
      const footprintKind = highlighted
        ? drawFootprint(ctx, point, isStart ? '#0f766e' : '#2563eb')
        : classifyFootprint(map, keepoutZones.value, point, rosorinBase.value)
      const blocked = footprintKind === 'outside' || footprintKind === 'occupied' || footprintKind === 'keepout'
      const unknown = footprintKind === 'unknown'
      const color = blocked ? '#b42318' : unknown ? '#b54708' : isStart ? '#0f766e' : '#2563eb'
      const radius = (isStart ? 8 : 7) + (highlighted ? 2 : 0)
      if (isStart && highlighted) {
        ctx.beginPath()
        ctx.arc(screen.x, screen.y, radius + 3, 0, Math.PI * 2)
        ctx.fillStyle = '#fff'
        ctx.fill()
        ctx.strokeStyle = color
        ctx.lineWidth = 2
        ctx.stroke()
      }
      ctx.fillStyle = highlighted && !blocked && !unknown ? (isStart ? '#115e59' : '#1e40af') : color
      ctx.strokeStyle = '#ffffff'
      ctx.lineWidth = 2.5
      ctx.beginPath()
      ctx.arc(screen.x, screen.y, radius, 0, Math.PI * 2)
      ctx.fill()
      ctx.stroke()
      if (highlighted) drawArrowAtMapPixel(ctx, pixel.x, pixel.y, point.yaw - map.origin[2], color)
      ctx.save()
      ctx.fillStyle = '#ffffff'
      ctx.font = '700 10px Microsoft YaHei, sans-serif'
      ctx.textAlign = 'center'
      ctx.textBaseline = 'middle'
      ctx.fillText('order' in point ? String(point.order) : 'S', screen.x, screen.y)
      ctx.restore()
    }

    if ((mode.value === 'start' || mode.value === 'target') && hoverPixel.value && !drag.value) {
      const position = pixelToMap(map, hoverPixel.value.x, hoverPixel.value.y)
      drawFootprint(ctx, { x: position.x, y: position.y, yaw: mode.value === 'start' ? form.startYaw : 0 }, mode.value === 'start' ? '#0f766e' : '#2563eb', 0.1)
    }

    if (mode.value === 'yaw' && yawPreview.value && !guides.selected.value) {
      const hit = getSelectedYawHit()
      let originPixel
      if (hit.kind === 'start') {
        originPixel = mapToPixel(map, form.startX, form.startY)
      } else {
        const target = targets.value.find((item) => item.id === hit.id)
        if (target) originPixel = mapToPixel(map, target.x, target.y)
      }
      if (originPixel && yawPreview.value) {
        const pose = hit.kind === 'start'
          ? { x: form.startX, y: form.startY, yaw: round3(-Math.atan2(yawPreview.value.y - originPixel.y, yawPreview.value.x - originPixel.x)) }
          : targets.value.find((item) => item.id === hit.id)
        if (pose) {
          const nextPose = 'id' in pose
            ? { x: pose.x, y: pose.y, yaw: round3(-Math.atan2(yawPreview.value.y - originPixel.y, yawPreview.value.x - originPixel.x)) }
            : pose
          drawFootprint(ctx, nextPose, '#f59e0b', 0.1)
        }
        const originScreen = mapPixelToScreen(originPixel.x, originPixel.y)
        const previewScreen = mapPixelToScreen(yawPreview.value.x, yawPreview.value.y)
        ctx.strokeStyle = '#f59e0b'
        ctx.lineWidth = 2
        ctx.setLineDash([6, 4])
        ctx.beginPath()
        ctx.moveTo(originScreen.x, originScreen.y)
        ctx.lineTo(previewScreen.x, previewScreen.y)
        ctx.stroke()
        ctx.setLineDash([])
      }
    }
  }

  function drawScan(ctx: CanvasRenderingContext2D, frame: RouteRobotOverlay, preview?: RobotPose) {
    // The live scan already uses map coordinates. Only the calibration preview moves it.
    const delta = preview ? preview.yaw - frame.pose.yaw : 0
    const cos = Math.cos(delta)
    const sin = Math.sin(delta)
    ctx.save()
    ctx.fillStyle = '#c04b22'
    for (let [x, y] of frame.scan) {
      if (preview) {
        const dx = x - frame.pose.x
        const dy = y - frame.pose.y
        x = preview.x + dx * cos - dy * sin
        y = preview.y + dx * sin + dy * cos
      }
      const pixel = mapToPixel(map, x, y)
      const point = mapPixelToScreen(pixel.x, pixel.y)
      ctx.fillRect(point.x - 1.5, point.y - 1.5, 3, 3)
    }
    ctx.restore()
  }

  function drawRobotMarker(ctx: CanvasRenderingContext2D, color: string) {
    ctx.strokeStyle = '#fff'
    ctx.fillStyle = color
    ctx.lineWidth = 2
    ctx.beginPath()
    ctx.moveTo(14, 0)
    ctx.lineTo(-9, -9)
    ctx.lineTo(-5, 0)
    ctx.lineTo(-9, 9)
    ctx.closePath()
    ctx.fill()
    ctx.stroke()
  }

  function drawLiveOverlay(ctx: CanvasRenderingContext2D, frame: RouteRobotOverlay) {
    const { x, y, yaw } = frame.pose
    const pixel = mapToPixel(map, x, y)
    const center = mapPixelToScreen(pixel.x, pixel.y)
    ctx.save()
    ctx.translate(center.x, center.y)
    ctx.rotate(map.origin[2] - yaw)
    drawRobotMarker(ctx, '#00796b')
    ctx.restore()
  }

  const arrowDistance = 32
  function calibrationHandles(pose: RobotPose) {
    const pixel = mapToPixel(map, pose.x, pose.y)
    const forwardPixel = mapToPixel(map, pose.x + Math.cos(pose.yaw), pose.y + Math.sin(pose.yaw))
    const body = mapPixelToScreen(pixel.x, pixel.y)
    const forward = mapPixelToScreen(forwardPixel.x, forwardPixel.y)
    const angle = Math.atan2(forward.y - body.y, forward.x - body.x)
    const arrow = { x: body.x + arrowDistance * Math.cos(angle), y: body.y + arrowDistance * Math.sin(angle) }
    return { body, angle, arrow }
  }

  function calibrationHit(pose: RobotPose, pixel: { x: number; y: number }) {
    const screen = mapPixelToScreen(pixel.x, pixel.y)
    const { body, arrow } = calibrationHandles(pose)
    // Keep the hit areas in screen pixels, independent of map zoom.
    if (Math.hypot(screen.x - body.x, screen.y - body.y) <= 16) return 'calibration-move'
    if (Math.hypot(screen.x - arrow.x, screen.y - arrow.y) <= 15) return 'calibration-turn'
    return null
  }

  const activeHandle = computed(() => {
    const pose = options?.calibration?.()?.pose
    if (!pose || !map.width) return null
    if (drag.value) return drag.value.type === 'pan' ? null : drag.value.type
    return hoverPixel.value && calibrationHit(pose, hoverPixel.value)
  })
  const calibrationCursor = computed(() => {
    const calibration = options?.calibration?.()
    if (!calibration) return undefined
    if (drag.value) return 'grabbing'
    if (!calibration.pose) return 'crosshair'
    return activeHandle.value === 'calibration-move' ? 'move' : 'grab'
  })
  watch(activeHandle, draw)

  function drawCalibration(ctx: CanvasRenderingContext2D, pose: RobotPose, base?: RouteRobotOverlay) {
    if (base) drawScan(ctx, base, pose)
    const { body, angle } = calibrationHandles(pose)
    const blue = '#2563eb'
    ctx.save()
    ctx.translate(body.x, body.y)
    ctx.rotate(angle)
    ctx.lineJoin = 'round'
    ctx.lineCap = 'round'
    if (activeHandle.value) {
      const turning = activeHandle.value === 'calibration-turn'
      ctx.fillStyle = 'rgba(37, 99, 235, 0.16)'
      ctx.beginPath()
      ctx.arc(turning ? arrowDistance : 0, 0, turning ? 12 : 16, 0, 2 * Math.PI)
      ctx.fill()
    }

    // White keyline keeps the arrow visible across walls and scan points.
    ctx.beginPath()
    ctx.moveTo(14, 0)
    ctx.lineTo(arrowDistance + 4, 0)
    ctx.moveTo(arrowDistance - 2, -5)
    ctx.lineTo(arrowDistance + 4, 0)
    ctx.lineTo(arrowDistance - 2, 5)
    ctx.strokeStyle = '#fff'
    ctx.lineWidth = 5
    ctx.stroke()
    ctx.strokeStyle = blue
    ctx.lineWidth = 2.5
    ctx.stroke()
    drawRobotMarker(ctx, blue)
    ctx.restore()
  }

  function draw() {
    const canvas = canvasRef.value
    const ctx = getCtx()
    if (!canvas || !ctx) return
    const rect = canvas.getBoundingClientRect()
    ctx.clearRect(0, 0, rect.width, rect.height)
    ctx.fillStyle = '#eef2f6'
    ctx.fillRect(0, 0, rect.width, rect.height)

    const calibration = options?.calibration?.()
    if (mapBitmapCtx && map.width && map.height) {
      ctx.save()
      ctx.translate(view.offsetX, view.offsetY)
      ctx.scale(view.scaleX, view.scaleY)
      ctx.imageSmoothingEnabled = false
      ctx.drawImage(mapBitmapCanvas, 0, 0)
      ctx.restore()
      const frame = options?.liveOverlay?.()
      if (!calibration) {
        if (frame) drawScan(ctx, frame)
        drawMapOverlays(ctx)
        if (frame) drawLiveOverlay(ctx, frame)
      }
    }
    if (calibration?.pose && map.width) drawCalibration(ctx, calibration.pose, calibration.base)
    updateMapInfoText()
  }

  function resizeCanvas() {
    const wrap = wrapRef.value
    const canvas = canvasRef.value
    if (!wrap || !canvas) return
    const rect = wrap.getBoundingClientRect()
    if (rect.width <= 0 || rect.height <= 0) return
    const ratio = window.devicePixelRatio || 1
    const cssWidth = Math.max(1, Math.floor(rect.width))
    const cssHeight = Math.max(1, Math.floor(rect.height))
    canvas.style.width = `${cssWidth}px`
    canvas.style.height = `${cssHeight}px`
    canvas.width = Math.max(1, Math.floor(cssWidth * ratio))
    canvas.height = Math.max(1, Math.floor(cssHeight * ratio))
    const ctx = getCtx()
    ctx?.setTransform(ratio, 0, 0, ratio, 0, 0)
    draw()
  }

  function fitToScreen() {
    const wrap = wrapRef.value
    if (!wrap || !map.width || !map.height) {
      resizeCanvas()
      return
    }
    const rect = wrap.getBoundingClientRect()
    if (rect.width <= 0 || rect.height <= 0) return
    resizeCanvas()
    const filled = calculateAspectFillView(rect.width, rect.height, map.width, map.height)
    view.scaleX = filled.scale
    view.scaleY = filled.scale
    view.offsetX = filled.offsetX
    view.offsetY = filled.offsetY
    draw()
  }

  function fitMapToScreen() {
    const wrap = wrapRef.value
    if (!wrap || !map.width || !map.height) {
      resizeCanvas()
      return
    }
    const rect = wrap.getBoundingClientRect()
    if (rect.width <= 0 || rect.height <= 0) return
    resizeCanvas()
    const fitted = calculateAspectFitView(rect.width, rect.height, map.width, map.height)
    view.scaleX = fitted.scale
    view.scaleY = fitted.scale
    view.offsetX = fitted.offsetX
    view.offsetY = fitted.offsetY
    draw()
  }

  let fitFrameId = 0
  function scheduleMapFitToScreen() {
    fitFrameId += 1
    const frame = fitFrameId
    requestAnimationFrame(() => {
      if (frame !== fitFrameId) return
      fitMapToScreen()
    })
  }

  function setMode(next: EditorMode) {
    mode.value = next
    yawPreview.value = null
    hoverPixel.value = null
    draw()
  }

  function screenPoint(point: {x: number; y: number}) {
    const p = mapToPixel(map, point.x, point.y)
    return mapPixelToScreen(p.x, p.y)
  }

  function legAt(x: number, y: number) {
    const cursor = mapPixelToScreen(x, y)
    let best = 6
    let id = ''
    for (const leg of guides.plan.value.legs) {
      const points = [leg.from, ...leg.points, leg.to].map(screenPoint)
      for (let i = 1; i < points.length; i++) {
        const a = points[i-1], b = points[i]
        const dx = b.x-a.x, dy = b.y-a.y
        const t = Math.max(0, Math.min(1, ((cursor.x-a.x)*dx+(cursor.y-a.y)*dy)/(dx*dx+dy*dy || 1)))
        const distance = Math.hypot(cursor.x-a.x-t*dx, cursor.y-a.y-t*dy)
        if (distance < best) { best = distance; id = leg.to.id }
      }
    }
    return id
  }

  function getPointHit(px: number, py: number): PointHit | null {
    const threshold = 12 / viewUiScale()
    if (mode.value === 'keepout') {
      for (const zone of keepoutZones.value) {
        for (let index = 0; index < zone.polygon.length; index += 1) {
          const point = mapToPixel(map, zone.polygon[index].x, zone.polygon[index].y)
          if (Math.hypot(px - point.x, py - point.y) <= threshold) return { kind: 'zonePoint', id: zone.id, index }
        }
      }
    }
    const startP = mapToPixel(map, form.startX, form.startY)
    if (startPlaced.value && Math.hypot(px - startP.x, py - startP.y) <= threshold) return { kind: 'start' }
    for (const target of targets.value) {
      const p = mapToPixel(map, target.x, target.y)
      if (Math.hypot(px - p.x, py - p.y) <= threshold) return { kind: 'target', id: target.id }
    }
    return null
  }

  function pointHitToYaw(hit: PointHit): YawTarget | null {
    if (hit.kind === 'target') return { kind: 'target', id: hit.id }
    if (hit.kind === 'start') return { kind: 'start', id: null }
    return null
  }

  function setStartFromPixel(px: number, py: number) {
    const pos = pixelToMap(map, px, py)
    form.startX = pos.x
    form.startY = pos.y
    startPlaced.value = true
    selectedTargetId.value = null
    yawTarget.value = { kind: 'start', id: null }
    emitChange()
    draw()
  }

  function addTargetFromPixel(px: number, py: number) {
    const pos = pixelToMap(map, px, py)
    const no = nextTargetNo.value
    nextTargetNo.value += 1
    const id = `target_${String(no).padStart(3, '0')}`
    targets.value.push({
      id,
      name: `巡检点${no}`,
      x: pos.x,
      y: pos.y,
      yaw: 0,
      taskDuration: 5,
    })
    selectedTargetId.value = id
    yawTarget.value = { kind: 'target', id }
    emitChange()
    draw()
  }

  function activeZone() {
    return keepoutZones.value.find((zone) => zone.id === activeZoneId.value) ?? null
  }

  function nextZoneId() {
    const used = new Set(keepoutZones.value.map((zone) => zone.id))
    let number = keepoutZones.value.length + 1
    while (used.has(`keepout_${String(number).padStart(3, '0')}`)) number += 1
    return `keepout_${String(number).padStart(3, '0')}`
  }

  function addKeepoutZone() {
    const id = nextZoneId()
    keepoutZones.value.push({ id, name: `禁行区${keepoutZones.value.length + 1}`, type: 'hard_keepout', enabled: true, maskPaddingM: map.resolution, polygon: [] })
    activeZoneId.value = id
    setMode('keepout')
    emitChange()
    draw()
  }

  function addZonePointFromPixel(px: number, py: number) {
    if (!activeZoneId.value) addKeepoutZone()
    const zone = activeZone()
    if (!zone) return
    zone.polygon.push(pixelToMap(map, px, py))
    emitChange()
    draw()
  }

  function selectZone(id: string) {
    if (!keepoutZones.value.some((zone) => zone.id === id)) return
    activeZoneId.value = id
    setMode('keepout')
  }

  function deleteActiveZone() {
    if (!activeZoneId.value) return
    keepoutZones.value = keepoutZones.value.filter((zone) => zone.id !== activeZoneId.value)
    activeZoneId.value = keepoutZones.value[0]?.id ?? null
    emitChange()
    draw()
  }

  function deleteLastZonePoint() {
    const zone = activeZone()
    if (!zone) return
    zone.polygon.pop()
    emitChange()
    draw()
  }

  function clearZonePoints() {
    const zone = activeZone()
    if (!zone) return
    zone.polygon = []
    emitChange()
    draw()
  }

  function updateZoneField(id: string, field: 'name' | 'id' | 'enabled' | 'maskPaddingM', value: string | number | boolean) {
    const zone = keepoutZones.value.find((item) => item.id === id)
    if (!zone) return
    if (field === 'id') {
      const nextId = String(value).trim()
      if (!nextId || keepoutZones.value.some((item) => item.id === nextId && item !== zone)) throw new Error('禁行区 ID 必须非空且唯一')
      if (activeZoneId.value === zone.id) activeZoneId.value = nextId
      zone.id = nextId
    } else if (field === 'name') zone.name = String(value)
    else if (field === 'enabled') zone.enabled = Boolean(value)
    else zone.maskPaddingM = Math.min(map.resolution, Math.max(0, Number(value) || 0))
    emitChange()
    draw()
  }

  function updateZonePoint(id: string, index: number, axis: 'x' | 'y', value: number) {
    const point = keepoutZones.value.find((zone) => zone.id === id)?.polygon[index]
    if (!point) return
    point[axis] = Number(value)
    emitChange()
    draw()
  }

  function setYawFromPointer(hit: YawTarget, px: number, py: number) {
    let origin
    if (hit.kind === 'start') {
      origin = mapToPixel(map, form.startX, form.startY)
      selectedTargetId.value = null
      yawTarget.value = { kind: 'start', id: null }
    } else {
      const target = targets.value.find((item) => item.id === hit.id)
      if (!target) return
      origin = mapToPixel(map, target.x, target.y)
      selectedTargetId.value = target.id
      yawTarget.value = { kind: 'target', id: target.id }
    }
    const yaw = round3(-Math.atan2(py - origin.y, px - origin.x))
    if (hit.kind === 'start') {
      form.startYaw = yaw
    } else {
      const target = targets.value.find((item) => item.id === hit.id)
      if (target) target.yaw = yaw
    }
    emitChange()
    draw()
  }

  function moveTarget(id: string, delta: number) {
    const index = targets.value.findIndex((target) => target.id === id)
    const next = index + delta
    if (index < 0 || next < 0 || next >= targets.value.length) return
    const [item] = targets.value.splice(index, 1)
    targets.value.splice(next, 0, item)
    emitChange()
    draw()
  }

  function deleteTarget(id: string) {
    targets.value = targets.value.filter((target) => target.id !== id)
    if (selectedTargetId.value === id) selectedTargetId.value = targets.value[0]?.id ?? null
    if (yawTarget.value?.id === id) {
      yawTarget.value = selectedTargetId.value
        ? { kind: 'target', id: selectedTargetId.value }
        : { kind: 'start', id: null }
    }
    emitChange()
    draw()
  }

  function clearTargets() {
    targets.value = []
    selectedTargetId.value = null
    yawTarget.value = { kind: 'start', id: null }
    emitChange()
    draw()
  }

  function addTargetAtCenter() {
    const wrap = wrapRef.value
    if (!wrap) return
    const rect = wrap.getBoundingClientRect()
    const px = (rect.width / 2 - view.offsetX) / view.scaleX
    const py = (rect.height / 2 - view.offsetY) / view.scaleY
    addTargetFromPixel(px, py)
  }

  // Loading the base map must not mark the route as edited or invalidate its saved checks.
  function applyYamlText(text: string, fileName?: string) {
    const patch = parseYaml(text)
    const resolution = patch.resolution
    if (typeof resolution !== 'number' || !Number.isFinite(resolution) || resolution <= 0) {
      throw new Error('地图 YAML 缺少有效 resolution，已停止加载以避免沿用旧地图参数。')
    }
    if (!patch.origin || patch.origin.length !== 3 || !patch.origin.every(Number.isFinite)) {
      throw new Error('地图 YAML 缺少有效 origin，必须包含 x、y、yaw 三个有限数。')
    }
    if (!patch.image?.trim()) throw new Error('地图 YAML 缺少 image，无法建立路线与地图的身份绑定。')
    const keepsExistingPgm =
      map.pgmName &&
      patch.image &&
      rosMapImageFileName(patch.image).toLowerCase() === rosMapImageFileName(map.pgmName).toLowerCase()
    if (!keepsExistingPgm) {
      map.width = 0
      map.height = 0
      map.pixels = null
      map.pgmName = ''
    }
    Object.assign(map, patch)
    if (fileName) map.yamlName = fileName
    mapInfoDirty = true
    if (map.pixels) {
      mapBitmapCtx = mapBitmapCanvas.getContext('2d')
      rebuildMapBitmap(map, mapBitmapCanvas)
      scheduleMapFitToScreen()
    }
    draw()
  }

  function applyPgmBuffer(buffer: ArrayBuffer, fileName?: string) {
    if (
      fileName &&
      map.yamlName &&
      rosMapImageFileName(map.image).toLowerCase() !== rosMapImageFileName(fileName).toLowerCase()
    ) {
      throw new Error(`YAML 引用 ${map.image}，请选择对应的 PGM 文件。`)
    }
    if (fileName) map.pgmName = fileName
    mapInfoDirty = true
    const parsed = parsePgm(buffer)
    map.width = parsed.width
    map.height = parsed.height
    map.pixels = parsed.pixels
    mapBitmapCtx = mapBitmapCanvas.getContext('2d')
    rebuildMapBitmap(map, mapBitmapCanvas)
    fitMapToScreen()
    scheduleMapFitToScreen()
  }

  function validateImportedMapIdentity(document: RouteExecutorDocument) {
    if (document.version !== 3) return
    const routeMap = document.map
    const valid = routeMap && routeMap.yaml && routeMap.image && Number.isFinite(routeMap.resolution) && routeMap.resolution > 0
      && Array.isArray(routeMap.origin) && routeMap.origin.length === 3 && routeMap.origin.every(Number.isFinite)
      && Number.isInteger(routeMap.width) && routeMap.width > 0 && Number.isInteger(routeMap.height) && routeMap.height > 0
      && /^[0-9a-f]{64}$/.test(routeMap.image_sha256)
    if (!valid) throw new Error('v3 路线缺少有效地图身份。')
    if (!map.width || !map.height || !map.pixels) return
    const currentHash = mapIdentity.value.image_sha256
    const sameMap = routeMap.yaml === map.yamlName
      && routeMap.image === map.image
      && rosMapImageFileName(map.image).toLowerCase() === rosMapImageFileName(map.pgmName).toLowerCase()
      && routeMap.resolution === map.resolution
      && routeMap.width === map.width
      && routeMap.height === map.height
      && routeMap.origin.every((value, index) => value === map.origin[index])
      && /^[0-9a-f]{64}$/.test(currentHash)
      && routeMap.image_sha256 === currentHash
    if (!sameMap) throw new Error('导入路线不属于当前地图。请先选择该路线对应的地图资产。')
  }

  function importRouteJson(input: unknown, emit = true, placed?: boolean) {
    const doc = parseRouteDocument(input)
    validateImportedMapIdentity(doc)
    guides.load(doc.routes[0].guide_points)
    const loaded = loadRouteJson(doc, form)
    startPlaced.value = placed ?? Boolean(doc.start_pose?.pose ?? doc.start_pose?.location)
    sourceTemplate.value = doc
    targets.value = loaded.targets
    keepoutZones.value = loaded.keepoutZones
    activeZoneId.value = keepoutZones.value[0]?.id ?? null
    nextTargetNo.value = loaded.nextTargetNo
    selectedTargetId.value = guides.selected.value ? null : targets.value[0]?.id ?? null
    yawTarget.value = selectedTargetId.value
      ? { kind: 'target', id: selectedTargetId.value }
      : { kind: 'start', id: null }
    activeRouteIdSynced.value = true
    if (emit) emitChange()
    if (map.width && map.height) scheduleMapFitToScreen()
    else draw()
  }

  function exportDocument(): RouteExecutorDocument {
    const document = buildRouteJson(form, targets.value, keepoutZones.value, mapIdentity.value, sourceTemplate.value)
    if (guides.plan.value.guides.length) document.routes[0].guide_points = guides.plan.value.guides
    else delete document.routes[0].guide_points
    return applyRouteSafety(document, routeSafety.value)
  }

  function validateForExport() {
    if (startHint.value) return [startHint.value]
    return guides.error.value ? [guides.error.value] : annotationProblems.value
  }

  function setMapAssetIdentity(identity: MapAssetIdentity) {
    mapIdentity.value = identity
  }

  function emitChange() {
    triggerRef(targets)
    triggerRef(keepoutZones)
    options?.onChange?.(exportDocument())
  }

  function onFormFieldChange(field: keyof RouteFormState, value: unknown) {
    ;(form as Record<string, unknown>)[field] = value
    if (field === 'startX' || field === 'startY') startPlaced.value = true
    if (field === 'activeRouteId') activeRouteIdSynced.value = false
    if (field === 'routeId' && activeRouteIdSynced.value) {
      form.activeRouteId = String(value)
    }
    if (field === 'routeId' || field === 'activeRouteId') {
      if (form.activeRouteId.trim() === '' || activeRouteIdSynced.value) {
        form.activeRouteId = form.routeId
        activeRouteIdSynced.value = true
      }
    }
    emitChange()
    draw()
  }

  function selectPoint(point: YawTarget) {
    guides.selectedId.value = ''
    selectedTargetId.value = point.id
    yawTarget.value = point
    options?.onSelectPoint?.(point.kind)
    if (mode.value === 'guide' || (mode.value === 'start' && point.kind === 'target') ||
        (mode.value === 'target' && point.kind === 'start')) setMode('select')
    else draw()
  }

  function selectTarget(id: string) {
    selectPoint({ kind: 'target', id })
  }

  function updateTargetField(id: string, field: keyof RouteExecutorTarget, value: string | number | boolean | NonNullable<RouteExecutorTarget["alarmRules"]>) {
    const target = targets.value.find((item) => item.id === id)
    if (!target) return
    if (field === 'name') target.name = String(value)
    else if (field === 'x') target.x = Number(value)
    else if (field === 'y') target.y = Number(value)
    else if (field === 'yaw') target.yaw = Number(value)
    else if (field === 'capturePhoto') {
      target.capturePhoto = value === true
      delete target.detectionTemplateId
      delete target.alarmRules
    } else if (field === 'detectionTemplateId') {
      target.capturePhoto = true
      delete target.alarmRules
      target.detectionTemplateId = String(value)
    } else if (field === "alarmRules" && typeof value === "object") {
      target.alarmRules = value
    }
    else if (field === 'travelMode') target.travelMode = value === 'fixed' ? 'fixed' : 'auto'
    else if (field === 'taskDuration') target.taskDuration = Number(value)
    targets.value = targets.value.map(item => item.id === id ? { ...target } : item)
    emitChange()
    draw()
  }

  function onMouseDown(event: MouseEvent) {
    const p = canvasToPixel(event.clientX, event.clientY)
    const calibration = options?.calibration?.()
    if (calibration) {
      if (event.button !== 0 || !map.width) return
      const point = pixelToMap(map, p.x, p.y)
      const pose = calibration.pose
      if (pose) {
        const hit = calibrationHit(pose, p)
        if (hit === 'calibration-move') {
          drag.value = { type: 'calibration-move', dx: pose.x - point.x, dy: pose.y - point.y }
          return
        }
        if (hit === 'calibration-turn') {
          drag.value = { type: 'calibration-turn', offset: pose.yaw - Math.atan2(point.y - pose.y, point.x - pose.x) }
          return
        }
      } else if (classifyMapCoordinate(map, point.x, point.y) === 'free') {
        const heading = map.origin[2]
        options?.onPreviewPose?.({ ...point, yaw: Math.atan2(Math.sin(heading), Math.cos(heading)) })
        drag.value = { type: 'calibration-turn', offset: 0 }
        return
      }
      drag.value = { type: 'pan', startX: event.clientX, startY: event.clientY, ox: view.offsetX, oy: view.offsetY }
      return
    }
    if (options?.navigating?.()) {
      drag.value = { type: 'pan', startX: event.clientX, startY: event.clientY, ox: view.offsetX, oy: view.offsetY }
      return
    }
    const hit = getPointHit(p.x, p.y)
    // Endpoints also lie on a leg. Only test the underlying line outside point hit areas.
    if (!hit && event.button === 0 && mode.value !== 'pan' && mode.value !== 'keepout') {
      const cursor = mapPixelToScreen(p.x, p.y)
      const guide = guides.plan.value.guides.find(g => {
        const pt = screenPoint(g.pose)
        return Math.hypot(cursor.x-pt.x, cursor.y-pt.y) <= 13
      })
      if (guide) {
        if (mode.value === 'target' || mode.value === 'start') setMode('select')
        guides.choose(guide.to_id, guide.id)
        drag.value = { type: 'guide', moved: false }
        return
      }
      if (mode.value === 'guide') {
        const leg = legAt(p.x, p.y)
        if (leg) guides.choose(leg)
        else if (startPlaced.value) {
          const point = pixelToMap(map, p.x, p.y)
          guides.add(point.x, point.y)
        }
        return
      }
    }
    if (mode.value === 'guide' && event.button !== 0) return
    if (hit && mode.value !== 'pan' && mode.value !== 'keepout') guides.selectedId.value = ''
    const selectedGuide = guides.selected.value
    if (selectedGuide && (mode.value === 'yaw' || event.button === 2)) {
      const pos = pixelToMap(map, p.x, p.y)
      const yaw = Math.atan2(pos.y - selectedGuide.pose.y, pos.x - selectedGuide.pose.x)
      guides.update({ auto_yaw: false, pose: { ...selectedGuide.pose, yaw } })
      return
    }
    if (event.button === 2) {
      if (hit?.kind === 'zonePoint') return
      const yawHit = hit ? pointHitToYaw(hit) : getSelectedYawHit()
      if (yawHit) setYawFromPointer(yawHit, p.x, p.y)
      return
    }
    if (mode.value === 'yaw') {
      if (hit?.kind === 'zonePoint') return
      yawPreview.value = p
      const yawHit = hit ? pointHitToYaw(hit) : getSelectedYawHit()
      if (!yawHit) return
      if (hit) {
        selectPoint(yawHit)
        drag.value = { type: 'yaw', hit: yawHit, moved: false }
      } else {
        setYawFromPointer(yawHit, p.x, p.y)
        drag.value = { type: 'yaw', hit: yawHit, moved: true }
      }
      return
    }
    if (hit?.kind === 'zonePoint') {
      activeZoneId.value = hit.id
      drag.value = { type: 'zonePoint', id: hit.id, index: hit.index }
      draw()
      return
    }
    if (hit && mode.value !== 'pan' && mode.value !== 'keepout') {
      drag.value = hit.kind === 'target' ? { type: 'target', id: hit.id } : { type: 'start' }
      selectPoint(hit.kind === 'target' ? hit : { kind: 'start', id: null })
      return
    }
    if (mode.value === 'pan') {
      drag.value = {
        type: 'pan',
        startX: event.clientX,
        startY: event.clientY,
        ox: view.offsetX,
        oy: view.offsetY,
      }
    } else if (mode.value === 'start') {
      setStartFromPixel(p.x, p.y)
    } else if (mode.value === 'target') {
      addTargetFromPixel(p.x, p.y)
    } else if (mode.value === 'keepout') {
      addZonePointFromPixel(p.x, p.y)
    }
  }

  function onMouseMove(event: MouseEvent) {
    const p = canvasToPixel(event.clientX, event.clientY)
    hoverPixel.value = p
    if (map.width) {
      const pos = pixelToMap(map, p.x, p.y)
      const kind = mode.value === 'start' || mode.value === 'target'
        ? classifyFootprint(map, keepoutZones.value, { x: pos.x, y: pos.y, yaw: mode.value === 'start' ? form.startYaw : 0 }, rosorinBase.value)
        : classifyMapCoordinate(map, pos.x, pos.y)
      cursorInfo.value = `map: x=${pos.x}, y=${pos.y} | ${describeMapClass(kind)}`
    }
    const calibration = options?.calibration?.()
    if (!calibration && (mode.value === 'yaw' || mode.value === 'start' || mode.value === 'target')) {
      yawPreview.value = p
      draw()
    }
    if (!drag.value) return
    if (drag.value.type === 'pan') {
      view.offsetX = drag.value.ox + event.clientX - drag.value.startX
      view.offsetY = drag.value.oy + event.clientY - drag.value.startY
      draw()
    } else if (drag.value.type === 'calibration-move' || drag.value.type === 'calibration-turn') {
      const pose = calibration?.pose
      if (!pose) return
      const point = pixelToMap(map, p.x, p.y)
      if (drag.value.type === 'calibration-move') {
        const x = point.x + drag.value.dx
        const y = point.y + drag.value.dy
        if (classifyMapCoordinate(map, x, y) === 'free') options?.onPreviewPose?.({ x, y, yaw: pose.yaw })
      } else if (Math.hypot(point.x - pose.x, point.y - pose.y) / map.resolution * viewUiScale() >= 6) {
        const yaw = Math.atan2(point.y - pose.y, point.x - pose.x) + drag.value.offset
        options?.onPreviewPose?.({ ...pose, yaw: Math.atan2(Math.sin(yaw), Math.cos(yaw)) })
      }
    } else if (drag.value.type === 'guide') {
      const g = guides.selected.value
      if (!g) return
      const pos = pixelToMap(map, p.x, p.y)
      drag.value.moved = true
      if (mode.value === 'yaw') {
        guides.update({ auto_yaw: false, pose: { ...g.pose, yaw: Math.atan2(pos.y-g.pose.y, pos.x-g.pose.x) } }, false)
      } else guides.update({ pose: { ...g.pose, x: pos.x, y: pos.y } }, false)
    } else if (drag.value.type === 'start') {
      setStartFromPixel(p.x, p.y)
    } else if (drag.value.type === 'target') {
      const targetId = drag.value.id
      const target = targets.value.find((item) => item.id === targetId)
      if (!target) return
      const pos = pixelToMap(map, p.x, p.y)
      target.x = pos.x
      target.y = pos.y
      emitChange()
      draw()
    } else if (drag.value.type === 'zonePoint') {
      const zoneDrag = drag.value
      const zone = keepoutZones.value.find((item) => item.id === zoneDrag.id)
      const index = zoneDrag.index
      if (!zone?.polygon[index]) return
      zone.polygon[index] = pixelToMap(map, p.x, p.y)
      emitChange()
      draw()
    } else if (drag.value.type === 'yaw') {
      drag.value.moved = true
      setYawFromPointer(drag.value.hit, p.x, p.y)
    }
  }

  function onMouseUp() {
    if (drag.value?.type === 'guide' && drag.value.moved) emitChange()
    drag.value = null
    yawPreview.value = null
    draw()
  }

  function onMouseLeave() {
    hoverPixel.value = null
    if (!drag.value) yawPreview.value = null
    draw()
  }

  function onWheel(event: WheelEvent) {
    event.preventDefault()
    const canvas = canvasRef.value
    if (!canvas) return
    const rect = canvas.getBoundingClientRect()
    const before = canvasToPixel(event.clientX, event.clientY)
    const factor = event.deltaY < 0 ? 1.15 : 0.87
    view.scaleX = Math.min(20, Math.max(0.04, view.scaleX * factor))
    view.scaleY = Math.min(20, Math.max(0.04, view.scaleY * factor))
    const cx = event.clientX - rect.left
    const cy = event.clientY - rect.top
    view.offsetX = cx - before.x * view.scaleX
    view.offsetY = cy - before.y * view.scaleY
    draw()
  }

  function zoomIn() {
    view.scaleX *= 1.2
    view.scaleY *= 1.2
    draw()
  }

  function zoomOut() {
    view.scaleX /= 1.2
    view.scaleY /= 1.2
    draw()
  }

  watch(
    () => options?.initialJson?.(),
    (doc) => {
      if (doc) importRouteJson(doc, false)
    },
    { immediate: true },
  )

  watch([rosorinBase, showFootprint, showFootprintPadding], draw)
  watch(() => !!options?.navigating?.(), () => {
    drag.value = null
    yawPreview.value = null
    hoverPixel.value = null
    draw()
  })
  if (options?.liveOverlay) watch(options.liveOverlay, draw)
  if (options?.calibration) {
    watch(options.calibration, draw)
    watch(() => !!options.calibration?.(), () => {
      drag.value = null
      yawPreview.value = null
      draw()
    })
  }

  function onViewportResize() {
    if (map.width && map.height) fitMapToScreen()
    else resizeCanvas()
  }

  onMounted(() => {
    onViewportResize()
    if (typeof ResizeObserver !== 'undefined' && wrapRef.value) {
      wrapResizeObserver = new ResizeObserver(() => onViewportResize())
      wrapResizeObserver.observe(wrapRef.value)
    }
    window.addEventListener('resize', onViewportResize)
    window.addEventListener('mousemove', onMouseMove)
    window.addEventListener('mouseup', onMouseUp)
  })

  onUnmounted(() => {
    wrapResizeObserver?.disconnect()
    wrapResizeObserver = null
    window.removeEventListener('resize', onViewportResize)
    window.removeEventListener('mousemove', onMouseMove)
    window.removeEventListener('mouseup', onMouseUp)
  })

  return {
    guides,
    map,
    form,
    mode,
    targets,
    keepoutZones,
    activeZoneId,
    selectedTargetId,
    cursorInfo,
    calibrationCursor,
    mapInfo,
    jsonPreview,
    isLegacyDraft,
    startPlaced,
    startHint,
    targetStatus,
    zoneStatus,
    showFootprint,
    showFootprintPadding,
    setMode,
    fitToScreen,
    fitMapToScreen,
    zoomIn,
    zoomOut,
    applyYamlText,
    applyPgmBuffer,
    importRouteJson,
    exportDocument,
    validateForExport,
    setMapAssetIdentity,
    onFormFieldChange,
    selectTarget,
    updateTargetField,
    moveTarget,
    deleteTarget,
    clearTargets,
    addTargetAtCenter,
    addKeepoutZone,
    selectZone,
    deleteActiveZone,
    deleteLastZonePoint,
    clearZonePoints,
    updateZoneField,
    updateZonePoint,
    onMouseDown,
    onMouseLeave,
    onWheel,
    resizeCanvas,
    draw,
  }
}
