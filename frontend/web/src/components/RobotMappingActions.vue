<template>
  <section v-if="summary" class="mapping-actions" aria-label="地图作业">
    <header class="mapping-header">
      <div class="mapping-heading">
        <h2>地图作业</h2>
        <span class="mapping-mode" :class="{ ready: poseSession }">{{ modeLabel }}</span>
      </div>
      <div v-if="message || progress || summary.lastOperation?.mapAssetId" class="mapping-result">
        <small v-if="message || progress" role="status">
          <strong>{{ message ? '操作提示' : operationLabels[summary.lastOperation?.kind || ''] || '最近作业' }}</strong>
          <span>{{ message || progress }}</span>
        </small>
        <router-link v-if="summary.lastOperation?.mapAssetId" to="/robot-operations?tab=assets">查看地图版本</router-link>
      </div>
    </header>

    <div class="mapping-groups" :class="{ recording: summary.mode.endsWith('MAPPING') }">
      <div class="mapping-group">
        <h3>现场建图</h3>
        <template v-if="summary.mode.endsWith('MAPPING')">
          <div class="map-control-row">
            <el-input v-model="name" placeholder="如 dev_room" aria-label="地图名称" maxlength="64" />
            <el-button type="primary" :disabled="busy || !summary.ready || !validName" @click="submit('MAP_SAVE')">保存地图</el-button>
            <el-button v-if="summary.mode === 'MANAGED_MAPPING'" :disabled="busy" @click="submit('MAP_STOP')">结束建图</el-button>
          </div>
          <small v-if="name && !validName" class="field-hint">地图名称仅支持英文字母、数字、下划线和短横线</small>
        </template>
        <el-button v-else :disabled="busy || summary.mode !== 'IDLE'" @click="submit('MAP_START')">开始建图</el-button>
      </div>

      <div class="mapping-group">
        <h3>地图版本</h3>
        <div class="map-control-row">
          <el-select v-model="mapChoice" placeholder="选择地图版本" aria-label="选择地图版本" @change="deploymentId = ''" @visible-change="$event && loadMaps()">
            <el-option v-for="asset in maps" :key="asset.id" :label="asset.yamlName + ' · ' + asset.id" :value="asset.id" />
          </el-select>
          <el-button :disabled="busy || !mapChoice || summary.mode !== 'IDLE'" @click="submit('MAP_STAGE')">暂存所选版本</el-button>
        </div>
      </div>

      <div class="mapping-group">
        <h3>{{ poseSession ? '当前导航地图' : '车端已暂存' }}</h3>
        <div v-if="summary.navigationMap" class="navigation-map-row">
          <strong class="navigation-map-name">{{ summary.navigationMap.displayName || summary.navigationMap.name }}</strong>
          <el-button v-if="summary.mode === 'MANAGED_NAVIGATION'" :disabled="busy" @click="submit('NAV_STOP')">退出导航模式</el-button>
          <el-button v-else type="primary" :disabled="busy || summary.mode !== 'IDLE' || (!!deploymentId && !!mapChoice && summary.navigationMap.assetId !== mapChoice)" @click="submit('MAP_LOAD')">{{ deploymentId ? '加载地图，准备导航' : '加载地图并定位' }}</el-button>
        </div>
        <span v-else class="field-hint">请先暂存一个地图版本</span>
        <el-button v-if="activeGoalId" type="danger" :disabled="sending" @click="submit('NAV_CANCEL')">取消当前目标</el-button>
        <span v-if="summary.keepout" class="field-hint">已绑定部署 {{ summary.keepout.deploymentId }} · {{ summary.keepout.zones }} 个禁行区 · {{ summary.filterReady ? '过滤器就绪' : '等待过滤器' }}</span>
      </div>
    </div>
  </section>
  <p v-else role="status">{{ loadError || '正在读取车端作业状态…' }}</p>
</template>

