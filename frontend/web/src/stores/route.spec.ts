import { beforeEach, describe, expect, it, vi } from 'vitest'
import { createPinia, setActivePinia } from 'pinia'
import type { Route } from '@/types'
import type { PageResult } from '@/types/pagination'

vi.mock('@/api/resources', () => ({
  resourcesApi: { listRouteSummaries: vi.fn(), createRoute: vi.fn() },
}))

import { resourcesApi } from '@/api/resources'
import { useRouteStore, usePlanningRouteStore } from '@/stores/route'

const eastRoute: Route = {
  id: 'route-east', name: '城东巡检路线', description: '', path: [],
  routeDetections: [], checkpoints: [], mapMode: '2d', createdAt: '2026-07-20T00:00:00Z',
}
const westRoute: Route = { ...eastRoute, id: 'route-west', name: '城西巡检路线' }
const newEastRoute: Route = { ...eastRoute, id: 'route-east-new', name: '新建城东巡检路线' }
const legacyEastRoute = {
  id: 'route-east-legacy', name: 'Legacy east route', description: '', createdAt: '2026-07-16T00:00:00Z',
} as Route


function page(items: Route[]): PageResult<Route> {
  return { items, total: items.length, page: 0, size: 20, hasMore: false }
}

describe('路线列表加载', () => {
  beforeEach(() => {
    setActivePinia(createPinia())
    vi.clearAllMocks()
  })

  it('规划页按地图查询和创建路线，不覆盖任务页数据', async () => {
    const shared = useRouteStore()
    shared.ensureRoute(westRoute)
    const planning = usePlanningRouteStore()
    const query = { mapId: 'east', page: 0, size: 20, published: false }
    vi.mocked(resourcesApi.listRouteSummaries).mockResolvedValueOnce(page([]))
    await planning.load(query)
    expect(resourcesApi.listRouteSummaries).toHaveBeenCalledWith(query)
    vi.mocked(resourcesApi.createRoute).mockImplementationOnce(async route => route)
    const created = await planning.createRoute('东区', '', 'east')
    expect(created.mapId).toBe('east')
    expect(planning.routes[0].mapId).toBe('east')
    expect(shared.routes.map(route => route.id)).toEqual([westRoute.id])
  })

  it('忽略晚于新请求返回的旧分页结果', async () => {
    let resolveEast: (value: PageResult<Route>) => void = () => {}
    const eastResponse = new Promise<PageResult<Route>>((resolve) => { resolveEast = resolve })
    vi.mocked(resourcesApi.listRouteSummaries)
      .mockReturnValueOnce(eastResponse)
      .mockResolvedValueOnce(page([westRoute]))
    const store = useRouteStore()

    const eastLoad = store.load({ page: 0 })
    const westLoad = store.load({ page: 1 })

    await expect(westLoad).resolves.toBe(true)
    resolveEast(page([eastRoute]))
    await expect(eastLoad).resolves.toBe(false)

    expect(store.routes).toEqual([westRoute])
  })

  it('清空列表后忽略尚未完成的请求结果', async () => {
    let resolveResponse: (value: PageResult<Route>) => void = () => {}
    const response = new Promise<PageResult<Route>>((resolve) => { resolveResponse = resolve })
    vi.mocked(resourcesApi.listRouteSummaries).mockReturnValueOnce(response)
    const store = useRouteStore()

    const loading = store.load({ page: 0 })
    store.clear()
    resolveResponse(page([eastRoute]))

    await expect(loading).resolves.toBe(false)
    expect(store.routes).toEqual([])
    expect(store.total).toBe(0)
  })

  it('新建路线后的刷新结果会覆盖创建前未完成的列表请求', async () => {
    let resolveStale: (value: PageResult<Route>) => void = () => {}
    const staleResponse = new Promise<PageResult<Route>>((resolve) => { resolveStale = resolve })
    vi.mocked(resourcesApi.listRouteSummaries)
      .mockReturnValueOnce(staleResponse)
      .mockResolvedValueOnce(page([newEastRoute, eastRoute]))
    vi.mocked(resourcesApi.createRoute).mockResolvedValueOnce(newEastRoute)
    const store = useRouteStore()

    const staleLoad = store.load({ page: 0 })
    await store.createRoute(newEastRoute.name)
    const refreshedLoad = store.load({ page: 0 })
    resolveStale(page([eastRoute]))

    await expect(staleLoad).resolves.toBe(false)
    await expect(refreshedLoad).resolves.toBe(true)
    expect(store.routes).toEqual([newEastRoute, eastRoute])
  })

  it('create invalidates a pending route list request', async () => {
    let resolveStale: (value: PageResult<Route>) => void = () => {}
    const staleResponse = new Promise<PageResult<Route>>((resolve) => { resolveStale = resolve })
    vi.mocked(resourcesApi.listRouteSummaries).mockReturnValueOnce(staleResponse)
    vi.mocked(resourcesApi.createRoute).mockResolvedValueOnce(newEastRoute)
    const store = useRouteStore()

    const staleLoad = store.load({ page: 0 })
    await store.createRoute(newEastRoute.name)
    resolveStale(page([eastRoute]))

    await expect(staleLoad).resolves.toBe(false)
    expect(store.routes).toEqual([newEastRoute])
  })

  it('列表刷新未返回新建路线时仍保留创建结果', async () => {
    vi.mocked(resourcesApi.listRouteSummaries).mockResolvedValueOnce(page([]))
    vi.mocked(resourcesApi.createRoute).mockResolvedValueOnce(newEastRoute)
    const store = useRouteStore()

    const created = await store.createRoute(newEastRoute.name)
    await store.load({ page: 0 })
    store.ensureRoute(created)

    expect(store.routes).toEqual([newEastRoute])
    expect(store.total).toBe(1)
  })

  it('normalizes incomplete legacy routes returned by the API', async () => {
    vi.mocked(resourcesApi.listRouteSummaries).mockResolvedValueOnce(page([legacyEastRoute]))
    const store = useRouteStore()

    await expect(store.load({ page: 0 })).resolves.toBe(true)

    expect(store.routes[0]).toMatchObject({
      path: [],
      routeDetections: [],
      checkpoints: [],
      mapMode: '2d',
    })
  })

  it('creates route detection items with explicit alarm-safe defaults', async () => {
    vi.mocked(resourcesApi.createRoute).mockImplementationOnce(async (route) => route)
    const store = useRouteStore()

    await store.createRoute('风险契约路线')

    const payload = vi.mocked(resourcesApi.createRoute).mock.calls[0][0]
    expect(payload.routeDetections.length).toBeGreaterThan(0)
    expect(payload.routeDetections.every((item) =>
      item.itemId === item.type
      && item.alarmMode === 'OFF'
      && item.alarmSeverity === 'MEDIUM'
      && item.alarmMessage === '',
    )).toBe(true)
  })
})
