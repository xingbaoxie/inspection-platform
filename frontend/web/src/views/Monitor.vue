<template>
  <div class="monitor-page">
    <PageHeader
      title="实时监控"
      :breadcrumbs="[{ label: '监控中心' }, { label: '实时监控' }]"
    >
      <template #actions>
        <router-link v-if="liveId && auth.permissions.includes('robot:manage')" :to="{ name: 'RobotOperations', query: { robotId: liveId } }">进入建图管理</router-link>
      </template>
    </PageHeader>

    <button v-if="latestAlarm" type="button" class="alarm-ribbon" @click="router.push('/alarms')">
      <span class="alarm-icon"><el-icon><Bell /></el-icon></span>
      <strong>最新告警</strong>
      <span class="alarm-message">{{ latestAlarm.message }}</span>
      <time>{{ formatRelativeTime(latestAlarm.createdAt) }}</time>
      <el-icon><ArrowRight /></el-icon>
    </button>

    <section v-if="selectedRobot" class="operation-strip" :class="{ interrupted: bridgeInterrupted }">
      <div class="mission-summary">
        <el-icon><Tickets /></el-icon>
        <div>
          <small>当前任务</small>
          <strong>{{ robotTask?.name ?? '暂无执行中任务' }}</strong>
        </div>
        <el-tag v-if="robotTask" size="small" type="success" effect="light">执行中</el-tag>
        <div v-if="robotTask" class="mission-progress">
          <span>进度 <b>{{ taskProgress }}%</b></span>
          <el-progress :percentage="taskProgress" :stroke-width="5" :show-text="false" />
        </div>
      </div>

      <div class="strip-divider" />
      <div class="strip-stat robot-selector">
        <el-icon><Cpu /></el-icon>
        <div><small>机器人</small>
          <el-select :model-value="selectedRobotId" @change="router.replace({query:{...currentRoute.query, robotId:$event}})" size="small" aria-label="选择机器人">
            <el-option v-for="robot in robotStore.robots" :key="robot.id" :label="robot.name" :value="robot.id" />
          </el-select>
        </div>
      </div>
      <div class="strip-stat"><el-icon><MapLocation /></el-icon><div><small>地图版本</small><strong :title="mapVersion">{{ mapVersion }}</strong><span>更新于 {{ mapUpdatedAt }}</span></div></div>
      <div class="strip-stat"><el-icon><Connection /></el-icon><div><small>Bridge 连接</small><strong :class="bridgeTone">{{ bridgeConnectionLabel }}</strong></div></div>
      <div class="strip-stat"><el-icon><Timer /></el-icon><div><small>数据延迟</small><strong :class="latencyClass">{{ dataLatency }}</strong></div></div>
    </section>

    <div v-if="selectedRobot" class="monitor-workspace">
      <section class="tracking-panel">
        <header class="tracking-header">
          <div class="tracking-title">
            <strong>二维地图 · {{ selectedRobot.name }}</strong>
          </div>

          <div class="canvas-actions">
            <el-button size="small" plain title="地图居中" @click="recenterMap"><el-icon><Aim /></el-icon><span>居中</span></el-button>
            <el-button size="small" :type="followRobot ? 'primary' : 'default'" plain title="跟随机器人" @click="followRobot = !followRobot"><el-icon><Location /></el-icon><span>跟随机器人</span></el-button>
            <el-button size="small" plain title="全屏" @click="toggleFullscreen"><el-icon><FullScreen /></el-icon><span>全屏</span></el-button>
          </div>
        </header>

        <div ref="canvasShellRef" class="tracking-canvas">
          <RosSlamMonitorMap
            ref="mapRef"
            collapsible-legend
            :live-snapshot="liveMap"
            :asset-id="savedMap?.id"
            :live-scan="liveMap ? liveState?.scan : undefined"
            :route="displayRoute"
            :robot-position="robotPos"
            :task-progress="taskProgress"
            :patrol-progress="progress"
            :execution-error="execution?.lastErrorMessage"
            :active-target-id="execution?.currentTargetId ?? selectedRobot.telemetry?.activeTargetId"
            :alarm-checkpoint-ids="alarmCheckpointIds"
            :route-abnormal="selectedRobot.telemetry?.patrolState === 'failed'"
          />
        </div>

        <footer class="canvas-meta">
          <span>地图：<b>{{ mapVersion }}</b></span>
          <span>更新：<b>{{ mapUpdatedAt }}</b></span>
          <span>分辨率：<b>{{ mapResolution }}</b></span>
          <span v-if="liveMap && liveState?.pose">位置：<b>{{ liveState.pose.x.toFixed(2) }}，{{ liveState.pose.y.toFixed(2) }} m · {{ (liveState.pose.yaw * 180 / Math.PI).toFixed(1) }}°</b></span>
          <span v-if="savedMap && !robotTask">底图来源：<b>路线规划</b></span>
          <span v-else>任务路线：<b>{{ routeError ? '路线加载失败' : displayRoute?.name ?? '未关联' }}</b></span>
          <span class="sync-state"><i :class="bridgeTone" />{{ liveId && liveUnavailable ? '实时接口中断' : bridgeOnline ? '实时同步' : bridgeInterrupted ? '数据中断' : '等待心跳状态' }}</span>
        </footer>
      </section>

      <aside class="right-rail">
        <section v-if="liveId" class="telemetry-panel">
          <RobotRgbPreview :robot-id="liveId" expandable />
        </section>
        <section class="telemetry-panel">
          <header class="panel-head">
            <strong>实时遥测</strong>
            <el-tag size="small" effect="light">{{ selectedRobot.model }}</el-tag>
          </header>

          <div class="telemetry-block">
            <div class="status-grid">
              <div v-for="item in connectionStates" :key="item.label" class="status-tile">
                <i :class="item.tone" />
                <div><span>{{ item.label }}</span><strong>{{ item.value }}</strong></div>
              </div>
            </div>
          </div>

          <div class="telemetry-columns">
            <div class="telemetry-block metrics-block">
              <div class="block-title">机器人状态</div>
              <dl class="metric-list">
                <dt>电池电压</dt><dd>{{ liveState?.health.battery && liveState.health.battery.ageMs < 3000 ? (liveState.health.battery.millivolts / 1000).toFixed(2) + ' V' : '未上报' }}</dd>
                <dt>当前速度</dt><dd>{{ velocityLabel }}</dd>
                <dt>数据年龄</dt><dd>{{ dataLatency }}</dd>
                <dt>最近心跳</dt><dd>{{ heartbeatLabel }}</dd>
              </dl>
            </div>
            <div class="telemetry-block metrics-block">
              <div class="block-title">定位状态</div>
              <dl class="metric-list">
                <dt>定位状态</dt><dd :class="localizationTone">{{ localizationLabel }}</dd>
                <dt>定位置信度</dt><dd class="muted">未上报</dd>
                <dt>{{ liveId ? '运行入口' : '建图状态' }}</dt><dd>{{ liveId ? (liveState?.health.launches?.map(l => l.mode).join('，') || '未识别') : mappingStatusLabel(selectedRobot.telemetry?.mappingStatus) }}</dd>
                <dt>坐标系</dt><dd>{{ selectedRobot.telemetry?.pose?.frame || 'map' }}</dd>
              </dl>
            </div>
          </div>

        </section>

      </aside>
    </div>

    <el-card v-else shadow="never"><div class="empty-hint">{{ targetId ? '未找到指定机器人，请核对设备编号' : '暂无机器人数据' }}</div></el-card>
  </div>
