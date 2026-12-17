import { describe, expect, it } from 'vitest'
import type { RobotHeartbeatStatus } from '@/types/robotHeartbeat'
import { connectionLabel, heartbeatListState, heartbeatVisual, offlineReasonLabel, supportsRobotLive } from './robotHeartbeatStatus'

const base: RobotHeartbeatStatus = {
  robotId: 'robot-001',
  connectionStatus: 'CONNECTED',
  online: true,
  source: { name: 'inspection-bridge', bridgeConfigured: true },
  acceptedEventSequence: 0,
}

describe('robotHeartbeatStatus', () => {
  it('新旧车端心跳均可启用实时预览，缺失或其他版本保持关闭', () => {
    expect(supportsRobotLive('inspection-robot/1')).toBe(true)
    expect(supportsRobotLive('rosorin-observer/1')).toBe(true)
    expect(supportsRobotLive('inspection-robot-sim/1')).toBe(false)
    expect(supportsRobotLive(null)).toBe(false)
    expect(supportsRobotLive()).toBe(false)
  })

  it('显示在线与离线状态', () => {
    expect(heartbeatVisual(base)).toBe('success')
    expect(connectionLabel('CONNECTED')).toBe('已连接')
    expect(heartbeatVisual({ ...base, online: false, connectionStatus: 'OFFLINE', offlineReason: 'HEARTBEAT_TIMEOUT' })).toBe('danger')
    expect(offlineReasonLabel('HEARTBEAT_TIMEOUT')).toContain('12 秒')
  })

  it('区分空数据与接口失败', () => {
    expect(heartbeatListState([], false)).toBe('empty')
    expect(heartbeatListState([], true)).toBe('failed')
  })
})
