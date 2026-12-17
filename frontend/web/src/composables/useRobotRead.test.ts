import { effectScope, ref, nextTick } from 'vue'
import { expect, it, vi } from 'vitest'
import { useRobotRead, readFailure } from './useRobotRead'
import { ApiError } from '@/api/http'

it('切换设备和退出时取消请求，忽略延迟返回的数据', async () => {
  vi.stubGlobal('window', globalThis)
  const scope = effectScope()
  const id = ref('a')
  const calls = new Map<string, { signal: AbortSignal; finish: (value: string) => void }>()
  try {
    const result = scope.run(() =>
      useRobotRead(id, 0, (key, signal) => new Promise<string>((finish) => calls.set(key, { signal, finish })))
    )!
    id.value = 'b'
    await nextTick()
    expect(calls.get('a')!.signal.aborted).toBe(true)
    calls.get('b')!.finish('current')
    await nextTick()
    calls.get('a')!.finish('old')
    await nextTick()
    expect(result.value.value).toBe('current')
    scope.stop()
    expect(calls.get('b')!.signal.aborted).toBe(true)
  } finally {
    scope.stop()
    vi.unstubAllGlobals()
  }
})
it('区分权限、配置和连接中断', () => {
  expect(readFailure(new ApiError('forbidden', 403))).toBe('无权限')
  expect(readFailure(new ApiError('missing', 404))).toBe('未配置')
  expect(readFailure(new ApiError('unavailable', 503))).toBe('连接中断')
})
