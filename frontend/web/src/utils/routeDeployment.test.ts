import { describe, expect, it } from 'vitest'
import type { RobotHeartbeatStatus } from '@/types/robotHeartbeat'
import type { RouteDeployment } from '@/types/routeDeployment'
import { compareLoadedMap, DEPLOYMENT_STATE_LABELS, deploymentEligibility, shouldPollDeployment, visibleDeploymentAudit } from './routeDeployment'

const online: RobotHeartbeatStatus = {
  robotId: 'robot-1', connectionStatus: 'CONNECTED', online: true,
  source: { name: 'inspection-bridge', bridgeConfigured: true }, acceptedEventSequence: 0,
}

const deployment: RouteDeployment = {
  id: 'deploy-1', routeRevisionId: 'revision-1', robotId: 'robot-1', requestId: 'request-1', state: 'UNKNOWN', attemptCount: 2,
  routeContentSha256: 'a'.repeat(64), mapAssetId: 'map-1', mapImageSha256: 'b'.repeat(64), createdAt: '2026-07-14T00:00:00Z', updatedAt: '2026-07-14T00:00:00Z', stateVersion: 2,
  errorCode: 'BRIDGE_HTTP_503', errorMessage: 'Bridge 服务暂不可用',
}

describe('路线部署管理端', () => {
  it('只允许已配置、在线且 Bridge 可达的机器人部署', () => {
    expect(deploymentEligibility(online)).toEqual({ eligible: true, reason: '可部署' })
    expect(deploymentEligibility({ ...online, online: false }).reason).toContain('离线')
    expect(deploymentEligibility({ ...online, connectionStatus: 'BRIDGE_UNREACHABLE' }).reason).toBe('Bridge 不可达')
    expect(deploymentEligibility({ ...online, source: { name: 'inspection-bridge', bridgeConfigured: false } }).reason).toContain('未配置')
  })

  it('展示部署状态并只轮询尚未有确定结果的状态', () => {
    expect(DEPLOYMENT_STATE_LABELS.READY_FOR_ROBOT).toBe('Bridge 已就绪，待机器人领取任务')
    expect(shouldPollDeployment('PENDING')).toBe(true)
    expect(shouldPollDeployment('UNKNOWN')).toBe(true)
    expect(shouldPollDeployment('FAILED')).toBe(false)
  })

  it('仅对已核验的实时栅格比较资产编号及冻结的 PGM 摘要', () => {
    const map = { assetId: deployment.mapAssetId, name: 'm1', pgmSha256: deployment.mapImageSha256, gridSha256: 'c'.repeat(64) }
    const status = { mode: 'MANAGED_NAVIGATION', ready: true, navigationMap: map }
    expect(compareLoadedMap(deployment, status)).toContain('与路线修订一致')
    expect(compareLoadedMap(deployment, { ...status, ready: false })).toContain('尚无')
    expect(compareLoadedMap({ ...deployment, mapAssetId: 'other' }, status)).toContain('不一致')
    expect(compareLoadedMap({ ...deployment, mapImageSha256: map.gridSha256 }, status)).toContain('不一致')
  })

  it('失败摘要与轮询更新所用对象不包含敏感字段', () => {
    const audit = visibleDeploymentAudit({ ...deployment, state: 'FAILED' })
    expect(audit.state).toBe('FAILED')
    expect(audit.errorMessage).toBe('Bridge 服务暂不可用')
    expect(audit).not.toHaveProperty('bridgeToken')
    expect(audit).not.toHaveProperty('robotToken')
    expect(audit).not.toHaveProperty('internalUrl')
  })
})
