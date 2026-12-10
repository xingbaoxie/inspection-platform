import { shallowRef, watch, type Ref } from 'vue'
import { ApiError, http } from '@/api/http'
import type { LiveState } from '@/composables/useRobotLive'
import type { NavigationMapStatus } from '@/utils/routeDeployment'

export interface RouteOverlayMap {
  id: string
  name: string
  yamlSha256: string
  pgmSha256: string
}

export interface RouteRobotOverlay {
  pose: Pick<NonNullable<LiveState['pose']>, 'x' | 'y' | 'yaw'>
  scan: LiveState['scan']
}

function matchFrame(map: RouteOverlayMap, status: NavigationMapStatus, live: LiveState) {
  const loaded = status.navigationMap
  if (status.mode !== 'MANAGED_NAVIGATION' || !status.ready || !loaded) {
    return { message: '小车尚未加载并核验导航地图' }
  }
  if (loaded.assetId !== map.id) {
    return { message: `小车使用「${loaded.displayName || loaded.name}」，请加载路线地图「${map.name}」` }
  }
  if (loaded.yamlSha256 !== map.yamlSha256 || loaded.pgmSha256 !== map.pgmSha256) {
    return { message: '车端地图文件与路线版本不一致，请重新暂存并加载路线地图' }
  }
  if (!loaded.gridSha256 || live.navigation?.gridSha256 !== loaded.gridSha256) {
    return { message: '等待车端实时地图核验' }
  }
  const { pose, scan } = live
  if (!pose || pose.ageSec > 2 || ![pose.x, pose.y, pose.yaw].every(Number.isFinite)) {
    return { message: '等待有效车位' }
  }
  return { frame: { pose, scan }, message: scan.length ? '' : '等待雷达扫描' }
}

export function useRouteRobotOverlay(robotId: Ref<string>, map: Ref<RouteOverlayMap | undefined>) {
  const frame = shallowRef<RouteRobotOverlay>()
  const statusMessage = shallowRef('')
  watch([robotId, map], ([id, expected], _, onCleanup) => {
    frame.value = undefined
    statusMessage.value = ''
    if (!id || !expected) return

    const controller = new AbortController()
    let pollTimer: ReturnType<typeof setTimeout> | undefined
    let expiryTimer: ReturnType<typeof setTimeout> | undefined
    let revision = ''
    const base = `/robots/${encodeURIComponent(id)}`
    statusMessage.value = '正在读取实时车位与扫描'

    async function poll() {
      const [ops, live] = await Promise.allSettled([
        http.get<NavigationMapStatus>(`${base}/operations?active=true`, { signal: controller.signal }),
        http.get<LiveState>(`${base}/live?known=${revision}`, { signal: controller.signal }),
      ])
      if (controller.signal.aborted || !expected) return

      clearTimeout(expiryTimer)
      if (ops.status === 'fulfilled' && live.status === 'fulfilled') {
        revision = /^[a-f0-9]{64}$/.test(live.value.revision) ? live.value.revision : ''
        const result = matchFrame(expected, ops.value, live.value)
        frame.value = result.frame
        statusMessage.value = result.message
        if (result.frame) {
          expiryTimer = setTimeout(() => {
            frame.value = undefined
            statusMessage.value = '实时数据已超时，正在重新连接'
          }, 3000)
        }
      } else {
        frame.value = undefined
        const error = ops.status === 'rejected' ? ops.reason : live.status === 'rejected' ? live.reason : undefined
        statusMessage.value = '实时数据暂不可用，正在重试'
        if (error instanceof ApiError && (error.status === 403 || error.status === 404)) {
          statusMessage.value = error.status === 403 ? '当前账号没有机器人管理权限' : '小车未配置实时地图接口'
          return
        }
      }
      pollTimer = setTimeout(poll, 1000)
    }

    onCleanup(() => {
      controller.abort()
      clearTimeout(pollTimer)
      clearTimeout(expiryTimer)
    })
    void poll()
  }, { immediate: true, flush: 'sync' })
  return { frame, statusMessage }
}
