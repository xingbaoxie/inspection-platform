import type { LiveState } from '@/composables/useRobotLive'
import type { Robot } from '@/types'
import type { RobotHeartbeatStatus } from '@/types/robotHeartbeat'
import type { NavigationMapStatus } from '@/utils/routeDeployment'
import { connectionLabel, supportsRobotLive } from './robotHeartbeatStatus'

export interface OperationStatus extends NavigationMapStatus {
  liveRevision?: string
  patrolActive?: boolean
  lastOperation?: { kind: string; state: string; reason?: string }
}
export const modes: Record<string, string> = {
  IDLE: '空闲',
  MANAGED_MAPPING: '受管建图',
  EXTERNAL_MAPPING: '外部建图',
  MANAGED_NAVIGATION: '受管导航',
  STOPPING_NAVIGATION: '退出导航中',
  EXTERNAL: '外部模式',
}
export const nodes = ['map_server', 'amcl', 'bt_navigator', 'controller_server']
export const sensors = [
  ['激光雷达', '/scan_raw'],
  ['里程计', '/odom'],
  ['惯性测量单元 IMU', '/imu'],
  ['彩色相机 RGB', '/ascamera/camera_publisher/rgb0/image'],
] as const
export function sensorRows(data: LiveState, elapsed = 0) {
  return sensors.map(([name, topic]) => {
    const age = data.health.topics[topic]?.ageMs
    const ms = age == null ? undefined : age + elapsed
    return { name, topic, ms, ok: ms != null && ms <= 2000 }
  })
}
export function ageLabel(ms?: number) {
  if (ms == null) return '未上报'
  return ms < 1000 ? Math.round(ms) + ' ms 前' : (ms / 1000).toFixed(1) + ' 秒前'
}
export function voltage(data?: LiveState, elapsed = 0) {
  const b = data?.health.battery
  if (!b || b.millivolts <= 0) return '未上报'
  if (b.ageMs + elapsed > 3000) return '采样已过期'
  return (b.millivolts / 1000).toFixed(2) + ' V'
}
export function mapMatch(op?: OperationStatus, live?: LiveState) {
  if (!op?.navigationMap?.gridSha256 || !op.liveRevision || !live?.revision || !live.navigation?.gridSha256)
    return undefined
  return op.liveRevision === live.revision && op.navigationMap.gridSha256 === live.navigation.gridSha256
}
export function liveProblem(data: LiveState, elapsed = 0) {
  const stale = sensorRows(data, elapsed).find((item) => !item.ok)
  return stale ? stale.name + (stale.ms == null ? '未上报' : '数据滞后') : ''
}
export function robotProblem(
  robot: Robot,
  h?: RobotHeartbeatStatus,
  liveIssue = '',
  busy = robot.status === 'BUSY'
) {
  if (h && !h.online) return connectionLabel(h.connectionStatus)
  if (!h && robot.status === 'OFFLINE') return '离线'
  if (liveIssue || supportsRobotLive(h?.softwareVersion)) return liveIssue
  const t = robot.telemetry
  if (t?.bridgeReachable === false) return '通信异常'
  if ((t?.lastScanAgeSec ?? 0) > 15) return '雷达数据滞后'
  if (t?.patrolState === 'failed') return '巡检异常'
  return busy && t?.nav2Status === 'not_running' ? '导航未启动' : ''
}
