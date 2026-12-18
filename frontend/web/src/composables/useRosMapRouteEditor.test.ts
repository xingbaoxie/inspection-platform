import { createSSRApp, ref } from 'vue'
import { renderToString } from 'vue/server-renderer'
import { afterEach, describe, expect, it, vi } from 'vitest'
import { calculateAspectFillView, calculateAspectFitView, useRosMapRouteEditor } from './useRosMapRouteEditor'

describe('calculateAspectFitView', () => {
  it('使用统一缩放比例，并将纵向地图置于容器中央', () => {
    const view = calculateAspectFitView(1200, 790, 391, 649)

    expect(view.scale).toBeCloseTo((790 / 649) * 0.96)
    expect(view.offsetX).toBeGreaterThan(0)
    expect(view.offsetY).toBeGreaterThan(0)
    expect(391 * view.scale).toBeLessThan(1200)
    expect(649 * view.scale).toBeLessThan(790)
  })

  it('铺满模式仍保持统一比例，仅裁剪超出画布的边缘', () => {
    const view = calculateAspectFillView(1200, 790, 391, 649)

    expect(view.scale).toBeCloseTo(1200 / 391)
    expect(391 * view.scale).toBeCloseTo(1200)
    expect(649 * view.scale).toBeGreaterThan(790)
    expect(view.offsetY).toBeLessThan(0)
  })
})

describe('引导点工具下的地图选择', () => {
  afterEach(() => vi.unstubAllGlobals())

  async function setupEditor() {
    const canvas = { getContext: () => null, getBoundingClientRect: () => ({ left: 0, top: 0 }) }
    vi.stubGlobal('document', { createElement: () => canvas })
    const onChange = vi.fn()
    const onSelectPoint = vi.fn()
    let editor!: ReturnType<typeof useRosMapRouteEditor>
    await renderToString(createSSRApp({
      setup() {
        editor = useRosMapRouteEditor(ref(document.createElement('canvas')), ref(null), { onChange, onSelectPoint })
        return () => null
      },
    }))
    Object.assign(editor.map, { width: 200, height: 100, resolution: 1, origin: [0, 0, 0] })
    Object.assign(editor.form, { startX: 20, startY: 50, returnToStart: true })
    editor.startPlaced.value = true
    editor.targets.value = [{ id: 'p1', name: '巡检点1', x: 180, y: 50, yaw: 0, taskDuration: 5 }]
    editor.guides.load([{ id: 'g1', name: 'G1', from_id: 'p1', to_id: 'start_pose',
      pose: { x: 100, y: 20, yaw: 0 }, auto_yaw: true }])
    editor.setMode('guide')
    const click = (x: number, y: number) =>
      editor.onMouseDown({ button: 0, clientX: x, clientY: y } as MouseEvent)
    return { editor, click, onChange, onSelectPoint }
  }

  it('点击巡检点或起点优先选中点位，退出引导点模式且不修改路线', async () => {
    const { editor, click, onChange, onSelectPoint } = await setupEditor()
    click(100, 80)
    expect(editor.guides.selectedId.value).toBe('g1')
    click(180, 50)
    expect(editor.guides.selectedId.value).toBe('')
    expect(editor.selectedTargetId.value).toBe('p1')
    expect(editor.mode.value).toBe('select')
    expect(onSelectPoint).toHaveBeenLastCalledWith('target')
    editor.setMode('guide')
    click(20, 50)
    expect(editor.selectedTargetId.value).toBeNull()
    expect(onSelectPoint).toHaveBeenLastCalledWith('start')
    expect(editor.mode.value).toBe('select')
    expect(onChange).not.toHaveBeenCalled()
  })

  it('点击连线中间仍能切换路段，不添加引导点', async () => {
    const { editor, click, onChange } = await setupEditor()
    click(100, 50)
    expect(editor.mode.value).toBe('guide')
    expect(editor.guides.leg.value?.to.id).toBe('p1')
    expect(editor.guides.plan.value.guides).toHaveLength(1)
    expect(onChange).not.toHaveBeenCalled()
  })
})
