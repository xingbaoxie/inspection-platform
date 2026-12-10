<template>
  <PageHeader title="建图管理" :breadcrumbs="[{ label: '巡检作业' }, { label: '建图管理' }]">
    <template #actions>
      <el-select v-if="activeTab === 'live'" :model-value="selectedId" aria-label="选择机器人" placeholder="选择机器人" style="width: 220px" @change="selectRobot">
        <el-option v-for="robot in robots" :key="robot.id" :label="robot.name" :value="robot.id" />
      </el-select>
    </template>
  </PageHeader>
  <el-tabs v-model="activeTab">
    <el-tab-pane v-if="canManage" label="现场建图" name="live" />
    <el-tab-pane label="地图与场景" name="assets" />
  </el-tabs>
  <RobotAssetLibrary v-if="activeTab === 'assets'" />
  <template v-else-if="selectedId">
    <RobotMappingActions ref="actions" v-if="canOperate" :key="selectedId" :robot-id="selectedId" :requested-deployment="typeof route.query.deploymentId === 'string' ? route.query.deploymentId : ''" :requested-map="typeof route.query.mapAssetId === 'string' ? route.query.mapAssetId : ''" />
    <p v-if="!canOperate">当前账号可查看地图，执行作业需要路线编辑权限。</p>
    <div class="map-workspace">
      <section class="map-panel" aria-label="实车地图与位姿">
        <RosSlamMonitorMap v-if="snapshot" :rotation="rotation" :pick-pose="pickingPose" :pose-preview="posePreview" @pose-picked="onPosePicked" @pick-error="pickHint = $event" :live-snapshot="snapshot" :live-scan="state?.scan" :robot-position="position" />
        <el-empty v-else :description="unavailable ? '当前机器人实时地图接口不可用' : '等待车端发布地图'" />
      </section>
      <aside v-if="state" class="robot-state">
        <h3>设备状态</h3>
        <dl>
          <div><dt>车端电压</dt><dd>{{ voltageLabel }}<el-tag v-if="lowBattery" type="warning" size="small">低电压，请关机充电</el-tag></dd></div>
          <template v-if="navigationMode">
            <div><dt>地图服务</dt><dd>{{ lifecycleLabel('map_server') }}</dd></div>
            <div><dt>AMCL 定位</dt><dd>{{ amclLabel }}</dd></div>
            <div><dt>地图坐标</dt><dd>{{ position ? `x ${position.x.toFixed(2)} m，y ${position.y.toFixed(2)} m` : '等待有效 TF' }}</dd></div>
            <div><dt>车头朝向</dt><dd>{{ position ? (position.yaw * 180 / Math.PI).toFixed(1) + '°' : '—' }}</dd></div>
            <div><dt>激光叠加</dt><dd>{{ state.scan.length }} 点</dd></div>
          </template>
        </dl>
        <div v-if="snapshot && canOperate && !navigationMode" class="pose-tools">
          <el-button disabled>校正机器人位置</el-button>
          <span>结束建图并加载地图后，可以校正机器人位置。</span>
        </div>
        <div v-else-if="snapshot && navigationMode && canOperate" class="pose-tools">
          <el-button v-if="!rotation" type="primary" plain :disabled="!!position && !state?.scan.length" @click="startLocalization">{{ pickingPose && targetMode === 'pose' ? '取消选取' : position ? '校正机器人位置' : '设置初始位置' }}</el-button>
          <span v-if="position && !state?.scan.length && !rotation">等待激光扫描</span>
          <el-button v-if="actions?.goalEnabled" :disabled="!poseSession || actions?.busy" @click="togglePicking('goal')">{{ pickingPose && targetMode === 'goal' ? '取消选取目标' : '预览导航目标' }}</el-button>
          <span v-if="pickHint" role="status">{{ pickHint }}</span>
          <el-button v-if="posePreview" type="primary" :disabled="!poseSession || actions?.busy || state?.navigation?.lifecycle.amcl !== 'active'" @click="confirmPose">{{ targetMode === 'goal' ? '确认并开始导航' : rotation ? '确认朝向' : '确认初始位姿' }}</el-button>
          <el-button v-if="posePreview" text @click="clearPreview">{{ rotation ? '取消校正' : '清除预览' }}</el-button>
        </div>
      </aside>
    </div>
  </template>
  <el-empty v-else description="请选择机器人以查看地图和作业状态" />
