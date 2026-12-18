<template>
  <section v-if="summary" class="mapping-actions" aria-label="地图作业">
    <header class="mapping-toolbar">
      <div class="mapping-heading">
        <h2>地图作业</h2>
        <span class="mapping-mode" :class="{ active: showMappingControls && !transition, pending: transition }" role="status">{{ modeLabel }}</span>
      </div>
      <div class="mapping-controls">
        <template v-if="showMappingControls">
          <div class="map-control-row">
            <div class="map-name-field">
              <label for="mapping-map-name">地图名称</label>
              <el-input id="mapping-map-name" v-model="name" placeholder="如 dev_room" maxlength="64" :aria-invalid="!!name && !validName" :aria-describedby="name && !validName ? 'mapping-map-name-hint' : undefined" />
            </div>
            <div class="map-action-buttons">
              <el-button type="primary" :disabled="busy || !summary.ready || !validName" @click="submit('MAP_SAVE')">保存地图</el-button>
              <el-button v-if="transition === 'MAP_STOP' || summary.mode === 'MANAGED_MAPPING'" :disabled="busy" @click="submit('MAP_STOP')">结束建图</el-button>
            </div>
          </div>
          <small v-if="name && !validName" id="mapping-map-name-hint" class="field-hint">地图名称仅支持英文字母、数字、下划线和短横线</small>
        </template>
        <el-button v-else type="primary" :disabled="busy || summary.mode !== 'IDLE'" @click="submit('MAP_START')">开始建图</el-button>
      </div>
    </header>

    <div v-if="message || recentResult || saveResult" class="mapping-results">
      <small v-if="message" role="status" class="mapping-result">{{ message }}</small>
      <small v-if="recentResult" role="status" class="mapping-result">
        <strong>{{ recentResult.kind === 'MAP_START' ? '开始建图' : '结束建图' }}</strong>
        <span>{{ operationProgress(recentResult) }}</span>
      </small>
      <small v-if="saveResult" role="status" class="mapping-result">
        <strong>保存地图</strong>
        <span>{{ operationProgress(saveResult) }}</span>
        <router-link v-if="saveResult.mapAssetId" to="/robot-operations?tab=assets">查看地图版本</router-link>
      </small>
    </div>
  </section>
  <p v-else role="status">{{ loadError || '正在读取车端作业状态…' }}</p>
</template>

<script setup lang="ts">
import { operationRequestId } from '@/utils/operationRequestId'
import { computed, ref, watch } from 'vue'
import { ApiError, http } from '@/api/http'

type MappingKind = 'MAP_START' | 'MAP_SAVE' | 'MAP_STOP'
interface Operation {
  kind: string
  opId: string
  state: string
  reason: string
  mapAssetId: string
  savedLocally: boolean
}
interface Summary {
  mode: string
  sessionId: string
  ready: boolean
  patrolActive?: boolean
  lastOperation: Operation | null
}

const props = defineProps<{ robotId: string }>()
const name = ref('')
const summary = ref<Summary>()
const saveResult = ref<Operation>()
const message = ref('')
const loadError = ref('')
const sending = ref<MappingKind>()
let operationResponseVersion = 0

const validName = computed(() => /^[A-Za-z0-9_-]{1,64}$/.test(name.value))
const recentOperation = computed(() => {
  const op = summary.value?.lastOperation
  return op?.kind === 'MAP_START' || op?.kind === 'MAP_STOP' ? op : undefined
})
const recentResult = computed(() => {
  const op = recentOperation.value
  if (op?.kind === 'MAP_START' && op.state === 'SUCCEEDED' && summary.value?.mode === 'MANAGED_MAPPING') return
  return op
})
const transition = computed(() => {
  const mode = summary.value?.mode
  if (mode === 'STARTING_MAPPING') return 'MAP_START'
  if (mode === 'STOPPING_MAPPING') return 'MAP_STOP'
  const kind = sending.value || (recentOperation.value?.state === 'RUNNING' ? recentOperation.value.kind : undefined)
  return kind === 'MAP_START' || kind === 'MAP_STOP' ? kind : undefined
})
const showMappingControls = computed(() => transition.value === 'MAP_STOP' ||
  (transition.value !== 'MAP_START' && ['MANAGED_MAPPING', 'EXTERNAL_MAPPING'].includes(summary.value?.mode || '')))
