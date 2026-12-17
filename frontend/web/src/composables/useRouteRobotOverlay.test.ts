import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { effectScope, ref } from 'vue'
import { http } from '@/api/http'
import { useRouteRobotOverlay } from './useRouteRobotOverlay'

const map = { id: 'office', name: 'office.yaml', yamlSha256: 'a'.repeat(64), pgmSha256: 'b'.repeat(64) }
const gridSha256 = 'c'.repeat(64)
const revision = 'd'.repeat(64)
const state = {
  mode: 'MANAGED_NAVIGATION', sessionId: 's1', operator: 'tester', ready: true,
  stationary: true, singleGoalEnabled: true, goalWindow: '1234',
  navigationMap: { ...map, assetId: map.id, gridSha256 }, liveRevision: revision,
}
const sample = {
  navigation: { gridSha256, lifecycle: { amcl: 'active', bt_navigator: 'active', controller_server: 'active' }, amclStamp: 1, localizationIssue: '' },
  revision, pose: { x: 1, y: 2, yaw: 0, ageSec: 0 }, scan: [[1, 3]],
}

describe('路线页实时数据', () => {
  let scope: ReturnType<typeof effectScope>
  beforeEach(() => {
    vi.useFakeTimers()
    vi.stubGlobal('window', globalThis)
    scope = effectScope()
  })
  afterEach(() => {
    scope.stop()
    vi.restoreAllMocks()
    vi.unstubAllGlobals()
    vi.useRealTimers()
  })
  function open() {
    return scope.run(() => useRouteRobotOverlay(ref('robot'), ref(map), ref('route'), ref('tester'), ref(true)))!
  }

  it('分段请求只走预览接口，按顺序累计长度，开始校正立即清除预览', async () => {
    vi.spyOn(http, 'get').mockImplementation(async path => path.includes('/operations') ? { ...state, pathPreviewEnabled: true } : sample)
    const post = vi.spyOn(http, 'post').mockImplementation(async (_, body: any) => ({
      opId: body.requestId, sessionId: 's1', revision, deploymentId: '', lengthM: 2, endpointErrorM: 0,
      plan: [[body.params.start.x, body.params.start.y], [body.params.target.x, body.params.target.y]],
    }))
    const view = open()
    await vi.advanceTimersByTimeAsync(1)
    const a = { x: 1, y: 2, yaw: 0 }, b = { x: 3, y: 2, yaw: 0 }
    await view.previewPath([{ name: '去程', start: a, target: b }, { name: '返程', start: b, target: a }], '往返')
    expect(post.mock.calls.map(call => (call[1] as { kind: string }).kind)).toEqual(['NAV_PREVIEW', 'NAV_PREVIEW'])
    expect(view.frame.value?.preview).toMatchObject({ lengthM: 4, segments: [[[1, 2], [3, 2]], [[3, 2], [1, 2]]] })
    view.beginCalibration()
    expect(view.frame.value?.preview).toBeUndefined()
  })

  it('取消预览后丢弃迟到的规划结果，不显示旧路径', async () => {
    vi.spyOn(http, 'get').mockImplementation(async path => path.includes('/operations') ? { ...state, pathPreviewEnabled: true } : sample)
    let finish!: () => void
    vi.spyOn(http, 'post').mockImplementation(async (_, body: any) => {
      await new Promise<void>(resolve => { finish = resolve })
      return { opId: body.requestId, sessionId: 's1', revision, deploymentId: '', lengthM: 1, endpointErrorM: 0, plan: [[1, 2], [1, 3]] }
    })
    const view = open()
    await vi.advanceTimersByTimeAsync(1)
    const pending = view.previewPath([{ name: '点2', start: null, target: { x: 1, y: 3, yaw: 0 } }], '点2')
    expect(view.canNavigateToPoint.value).toBe(false)
    view.clearPreview()
    finish()
    await pending
    expect(view.frame.value?.preview).toBeUndefined()
    expect(view.previewMessage.value).toBe('')
  })

  it('第二段不可达时只提示失败路段，不把已通过的第一段画成整条路线', async () => {
    vi.spyOn(http, 'get').mockImplementation(async path => path.includes('/operations') ? { ...state, pathPreviewEnabled: true } : sample)
    vi.spyOn(http, 'post').mockImplementation(async (_, body: any) => {
      if (body.params.start.x === 3) throw new Error('PLAN_UNAVAILABLE')
      return { opId: body.requestId, sessionId: 's1', revision, deploymentId: '', lengthM: 2, endpointErrorM: 0, plan: [[1, 2], [3, 2]] }
    })
    const view = open()
    await vi.advanceTimersByTimeAsync(1)
    const a = { x: 1, y: 2, yaw: 0 }, b = { x: 3, y: 2, yaw: 0 }
    await view.previewPath([{ name: '去程', start: a, target: b }, { name: '返程', start: b, target: a }], '往返')
    expect(view.previewMessage.value).toContain('返程')
    expect(view.preview.value).toBeUndefined()
  })

  it('使用现有车端返回的定位和导航状态，不要求试验版字段', async () => {
    vi.spyOn(http, 'get').mockImplementation(async path => path.includes('/operations') ? state : sample)
    const view = open()
    await vi.advanceTimersByTimeAsync(1)
    expect(view.statusMessage.value).toBe('定位就绪')
    expect(view.pointNavigationHint.value).toBe('')
    expect(view.canNavigateToPoint.value).toBe(true)
  })

  it.each([
    ['未停稳', { stationary: false }, {}],
    ['无雷达扫描', {}, { scan: [] }],
    ['导航服务停止', {}, { navigation: { ...sample.navigation, lifecycle: { ...sample.navigation.lifecycle, bt_navigator: 'inactive' } } }],
    ['定位不稳', {}, { navigation: { ...sample.navigation, localizationIssue: 'LOCALIZATION_NOT_STABLE' } }],
    ['禁行区未加载', { keepout: { deploymentId: 'a' }, filterReady: false }, {}],
    ['车端拒绝', { safety: { ready: false } }, {}],
    ['单点导航未启用', { singleGoalEnabled: false }, {}],
    ['无目标时间窗', { goalWindow: '' }, {}],
  ] as const)('%s时不允许下发新目标', async (_, statusPatch, livePatch) => {
    vi.spyOn(http, 'get').mockImplementation(async path =>
      path.includes('/operations') ? { ...state, ...statusPatch } : { ...sample, ...livePatch })
    const view = open()
    await vi.advanceTimersByTimeAsync(1)
    expect(view.canNavigateToPoint.value).toBe(false)
    expect(view.pointNavigationHint.value).toBeTruthy()
  })

  it('扫描迟到时仍刷新导航状态，过期点云清空，下一帧恢复', async () => {
    let reads = 0
    let scans = 0
    let resume!: () => void
    vi.spyOn(http, 'get').mockImplementation(async path => {
      if (path.endsWith('/operations?active=true')) {
        reads++
        return { ...state }
      }
      expect(path).toContain('/live?known=' + revision)
      if (++scans === 2) await new Promise<void>(resolve => { resume = resolve })
      return sample
    })
    const view = open()
    await vi.advanceTimersByTimeAsync(1)
    expect(view.frame.value?.scan).toEqual(sample.scan)
    await vi.advanceTimersByTimeAsync(3100)
    expect(reads).toBeGreaterThanOrEqual(4)
    expect(scans).toBe(2)
    expect(view.canExit.value).toBe(true)
    expect(view.canNavigateToPoint.value).toBe(false)
    expect(view.frame.value).toBeUndefined()
    expect(view.statusMessage.value).toContain('扫描已过期')
    resume()
    await vi.advanceTimersByTimeAsync(300)
    expect(view.frame.value?.scan).toEqual(sample.scan)
  })

  it('退出导航后丢弃旧会话返回的扫描，停止请求点云', async () => {
    let requests = 0
    let finish!: () => void
    vi.spyOn(http, 'get').mockImplementation(async path => {
      if (path.includes('/operations')) return requests ? { mode: 'IDLE' } : state
      requests++
      await new Promise<void>(resolve => { finish = resolve })
      return sample
    })
    const view = open()
    await vi.advanceTimersByTimeAsync(1100)
    finish()
    await vi.advanceTimersByTimeAsync(3500)
    expect(view.frame.value).toBeUndefined()
    expect(view.status.value?.mode).toBe('IDLE')
    expect(requests).toBe(1)
  })
})
