<template>
  <template v-if="expandable">
    <header class="camera-header">
      <strong>RGB 相机预览</strong>
      <el-button size="small" :icon="FullScreen" :disabled="!previewUrl" @click="openPreview">放大预览</el-button>
    </header>
    <button type="button" class="camera-frame" :disabled="!previewUrl" aria-label="放大相机画面" @click="openPreview">
      <img v-if="previewUrl" :src="previewUrl" alt="小车当前 RGB 画面">
      <span v-else>{{ previewMessage }}</span>
    </button>
    <dialog ref="dialog" aria-label="RGB 相机大图" @click.self="closePreview" @cancel.prevent="closePreview">
      <section ref="viewer" class="viewer" @fullscreenchange="fullscreen = documentIsFullscreen()">
        <header class="camera-header">
          <strong>RGB 相机预览</strong>
          <button v-if="supportsFullscreen" type="button" @click="toggleFullscreen">
            {{ fullscreen ? '退出全屏' : '全屏' }}
          </button>
          <button type="button" autofocus @click="closePreview">关闭</button>
        </header>
        <div class="large-frame">
          <img v-if="previewUrl" :src="previewUrl" alt="放大的小车 RGB 画面">
          <span v-else>{{ previewMessage }}</span>
        </div>
      </section>
    </dialog>
  </template>
  <img v-else-if="previewUrl" :src="previewUrl" alt="小车当前 RGB 画面" style="width:100%">
  <span v-else>{{ previewMessage }}</span>
</template>
<script setup lang="ts">
import { FullScreen } from '@element-plus/icons-vue'
import { ElMessage } from 'element-plus'
import { ref, watch } from 'vue'
import { http } from '@/api/http'
const props = defineProps<{ robotId: string; expandable?: boolean }>()
const dialog = ref<HTMLDialogElement>()
const viewer = ref<HTMLElement>()
const fullscreen = ref(false)
const supportsFullscreen = document.fullscreenEnabled

function openPreview() {
  dialog.value?.showModal()
}

function documentIsFullscreen() {
  return document.fullscreenElement === viewer.value
}

async function toggleFullscreen() {
  try {
    if (documentIsFullscreen()) await document.exitFullscreen()
    else await viewer.value?.requestFullscreen()
  } catch {
    ElMessage.warning('浏览器未能切换全屏模式')
  }
}

async function closePreview() {
  if (documentIsFullscreen()) await toggleFullscreen()
  dialog.value?.close()
}

const previewUrl = ref('')
const previewMessage = ref('')
watch(() => props.robotId, (id, _, onCleanup) => {
  if (dialog.value?.open) void closePreview()
  if (!id) return
  let active = true
  let timer: number
  function clearFrame() {
    if (previewUrl.value) URL.revokeObjectURL(previewUrl.value)
    previewUrl.value = ''
  }
  async function updateFrame() {
    try {
      const blob = await http.get<Blob>(`/robots/${encodeURIComponent(id)}/preview`)
      if (active) {
        clearFrame()
        previewUrl.value = URL.createObjectURL(blob)
      }
    } catch {
      if (active) {
        clearFrame()
        previewMessage.value = '相机画面暂不可用，正在重试'
      }
    } finally {
      if (active) timer = window.setTimeout(updateFrame, 1000)
    }
  }
  previewMessage.value = '正在获取画面'
  void updateFrame()
  onCleanup(() => { active = false; window.clearTimeout(timer); clearFrame() })
}, { immediate: true })
</script>

<style scoped>
.camera-header {
  display: flex;
  align-items: center;
  gap: 10px;
  min-height: 54px;
  padding: 8px 16px;
  border-bottom: 1px solid var(--monitor-line, #dce5ef);
  color: #172f4e;
  font-size: 16px;
}
.camera-header strong { margin-right: auto; }
.camera-frame, .large-frame {
  display: grid;
  place-items: center;
  width: 100%;
  aspect-ratio: 16 / 10;
  color: #dbe7fa;
  background: #101b2b;
}
.camera-frame { border: none; padding: 0; cursor: zoom-in; }
.camera-frame:focus-visible { outline: 3px solid #409eff; outline-offset: -3px; }
.camera-frame:disabled { cursor: default; }
img { display: block; width: 100%; height: 100%; object-fit: contain; }
dialog {
  width: min(75vw, 132vh);
  max-width: 96vw;
  max-height: 96dvh;
  margin: auto;
  padding: 0;
  border: 0;
  border-radius: 10px;
  background: #101b2b;
}
dialog::backdrop { background: rgb(7 17 32 / 72%); }
.viewer { display: flex; flex-direction: column; background: #101b2b; }
.viewer .camera-header { color: white; border-color: #32445a; }
.viewer button { padding: 7px 12px; border: 1px solid #53667d; border-radius: 5px; color: white; background: transparent; cursor: pointer; }
.viewer button:hover { background: #32445a; }
.large-frame { height: min(46.875vw, 82.5vh, calc(96dvh - 56px)); grid-template-rows: minmax(0, 1fr); }
.viewer:fullscreen .large-frame { height: 0; flex: 1; aspect-ratio: auto; }
@media (max-width: 800px) {
  dialog { width: 96vw; }
  .large-frame { height: min(60vw, calc(96dvh - 56px)); }
}
</style>
