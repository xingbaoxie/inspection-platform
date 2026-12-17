<template>
  <PageHeader title="建图管理" :breadcrumbs="[{ label: '巡检作业' }, { label: '建图管理' }]" />
  <el-tabs v-model="activeTab">
    <el-tab-pane v-if="canManage" label="现场建图" name="live" />
    <el-tab-pane label="地图与场景" name="assets" />
  </el-tabs>
  <RobotAssetLibrary v-if="activeTab === 'assets'" />
  <template v-else>
    <RobotMappingActions v-if="selectedId && canOperate" :key="selectedId" :robot-id="selectedId" />
    <p v-if="selectedId && !canOperate">当前账号可查看地图，执行作业需要路线编辑权限。</p>
    <div class="map-workspace">
      <section class="map-panel" aria-label="实车地图与位姿">
        <el-empty v-if="!selectedId" :description="route.query.robotId ? '未找到指定机器人，请核对设备编号' : '请选择机器人以查看地图和作业状态'" />
        <RosSlamMonitorMap v-else-if="snapshot" :live-snapshot="snapshot" :live-scan="state?.scan" :robot-position="position" />
        <el-empty v-else :description="unavailable ? '当前机器人实时地图接口不可用' : '等待车端发布地图'" />
      </section>
      <aside class="robot-sidebar" aria-label="机器人与设备状态">
        <el-select class="robot-select" :model-value="selectedId" aria-label="选择机器人" placeholder="选择机器人" @change="selectRobot">
          <el-option v-for="robot in robots" :key="robot.id" :label="robot.name" :value="robot.id" />
        </el-select>
        <section v-if="selectedId && state" class="robot-state">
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
        </section>
      </aside>
    </div>
  </template>
</template>

<script setup lang="ts">
import { computed } from 'vue'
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
.robot-sidebar { display: grid; gap: 12px; min-width: 0; }
.robot-select { width: 100%; }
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
@media (max-width: 1450px) {
  .map-panel { height: clamp(280px, calc(100dvh - 380px), 700px); }
}
@media (max-width: 1100px) {
  .map-panel { height: clamp(260px, calc(100dvh - 405px), 640px); }
}
@media (max-width: 800px) {
  .map-workspace { grid-template-columns: minmax(0, 1fr); }
  .robot-sidebar { grid-row: 1; }
}
@container (max-width: 600px) {
  .map-panel, .robot-sidebar { grid-column: 1 / -1; }
  .robot-sidebar { grid-row: 1; }
}
</style>
