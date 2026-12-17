import { computed, shallowRef, watch, type Ref } from 'vue'
import { ApiError, http } from '@/api/http'
import type { LiveState } from '@/composables/useRobotLive'
import type { NavigationMapStatus } from '@/utils/routeDeployment'

export interface RouteOverlayMap {
  id: string
  name: string
  yamlSha256: string
  pgmSha256: string
}

export type RobotPose = Pick<NonNullable<LiveState['pose']>, 'x' | 'y' | 'yaw'>

type XY = [number, number]
export interface PreviewLeg {
  name: string
  start: RobotPose | null
  target: RobotPose
}
interface PlanResult {
  opId: string
  sessionId: string
  revision: string
  deploymentId: string
  plan: XY[]
  lengthM: number
  endpointErrorM: number
}
interface RoutePreview {
  segments: XY[][]
  lengthM: number
  label: string
  maxErrorM: number
}
interface Execution {
  goalId: string
  sessionId: string
  revision: string
  target: XY
  plan?: XY[]
  stamp?: string
  ageMs?: number
  detour?: boolean
}
export interface RouteRobotOverlay {
  preview?: RoutePreview
  execution?: Execution
  pose: RobotPose
  scan: LiveState['scan']
}

export interface RobotCalibration {
  base?: RouteRobotOverlay
  pose?: RobotPose
}

type OperationKind = 'MAP_STAGE' | 'MAP_LOAD' | 'NAV_STOP' | 'SET_INITIAL_POSE'
type OperationResult = { opId: string; goalId?: string; kind: string; state: string; reason?: string }
interface RobotStatus extends NavigationMapStatus {
  sessionId: string
  operator?: string
  patrolActive: boolean
  safety?: { ready: boolean }
  execution?: Execution
  stationary?: boolean
  singleGoalEnabled?: boolean
  goalWindow?: string
  liveRevision?: string
  pathPreviewEnabled?: boolean
  previewBusy?: boolean
  keepout?: { deploymentId: string; routeSha?: string; zones?: number } | null
  filterReady?: boolean
  lastOperation?: OperationResult | null
}

const phases: Record<OperationKind, string> = {
  MAP_STAGE: '正在准备地图',
  MAP_LOAD: '正在加载地图',
  NAV_STOP: '正在退出导航',
  SET_INITIAL_POSE: '正在校正机器人位置',
}