const busy = computed(() => !!sending.value || !!transition.value || summary.value?.patrolActive || summary.value?.lastOperation?.state === 'RUNNING')
const modeLabel = computed(() => {
  if (transition.value === 'MAP_START') return '正在开始建图'
  if (transition.value === 'MAP_STOP') return '正在结束建图'
  const op = recentOperation.value
  if (summary.value?.mode === 'EXTERNAL' && op?.kind === 'MAP_STOP' && op.state === 'FAILED' &&
    (op.reason === 'STOP_NOT_CONFIRMED' || op.reason === 'MAP_GRAPH_NOT_CLEARED')) return '建图结束未确认'
  return ({
    IDLE: '空闲', MANAGED_MAPPING: '平台建图中', EXTERNAL_MAPPING: '厂商建图中，可保存当前地图',
    MANAGED_NAVIGATION: '导航模式占用', STOPPING_NAVIGATION: '正在退出导航', EXTERNAL: '厂商模式占用',
  }[summary.value?.mode || ''] || '状态未知')
})
const explanations: Record<string, string> = {
  MODE_IN_USE: '已有建图或导航进程占用设备', EXTERNAL_SESSION: '请从厂商入口结束这个会话',
  SESSION_CHANGED: '设备会话已切换，请刷新状态', BASE_PARTIALLY_ACTIVE: '驱动仅部分运行，请先检查车端',
  BASE_NOT_READY: '缺少底盘数据或启动配置', MAP_NOT_READY: '正在等待本次建图的地图和位姿',
  OWNER_CONFLICT: '当前建图会话由其他操作员持有', OPERATION_BUSY: '上一项作业正在执行',
  OWNER_CHANGED: '车端建图进程已变化，无法确认结束', NOT_MAPPING: '当前未进入建图模式',
  PATROL_IN_PROGRESS: '车端正在执行巡检任务', INTERRUPTED: '作业被中断，请核对设备状态',
  LAUNCH_EXITED: '车端启动进程提前退出', STOP_NOT_CONFIRMED: '结束超时，车端建图进程仍在运行',
  MAP_GRAPH_NOT_CLEARED: '结束超时，车端仍检测到地图发布或相关节点',
}
const states: Record<string, string> = {
  RUNNING: '执行中', SUCCEEDED: '已完成', FAILED: '失败', QUEUED: '等待上传',
  FAILED_RETRYABLE: '上传失败，正在重试', PENDING: '等待上传', CREDENTIAL_BLOCKED: '上传凭据不可用',
  FAILED_FINAL: '上传失败', UPLOADING: '上传中',
}
const completedSaveStates = ['SUCCEEDED', 'FAILED', 'FAILED_FINAL']
function operationProgress(op: Operation) {
  if (op.mapAssetId) return `平台可用 · ${op.mapAssetId}`
  const reason = op.kind === 'MAP_START' && op.reason === 'MAP_NOT_READY'
    ? '启动超时，尚未同时收到本次建图的地图和位姿'
    : explanations[op.reason] || op.reason
  return [op.savedLocally ? '车端已保存' : '', states[op.state] || op.state, reason].filter(Boolean).join(' · ')
}

function saveStorageKey(robotId: string) {
  return `mapping-last-save:${robotId}`
}

function rememberSave(robotId: string, op: Operation) {
  saveResult.value = op
  sessionStorage.setItem(saveStorageKey(robotId), op.opId)
}

watch(() => props.robotId, (id, _, onCleanup) => {
  const controller = new AbortController()
  const base = `/robots/${encodeURIComponent(id)}/operations`
  const saveKey = saveStorageKey(id)
  let timer: number | undefined
  summary.value = undefined
  saveResult.value = undefined
  message.value = ''
  loadError.value = ''

  async function poll() {
    const version = operationResponseVersion
    const current = () => !controller.signal.aborted && version === operationResponseVersion
    try {
      const result = await http.get<Summary>(`${base}?active=true`, { signal: controller.signal })
      if (!current()) return
      summary.value = result
      if (result.lastOperation?.kind === 'MAP_SAVE') {
        rememberSave(id, result.lastOperation)
        return
      }

      // Once a different job becomes the latest one, the upload still has its own status.
      const saveId = sessionStorage.getItem(saveKey)
      if (!saveId || (saveResult.value && completedSaveStates.includes(saveResult.value.state))) return
      try {
        const operation = await http.get<Operation>(`${base}/${encodeURIComponent(saveId)}`, { signal: controller.signal })
        if (current() && operation.kind === 'MAP_SAVE') rememberSave(id, operation)
      } catch (err) {
        if (current() && err instanceof ApiError && err.status === 404) sessionStorage.removeItem(saveKey)
      }
    } catch (err) {
      if (current()) {
        summary.value = undefined
        loadError.value = err instanceof Error ? err.message : '无法读取车端作业状态'
      }
    } finally {
      if (!controller.signal.aborted) timer = window.setTimeout(poll, 2000)
    }
  }

  void poll()
  onCleanup(() => { controller.abort(); clearTimeout(timer) })
}, { immediate: true })