</template>

<script setup lang="ts">
import { computed, onMounted, onUnmounted, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import {
  Aim,
  ArrowRight,
  Bell,
  Connection,
  Cpu,
  FullScreen,
  Location,
  MapLocation,
  Tickets,
  Timer,
} from '@element-plus/icons-vue'
import { useAuthStore } from '@/stores/auth'
import RobotRgbPreview from '@/components/RobotRgbPreview.vue'
import PageHeader from '@/components/PageHeader.vue'
import RosSlamMonitorMap from '@/components/RosSlamMonitorMap.vue'
import { usePatrolProgress } from '@/composables/usePatrolProgress'
import type { Route } from '@/types'
import { useRobotLive } from '@/composables/useRobotLive'
import { resourcesApi } from '@/api/resources'
import { useAlarmStore } from '@/stores/alarm'
import { useRobotStore } from '@/stores/robot'
import { useRouteStore } from '@/stores/route'
import { useTaskStore } from '@/stores/task'
import type { MapAsset } from '@/types/mapAsset'
import type { RobotHeartbeatStatus } from '@/types/robotHeartbeat'
import type { RouteExecutorDocument } from '@/types/routeExecutor'
import {
  mappingStatusLabel,
  nav2StatusLabel,
} from '@/utils/robotStatus'
import { connectionLabel, supportsRobotLive } from '@/utils/robotHeartbeatStatus'


const router = useRouter()
const robotStore = useRobotStore()
const taskStore = useTaskStore()
const routeStore = useRouteStore()
const alarmStore = useAlarmStore()

const auth = useAuthStore()
const currentRoute = useRoute()
const targetId = computed(() => typeof currentRoute.query.robotId === 'string' ? currentRoute.query.robotId : '')
const selectedRobotId = ref('')
const followRobot = ref(false)
const mapRef = ref<{ recenter: () => void } | null>(null)
const canvasShellRef = ref<HTMLElement | null>(null)
const heartbeatStatus = ref<RobotHeartbeatStatus>()
const heartbeatLoading = ref(false)
const selectedRobot = computed(() => {
  return robotStore.robots.find(robot => robot.id === selectedRobotId.value)
})

const bridgeOnline = computed(() => heartbeatStatus.value?.online === true)
const bridgeConnectionLabel = computed(() => {
  if (heartbeatLoading.value) return '查询中'
  if (!heartbeatStatus.value) return '状态未知'
  return heartbeatStatus.value.online ? '在线' : connectionLabel(heartbeatStatus.value.connectionStatus)
})
const bridgeTone = computed(() => {
  if (heartbeatLoading.value || !heartbeatStatus.value) return 'muted'
  return heartbeatStatus.value.online ? 'ok' : 'bad'
})
const bridgeInterrupted = computed(() => heartbeatStatus.value !== undefined && !heartbeatStatus.value.online)

// The current task may be outside the first page loaded by the monitor.
watch(() => selectedRobot.value?.currentTaskId, id => {
  if (id && !taskStore.getTaskById(id)) void taskStore.loadOne(id).catch(() => undefined)
}, { immediate: true })

const robotTask = computed(() => {
  const robot = selectedRobot.value
  if (!robot) return null
  if (robot.currentTaskId) return taskStore.getTaskById(robot.currentTaskId) ?? null
  // Bridge executions can be active before the robot record carries a task ID.
  return taskStore.tasks.find(task => task.robotId === robot.id &&
    ['RUNNING', 'PAUSING', 'PAUSED', 'RESUMING', 'CANCELLING'].includes(taskStore.statusOf(task))) ?? null
})

const taskProgress = computed(() => {
  const task = robotTask.value
  if (!task) return 0
  return Math.round(taskStore.executionFor(task.id)?.progress ?? task.progress)
})

const execution = computed(() => robotTask.value ? taskStore.executionFor(robotTask.value.id) : undefined)
const progress = usePatrolProgress(execution, () => auth.permissions.includes('robot:manage'))
const revisionId = computed(() => execution.value?.routeRevisionId ?? robotTask.value?.routeRevisionId)
const displayRoute = ref<Route | null>(null)
const routeError = ref(false)

const liveId = computed(() => heartbeatStatus.value?.robotId === selectedRobotId.value &&
  supportsRobotLive(heartbeatStatus.value?.softwareVersion) ? selectedRobotId.value : '')
const { state: liveState, snapshot: liveMap, unavailable: liveUnavailable } = useRobotLive(liveId)
const plannedMap = ref<MapAsset>()
const savedMap = computed(() => liveId.value && !liveMap.value ? plannedMap.value : undefined)
watch([liveId, () => robotTask.value?.routeId, revisionId], async ([id, routeId, revision], _, onCleanup) => {
  displayRoute.value = null
  routeError.value = false
  plannedMap.value = undefined
  if (!id && !routeId) return
  let cancelled = false
  onCleanup(() => { cancelled = true })
  try {
    if (routeId) {
      const [base, snapshot] = await Promise.all([
        routeStore.loadOne(routeId),
        revision ? resourcesApi.getRouteRevision(revision) : undefined,
      ])
      if (cancelled) return
      const route = snapshot ? {
        ...base, mapId: snapshot.mapAssetId,
        executorJson: snapshot.executorJson as unknown as RouteExecutorDocument,
      } : base
      displayRoute.value = route
      if (!id || !route.mapId) return
      const asset = await resourcesApi.getMapAsset(route.mapId)
      if (!cancelled && asset.filesReady !== false) plannedMap.value = asset
      return
    }
    // 空闲时只使用本车路线唯一指向的地图，避免误用其他场地的底图。
    const [maps, routes] = await Promise.all([
      resourcesApi.listMapAssets({ status: 'AVAILABLE' }),
      resourcesApi.listRouteSummaries({ page: 0, size: 100 }),
    ])
    const ids = new Set(routes.items.map(route => route.mapId))
    for (let page = 1, more = routes.hasMore; more && !cancelled; page++) {
      const next = await resourcesApi.listRouteSummaries({ page, size: 100 })
      next.items.forEach(route => ids.add(route.mapId))
      more = next.hasMore
    }
    if (cancelled) return
    const matches = maps.filter(map => map.sourceRobotId === id && ids.has(map.id))
    if (matches.length === 1 && matches[0].filesReady !== false) plannedMap.value = matches[0]
  } catch {
    if (!cancelled && routeId && !displayRoute.value) routeError.value = true
  }
}, { immediate: true })

const robotPos = computed(() => {
  if (!liveId.value) return selectedRobot.value?.position ?? null
  const pose = liveState.value?.pose
  return liveMap.value && pose ? { ...pose, lat: pose.y, lng: pose.x } : null
})
const latestAlarm = computed(() => alarmStore.alarms[0] ?? null)
const alarmCheckpointIds = computed(() => {
  const taskId = robotTask.value?.id
  return alarmStore.alarms
    .filter(alarm => alarm.checkpointId && (!taskId || alarm.taskId === taskId))
    .map(alarm => alarm.checkpointId as string)
})

const mapVersion = computed(() => {
  if (savedMap.value) return savedMap.value.yamlName + "（已保存）"
  if (liveId.value) return liveState.value?.revision.slice(0, 10) || "等待实车地图"
  const route = displayRoute.value
  if (route?.mapId) return route.mapId
  const doc = route?.executorJson as (RouteExecutorDocument & { map?: { yaml?: string } }) | null | undefined
  return doc?.map?.yaml?.replace(/\.(yaml|yml)$/i, '') ?? '未关联'
})

const mapUpdatedAt = computed(() => formatClock(savedMap.value?.updatedAt ?? (liveId.value ? (liveState.value?.stamp ? new Date(liveState.value.stamp * 1000).toISOString() : null) : displayRoute.value?.createdAt)))
const mapResolution = computed(() => {
  if (savedMap.value) return `${savedMap.value.resolution.toFixed(3)} m/pixel`
  if (liveId.value) return liveMap.value ? `${liveMap.value.resolution.toFixed(3)} m/pixel` : "未上报"
  const doc = displayRoute.value?.executorJson as (RouteExecutorDocument & { map?: { resolution?: number }; map_snapshot?: { resolution?: number } }) | null | undefined
  const resolution = doc?.map?.resolution ?? doc?.map_snapshot?.resolution
  return resolution == null ? '未上报' : `${resolution} m/pixel`
})

const dataDelaySeconds = computed(() => {
  if (liveId.value) {
    const topics = liveState.value?.health.topics
    if (!topics?.['/odom'] || !topics['/scan_raw']) return null
    return Math.max(topics['/odom'].ageMs, topics['/scan_raw'].ageMs) / 1000
  }
  const telemetry = selectedRobot.value?.telemetry
  const ages = [telemetry?.lastOdomAgeSec, telemetry?.lastScanAgeSec].filter((age): age is number => age != null)
  return ages.length ? Math.max(...ages) : null
})

const dataLatency = computed(() => dataDelaySeconds.value == null ? '无数据' : `${dataDelaySeconds.value.toFixed(1)}s`)
const latencyClass = computed(() => dataDelaySeconds.value == null ? 'muted' : dataDelaySeconds.value <= 3 ? 'ok' : dataDelaySeconds.value <= 10 ? 'warn' : 'bad')
const heartbeatLabel = computed(() => formatRelativeTime(heartbeatStatus.value?.lastHeartbeatAt ?? selectedRobot.value?.telemetry?.bridgeSyncedAt ?? selectedRobot.value?.lastOnlineAt))

const localizationLabel = computed(() => {
  if (liveId.value) {
    if (!liveState.value?.pose) return '位姿未就绪'
    if (!liveState.value.health.launches?.some(l => l.mode === '厂商导航')) return '建图位姿'
    return liveState.value.navigation?.lifecycle.amcl === 'active' && liveState.value.navigation.amclStamp
      ? '已收到定位估计' : '等待 AMCL 定位'
  }
  const telemetry = selectedRobot.value?.telemetry
  if (!telemetry?.pose) return '无定位数据'
  if ((telemetry.lastOdomAgeSec ?? Infinity) > 10) return '数据已过期'
  return '正常'
})
const localizationTone = computed(() => ['正常', '建图位姿', '已收到定位估计'].includes(localizationLabel.value) ? 'ok' : 'bad')

const connectionStates = computed(() => {
  const robot = selectedRobot.value
  if (!robot) return []
  const nav = liveState.value?.navigation?.lifecycle
  const navActive = nav?.bt_navigator === 'active' && nav?.controller_server === 'active'
  return [
    { label: 'Bridge', value: bridgeConnectionLabel.value, tone: bridgeTone.value },
    { label: 'Nav2', value: liveId.value ? (navActive ? '已激活' : '未就绪') : nav2StatusLabel(robot.telemetry?.nav2Status), tone: (liveId.value ? navActive : robot.telemetry?.nav2Status === 'running') ? 'ok' : 'warn' },
    { label: '定位', value: localizationLabel.value, tone: localizationTone.value },
  ]
})

const velocityLabel = computed(() => {
  const velocity = selectedRobot.value?.telemetry?.velocity?.linear_x
  return velocity == null ? '未上报' : `${velocity.toFixed(2)} m/s`
})

watch([() => robotStore.robots, targetId], ([robots, id]) => {
  if (id) {
    selectedRobotId.value = robots.some(robot => robot.id === id) ? id : ''
    return
  }
  if (!robots.length) selectedRobotId.value = ''
  else if (!robots.some(robot => robot.id === selectedRobotId.value)) selectedRobotId.value = robots[0].id
}, { immediate: true, deep: true })

watch(robotPos, () => {
  if (followRobot.value) mapRef.value?.recenter()
})

watch(selectedRobotId, () => {
  followRobot.value = false
  void loadHeartbeatStatus(selectedRobotId.value)
})

let heartbeatRequestId = 0

async function loadHeartbeatStatus(robotId: string) {
  const requestId = ++heartbeatRequestId
  if (heartbeatStatus.value?.robotId !== robotId) heartbeatStatus.value = undefined
  if (!robotId) {
    heartbeatLoading.value = false
    return
  }
  heartbeatLoading.value = true
  try {
    const status = await resourcesApi.getRobotHeartbeatStatus(robotId)
    if (requestId === heartbeatRequestId) heartbeatStatus.value = status
  } catch {
    // 保持“状态未知”，避免把接口失败误判为机器人离线。
  } finally {
    if (requestId === heartbeatRequestId) heartbeatLoading.value = false
  }
}

let heartbeatPollTimer: number | undefined
onMounted(() => {
  void loadHeartbeatStatus(selectedRobotId.value)
  heartbeatPollTimer = window.setInterval(() => void loadHeartbeatStatus(selectedRobotId.value), 15_000)
})
onUnmounted(() => {
  if (heartbeatPollTimer) window.clearInterval(heartbeatPollTimer)
})

function recenterMap() {
  mapRef.value?.recenter()
}

async function toggleFullscreen() {
  const element = canvasShellRef.value
  if (!element) return
  if (document.fullscreenElement) await document.exitFullscreen().catch(() => {})
  else await element.requestFullscreen().catch(() => {})
}

function formatClock(value?: string | null) {
  if (!value) return '未知'
  const date = new Date(value)
  if (Number.isNaN(date.getTime())) return '未知'
  return date.toLocaleTimeString('zh-CN', { hour12: false })
}

function formatRelativeTime(value?: string | null) {
  if (!value) return '未知'
  const timestamp = new Date(value).getTime()
  if (Number.isNaN(timestamp)) return '未知'
  const diffSeconds = Math.max(0, Math.floor((Date.now() - timestamp) / 1000))
  if (diffSeconds < 60) return `${diffSeconds} 秒前`
  if (diffSeconds < 3600) return `${Math.floor(diffSeconds / 60)} 分钟前`
  return `${Math.floor(diffSeconds / 3600)} 小时前`
}

</script>

<style scoped>
.monitor-page {
  --monitor-line: #e2eaf3;
  --monitor-soft: #f6f9fc;
  --monitor-ink: #152c49;
  color: var(--monitor-ink);
}

.alarm-ribbon {
  display: grid;
  grid-template-columns: auto auto minmax(0, 1fr) auto auto;
  align-items: center;
  gap: 9px;
  width: min(440px, 100%);
  min-height: 44px;
  margin: -64px 0 17px auto;
  padding: 7px 12px;
  border: 1px solid #e6edf5;
  border-radius: 7px;
  color: #49627f;
  text-align: left;
  background: #fff;
  box-shadow: 0 5px 16px rgba(31, 50, 73, .07);
  cursor: pointer;
}

.alarm-ribbon:hover { border-color: #bfd2eb; }
.alarm-icon { display: grid; width: 27px; height: 27px; place-items: center; border-radius: 50%; color: #1768f2; background: #eef5ff; }
.alarm-ribbon strong { font-size: 12px; }
.alarm-message { overflow: hidden; color: #f26b2b; font-size: 12px; font-weight: 700; text-overflow: ellipsis; white-space: nowrap; }
.alarm-ribbon time { color: #8a9ab0; font-size: 11px; white-space: nowrap; }

.operation-strip {
  display: grid;
  grid-template-columns: 1.4fr 1px 1fr 1.15fr .7fr .65fr;
  align-items: center;
  min-height: 76px;
  margin-bottom: 12px;
  padding: 6px 18px;
  border: 1px solid var(--monitor-line);
  border-left: 3px solid #35a872;
  border-radius: 7px;
  background: #fff;
  box-shadow: 0 5px 16px rgba(31, 50, 73, .06);
}

.operation-strip.interrupted { border-left-color: #f04438; }
.mission-summary { display: grid; grid-template-columns: auto minmax(0, 1fr) auto; align-items: center; gap: 7px 12px; padding-right: 20px; }
.mission-summary > .el-icon { grid-row: 1 / 3; align-self: start; margin-top: 3px; color: #45627f; font-size: 22px; }
.mission-summary small,
.strip-stat small { display: block; color: #7a8ca3; font-size: 12px; line-height: 1.35; }
.mission-summary strong { display: block; overflow: hidden; color: #193552; font-size: 17px; text-overflow: ellipsis; white-space: nowrap; }
.mission-summary :deep(.el-tag) { height: 27px; font-size: 12px; }
.mission-progress { grid-column: 2 / 4; display: grid; grid-template-columns: auto minmax(80px, 1fr); align-items: center; gap: 9px; }
.mission-progress span { color: #778ba4; font-size: 12px; }
.mission-progress b { color: #244465; font-size: 14px; }
.strip-divider { width: 1px; height: 56px; background: var(--monitor-line); }

.strip-stat { display: flex; align-items: flex-start; gap: 10px; min-width: 0; padding: 5px 11px; }
.strip-stat > .el-icon { margin-top: 2px; flex: 0 0 auto; color: #4f6783; font-size: 19px; }
.strip-stat div { min-width: 0; }
.strip-stat strong { display: block; overflow: hidden; margin-top: 3px; color: #284562; font-size: 14px; text-overflow: ellipsis; white-space: nowrap; }
.strip-stat span { display: block; overflow: hidden; margin-top: 3px; color: #8a9ab0; font-size: 11px; text-overflow: ellipsis; white-space: nowrap; }
.strip-stat strong.ok { color: #118653; }
.strip-stat strong.warn { color: #b76a05; }
.strip-stat strong.bad { color: #d92d20; }
.strip-stat strong.muted { color: #8b9aab; }
.robot-selector > div { flex: 1; }
.robot-selector :deep(.el-select) { width: 100%; margin-top: 2px; }
.robot-selector :deep(.el-select__wrapper) { min-height: 32px; padding: 3px 9px; font-size: 13px; box-shadow: none !important; }

.monitor-workspace {
  display: grid;
  grid-template-columns: minmax(0, 58fr) minmax(0, 42fr);
  align-items: start;
  gap: 16px;
}

.tracking-panel {
  display: grid;
  align-self: stretch;
  grid-template-rows: auto minmax(420px, 1fr) auto;
}

.tracking-panel,
.telemetry-panel {
  overflow: hidden;
  border: 1px solid var(--monitor-line);
  border-radius: 7px;
  background: #fff;
  box-shadow: 0 5px 16px rgba(31, 50, 73, .06);
}

.tracking-header {
  display: grid;
  grid-template-columns: minmax(0, 1fr) auto;
  align-items: center;
  gap: 16px;
  min-height: 54px;
  padding: 8px 16px;
  border-bottom: 1px solid var(--monitor-line);
}

.tracking-title strong,
.panel-head strong { display: block; color: #172f4e; font-size: 14px; }
.canvas-actions { display: flex; justify-content: flex-end; gap: 6px; }
.canvas-actions :deep(.el-button) { margin: 0; border-radius: 5px; }

.tracking-canvas {
  display: grid;
  /* 退出全屏后，画布原来的像素尺寸不能撑高网格。 */
  contain: size;
  grid-template-rows: minmax(0, 1fr);
  grid-template-columns: minmax(0, 1fr);
  background: #f5f8fb;
}

.tracking-canvas:fullscreen { min-height: 100vh; }
.canvas-meta {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 8px 26px;
  min-height: 45px;
  padding: 10px 15px;
  border-top: 1px solid var(--monitor-line);
  color: #72859d;
  font-size: 10px;
}
.canvas-meta b { color: #3c5673; font-weight: 600; }
.sync-state { display: flex; align-items: center; gap: 5px; margin-left: auto; }
.sync-state i { width: 7px; height: 7px; border-radius: 50%; }
.sync-state i.ok { background: #2fa66f; }
.sync-state i.bad { background: #f04438; }

.right-rail { display: grid; min-width: 0; gap: 12px; container-type: inline-size; }
.panel-head { display: flex; align-items: center; justify-content: space-between; gap: 12px; min-height: 54px; padding: 8px 16px; border-bottom: 1px solid var(--monitor-line); }
.telemetry-panel .panel-head strong { font-size: 16px; }

.telemetry-panel :deep(.el-tag) { height: 28px; font-size: 12px; }
.telemetry-block { padding: 10px 16px; }
.block-title { margin-bottom: 12px; color: #5a708c; font-size: 13px; font-weight: 800; }
.status-grid { display: grid; grid-template-columns: repeat(3, minmax(0, 1fr)); gap: 8px; }
.status-tile { display: flex; align-items: center; gap: 7px; min-height: 46px; padding: 6px 9px; border: 1px solid #e5edf5; border-radius: 6px; background: #f8fafd; }
.status-tile > i { width: 8px; height: 8px; flex: 0 0 8px; border-radius: 50%; }
.status-tile > i.ok { background: #2fa66f; }
.status-tile > i.warn { background: #f79009; }
.status-tile > i.bad { background: #f04438; }
.status-tile > i.muted { background: #9aa8b8; }
.status-tile > div { display: flex; flex-wrap: wrap; align-items: center; gap: 3px 6px; }
.status-tile span { display: block; color: #7f91a7; font-size: 12px; }
.status-tile strong { display: block; color: #294865; font-size: 14px; }

.telemetry-columns { display: grid; grid-template-columns: repeat(2, minmax(0, 1fr)); border-top: 1px solid var(--monitor-line); }
.telemetry-columns .telemetry-block { min-width: 0; padding-bottom: 16px; }
.telemetry-columns .telemetry-block + .telemetry-block { border-left: 1px solid var(--monitor-line); }
.metric-list { display: grid; grid-template-columns: max-content minmax(0, 1fr); overflow-wrap: anywhere; gap: 6px 8px; margin: 0; font-size: 12px; line-height: 1.4; }
.metric-list dt { color: #8394a9; }
.metric-list dd { margin: 0; color: #34516e; font-size: 13px; font-weight: 700; text-align: right; }
.metric-list dd.ok { color: #20845a; }
.metric-list dd.bad { color: #d92d20; }
.metric-list dd.muted { color: #9aa8b8; }

@container (max-width: 415px) {
  .telemetry-columns { grid-template-columns: 1fr; }
  .telemetry-columns .telemetry-block + .telemetry-block { border-left: 0; border-top: 1px solid var(--monitor-line); }
  .telemetry-block { padding-inline: 10px; }
  .status-tile { padding-inline: 5px; gap: 4px; }
  .status-tile strong { font-size: 12px; }
}

@media (max-width: 1450px) {
  .operation-strip { grid-template-columns: 1.15fr 1px 1fr 1.15fr .75fr .65fr; }
  .strip-stat { padding-inline: 7px; }
}

@media (max-width: 1180px) {
  .alarm-ribbon { margin-top: 0; }
  .operation-strip { grid-template-columns: repeat(3, minmax(0, 1fr)); gap: 10px; }
  .mission-summary { grid-column: span 2; }
  .strip-divider { display: none; }
  .strip-stat strong { white-space: normal; overflow-wrap: anywhere; }
  .monitor-workspace { grid-template-columns: 1fr; }
}

@media (max-width: 800px) {
  .alarm-ribbon { grid-template-columns: auto minmax(0, 1fr) auto; }
  .alarm-ribbon strong,
  .alarm-ribbon time { display: none; }
  .operation-strip { grid-template-columns: repeat(2, minmax(0, 1fr)); }
  .mission-summary { grid-column: 1 / -1; }
  .tracking-header { grid-template-columns: 1fr; }
}

@media (max-width: 520px) {
  .operation-strip { grid-template-columns: 1fr; }
  .mission-summary { grid-column: auto; }
  .tracking-header { padding-inline: 12px; }
  .canvas-actions { display: grid; grid-template-columns: repeat(3, 1fr); }
  .canvas-actions :deep(.el-button) { width: 100%; padding-inline: 8px; }
}
</style>
