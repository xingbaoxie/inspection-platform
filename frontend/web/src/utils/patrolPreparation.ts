import { http } from '@/api/http'
import { resourcesApi } from '@/api/resources'
import type { TaskStartEligibility } from '@/types'
import { operationRequestId } from './operationRequestId'

type Operation = { opId: string; state: string; reason?: string }
type Navigation = {
  sessionId: string
  mode: string
  ready: boolean
  navigationMap?: { assetId: string; pgmSha256: string }
  liveRevision: string
}

const hints: Record<string, string> = {
  OWNER_CONFLICT: '当前导航由其他账号管理，请由原账号完成定位或结束会话',
  NOT_MANAGED_NAVIGATION: '导航会话不可用，请检查当前导航状态',
  INSUFFICIENT_SCAN: '有效雷达帧不足，请保持小车静止并检查雷达遮挡',
  OUTSIDE_START_AREA: '请将小车放在距路线起点 0.6 米以内',
  NAV_OR_FILTER_NOT_READY: '导航或禁行区未就绪，请在路线规划查看状态',
  ROBOT_NOT_STATIONARY: '请等待小车静止后重新确认',
  AMBIGUOUS_START_POSE: '雷达匹配存在多个可能位置',
  LOW_START_CONFIDENCE: '雷达与起点地图匹配度不足',
  AMCL_START_MISMATCH: '定位结果与雷达估算不一致',
}

export async function preparePatrol(initial: TaskStartEligibility, signal: AbortSignal,
  stage: (text: string) => void) {
  const base = `/robots/${encodeURIComponent(initial.robotId)}/operations`
  function guard() {
    if (signal.aborted || document.hidden) throw new Error('已终止自动启动')
  }
  async function check() {
    guard()
    const current = await resourcesApi.getTaskStartEligibility(initial.taskId)
    guard()
    if (current.executionId !== initial.executionId || current.robotId !== initial.robotId ||
        current.routeRevisionId !== initial.routeRevisionId || current.routeContentSha256 !== initial.routeContentSha256 ||
        current.mapImageSha256 !== initial.mapImageSha256 ||
        (current.deploymentId && current.deploymentId !== initial.deploymentId)) {
      throw new Error('任务、机器人或部署已变更，请重新确认')
    }
    return current
  }
  async function run(kind: string, params: Record<string, string>) {
    guard()
    const requestId = operationRequestId()
    let op = await http.post<Operation>(base, { requestId, kind, params }, undefined, { signal })
    while (op.state === 'RUNNING') {
      guard()
      await new Promise(resolve => setTimeout(resolve, 900))
      guard()
      op = await http.get<Operation>(`${base}/${requestId}`, { signal })
    }
    guard()
    if (op.state !== 'SUCCEEDED' || op.opId !== requestId) {
      const code = op.reason || op.state
      throw new Error(hints[code] || code)
    }
  }

  stage('复核任务版本和设备状态')
  let current = await check()
  const plan = current.navigationPreparation
  if (plan) {
    if (!initial.navigationPreparation || plan.deploymentId !== initial.deploymentId)
      throw new Error('导航状态已变化，请重新确认')
    const { mapAssetId, deploymentId } = plan
    if (plan.stageMap) {
      stage('同步任务地图')
      await run('MAP_STAGE', { mapAssetId })
    }
    if (plan.loadMap) {
      stage('启动导航并加载任务地图')
      await run('MAP_LOAD', plan.keepout ? { mapAssetId, deploymentId } : { mapAssetId })
    }
    stage('匹配起点雷达并等待 AMCL 定位稳定')
    const nav = await http.get<Navigation>(base + '?active=true', { signal })
    if (nav.mode !== 'MANAGED_NAVIGATION' || !nav.ready || !nav.sessionId || !nav.liveRevision ||
        (plan.sessionId && plan.sessionId !== nav.sessionId) ||
        nav.navigationMap?.assetId !== mapAssetId || nav.navigationMap.pgmSha256 !== initial.mapImageSha256)
      throw new Error('导航会话或地图不匹配，请在路线规划中核对')
    await run('AUTO_LOCALIZE', { sessionId: nav.sessionId, revision: nav.liveRevision, deploymentId })
    stage('复核定位和巡检启动条件')
    current = await check()
  }
  if (!current.remoteImmediateStartEligible || current.deploymentId !== initial.deploymentId)
    throw new Error(current.remoteImmediateStartIneligibleReason || '启动条件未满足')
}