</template>

<script setup lang="ts">
import { computed, ref, shallowRef, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import RobotAssetLibrary from '@/components/RobotAssetLibrary.vue'
import PageHeader from '@/components/PageHeader.vue'
import RobotMappingActions from '@/components/RobotMappingActions.vue'
import RosSlamMonitorMap from '@/components/RosSlamMonitorMap.vue'
import { useRobotLive } from '@/composables/useRobotLive'
import { useAuthStore } from '@/stores/auth'
import { useRobotStore } from '@/stores/robot'

const route = useRoute()
const router = useRouter()
const store = useRobotStore()
const robots = computed(() => store.robots)
const auth = useAuthStore()
const canManage = computed(() => auth.permissions.includes('robot:manage'))
const canOperate = computed(() => auth.permissions.includes('route:edit'))
const activeTab = computed({
  get: () => !canManage.value || route.query.tab === 'assets' ? 'assets' : 'live',
  set: (tab: string) => { void router.replace({ query: { ...route.query, tab } }) },
})
const selectedId = computed(() => {
  const id = route.query.robotId
  if (id === undefined && robots.value.length === 1) return robots.value[0].id
  return robots.value.find(robot => robot.id === id)?.id ?? ''
})
function selectRobot(robotId: string) {
  void router.replace({ name: 'RobotOperations', query: { robotId } })
}
const { state, snapshot, unavailable } = useRobotLive(computed(() => activeTab.value === 'live' ? selectedId.value : ''))
const position = computed(() => {
  const pose = state.value?.pose
  return pose ? { ...pose, lng: pose.x, lat: pose.y } : null
})
const navigationMode = computed(() => state.value?.health.launches?.some(entry => entry.mode === '厂商导航'))
const actions = ref<InstanceType<typeof RobotMappingActions>>()
const poseSession = computed(() => actions.value?.poseSession || '')
const targetMode = ref<'pose' | 'goal'>('pose')
const pickingPose = ref(false)
const posePreview = ref<{ x: number; y: number; yaw: number }>()
const rotation = shallowRef<{ x: number; y: number; yaw: number; scan: [number, number][] }>()
const pickHint = ref('')
function startLocalization() {
  const frame = state.value
  if (!frame?.pose || (pickingPose.value && targetMode.value === 'pose')) return togglePicking('pose')
  if (!frame.scan.length) return
  clearPreview()
  const { x, y, yaw } = frame.pose
  rotation.value = { x, y, yaw, scan: frame.scan }
  posePreview.value = { x, y, yaw }
  targetMode.value = 'pose'
  pickHint.value = '请保持小车静止，拖动车头箭头，使激光点与地图墙线对齐'
}
function clearPreview() {
  rotation.value = undefined
  pickingPose.value = false
  posePreview.value = undefined
  pickHint.value = ''
}
function togglePicking(mode: 'pose' | 'goal') {
  if (pickingPose.value && mode === targetMode.value) return clearPreview()
  clearPreview()
  targetMode.value = mode
  pickingPose.value = true
  pickHint.value = mode === 'goal' ? '在目标点按下，沿到达时的朝向拖动，松开后点「确认并开始导航」' : '在图上从车身中心沿车头方向拖动，仅预览'
}
function onPosePicked(pose: { x: number; y: number; yaw: number }) {
  pickingPose.value = false
  posePreview.value = pose
  pickHint.value = `${targetMode.value === 'goal' ? '导航目标' : rotation.value ? '校正预览' : '预览'} · x ${pose.x.toFixed(2)} m，y ${pose.y.toFixed(2)} m，朝向 ${(pose.yaw * 180 / Math.PI).toFixed(1)}°`
}
async function confirmPose() {
  const pose = posePreview.value
  if (!pose || !state.value?.revision || !poseSession.value) return
  const request = { ...pose, revision: state.value.revision, sessionId: poseSession.value }
  const submitted = targetMode.value === 'goal' ? await actions.value?.sendGoal(request) : await actions.value?.confirmPose(request)
  if (submitted && pose === posePreview.value) clearPreview()
}
watch(() => !!state.value?.pose && !!state.value.scan.length, valid => {
  if (!valid && rotation.value) {
    clearPreview()
    pickHint.value = '车位或激光数据中断，请重新校正'
  }
})
watch([selectedId, activeTab, snapshot, navigationMode, poseSession], () => {
  const hadSelection = pickingPose.value || !!posePreview.value
  clearPreview()
  if (hadSelection) pickHint.value = '设备、地图或导航状态已变化，请重新选点'
}, { flush: 'sync' })
function lifecycleLabel(name: string) {
  const status = state.value?.navigation?.lifecycle[name]
  return status === 'active' ? '已激活' : status === 'inactive' ? '未激活' : '未就绪'
}
const amclLabel = computed(() => {
  if (state.value?.navigation?.lifecycle.amcl !== 'active') return lifecycleLabel('amcl')
  return state.value.navigation.amclStamp ? '已收到位姿估计' : '等待位姿估计'
})
const lowBattery = computed(() => {
  const battery = state.value?.health.battery
  return battery && battery.ageMs <= 3000 && battery.millivolts > 0 && battery.millivolts < 10000
})
const voltageLabel = computed(() => {
  const battery = state.value?.health.battery
  if (!battery) return '等待采样'
  const age = battery.ageMs
  const voltage = (battery.millivolts / 1000).toFixed(3) + ' V'
  return age > 3000 ? `${voltage}（${Math.round(age / 1000)} 秒前）` : voltage
})
</script>

<style scoped>
.map-workspace {
  display: grid;
  grid-template-columns: minmax(0, 1fr) clamp(220px, 22%, 300px);
  align-items: start;
  gap: 14px;
  container-type: inline-size;
}
.map-panel, .robot-state {
  border: 1px solid var(--el-border-color-light);
  border-radius: 8px;
  background: white;
}
.map-panel {
  height: clamp(300px, calc(100dvh - 375px), 790px);
  min-width: 0;
  overflow: hidden;
}
.map-panel:only-child { grid-column: 1 / -1; }
.map-panel :deep(.ros-monitor-map) { min-height: 0; }
.map-panel :deep(.map-legend) {
  width: auto;
  max-width: calc(100% - 24px);
  left: 12px;
  bottom: 12px;
  box-sizing: border-box;
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 6px 12px;
  padding: 7px 10px;
}
.map-panel :deep(.map-legend strong) { margin: 0; }
.map-panel :deep(.map-scale) { top: 10px; bottom: auto; }
.robot-state { padding: 16px; min-width: 0; }
.robot-state h3 { margin: 0 0 8px; font-size: 15px; }
.robot-state dl { margin: 0; }
.robot-state dl > div {
  display: flex;
  align-items: baseline;
  justify-content: space-between;
  gap: 10px;
  padding: 9px 0;
  font-size: 13px;
}
.robot-state dt { flex: none; color: var(--el-text-color-secondary); }
.robot-state dd { margin: 0; text-align: right; font-variant-numeric: tabular-nums; }
.pose-tools {
  display: grid;
  gap: 8px;
  margin-top: 8px;
  padding-top: 14px;
  border-top: 1px solid var(--el-border-color-light);
}
.pose-tools :deep(.el-button) { margin: 0; }
.pose-tools span { color: var(--el-text-color-regular); font-size: 13px; line-height: 1.6; }
@media (max-width: 1450px) {
  .map-panel { height: clamp(280px, calc(100dvh - 380px), 700px); }
}
@media (max-width: 1100px) {
  .map-panel { height: clamp(260px, calc(100dvh - 405px), 640px); }
}
@media (max-width: 800px) {
  .map-workspace { grid-template-columns: minmax(0, 1fr); }
}
@container (max-width: 600px) {
  .map-panel, .robot-state { grid-column: 1 / -1; }
}
</style>
