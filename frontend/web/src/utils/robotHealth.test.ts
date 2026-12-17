import { describe, it, expect } from 'vitest'
import type { LiveState } from '@/composables/useRobotLive'
import type { Robot } from '@/types'
import type { RobotHeartbeatStatus } from '@/types/robotHeartbeat'
import { liveProblem, robotProblem, voltage, mapMatch, type OperationStatus } from './robotHealth'

const robot: Robot = { id: 'r', name: 'unit', serialNo: 'unit', model: 'ROSOrin', status: 'ONLINE' }
const heartbeat: RobotHeartbeatStatus = {
  robotId: 'r',
  online: true,
  connectionStatus: 'CONNECTED',
  softwareVersion: 'inspection-robot/1',
  source: { name: 'bridge', bridgeConfigured: true },
  acceptedEventSequence: 0,
}
const sample: LiveState = {
  revision: 'grid',
  scan: [],
  pose: null,
  stamp: null,
  navigation: { gridSha256: 'hash', lifecycle: {}, amclStamp: null },
  health: {
    topics: Object.fromEntries(
      ['/imu', '/odom', '/scan_raw', '/ascamera/camera_publisher/rgb0/image'].map((name) => [
        name,
        { ageMs: 50, sourceStampNs: 1 },
      ])
    ),
    battery: { millivolts: 12518, ageMs: 100 },
  },
}
describe('实车健康判定', () => {
  it('按时间判定过期，不把过期电压当作当前值', () => {
    expect(liveProblem(sample)).toBe('')
    expect(voltage(sample)).toBe('12.52 V')
    expect(voltage(sample, 3000)).toBe('采样已过期')
    expect(liveProblem(sample, 1951)).toBe('激光雷达数据滞后')
  })
  it('心跳和实时数据可以独立失联', () => {
    expect(robotProblem(robot, heartbeat, '实时接口中断')).toBe('实时接口中断')
    expect(
      robotProblem(robot, { ...heartbeat, online: false, connectionStatus: 'OFFLINE' }, liveProblem(sample))
    ).toBe('离线')
    expect(liveProblem({ ...sample, health: { topics: {} } })).toBe('激光雷达未上报')
  })
  it('会话版本和地图栅格均匹配才能确认一致', () => {
    const op: OperationStatus = {
      mode: 'MANAGED_NAVIGATION',
      ready: true,
      liveRevision: 'grid',
      navigationMap: { assetId: 'a', name: 'a', pgmSha256: 'pgm', gridSha256: 'hash' },
    }
    expect(mapMatch(op, sample)).toBe(true)
    expect(mapMatch({ ...op, liveRevision: 'old' }, sample)).toBe(false)
    expect(mapMatch(op, { ...sample, navigation: { ...sample.navigation!, gridSha256: 'other' } })).toBe(false)
    expect(mapMatch(op, undefined)).toBeUndefined()
  })
})