<script setup lang="ts">
import { computed, ref, watch } from 'vue'
import { http } from '@/api/http'
import { resourcesApi } from '@/api/resources'
import type { MapAsset } from '@/types/mapAsset'
interface Operation { kind: string; opId: string; goalId?: string; state: string; reason: string; mapAssetId: string; savedLocally: boolean }
interface Summary { filterReady?:boolean; keepout?: {deploymentId:string; zones:number}; patrolActive?: boolean; singleGoalEnabled?: boolean; goalWindow?: string; mode: string; sessionId: string; ready: boolean; navigationMap?: { assetId: string; name: string; displayName?: string }; lastOperation: Operation | null }
type PoseRequest = { sessionId: string; revision: string; x: number; y: number; yaw: number }
const props = defineProps<{ robotId: string; requestedDeployment?: string; requestedMap?: string }>()
const maps = ref<MapAsset[]>([])
const mapChoice = ref('')
const deploymentId = ref('')
watch(() => [props.robotId, props.requestedDeployment, props.requestedMap], () => {
  maps.value = []
  mapChoice.value = props.requestedMap || ''
  deploymentId.value = props.requestedDeployment || ''
}, { immediate: true })
async function loadMaps() {
  try {
    const assets = await resourcesApi.listMapAssets({ status: 'AVAILABLE' })
    maps.value = assets.filter(asset => asset.filesReady)
  } catch { message.value = '地图列表读取失败' }
}
const name = ref('')
const summary = ref<Summary>()
const message = ref('')
const loadError = ref('')
const sending = ref(false)
const validName = computed(() => /^[A-Za-z0-9_-]{1,64}$/.test(name.value))
const busy = computed(() => sending.value || summary.value?.patrolActive || summary.value?.lastOperation?.state === 'RUNNING')
const activeGoalId = computed(() => summary.value?.lastOperation?.state === 'RUNNING' ? summary.value.lastOperation.goalId : undefined)
const goalEnabled = computed(() => summary.value?.singleGoalEnabled === true && (!summary.value.keepout || summary.value.filterReady === true))
const modeLabel = computed(() => ({
  EXTERNAL_MAPPING: '厂商建图中，可保存当前地图', EXTERNAL: '厂商模式占用',
  MANAGED_MAPPING: '平台建图中', MANAGED_NAVIGATION: summary.value?.ready ? '导航地图已核验' : '等待导航地图核验', IDLE: '空闲',
}[summary.value?.mode || ''] || '状态未知'))
const explanations: Record<string, string> = {
  MODE_IN_USE: '已有建图或导航进程占用设备', EXTERNAL_SESSION: '请从厂商入口结束这个会话',
  SESSION_CHANGED: '设备会话已切换，请刷新状态', BASE_PARTIALLY_ACTIVE: '驱动仅部分运行，请先检查车端',
  BASE_NOT_READY: '缺少底盘数据或启动配置', MAP_NOT_READY: '正在等待本次建图的地图和位姿',
  OWNER_CONFLICT: '当前建图会话由其他操作员持有', OPERATION_BUSY: '上一项作业正在执行',
  MAP_CHANGED: '地图已变化，请重新选取位置', INVALID_MAP_POSE: '请选择自由栅格内的有效位姿',
  AMCL_NOT_READY: '等待 AMCL 定位服务就绪', ROBOT_NOT_STATIONARY: '请先结束导航目标并保持小车静止',
  NOT_MANAGED_NAVIGATION: '请先加载导航地图', POSE_SERVICE_UNCONFIRMED: '服务回执超时，请核对当前位姿',
  AMCL_UPDATE_UNCONFIRMED: '定位服务已返回，尚未收到新的 AMCL 估计',
  GOAL_REQUEST_EXPIRED: '目标请求已过期，请核对现场后重新确认',
  NAV_EXECUTING: '正在前往目标', WAITING_ACCEPTANCE: '等待 Nav2 接受目标', GOAL_REJECTED: 'Nav2 拒绝目标',
  OPERATOR_CANCEL: '操作员取消', CANCEL_REQUESTED: '已请求取消', CANCEL_ACCEPTED: 'Nav2 已受理取消',
  PLATFORM_LINK_LOST: '车端检测到平台心跳中断', WAITING_STOP_OBSERVATION: '等待连续静止里程计样本',
  GOAL_RESULT_UNKNOWN: '目标终态待核实', STOP_UNCONFIRMED: '停车待确认', NAV_ABORTED: 'Nav2 中止导航',
  NAV_OR_LINK_UNAVAILABLE: '导航或平台心跳未就绪', SINGLE_GOAL_DISABLED: '当前车端未启用单点导航',
  PROCESS_RESTARTED: '车端重启后核对原目标', ACCEPTANCE_TIMEOUT: '接受目标超时',
  KEEPOUT_NOT_READY: '正在等待全局和局部过滤器及禁行栅格回读',
  KEEPOUT_FILTER_LOST: '禁行区过滤器失联，已请求取消目标',
  KEEPOUT_VERSION_MISMATCH: '路线部署与导航地图或当前会话版本不一致',
  KEEPOUT_OUTSIDE_MAP: '禁行区超出绑定地图范围',
  KEEPOUT_ROTATED_GRID_UNSUPPORTED: '当前禁行区过滤器要求地图原点朝向为零',
  KEEPOUT_PROFILE_UNSUPPORTED: '当前禁行区配置支持 ROSOrin 麦克纳姆车型',
  INTERRUPTED: '作业被中断，请核对设备状态',
}
const operationLabels: Record<string, string> = {
  MAP_START: '开始建图', MAP_SAVE: '保存地图', MAP_STOP: '结束建图',
  MAP_STAGE: '暂存地图', MAP_LOAD: '加载地图', NAV_STOP: '退出导航',
  SET_INITIAL_POSE: '校正位置', NAV_GOAL: '临时导航', NAV_CANCEL: '取消目标',
}
const states: Record<string, string> = {
  RUNNING: '执行中', SUCCEEDED: '已完成', FAILED: '失败', QUEUED: '等待上传',
  FAILED_RETRYABLE: '上传失败，正在重试', PENDING: '等待上传', CREDENTIAL_BLOCKED: '上传凭据不可用', FAILED_FINAL: '上传失败', UPLOADING: '上传中',
}
const progress = computed(() => {
  const op = summary.value?.lastOperation
  if (!op) return ''
  if (op.goalId) {
    const status = ({ SUCCEEDED: 'Nav2 报告到达，里程计连续静止', CANCELED: '目标已取消，里程计连续静止', UNCONFIRMED: '结果待现场核实' } as Record<string, string>)[op.state] || states[op.state] || op.state
    const reason = op.reason?.split(' ').filter(Boolean).map(item => explanations[item] || item).join(' · ')
    return [`目标 ${op.goalId.slice(0, 8)}`, status, reason].filter(Boolean).join(' · ')
  }
  if (op.kind === 'SET_INITIAL_POSE' && op.state === 'SUCCEEDED') return '初始位姿已提交，已收到新的 AMCL 估计'
  if (op.mapAssetId) return '平台可用 · ' + op.mapAssetId
  return [op.savedLocally ? '车端已保存' : '', states[op.state] || op.state, explanations[op.reason] || op.reason].filter(Boolean).join(' · ')
})
watch(() => props.robotId, (id, _, onCleanup) => {
  let active = true
  let timer: number
  summary.value = undefined
  message.value = ''
  async function poll() {
    try {
      const result = await http.get<Summary>(`/robots/${encodeURIComponent(id)}/operations?active=true`)
      if (active) summary.value = result
    } catch (err) {
      if (active) {
        summary.value = undefined
        loadError.value = err instanceof Error ? err.message : '无法读取车端作业状态'
      }
    } finally {
      if (active) timer = window.setTimeout(poll, 2000)
    }
  }
  void poll()
  onCleanup(() => { active = false; clearTimeout(timer) })
}, { immediate: true })
const poseSession = computed(() => summary.value?.mode === 'MANAGED_NAVIGATION' && summary.value.ready ? summary.value.sessionId : '')
defineExpose({ poseSession, busy, goalEnabled, sendGoal: (pose: PoseRequest) => submit('NAV_GOAL', pose), confirmPose: (pose: PoseRequest) => submit('SET_INITIAL_POSE', pose) })
async function submit(kind: 'MAP_STAGE' | 'MAP_START' | 'MAP_SAVE' | 'MAP_STOP' | 'MAP_LOAD' | 'NAV_STOP' | 'SET_INITIAL_POSE' | 'NAV_GOAL' | 'NAV_CANCEL', pose?: PoseRequest) {
  if (!summary.value || sending.value || (busy.value && kind !== 'NAV_CANCEL')) return
  if (kind === 'NAV_CANCEL' && !activeGoalId.value) return
  const id = props.robotId
  const mapPoint = kind === 'SET_INITIAL_POSE' || kind === 'NAV_GOAL'
  if (mapPoint && (!pose || pose.sessionId !== poseSession.value)) return
  const params = kind === 'NAV_CANCEL' ? { sessionId: summary.value.sessionId, goalId: activeGoalId.value } : mapPoint ? pose : kind === 'MAP_STAGE' ? { mapAssetId: mapChoice.value } : kind === 'MAP_LOAD' ? { mapAssetId: summary.value.navigationMap?.assetId, ...(deploymentId.value ? { deploymentId: deploymentId.value } : {}) } : kind === 'MAP_START' ? {} : {
    sessionId: summary.value.sessionId, ...(kind === 'MAP_SAVE' ? { name: name.value } : {}),
  }
  const key = 'mapping-request:' + id
  const signature = JSON.stringify([kind, params])
  const previous = sessionStorage.getItem(key)
  const pending = previous ? JSON.parse(previous) : null
  const requestId = pending?.signature === signature ? pending.requestId : crypto.randomUUID()
  const goalWindow = kind === 'NAV_GOAL'
    ? (pending?.signature === signature ? pending.goalWindow : summary.value.goalWindow)
    : undefined
  sessionStorage.setItem(key, JSON.stringify({ requestId, signature, goalWindow }))
  sending.value = true
  message.value = ''
  try {
    const op = await http.post<Operation>(`/robots/${encodeURIComponent(id)}/operations`, { requestId, kind, params: kind === 'NAV_GOAL' ? { ...params, goalWindow } : params })
    if (summary.value && props.robotId === id) summary.value.lastOperation = op
    sessionStorage.removeItem(key)
    return true
  } catch (err) {
    if (err instanceof Error && err.message === 'GOAL_REQUEST_EXPIRED') sessionStorage.removeItem(key)
    message.value = err instanceof Error ? (explanations[err.message] || err.message) : '提交失败，可重试原请求'
  } finally { sending.value = false }
}
</script>
<style scoped>
.mapping-actions {
  margin-bottom: 12px;
  overflow: hidden;
  border: 1px solid var(--el-border-color-light);
  border-radius: 8px;
  background: #fff;
  container-type: inline-size;
}
.mapping-header {
  display: flex;
  align-items: center;
  justify-content: space-between;
  flex-wrap: wrap;
  gap: 6px 12px;
  padding: 8px 14px;
  border-bottom: 1px solid var(--el-border-color-light);
}
.mapping-heading { display: flex; align-items: center; flex-wrap: wrap; gap: 4px 8px; }
.mapping-mode {
  border-radius: 999px;
  padding: 2px 8px;
  background: var(--el-fill-color);
  color: var(--el-text-color-regular);
  font-size: 12px;
}
.mapping-mode.ready { background: #eaf6ee; color: #21643b; }
.mapping-header h2, .mapping-group h3 { margin: 0; color: var(--el-text-color-primary); }
.mapping-header h2 { font-size: 15px; }
.mapping-group h3 { font-size: 13px; font-weight: 600; }
.mapping-groups {
  display: grid;
  grid-template-columns: 138px minmax(240px, 365px) minmax(0, 1fr);
  --mapping-group-padding: 14px;
}
.mapping-groups.recording { grid-template-columns: minmax(280px, 370px) minmax(240px, 365px) minmax(0, 1fr); }
.mapping-group {
  min-width: 0;
  display: grid;
  align-content: start;
  justify-items: start;
  gap: 8px;
  padding: 10px var(--mapping-group-padding);
}
.mapping-group + .mapping-group { border-inline-start: 1px solid var(--el-border-color-light); }
.map-control-row, .navigation-map-row {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 6px 8px;
  width: 100%;
}
.map-control-row :deep(.el-input), .map-control-row :deep(.el-select) {
  flex: 1 1 140px;
  min-width: min(100%, 140px);
}
.mapping-group :deep(.el-button) { margin: 0; box-shadow: none; border-radius: 6px; }
.navigation-map-name {
  padding: 5px 8px;
  border-radius: 5px;
  background: var(--el-fill-color-light);
  color: var(--el-text-color-primary);
  font-size: 13px;
  overflow-wrap: anywhere;
}
.field-hint { font-size: 12px; color: var(--el-text-color-secondary); overflow-wrap: anywhere; }
.mapping-result {
  display: flex;
  align-items: baseline;
  flex-wrap: wrap;
  gap: 4px 12px;
  color: var(--el-text-color-regular);
  min-width: 0;
  font-size: 12px;
}
.mapping-result small { display: flex; flex-wrap: wrap; gap: 2px 8px; font-size: inherit; min-width: 0; }
.mapping-result span { overflow-wrap: anywhere; }
.mapping-result a { color: var(--el-color-primary); }
@container (max-width: 960px) {
  .mapping-groups {
    --mapping-group-padding: 12px;
    grid-template-columns: 138px minmax(235px, 1fr) minmax(275px, 1.2fr);
  }
  .mapping-groups.recording { grid-template-columns: minmax(245px, 1fr) minmax(0, 1fr); }
  .mapping-groups.recording .mapping-group:last-child {
    grid-column: 1 / -1;
    border-inline-start: 0;
    border-top: 1px solid var(--el-border-color-light);
  }
}
@container (max-width: 695px) {
  .mapping-groups, .mapping-groups.recording { grid-template-columns: minmax(0, 1fr); }
  .mapping-group + .mapping-group {
    border-inline-start: 0;
    border-top: 1px solid var(--el-border-color-light);
  }
}
</style>