async function submit(kind: MappingKind) {
  if (!summary.value || busy.value) return
  const id = props.robotId
  const params = kind === 'MAP_START' ? {} : {
    sessionId: summary.value.sessionId,
    ...(kind === 'MAP_SAVE' ? { name: name.value } : {}),
  }
  const key = `mapping-request:${id}`
  const signature = JSON.stringify([kind, params])
  const previous = sessionStorage.getItem(key)
  const pending = previous ? JSON.parse(previous) : null
  const requestId = pending?.signature === signature ? pending.requestId : operationRequestId()
  sessionStorage.setItem(key, JSON.stringify({ requestId, signature }))
  sending.value = kind
  message.value = ''
  try {
    const op = await http.post<Operation>(`/robots/${encodeURIComponent(id)}/operations`, { requestId, kind, params })
    if (props.robotId === id) {
      operationResponseVersion++
      if (summary.value) summary.value.lastOperation = op
      if (op.kind === 'MAP_SAVE') rememberSave(id, op)
    }
    sessionStorage.removeItem(key)
  } catch (err) {
    message.value = err instanceof Error ? (explanations[err.message] || err.message) : '提交失败，可重试原请求'
  } finally {
    sending.value = undefined
  }
}
</script>

<style scoped>
.mapping-actions {
  margin-bottom: 12px;
  border: 1px solid var(--pi-border);
  border-radius: 12px;
  background: #fff;
  container-type: inline-size;
}
.mapping-toolbar {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px 24px;
  padding: 12px 16px;
}
.mapping-heading { display: flex; align-items: center; flex-wrap: wrap; gap: 6px 10px; }
.mapping-heading h2 { margin: 0; color: var(--pi-text); font-size: 15px; white-space: nowrap; }
.mapping-mode {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  padding: 4px 9px;
  border-radius: 999px;
  background: #f1f4f8;
  color: #48576b;
  font-size: 12px;
  line-height: 1.4;
  white-space: nowrap;
}
.mapping-mode::before { content: ''; width: 6px; height: 6px; border-radius: 50%; background: currentColor; }
.mapping-mode.active { color: #176149; background: #eaf6ef; }
.mapping-mode.pending { color: #785117; background: #fff5df; }
.mapping-controls { display: grid; justify-items: end; gap: 5px; min-width: 0; }
.map-control-row, .map-name-field, .map-action-buttons { display: flex; align-items: center; gap: 8px; }
.map-control-row { gap: 12px; width: 100%; }
.map-name-field { min-width: 0; }
.map-name-field label { color: var(--el-text-color-regular); font-size: 13px; font-weight: 600; white-space: nowrap; }
.map-name-field :deep(.el-input) { width: 176px; min-width: 0; --el-input-height: 36px; }
.map-name-field :deep(.el-input__wrapper.is-focus) { outline: 2px solid var(--pi-primary); outline-offset: 1px; }
.mapping-controls :deep(.el-button) { height: 36px; margin: 0; padding-inline: 14px; box-shadow: none; border-radius: 7px; }
.mapping-controls :deep(.el-button:focus-visible) { outline: 2px solid var(--pi-primary); outline-offset: 2px; }
.field-hint { font-size: 12px; color: var(--el-color-danger-dark-2); }
.mapping-results, .mapping-result { display: flex; flex-wrap: wrap; align-items: baseline; min-width: 0; }
.mapping-results { gap: 4px 18px; padding: 7px 16px; border-top: 1px solid var(--pi-border-soft); border-radius: 0 0 11px 11px; background: #f8fafd; }
.mapping-result { gap: 2px 8px; font-size: 12px; line-height: 1.5; color: var(--el-text-color-regular); overflow-wrap: anywhere; }
.mapping-result a { color: var(--el-color-primary); }
@container (max-width: 620px) {
  .mapping-toolbar { align-items: flex-start; flex-direction: column; }
  .mapping-controls { width: 100%; justify-items: start; }
  .map-control-row { flex-wrap: wrap; }
  .map-name-field { flex: 1 1 210px; }
  .map-name-field :deep(.el-input) { flex: 1; }
}
@container (max-width: 450px) {
  .mapping-toolbar { padding: 12px; }
  .map-name-field, .map-action-buttons { width: 100%; }
  .map-action-buttons :deep(.el-button) { flex: 1; }
  .map-name-field :deep(.el-input) { --el-input-height: 44px; }
  .mapping-controls :deep(.el-button) { height: 44px; }
  .mapping-results { padding-inline: 12px; }
}
</style>