const reasons: Record<string, string> = {
  PLAN_UNAVAILABLE: '未找到可行路径',
  PLAN_TIMEOUT: '规划超时，请重试',
  PLAN_ENDPOINT_MISMATCH: '规划终点距目标超过 10 厘米，请检查目标周边',
  PLANNER_NOT_READY: '全局规划服务尚未就绪',
  PREVIEW_INVALID: '预览结果已失效，请重新规划',
  MAP_NOT_STAGED: '车端尚未准备此地图',
  MAP_FILE_MISMATCH: '车端地图文件摘要与平台不一致',
  MAP_NOT_READY: '车端未在规定时间内完成地图核验',
  MAP_CHANGED: '车端地图已改变，请重新核对后校正',
  AMCL_NOT_READY: 'AMCL 定位服务尚未就绪',
  INVALID_MAP_POSE: '请将机器人位置设在地图的空闲区域内',
  ROBOT_NOT_STATIONARY: '请在机器人停稳且无导航任务时校正',
  POSE_SERVICE_UNCONFIRMED: '等待定位服务回执超时',
  AMCL_UPDATE_UNCONFIRMED: '定位服务已返回，等待新的 AMCL 位姿估计超时',
  LOCALIZATION_SCAN_MISSING: '等待雷达扫描',
  LOCALIZATION_ODOM_STALE: '等待车端里程计更新',
  LOCALIZATION_ODOM_DRIFT: '检测到静止位姿漂移，请检查车端里程计',
  LOCALIZATION_UNCERTAIN: 'AMCL 定位不确定度偏高，请核对车位和朝向',
  LOCALIZATION_NOT_STABLE: '校正后的位姿尚未稳定，请核对后重试',
  COSTMAP_REFRESH_UNAVAILABLE: '全局障碍刷新服务未就绪，请稍后重新校正',
  COSTMAP_REFRESH_TIMEOUT: '未确认校正后的雷达和代价地图更新，请保持静止并重新校正',
  CHECKING_LOCALIZATION: '正在核对定位',
  RECHECKING_LOCALIZATION: '车端正在自动复核定位',
  SESSION_CHANGED: '车端导航会话已改变',
  OWNER_CHANGED: '车端导航会话已改变',
  OWNER_CONFLICT: '小车正由其他操作员使用',
  MODE_IN_USE: '小车已被其他作业占用',
  OPERATION_BUSY: '车端正在执行其他作业',
  PATROL_IN_PROGRESS: '小车正在执行巡检',
  STOP_UNCONFIRMED: '尚未确认停稳，禁止派发新目标',
  STOP_NOT_CONFIRMED: '等待导航进程退出超时',
  NAV_GRAPH_NOT_CLEARED: '退出超时，车端仍检测到导航服务',
  NAV_COMPONENT_LOAD_TIMEOUT: 'Nav2 加载组件时未收到回执',
  NAV_MAP_SERVER_NOT_ACTIVE: 'Nav2 地图服务未能激活',
  NAV_MAP_GRID_MISMATCH: 'Nav2 发布的栅格与暂存地图不一致',
  NAV_MAP_GRID_MISSING: 'Nav2 地图服务已激活，等待栅格发布超时',
  KEEPOUT_NOT_READY: '禁行区过滤器尚未就绪',
  KEEPOUT_PROFILE_UNSUPPORTED: '车端当前配置不支持禁行区过滤器',
  KEEPOUT_VERSION_MISMATCH: '此部署使用的地图版本与车端导航地图不一致',
  BASE_NOT_READY: '车端底盘服务尚未就绪',
  BASE_PARTIALLY_ACTIVE: '车端底盘服务尚未完全释放',
  LAUNCH_EXITED: '车端导航进程提前退出',
  NAV_OR_LINK_UNAVAILABLE: '导航服务或车端心跳尚未就绪',
  GOAL_REJECTED: 'Nav2 拒绝了该目标点',
  NAV_ABORTED: 'Nav2 未能到达该点',
  GOAL_REQUEST_EXPIRED: '车端状态已过期，请重试',
  GOAL_RESULT_UNKNOWN: '上一次导航结果待确认',
  SINGLE_GOAL_DISABLED: '车端未启用单点导航',
  PLATFORM_LINK_LOST: '平台心跳中断',
  ACCEPTANCE_TIMEOUT: '等待 Nav2 接收目标超时',
  KEEPOUT_FILTER_LOST: '禁行区过滤器已失效',
  NAV_ARRIVAL_POSE_UNAVAILABLE: '小车已停稳，终点定位暂无法核验',
  MANUAL_NAV_TREE_MISSING: '车端缺少导航行为树',
}

function sameMap(map: RouteOverlayMap, status: RobotStatus) {
  const loaded = status.navigationMap
  return !!loaded && loaded.assetId === map.id && loaded.yamlSha256 === map.yamlSha256 &&
    loaded.pgmSha256 === map.pgmSha256 && /^[a-f0-9]{64}$/.test(loaded.gridSha256)
}

function pending(result?: OperationResult | null) {
  return result?.state === 'RUNNING' || result?.state === 'UNCONFIRMED'
}

function describeError(error: unknown) {
  const message = error instanceof Error ? error.message : '设备通信中断'
  const arrival = /^NAV_ARRIVAL_OUTSIDE_TOLERANCE:([\d.]+),([\d.]+)$/.exec(message)
  if (arrival) return `停稳后距目标 ${arrival[1]} 米，朝向相差 ${arrival[2]}°`
  if (message.startsWith('STOP_CONFIRMATION_DELAYED')) return '已补齐停稳证据，本次导航中断'
  const [primary, cleanup] = message.split('; NAV_FAILURE_CLEANUP: ')
  if (cleanup) return `${reasons[primary] || primary} · 自动退出未确认，请先退出导航（${reasons[cleanup] || cleanup}）`
  return reasons[message] || message
}

function operationRequestId() {
  // getRandomValues is available on LAN HTTP, where randomUUID may not be.
  const bytes = crypto.getRandomValues(new Uint8Array(16))
  bytes[6] = (bytes[6] & 15) | 64
  bytes[8] = (bytes[8] & 63) | 128
  const hex = Array.from(bytes, byte => byte.toString(16).padStart(2, '0')).join('')
  return [hex.slice(0, 8), hex.slice(8, 12), hex.slice(12, 16), hex.slice(16, 20), hex.slice(20)].join('-')
}

function waitForPoll(signal: AbortSignal) {
  return new Promise<void>(resolve => {
    if (signal.aborted) return resolve()
    const timer = window.setTimeout(finish, 1000)
    signal.addEventListener('abort', finish, { once: true })
    function finish() {
      window.clearTimeout(timer)
      signal.removeEventListener('abort', finish)
      resolve()
    }
  })
}

function canRetryOperationRead(error: unknown) {
  if (error instanceof ApiError) return error.status >= 500 || error.status === 408 || error.status === 429
  if (error instanceof DOMException) return error.name === 'TimeoutError' || error.name === 'AbortError'
  return error instanceof TypeError
}

