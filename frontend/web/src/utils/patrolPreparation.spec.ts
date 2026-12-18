import { afterEach, beforeEach, expect, it, vi } from 'vitest'
import type { TaskStartEligibility } from '@/types'
import { http } from '@/api/http'
import { resourcesApi } from '@/api/resources'
import { preparePatrol } from './patrolPreparation'

vi.mock('@/api/http', () => ({ http: { get: vi.fn(), post: vi.fn() } }))
vi.mock('@/api/resources', () => ({ resourcesApi: { getTaskStartEligibility: vi.fn() } }))
vi.mock('./operationRequestId', () => ({ operationRequestId: () => 'request' }))

const plan = {
  taskId: 'task', robotId: 'robot', deploymentId: 'deploy', executionId: 'execution',
  routeRevisionId: 'revision', mapImageSha256: 'hash', routeContentSha256: 'route',
  navigationPreparation: {
    loadMap: true, stageMap: false, mapAssetId: 'map', deploymentId: 'deploy', keepout: false, sessionId: '',
  },
} as TaskStartEligibility
const ready = { ...plan, navigationPreparation: undefined, remoteImmediateStartEligible: true }
const check = vi.mocked(resourcesApi.getTaskStartEligibility)
const controller = () => new AbortController()
beforeEach(() => {
  vi.stubGlobal('document', { hidden: false })
  check.mockResolvedValue(plan)
  vi.mocked(http.post).mockResolvedValue({ opId: 'request', state: 'SUCCEEDED' })
  vi.mocked(http.get).mockResolvedValue({
    mode: 'MANAGED_NAVIGATION', ready: true, sessionId: 'session', liveRevision: 'live',
    navigationMap: { assetId: 'map', pgmSha256: 'hash' },
  })
})
afterEach(() => { vi.unstubAllGlobals(); vi.resetAllMocks() })

it('loads the bound map, verifies localization in that session and rechecks eligibility', async () => {
  check.mockResolvedValueOnce(plan).mockResolvedValueOnce(ready)
  await preparePatrol(plan, controller().signal, vi.fn())
  expect(vi.mocked(http.post).mock.calls.map(call => call[1])).toEqual([
    { requestId: 'request', kind: 'MAP_LOAD', params: { mapAssetId: 'map' } },
    { requestId: 'request', kind: 'AUTO_LOCALIZE',
      params: { sessionId: 'session', revision: 'live', deploymentId: 'deploy' } },
  ])
  expect(check).toHaveBeenCalledTimes(2)
})

it('never proceeds on an unconfirmed pose or a changed execution', async () => {
  await expect(preparePatrol(plan, controller().signal, vi.fn())).rejects.toThrow('启动条件未满足')
  check.mockResolvedValueOnce({ ...ready, executionId: 'another' })
  await expect(preparePatrol(plan, controller().signal, vi.fn())).rejects.toThrow('已变更')
})

it('does not submit localization after cancel during navigation loading', async () => {
  const abort = controller()
  vi.mocked(http.post).mockImplementationOnce(async () => {
    abort.abort()
    return { opId: 'request', state: 'SUCCEEDED' }
  })
  await expect(preparePatrol(plan, abort.signal, vi.fn())).rejects.toThrow('终止')
  expect(http.post).toHaveBeenCalledTimes(1)
})

it('reuses verified navigation without writing a pose', async () => {
  check.mockResolvedValueOnce(ready)
  await preparePatrol(ready, controller().signal, vi.fn())
  expect(http.post).not.toHaveBeenCalled()
})