const READ_TIMEOUT_MS = 3000

function nextPollDelay(started: number) {
  return Math.max(250, 1000 - (performance.now() - started))
}

export function useRouteRobotOverlay(
  robotId: Ref<string>,
  map: Ref<RouteOverlayMap | undefined>,
  selection: Ref<string>,
  operator: Ref<string>,
  canOperate: Ref<boolean>,
) {
  const status = shallowRef<RobotStatus>()
  const live = shallowRef<LiveState>()
  const phase = shallowRef<OperationKind>()
  const error = shallowRef('')
  const readError = shallowRef('')
  const liveError = shallowRef('')
  const readbackMessage = shallowRef('')
  const confirmingOperation = shallowRef(false)
  const calibration = shallowRef<RobotCalibration>()
  const pointGoal = shallowRef<{ id: string; sessionId: string; name: string; result: OperationResult; submitted: boolean }>()
  const pointMessage = shallowRef('')
  const stoppingPoint = shallowRef(false)
  let context: AbortController | undefined
  let statusEpoch = 0

  const preview = shallowRef<RoutePreview>()
  const previewMessage = shallowRef('')
  const previewing = shallowRef(false)
  let previewRequest: AbortController | undefined
  const planFresh = shallowRef(false)
  let planTimer: number | undefined
  const frame = computed<RouteRobotOverlay | undefined>(() => {
    const sample = live.value
    const pose = sample?.pose
    if (sample?.navigation?.lifecycle.amcl === 'active' && sample.navigation.amclStamp &&
        pose && pose.ageSec <= 2 && pose.ageSec >= -1 && [pose.x, pose.y, pose.yaw].every(Number.isFinite)) {
      const state = status.value
      const run = state?.execution
      const valid = run && state && run.sessionId === state.sessionId && run.revision === sample.revision &&
        (state.patrolActive || run.goalId === activePointGoal.value?.id)
      const execution = valid ? { ...run, plan: planFresh.value ? run.plan : undefined } : undefined
      return { pose: { x: pose.x, y: pose.y, yaw: pose.yaw }, scan: sample.scan, execution }
    }
  })
  const ownsNavigation = computed(() => !!operator.value && status.value?.mode === 'MANAGED_NAVIGATION' &&
    !!status.value.sessionId && status.value.operator === operator.value)
  const localizationIssue = computed(() => live.value?.navigation?.localizationIssue)
  const localizationReady = computed(() => !!frame.value?.scan.length && localizationIssue.value === '')
  const activePointGoal = computed(() => {
    const local = pointGoal.value
    if (local && pending(local.result)) return local
    const state = status.value
    const result = state?.lastOperation
    if (ownsNavigation.value && state && !state.patrolActive && result && pending(result) && ['NAV_GOAL', 'NAV_CANCEL'].includes(result.kind)) {
      return { id: result.goalId || result.opId, sessionId: state.sessionId, name: '', result }
    }
  })
  const busy = computed(() => !!phase.value || !!activePointGoal.value || !!status.value?.execution || pending(status.value?.lastOperation))
  const canTestPoint = computed(() => canOperate.value && ownsNavigation.value && !!frame.value &&
    !busy.value && !calibration.value && !status.value?.patrolActive)
  const pointBlockReason = computed(() => {
    const state = status.value
    if (!ownsNavigation.value || !frame.value) return '请先准备导航并完成定位'
    if (!state?.singleGoalEnabled) return reasons.SINGLE_GOAL_DISABLED
    // Stock ROSOrin does not report this field. Honor an explicit veto when provided.
    if (state.safety !== undefined && state.safety?.ready !== true) return '车端暂不允许导航'
    if (!frame.value.scan.length) return '等待雷达扫描'
    if (!localizationReady.value) return localizationIssue.value ? describeError(new Error(localizationIssue.value)) : '等待车端提供定位质量'
    const lifecycle = live.value?.navigation?.lifecycle
    if (lifecycle?.bt_navigator !== 'active' || lifecycle.controller_server !== 'active') return '等待 Nav2 导航服务就绪'
    if (!state.stationary) return '等待小车停稳'
    if (state.keepout && !state.filterReady) return reasons.KEEPOUT_NOT_READY
    if (!state.goalWindow) return '等待车端更新导航状态'
    return ''
  })
  const canNavigateToPoint = computed(() => canTestPoint.value && !pointBlockReason.value &&
    !previewing.value && !status.value?.previewBusy)
  const pointNavigationHint = computed(() => {
    if (status.value?.previewBusy && !previewing.value && !activePointGoal.value) return '等待本次路径规划结束'
    if (activePointGoal.value) {
      const goal = activePointGoal.value
      if (readError.value) return '车端通信中断，正在核对本次导航'
      if (goal.result.reason === 'GOAL_RESULT_UNKNOWN') return reasons.GOAL_RESULT_UNKNOWN
      if (goal.result.state === 'UNCONFIRMED' || goal.result.reason === 'STOP_UNCONFIRMED') return reasons.STOP_UNCONFIRMED
      if (stoppingPoint.value || ['CANCEL_ACCEPTED', 'CANCEL_REQUESTED'].includes(goal.result.reason ?? '')) return '正在停止本次导航'
      if (goal.result.reason === 'WAITING_STOP_OBSERVATION') return '正在确认小车停稳'
      if (pointMessage.value) return pointMessage.value
      return goal.name ? `正在前往「${goal.name}」` : '正在执行单点导航'
    }
    if (readError.value) return '当前位置和扫描暂不可用，正在重新连接'
    if (liveError.value) return liveError.value
    return pointMessage.value || pointBlockReason.value
  })
  const canPrepare = computed(() => canOperate.value && !!map.value && status.value?.mode === 'IDLE' &&
    !busy.value && !status.value.patrolActive)
  const canExit = computed(() => canOperate.value && ownsNavigation.value && !busy.value && !status.value?.patrolActive)
  const calibrationKey = computed(() => ownsNavigation.value && !status.value?.patrolActive &&
    live.value?.navigation?.lifecycle.amcl === 'active' ? `${status.value?.sessionId}:${live.value.revision}` : '')
  const canCalibrate = computed(() => canOperate.value && !previewing.value && !busy.value && !!calibrationKey.value &&
    (!frame.value || frame.value.scan.length > 0))

  watch(calibrationKey, () => { calibration.value = undefined }, { flush: 'sync' })
  watch(frame, pose => { if (!pose && calibration.value?.base) calibration.value = undefined }, { flush: 'sync' })
  watch(canOperate, allowed => { if (!allowed) calibration.value = undefined }, { flush: 'sync' })

  const statusMessage = computed(() => {
    const state = status.value
    const running = state?.lastOperation
    if (confirmingOperation.value) return '通信暂时中断，正在按原编号查询作业'
    if (running?.state === 'RUNNING' && running.kind === 'SET_INITIAL_POSE' && running.reason === 'CHECKING_LOCALIZATION') {
      return '正在核对定位并刷新障碍'
    }
    if (phase.value) return phases[phase.value]
    if (error.value) return error.value
    if (readError.value) return readError.value
    if (!state) return readbackMessage.value || '正在读取车端状态'
    if (state.patrolActive) return '巡检任务占用中'
    if (running?.state === 'RUNNING' && running.kind in phases) return phases[running.kind as OperationKind]
    if (state.mode === 'STARTING_MAPPING' || state.mode === 'STOPPING_MAPPING' ||
        state.mode === 'MANAGED_MAPPING' || state.mode === 'EXTERNAL_MAPPING') return '小车正在建图或切换建图状态'
    if (state.mode === 'STOPPING_NAVIGATION') return '正在退出导航'
    if (state.mode === 'EXTERNAL') return '小车正由厂商模式占用'
    const expected = map.value
    if (!expected) return '请选择并加载地图资产'
    if (state.mode !== 'MANAGED_NAVIGATION') return '车端空闲，可以准备导航'
    const owner = ownsNavigation.value ? '' : ' · 其他操作员的导航会话'
    if (!sameMap(expected, state)) {
      const name = state.navigationMap?.displayName || state.navigationMap?.name
      return (name ? `车端已加载「${name}」，与所选地图版本不一致` : '车端导航地图版本待核对') + owner
    }
    if (liveError.value) return liveError.value + owner
    if (!state.ready || !live.value) return '等待车端实时地图核验' + owner
    const filter = state.keepout ? (state.filterReady ? ' · 禁行区已核验' : ' · 等待禁行区过滤器') : ''
    let localization = '等待定位'
    if (frame.value) {
      if (localizationReady.value) localization = '定位就绪'
      else if (!frame.value.scan.length) localization = '等待雷达扫描'
      else if (localizationIssue.value === 'RECHECKING_LOCALIZATION') localization = '车端正在自动复核定位'
      else if (localizationIssue.value) localization = `定位不稳定 · ${describeError(new Error(localizationIssue.value))}`
      else localization = '等待车端提供定位质量'
    }
    return localization + filter + owner
  })

  // A slow scan must not block the status poll or make an active session look disconnected.
  const liveSession = computed(() => {
    const state = status.value
    const expected = map.value
    if (!expected || state?.mode !== 'MANAGED_NAVIGATION' || !state.ready || !state.sessionId ||
        !sameMap(expected, state) || phase.value === 'NAV_STOP') return
    return [robotId.value, state.sessionId, state.navigationMap?.gridSha256, state.liveRevision].join(':')
  })
  watch(liveSession, (session, _, onCleanup) => {
    live.value = undefined
    liveError.value = ''
    if (!session) return

    const controller = new AbortController()
    const base = `/robots/${encodeURIComponent(robotId.value)}`
    const grid = status.value?.navigationMap?.gridSha256
    const revision = status.value?.liveRevision
    let known = revision && /^[a-f0-9]{64}$/.test(revision) ? revision : ''
    let pollTimer: number
    let expiryTimer: number
    function expire(message: string) {
      window.clearTimeout(expiryTimer)
      live.value = undefined
      liveError.value = message
    }
    async function pollLive() {
      const epoch = statusEpoch
      const started = performance.now()
      const signal = AbortSignal.any([controller.signal, AbortSignal.timeout(READ_TIMEOUT_MS)])
      try {
        const update = await http.get<LiveState>(`${base}/live?known=${known}`, { signal })
        signal.throwIfAborted()
        if (epoch !== statusEpoch) return
        if (!update.revision || update.navigation?.gridSha256 !== grid || (revision && update.revision !== revision)) {
          expire('正在重新核对导航地图')
          return
        }
        if (/^[a-f0-9]{64}$/.test(update.revision)) known = update.revision
        live.value = update
        liveError.value = ''
        window.clearTimeout(expiryTimer)
        expiryTimer = window.setTimeout(() => expire('实时车位与扫描已过期，正在重试'), READ_TIMEOUT_MS)
      } catch (failure) {
        if (controller.signal.aborted || epoch !== statusEpoch) return
        expire(signal.aborted ? '实时车位与扫描读取超时，正在重试' :
          failure instanceof ApiError ? `实时车位与扫描读取失败（${failure.status}），正在重试` : '实时车位与扫描连接中断，正在重试')
      } finally {
        if (!controller.signal.aborted) {
          pollTimer = window.setTimeout(pollLive, nextPollDelay(started))
        }
      }
    }
    onCleanup(() => {
      controller.abort()
      window.clearTimeout(pollTimer)
      window.clearTimeout(expiryTimer)
    })
    void pollLive()
  }, { flush: 'sync' })

  watch([robotId, map, selection, operator], ([id], _, onCleanup) => {
    window.clearTimeout(planTimer)
    planFresh.value = false
    onCleanup(() => window.clearTimeout(planTimer))
    status.value = undefined
    live.value = undefined
    phase.value = undefined
    error.value = ''
    readError.value = ''
    readbackMessage.value = ''
    confirmingOperation.value = false
    calibration.value = undefined
    pointMessage.value = ''
    if (!pending(pointGoal.value?.result)) pointGoal.value = undefined
    context = undefined
    if (!id) return

    const controller = new AbortController()
    context = controller
    let pollTimer: number
    let expiryTimer: number
    const base = `/robots/${encodeURIComponent(id)}`
    function disconnect(message: string) {
      window.clearTimeout(expiryTimer)
      status.value = undefined
      live.value = undefined
      readError.value = message
    }

    async function poll() {
      const epoch = statusEpoch
      const started = performance.now()
      const signal = AbortSignal.any([controller.signal, AbortSignal.timeout(READ_TIMEOUT_MS)])
      try {
        const state = await http.get<RobotStatus>(`${base}/operations?active=true`, { signal })
        signal.throwIfAborted()
        const goal = pointGoal.value
        if (goal && pending(goal.result)) {
          const recent = state.lastOperation
          let result = recent && (recent.goalId || recent.opId) === goal.id ? recent : undefined
          if (!result && goal.submitted) {
            try {
              result = await http.get<OperationResult>(`${base}/operations/${goal.id}`, { signal })
            } catch (reason) {
              if (!(reason instanceof ApiError && reason.status === 404)) throw reason
            }
          }
          if (!controller.signal.aborted && pointGoal.value?.id === goal.id) {
            if (result) readPointResult(goal, result)
            else if (goal.submitted) {
              pointGoal.value = undefined
              pointMessage.value = state.sessionId !== goal.sessionId ? '导航会话已结束' : '车端没有确认接收到本次导航'
            }
          }
        }
        signal.throwIfAborted()
        if (epoch === statusEpoch) {
          window.clearTimeout(planTimer)
          const run = state.execution
          const ttl = 2000 - (run?.ageMs ?? 2000) - (performance.now() - started)
          planFresh.value = !!run?.stamp && !!run.plan && run.plan.length >= 2 && run.plan.length <= 200 &&
            run.plan.every(p => p.length === 2 && p.every(Number.isFinite)) && ttl > 0 && ttl <= 2000
          if (planFresh.value) planTimer = window.setTimeout(() => { planFresh.value = false }, ttl)
          status.value = state
          readError.value = ''
          readbackMessage.value = ''
          window.clearTimeout(expiryTimer)
          expiryTimer = window.setTimeout(() => disconnect('车端数据已超时，正在重新连接'), READ_TIMEOUT_MS)
        }
      } catch (failure) {
        if (controller.signal.aborted) return
        const code = failure instanceof ApiError ? failure.status : undefined
        disconnect(code === 403 ? '当前账号没有机器人管理权限' :
          code === 404 ? '小车未配置地图与导航接口' : '车端通信中断，正在重试')
        if (code === 403 || code === 404) return
      }
      pollTimer = window.setTimeout(poll, nextPollDelay(started))
    }

    onCleanup(() => {
      controller.abort()
      window.clearTimeout(pollTimer)
      window.clearTimeout(expiryTimer)
    })
    void poll()
  }, { immediate: true, flush: 'sync' })

  async function run(action: (base: string, signal: AbortSignal) => Promise<void>) {
    if (!context || busy.value || !canOperate.value) return
    const signal = context.signal
    const base = `/robots/${encodeURIComponent(robotId.value)}/operations`
    error.value = ''
    try {
      await action(base, signal)
    } catch (failure) {
      if (!signal.aborted) error.value = `失败 · ${describeError(failure)}`
    } finally {
      if (!signal.aborted) {
        phase.value = undefined
        confirmingOperation.value = false
      }
    }
  }

  async function submit(base: string, signal: AbortSignal, kind: OperationKind, params: Record<string, string | number>) {
    signal.throwIfAborted()
    phase.value = kind
    const key = `route-navigation:${operator.value}:${base}:${kind}`
    const signature = JSON.stringify(params)
    const pending = JSON.parse(sessionStorage.getItem(key) || 'null') as { id: string; signature: string } | null
    const requestId = pending?.signature === signature ? pending.id : operationRequestId()
    sessionStorage.setItem(key, JSON.stringify({ id: requestId, signature }))
    const timed = () => AbortSignal.any([signal, AbortSignal.timeout(8000)])
    let result: OperationResult | undefined
    try {
      result = await http.post<OperationResult>(base, { requestId, kind, params }, undefined, { signal: timed() })
    } catch (failure) {
      signal.throwIfAborted()
      if (!canRetryOperationRead(failure)) {
        if (failure instanceof ApiError && failure.status < 500) sessionStorage.removeItem(key)
        throw failure
      }
      confirmingOperation.value = true
    }
    // A stage may fetch three files with independent twenty-second deadlines.
    const deadline = performance.now() + 100_000
    const discoveryDeadline = performance.now() + 20_000
    while (!result || result.state === 'RUNNING') {
      if (performance.now() >= (result ? deadline : discoveryDeadline)) {
        throw new Error(`暂未确认车端作业结果（编号 ${requestId}）`)
      }
      await waitForPoll(signal)
      signal.throwIfAborted()
      try {
        result = await http.get<OperationResult>(`${base}/${encodeURIComponent(requestId)}`, { signal: timed() })
        confirmingOperation.value = false
      } catch (failure) {
        signal.throwIfAborted()
        // The POST can reach the robot after a concurrent first query returns 404.
        if (!canRetryOperationRead(failure) && !(!result && failure instanceof ApiError && failure.status === 404)) throw failure
        confirmingOperation.value = true
      }
    }
    signal.throwIfAborted()
    sessionStorage.removeItem(key)
    if (result.state !== 'SUCCEEDED') throw new Error(result.reason || '车端作业未完成')
    if (kind !== 'MAP_STAGE') {
      // Wait for a new readback before offering controls based on the old mode.
      statusEpoch++
      readbackMessage.value = kind === 'NAV_STOP' ? '车端空闲' : '等待定位'
      live.value = undefined
      status.value = undefined
    }
  }

  async function prepare(deploymentId?: string) {
    const expected = map.value
    const state = status.value
    if (!expected || !state || !canOperate.value || busy.value) return
    if (deploymentId && state.mode === 'MANAGED_NAVIGATION' && sameMap(expected, state)) {
      if (state.keepout?.deploymentId === deploymentId) {
        error.value = ''
      } else {
        error.value = '请先退出当前导航，再按此部署准备导航'
      }
      return
    }
    if (!canPrepare.value) return
    await run(async (base, signal) => {
      const params = { mapAssetId: expected.id }
      const loadParams = deploymentId ? { ...params, deploymentId } : params
      if (sameMap(expected, state)) {
        try {
          await submit(base, signal, 'MAP_LOAD', loadParams)
          return
        } catch (failure) {
          if (!(failure instanceof Error) || !['MAP_NOT_STAGED', 'MAP_FILE_MISMATCH'].includes(failure.message)) throw failure
        }
      }
      await submit(base, signal, 'MAP_STAGE', params)
      const staged = await http.get<RobotStatus>(`${base}?active=true`, {
        signal: AbortSignal.any([signal, AbortSignal.timeout(8000)]),
      })
      if (!sameMap(expected, staged)) throw new Error('MAP_FILE_MISMATCH')
      await submit(base, signal, 'MAP_LOAD', loadParams)
    })
  }

  async function exit() {
    const state = status.value
    if (!state || !canExit.value) return
    calibration.value = undefined
    await run(async (base, signal) => {
      await submit(base, signal, 'NAV_STOP', { sessionId: state.sessionId })
    })
  }

  function beginCalibration() {
    if (!canCalibrate.value) return
    error.value = ''
    calibration.value = { base: frame.value, pose: frame.value?.pose }
  }

  function previewPose(pose: RobotPose) {
    if (calibration.value && !phase.value) calibration.value = { ...calibration.value, pose }
  }

  async function confirmCalibration() {
    const pose = calibration.value?.pose
    const sessionId = status.value?.sessionId
    const revision = live.value?.revision
    if (!pose || !sessionId || !revision || !calibrationKey.value || busy.value) return
    await run(async (base, signal) => {
      try {
        await submit(base, signal, 'SET_INITIAL_POSE', { sessionId, revision, ...pose })
      } catch (failure) {
        if (!(failure instanceof Error) || !['LOCALIZATION_NOT_STABLE', 'LOCALIZATION_UNCERTAIN',
          'LOCALIZATION_SCAN_MISSING', 'AMCL_UPDATE_UNCONFIRMED'].includes(failure.message)) throw failure
        // AMCL accepted the pose. Resume live feedback while the car checks new estimates.
        statusEpoch++
        live.value = undefined
      }
      calibration.value = undefined
    })
  }

  function readPointResult(goal: NonNullable<typeof pointGoal.value>, result: OperationResult) {
    if (pointGoal.value?.id !== goal.id) return
    if (!pending(pointGoal.value.result) && pending(result)) return
    pointGoal.value = { ...goal, result, submitted: true }
    if (result.state === 'SUCCEEDED') pointMessage.value = `已到达「${goal.name}」并停稳`
    else if (result.state === 'CANCELED') pointMessage.value = result.reason && result.reason !== 'OPERATOR_CANCEL'
      ? `本次导航已停止 · ${describeError(new Error(result.reason))}` : '本次导航已停止'
    else if (!pending(result)) pointMessage.value = `导航未完成 · ${describeError(new Error(result.reason || result.state))}`
    else if (pointMessage.value.startsWith('提交回执中断')) pointMessage.value = ''
  }

  async function navigateToPoint(point: RobotPose & { name: string }) {
    const state = status.value
    const revision = live.value?.revision
    if (!canNavigateToPoint.value || !state?.goalWindow || !revision || !context) return
    const id = operationRequestId()
    const goal = {
      id, sessionId: state.sessionId, name: point.name, submitted: false,
      result: { opId: id, kind: 'NAV_GOAL', state: 'RUNNING' },
    }
    pointGoal.value = goal
    pointMessage.value = ''
    const signal = AbortSignal.any([context.signal, AbortSignal.timeout(8000)])
    const params = { sessionId: state.sessionId, revision, goalWindow: state.goalWindow, x: point.x, y: point.y, yaw: point.yaw }
    try {
      const result = await http.post<OperationResult>(`/robots/${encodeURIComponent(robotId.value)}/operations`,
        { requestId: id, kind: 'NAV_GOAL', params }, undefined, { signal })
      readPointResult(goal, result)
    } catch (failure) {
      if (pointGoal.value !== goal) return
      if (failure instanceof ApiError && failure.status < 500) {
        pointGoal.value = undefined
        pointMessage.value = `导航未完成 · ${describeError(failure)}`
      } else {
        pointGoal.value = { ...goal, submitted: true }
        pointMessage.value = '提交回执中断，正在核对车端作业'
      }
    }
  }

  async function stopPointNavigation() {
    const goal = activePointGoal.value
    if (!goal || !robotId.value || !canOperate.value || stoppingPoint.value) return
    stoppingPoint.value = true
    try {
      const result = await http.post<OperationResult>(`/robots/${encodeURIComponent(robotId.value)}/operations`, {
        requestId: operationRequestId(), kind: 'NAV_CANCEL', params: { sessionId: goal.sessionId, goalId: goal.id },
      }, undefined, { signal: AbortSignal.timeout(8000) })
      if (pointGoal.value && result.state !== 'RUNNING') readPointResult(pointGoal.value, result)
      pointMessage.value = result.state === 'RUNNING' ? '正在确认停止' : pointMessage.value
    } catch (failure) {
      pointMessage.value = `停止回执未确认 · ${describeError(failure)}`
    } finally {
      stoppingPoint.value = false
    }
  }

  function clearPreview() {
    previewRequest?.abort()
    previewRequest = undefined
    previewing.value = false
    preview.value = undefined
    previewMessage.value = ''
  }

  const previewKey = computed(() => {
    const state = status.value
    const current = map.value
    if (!state || !current || !sameMap(current, state) || !canTestPoint.value || pointBlockReason.value ||
        !state.pathPreviewEnabled || state.liveRevision !== live.value?.revision) return ''
    return JSON.stringify([selection.value, robotId.value, operator.value, current.id, state.sessionId,
      state.liveRevision, state.keepout?.deploymentId, state.keepout?.routeSha])
  })
  const canPreview = computed(() => canNavigateToPoint.value && !!previewKey.value)
  watch(previewKey, clearPreview, { flush: 'sync' })

  async function previewPath(legs: PreviewLeg[], label: string) {
    if (!context || !previewKey.value || !canPreview.value || !legs.length) return
    clearPreview()
    const request = new AbortController()
    previewRequest = request
    previewing.value = true
    const key = previewKey.value
    const result: RoutePreview = { segments: [], lengthM: 0, maxErrorM: 0, label }
    let segment = ''
    try {
      for (const leg of legs) {
        segment = leg.name
        previewMessage.value = '正在规划 ' + segment
        const state = status.value!
        const requestId = operationRequestId()
        const params = {
          sessionId: state.sessionId, revision: state.liveRevision, goalWindow: state.goalWindow,
          deploymentId: state.keepout?.deploymentId ?? '', start: leg.start, target: leg.target,
        }
        const signal = AbortSignal.any([context.signal, request.signal, AbortSignal.timeout(7500)])
        const response = await http.post<PlanResult>(`/robots/${encodeURIComponent(robotId.value)}/operations`,
          { requestId, kind: 'NAV_PREVIEW', params }, undefined, { signal })
        signal.throwIfAborted()
        if (previewRequest !== request || key !== previewKey.value) return
        if (response.opId !== requestId || response.sessionId !== params.sessionId ||
            response.revision !== params.revision || response.deploymentId !== params.deploymentId ||
            !Number.isFinite(response.lengthM) || response.lengthM < 0 ||
            !Number.isFinite(response.endpointErrorM) || response.endpointErrorM < 0 || response.endpointErrorM > 0.1 ||
            !Array.isArray(response.plan) || response.plan.length < 2 || response.plan.length > 200 ||
            !response.plan.every(p => Array.isArray(p) && p.length === 2 && p.every(Number.isFinite))) {
          throw new Error('PREVIEW_INVALID')
        }
        const last = response.plan[response.plan.length - 1]
        if (Math.hypot(last[0] - leg.target.x, last[1] - leg.target.y) > 0.1) throw new Error('PLAN_ENDPOINT_MISMATCH')
        result.segments.push(response.plan)
        result.lengthM += response.lengthM
        result.maxErrorM = Math.max(result.maxErrorM, response.endpointErrorM)
      }
      preview.value = result
      previewMessage.value = ''
    } catch (failure) {
      if (previewRequest === request) previewMessage.value = segment + ' · ' + describeError(failure)
    } finally {
      if (previewRequest === request) {
        previewRequest = undefined
        previewing.value = false
      }
    }
  }

  const displayedFrame = computed(() => {
    if (phase.value === 'NAV_STOP') return undefined
    const current = frame.value
    return current && preview.value && !current.execution ? { ...current, preview: preview.value } : current
  })
  return {
    status, statusMessage, frame: displayedFrame, phase, canPrepare, canExit, canCalibrate,
    calibration, prepare, exit, beginCalibration, previewPose, confirmCalibration,
    canNavigateToPoint, activePointGoal, pointNavigationHint, pointMessage, stoppingPoint,
    navigateToPoint, stopPointNavigation,
    previewPath, preview, previewing, previewMessage, canPreview, clearPreview,
    cancelCalibration: () => { calibration.value = undefined },
  }
}
