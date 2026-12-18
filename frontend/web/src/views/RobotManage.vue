<template>
  <div class="fleet">
    <PageHeader title="机器人管理" :breadcrumbs="[{ label: '基础资源' }, { label: '机器人管理' }]">
      <template #actions>
        <el-button :icon="List" @click="router.push('/robots/status')">全部设备心跳</el-button>
      </template></PageHeader
    >
    <div class="picker" v-if="!loading && (store.total > 1 || abnormal || (requested && !robot))">
      <el-tag v-if="abnormal" type="warning">{{ requested ? '异常设备复核' : '异常设备筛选' }}</el-tag>
      <el-select
        v-if="store.total > 1"
        filterable
        aria-label="选择机器人"
        :model-value="robot?.id"
        placeholder="搜索当前页设备"
        @change="choose"
      >
        <el-option
          v-for="item in candidates"
          :key="item.id"
          :value="item.id"
          :label="item.name + ' · ' + item.serialNo"
        />
      </el-select>
      <el-button v-if="abnormal || (requested && !robot)" @click="router.replace('/robots')"
        >显示全部设备</el-button
      >
      <ListPagination :total="store.total" :page="page" @change="changePage" />
    </div>
    <el-skeleton v-if="loading" :rows="6" animated />
    <el-empty
      v-else-if="!robot"
      :description="loadError || (requested ? '未找到指定机器人' : abnormal ? '当前页没有异常设备' : '暂无机器人')"
    />
    <template v-else>
      <section class="identity" :class="{ illustrated: modern, 'robot-banner': modern }">
        <img v-if="modern" class="rover" src="@/assets/inspection-rover.svg" alt="" />
        <div class="bar">
          <div class="name">
            <div class="device">
              <h2>{{ robot.name }}</h2>
              <p>{{ robot.model }}<i></i>{{ robot.serialNo || '序列号未登记' }}</p>
            </div>
          </div>
          <div class="tags">
            <el-tag :type="heartbeat ? heartbeatVisual(heartbeat) : 'info'">{{
              heartbeat
                ? heartbeat.online
                  ? '心跳在线'
                  : connectionLabel(heartbeat.connectionStatus)
                : heartbeatError || '查询心跳中'
            }}</el-tag>
            <el-tag v-if="modern" :type="live ? 'success' : liveError ? 'danger' : 'info'">{{
              live ? '实时接口可达' : liveError ? '实时接口' + liveError : '正在连接'
            }}</el-tag>
          </div>
        </div>
        <div class="metrics" v-if="modern">
          <div v-for="item in metrics" :key="item.label">
            <div>
              <span
                ><el-icon><component :is="item.icon" /></el-icon>{{ item.label }}</span
              ><strong>{{ item.value }}</strong>
            </div>
          </div>
        </div>
      </section>
      <el-alert
        v-for="reason in warnings"
        :key="reason"
        :title="reason"
        type="warning"
        show-icon
        :closable="false"
      />
      <div class="bar toolbar">
        <div class="views" role="group" aria-label="机器人信息">
          <button type="button" v-for="name in tabs" :key="name" :aria-pressed="tab === name" @click="tab = name">
            {{ name }}
          </button>
        </div>
        <div class="links">
          <router-link
            v-for="link in links"
            :key="link.path"
            :to="{ path: link.path, query: { robotId: robot.id } }"
            ><el-icon><component :is="link.icon" /></el-icon>{{ link.title
            }}<el-icon class="jump"><TopRight /></el-icon
          ></router-link>
        </div>
      </div>
      <div class="panels" v-if="tab === tabs[0]">
        <article>
          <h3>
            <el-icon><Odometer /></el-icon>传感器与供电<small v-if="live">更新于 {{ time(updated) }}</small>
          </h3>
          <template v-if="modern">
            <RobotSensors v-if="live" :live="live" :elapsed="elapsed" />
            <el-result v-else-if="liveError" icon="warning" :title="'实时接口' + liveError"
              ><template #extra><el-button @click="retryLive">重新连接</el-button></template></el-result
            >
            <el-skeleton v-else :rows="5" animated />
          </template>
          <dl v-else-if="legacy">
            <div v-for="[k, v] in legacyRows" :key="k">
              <dt>{{ k }}</dt>
              <dd>{{ v }}</dd>
            </div>
          </dl>
          <p v-else>{{ heartbeatError ? '暂时无法识别设备能力' : '等待设备上报能力' }}</p>
        </article>
        <article>
          <h3>
            <el-icon><Position /></el-icon>导航与定位<small v-if="op" class="session" :class="{ ready: op.ready }"
              >会话{{ op.ready ? '已就绪' : '未就绪' }}</small
            >
          </h3>
          <dl v-if="modern">
            <div>
              <dt>会话地图</dt>
              <dd>{{ map?.displayName || map?.name || (op ? '未加载' : opFallback) }}</dd>
            </div>
            <div>
              <dt>地图校验</dt>
              <dd :class="{ warn: match === false }">
                <el-icon v-if="match" class="verified"><CircleCheckFilled /></el-icon>
                {{ match === undefined ? '暂无法核对' : match ? '与会话一致' : '版本或栅格不一致' }}
              </dd>
            </div>
            <div>
              <dt>Nav2 核心节点</dt>
              <dd>
                <span class="segments" v-if="nav" aria-hidden="true"
                  ><i v-for="n in nodes" :key="n" :class="{ active: nav.lifecycle[n] === 'active' }"></i></span
                >{{ nav ? activeCount + ' / 4 活跃' : liveFallback }}
              </dd>
            </div>
            <div>
              <dt>地图位姿</dt>
              <dd>{{ poseLabel }}</dd>
            </div>
            <div>
              <dt>定位诊断</dt>
              <dd>{{ localization }}</dd>
            </div>
          </dl>
          <dl v-else-if="legacy">
            <div>
              <dt>系统模式</dt>
              <dd>{{ robot.telemetry?.systemMode || '未上报' }}</dd>
            </div>
            <div>
              <dt>建图状态</dt>
              <dd>{{ mappingStatusLabel(robot.telemetry?.mappingStatus) }}</dd>
            </div>
            <div>
              <dt>导航状态</dt>
              <dd>{{ nav2StatusLabel(robot.telemetry?.nav2Status) }}</dd>
            </div>
            <div>
              <dt>巡检状态</dt>
              <dd>{{ patrolStateLabel(robot.telemetry?.patrolState) }}</dd>
            </div>
            <div v-if="robot.telemetry?.pose">
              <dt>位姿</dt>
              <dd>
                {{ robot.telemetry.pose.x.toFixed(2) }} m，{{ robot.telemetry.pose.y.toFixed(2) }} m，{{
                  robot.telemetry.pose.yaw.toFixed(2)
                }}
                rad
              </dd>
            </div>
          </dl>
          <p v-else>等待设备上报能力</p>
        </article>
        <article class="wide footer">
          <span
            ><el-icon><Timer /></el-icon>最近心跳<b>{{ date(heartbeat?.lastHeartbeatAt) }}</b></span
          >
          <span v-if="can('task:view')"
            ><el-icon><Tickets /></el-icon>平台活动任务<b>{{
              task?.name || (taskError ? '查询失败' : tasks ? '暂无' : '查询中')
            }}</b></span
          >
          <el-button type="primary" :icon="Refresh" @click="refresh">刷新状态</el-button>
        </article>
      </div>
      <div v-else-if="tab === tabs[1]" class="panels">
        <article>
          <h3>
            <el-icon><Connection /></el-icon>连接链路<el-button
              style="margin-left: auto"
              link
              type="primary"
              :icon="Refresh"
              @click="refresh"
              >重新查询</el-button
            >
          </h3>
          <dl>
            <div>
              <dt>小车 → Bridge</dt>
              <dd>
                {{ heartbeat ? connectionLabel(heartbeat.connectionStatus) : heartbeatError || '查询中' }} ·
                {{ time(heartbeat?.lastHeartbeatAt) }}
              </dd>
            </div>
            <div v-if="modern">
              <dt>平台 → 实时接口</dt>
              <dd>{{ live ? '可达' : liveFallback }} · {{ time(updated) }}</dd>
            </div>
            <div v-if="modern">
              <dt>平台 → 作业接口</dt>
              <dd>{{ op ? '可达' : opFallback }} · {{ time(opTime) }}</dd>
            </div>
            <div>
              <dt>平台标识</dt>
              <dd>{{ robot.id }}</dd>
            </div>
            <template v-if="role === 'ADMIN' && modern"
              ><div>
                <dt>车端标识</dt>
                <dd>{{ connection?.deviceId || connectionError || '查询中' }}</dd>
              </div>
              <div>
                <dt>实时服务地址</dt>
                <dd>{{ connection?.host || connectionError || (connection ? '未配置' : '查询中') }}</dd>
              </div></template
            >
          </dl>
          <p>时间为最近一次心跳或接口读取成功时间。</p>
        </article>
        <article>
          <h3>
            <el-icon><DocumentChecked /></el-icon>协议与会话
          </h3>
          <dl>
            <div>
              <dt>心跳来源</dt>
              <dd>{{ heartbeat?.source.name || '未知' }}</dd>
            </div>
            <div>
              <dt>车端版本</dt>
              <dd>{{ heartbeat?.softwareVersion || '未上报' }}</dd>
            </div>
            <div>
              <dt>心跳协议</dt>
              <dd>{{ heartbeat?.protocolVersion || '未上报' }}</dd>
            </div>
            <div>
              <dt>心跳原始状态</dt>
              <dd>{{ heartbeat?.robotState || '未上报' }}</dd>
            </div>
            <div v-if="modern">
              <dt>作业模式</dt>
              <dd>{{ op?.mode || opFallback }}</dd>
            </div>
            <div v-if="op?.lastOperation">
              <dt>最近操作</dt>
              <dd>{{ op.lastOperation.kind }} · {{ op.lastOperation.state }} {{ op.lastOperation.reason }}</dd>
            </div>
          </dl>
          <p>作业状态以车端会话为准，心跳只用于判断连接。</p>
        </article>
        <template v-if="live"
          ><article>
            <h3>
              <el-icon><Odometer /></el-icon>话题与数据时效
            </h3>
            <RobotSensors :live="live" :elapsed="elapsed" technical />
          </article>
          <article>
            <h3>
              <el-icon><Cpu /></el-icon>进程与定位
            </h3>
            <dl>
              <div v-for="d in live.health.launches" :key="d.pid">
                <dt>运行入口</dt>
                <dd>{{ d.mode }} · PID {{ d.pid }}</dd>
              </div>
              <div v-for="d in live.health.drivers" :key="d.pid">
                <dt>{{ d.role }}</dt>
                <dd>{{ d.launch }} · PID {{ d.pid }}</dd>
              </div>
              <div>
                <dt>最近 AMCL</dt>
                <dd>{{ nav?.amclStamp ? date(nav.amclStamp * 1000) : '未上报' }}</dd>
              </div>
              <div>
                <dt>TF 数据时效</dt>
                <dd>{{ live.pose ? ageLabel(live.pose.ageSec * 1000 + elapsed) : '未收到有效位姿' }}</dd>
              </div>
              <div v-for="(state, name) in nav?.lifecycle" :key="name">
                <dt>{{ name }}</dt>
                <dd>{{ state }}</dd>
              </div>
            </dl>
          </article></template
        >
      </div>
      <div class="panels" v-else>
        <article>
          <h3>
            <el-icon><Tickets /></el-icon>设备档案
          </h3>
          <dl>
            <div>
              <dt>设备名称</dt>
              <dd>{{ robot.name }}</dd>
            </div>
            <div>
              <dt>型号</dt>
              <dd>{{ robot.model }}</dd>
            </div>
            <div>
              <dt>序列号</dt>
              <dd>{{ robot.serialNo }}</dd>
            </div>
            <div>
              <dt>平台标识</dt>
              <dd>{{ robot.id }}</dd>
            </div>
            <div v-if="modern">
              <dt>定位来源</dt>
              <dd>室内地图 · map</dd>
            </div>
          </dl>
        </article>
        <article>
          <h3>
            <el-icon><Setting /></el-icon>启动策略
          </h3>
          <RobotPolicy :key="robot.id" :robot="robot" :heartbeat-status="heartbeat" />
        </article>
      </div>
      <RobotGps v-if="legacy && tab === tabs[0] && visible" :key="robot.id" :robot="robot" />
    </template>
  </div>
</template>
<script setup lang="ts">
import { computed, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import {
  Monitor,
  MapLocation,
  Calendar,
  TopRight,
  Timer,
  Tickets,
  CircleCheckFilled,
  Setting,
  Cpu,
  List,
  Refresh,
  Odometer,
  Position,
  Compass,
  Connection,
  Lightning,
  DocumentChecked,
} from '@element-plus/icons-vue'
import PageHeader from '@/components/PageHeader.vue'
import RobotPolicy from '@/components/RobotPolicy.vue'
import RobotSensors from '@/components/RobotSensors.vue'
import RobotGps from '@/components/RobotGps.vue'
import ListPagination from '@/components/ListPagination.vue'
import { useRobotStore } from '@/stores/robot'
import { usePermission } from '@/composables/usePermission'
import { useRobotRead, useSampleAge, useVisiblePage } from '@/composables/useRobotRead'
import { useRobotLive, type LiveState } from '@/composables/useRobotLive'
import { http } from '@/api/http'
import { resourcesApi } from '@/api/resources'
import type { RobotHeartbeatStatus } from '@/types/robotHeartbeat'
import {
  connectionLabel,
  heartbeatVisual,
  offlineReasonLabel,
  supportsRobotLive,
} from '@/utils/robotHeartbeatStatus'
import { sensorFreshness, mappingStatusLabel, nav2StatusLabel, patrolStateLabel } from '@/utils/robotStatus'
import {
  ageLabel,
  liveProblem,
  mapMatch,
  modes,
  nodes,
  robotProblem,
  sensorRows,
  voltage,
  type OperationStatus,
} from '@/utils/robotHealth'

const store = useRobotStore(),
  route = useRoute(),
  router = useRouter()
const { can, role } = usePermission()
const tabs = ['运行概况', '接入诊断', '设备与策略']
const tab = ref('运行概况')
const page = ref(0),
  loading = ref(true),
  loadError = ref(''),
  matches = ref<string[]>([])
const visible = useVisiblePage()
const requested = computed(() => (typeof route.query.robotId === 'string' ? route.query.robotId : ''))
const abnormal = computed(() => route.query.status === 'ABNORMAL')
const candidates = computed(() =>
  store.robots.filter((r) => !abnormal.value || requested.value === r.id || matches.value.includes(r.id))
)
const robot = computed(() =>
  loading.value || loadError.value
    ? undefined
    : requested.value
    ? store.getRobotById(requested.value)
    : candidates.value[0]
)
function choose(robotId: string) {
  void router.replace({ query: { ...route.query, robotId } })
}
function changePage(next: number) {
  page.value = next
  if (requested.value) void router.replace({ query: { ...route.query, robotId: undefined } })
}
watch(
  [requested, abnormal, page],
  async ([id, filter, index], _, cleanup) => {
    let active = true
    cleanup(() => {
      active = false
    })
    loading.value = true
    loadError.value = ''
    try {
      const result = await resourcesApi.listRobots({ page: index, size: 20 })
      if (!active) return
      store.robots = result.items
      store.total = result.total
      if (id && !store.getRobotById(id)) {
        const target = await resourcesApi.getRobot(id)
        if (!active) return
        store.applyRemoteRobot(target)
      }
      if (filter) {
        const ids = (
          await Promise.all(
            result.items.map(async (item) => {
              if (item.id === id) return id
              try {
                const h = await resourcesApi.getRobotHeartbeatStatus(item.id)
                const issue =
                  h.online && supportsRobotLive(h.softwareVersion)
                    ? liveProblem(await http.get<LiveState>('/robots/' + encodeURIComponent(item.id) + '/live'))
                    : ''
                return robotProblem(item, h, issue) ? item.id : ''
              } catch {
                return item.id
              }
            })
          )
        ).filter(Boolean)
        if (active) matches.value = ids
      }
    } catch {
      if (active) loadError.value = id ? '指定设备不存在或无权访问' : '设备列表加载失败'
    } finally {
      if (active) loading.value = false
    }
  },
  { immediate: true }
)

const id = computed(() => (visible.value ? robot.value?.id || '' : ''))
const base = (key: string) => '/robots/' + encodeURIComponent(key)
const hb = useRobotRead(id, 15000, (key, signal) =>
  http.get<RobotHeartbeatStatus>(base(key) + '/status', { signal })
)
const { value: heartbeat, error: heartbeatError } = hb
const supported = ref<boolean>()
watch(
  id,
  () => {
    supported.value = undefined
  },
  { flush: 'sync' }
)
watch(heartbeat, (h) => {
  if (h?.softwareVersion) supported.value = supportsRobotLive(h.softwareVersion)
})
const modern = computed(() => supported.value ?? !!robot.value?.model?.toLowerCase().includes('rosorin'))
const legacy = computed(() => !modern.value && !!(heartbeat.value || robot.value?.telemetry))
const liveId = computed(() => (modern.value ? id.value : ''))
const { state: live, updated, error: liveError, retry: retryLive } = useRobotLive(liveId)
const elapsed = useSampleAge(updated)
const operations = useRobotRead(liveId, 4000, (key, signal) =>
  http.get<OperationStatus>(base(key) + '/operations?active=true', { signal })
)
const { value: op, error: opError, updated: opTime } = operations
const identity = useRobotRead(
  computed(() => (tab.value === tabs[1] && role.value === 'ADMIN' ? liveId.value : '')),
  5000,
  (key, signal) => http.get<{ host?: string; deviceId: string }>(base(key) + '/connection', { signal })
)
const { value: connection, error: connectionError } = identity
const jobs = useRobotRead(
  computed(() => (can('task:view') ? id.value : '')),
  10000,
  (key) =>
    resourcesApi.listTasks({
      robotId: key,
      size: 1,
      status:
        'DISPATCHED,STARTING,WAITING_LOCAL_CONFIRM,RUNNING,PAUSING,PAUSED,RESUMING,CANCELLING,ESTOPPING,TAKEOVER_PENDING,MANUAL_TAKEOVER,DISCONNECTED,RECOVERING',
    })
)
const { value: tasks, error: taskError } = jobs
const task = computed(() => tasks.value?.items.find((t) => t.robotId === id.value))
function refresh() {
  hb.retry()
  retryLive()
  operations.retry()
  jobs.retry()
  identity.retry()
}
const links = computed(() =>
  can('task:view')
    ? [
        { path: '/monitor', title: '实时监控', icon: Monitor, show: can('page:monitor') },
        {
          path: '/robot-operations',
          title: '建图管理',
          icon: MapLocation,
          show: modern.value && can('page:robot-operations'),
        },
        { path: '/tasks', title: '任务调度', icon: Calendar, show: can('page:tasks') },
      ].filter((l) => l.show)
    : []
)
const liveFallback = computed(() => liveError.value || (live.value ? '未上报' : '读取中'))
const opFallback = computed(() => opError.value || (op.value ? '未上报' : '读取中'))
const nav = computed(() => live.value?.navigation)
const map = computed(() => op.value?.navigationMap)
const match = computed(() => mapMatch(op.value, live.value))
const activeCount = computed(() => nodes.filter((n) => nav.value?.lifecycle[n] === 'active').length)
const metrics = computed(() => [
  { label: '作业模式', icon: Compass, value: op.value ? modes[op.value.mode] || '未知模式' : opFallback.value },
  {
    label: '车端巡检',
    icon: DocumentChecked,
    value: op.value?.patrolActive == null ? opFallback.value : op.value.patrolActive ? '巡检中' : '未在巡检',
  },
  {
    label: '电池电压',
    icon: Lightning,
    value: live.value ? voltage(live.value, elapsed.value) : liveFallback.value,
  },
  {
    label: '传感器更新',
    icon: Connection,
    value: live.value
      ? sensorRows(live.value, elapsed.value).filter((r) => r.ok).length + ' / 4 及时'
      : liveFallback.value,
  },
])
const poseLabel = computed(() => {
  const p = live.value?.pose
  if (!p) return live.value ? '等待有效位姿' : liveFallback.value
  if (p.ageSec * 1000 + elapsed.value > 2000) return '位姿已过期'
  return [
    p.x.toFixed(2) + ' m',
    p.y.toFixed(2) + ' m',
    Number(((p.yaw * 180) / Math.PI).toFixed(2)).toFixed(2) + '°',
  ].join('，')
})
const localization = computed(() => {
  const issue = nav.value?.localizationIssue
  if (!nav.value) return liveFallback.value
  if (live.value?.pose && live.value.pose.ageSec * 1000 + elapsed.value > 2000) return '位姿已过期'
  if (!issue) return live.value?.pose ? '未报告异常' : '等待有效位姿'
  const labels: Record<string, string> = {
    AMCL_NOT_READY: '定位尚未就绪',
    LOCALIZATION_SCAN_MISSING: '缺少雷达数据',
    LOCALIZATION_ODOM_STALE: '里程计数据过期',
    LOCALIZATION_ODOM_DRIFT: '里程计漂移',
  }
  return labels[issue] || issue
})
const warnings = computed(() => {
  const list: string[] = []
  const h = heartbeat.value
  if (heartbeatError.value) list.push('心跳查询失败，请检查平台与 Bridge 的连接')
  if (h && !h.online)
    list.push(h.offlineReason ? offlineReasonLabel(h.offlineReason) : connectionLabel(h.connectionStatus))
  if (op.value?.mode === 'MANAGED_NAVIGATION' && nav.value && activeCount.value < nodes.length)
    list.push('导航核心节点未全部激活，请在接入诊断中查看节点状态')
  if (opError.value) list.push('作业接口' + opError.value + '，暂时无法判断巡检状态，请核对接入配置')
  if (liveError.value) list.push('实时接口' + liveError.value + '，请核对局域网地址与车端服务')
  if (live.value) {
    const stale = sensorRows(live.value, elapsed.value).filter((r) => !r.ok)
    if (stale.length) list.push('请检查传感器驱动及话题更新：' + stale.map((r) => r.topic).join('、'))
  }
  if (match.value === false) list.push('当前地图与会话不一致，请进入建图管理核对')
  if (op.value?.mode === 'MANAGED_NAVIGATION' && nav.value?.localizationIssue)
    list.push('请核对定位：' + localization.value)
  if (
    tasks.value &&
    op.value?.patrolActive != null &&
    ((op.value.patrolActive && !task.value) || (!op.value.patrolActive && task.value?.status === 'RUNNING'))
  )
    list.push('车端巡检与平台任务状态不一致，请在任务调度中核对')
  if (legacy.value && robot.value && (!h || h.online)) {
    const problem = robotProblem(robot.value, h)
    if (problem) list.push(problem)
  }
  return list
})
const legacyRows = computed(() => {
  const t = robot.value?.telemetry
  return [
    ['里程计', sensorFreshness(t?.lastOdomAgeSec)],
    ['雷达', sensorFreshness(t?.lastScanAgeSec)],
    ['CAN 状态', t?.canStatus],
    ['底盘状态', t?.zlacStatus],
  ].filter((r) => r[1])
})
function time(value?: string | number | null) {
  return value ? new Date(value).toLocaleTimeString('zh-CN', { hour12: false }) : '暂无记录'
}
function date(value?: string | number | null) {
  return value ? new Date(value).toLocaleString('zh-CN', { hour12: false }) : '暂无记录'
}
</script>
<style scoped src="@/assets/robot-banner.css"></style>
<style scoped>
.fleet {
  --reading-height: 52px;
  --line: #e5ebf3;
  --muted: #566c87;
  color: #132e50;
  font-size: 14px;
  line-height: 1.5;
  font-variant-numeric: tabular-nums;
}
.fleet :deep(.page-header-wrap) {
  margin-bottom: 16px;
}
.fleet :deep(.page-header h2) {
  font-size: 22px;
}
.fleet :deep(.page-header .el-button) {
  border-radius: 8px;
  color: #24466f;
  font-weight: 500;
  height: 36px;
}
.bar,
.picker,
.tags,
.links,
.footer,
.footer span,
h3,
.links a,
.metrics span,
.device p,
dd {
  display: flex;
  align-items: center;
  gap: 10px;
}
.bar,
.picker,
.tags,
.links,
.footer {
  flex-wrap: wrap;
}
.picker {
  margin-bottom: 14px;
}
.picker .el-select {
  width: min(360px, 100%);
}
article,
.identity {
  border-radius: 15px;
  min-width: 0;
  box-shadow: 0 3px 10px #18386106, 0 1px 2px #18386105;
}
article {
  background: #fff;
  border: 1px solid #dfe7f1;
  padding: 18px 24px 10px;
}
h2,
h3,
p,
dl,
dd {
  margin: 0;
}
.identity {
  color: #fff;
  background-color: #112e52;
  padding: 26px 32px;
  position: relative;
  isolation: isolate;
  overflow: hidden;
  box-shadow: 0 5px 14px #173e7314;
}
.illustrated {
  padding-right: 29%;
}
.rover {
  position: absolute;
  right: 0;
  top: 0;
  width: 30%;
  height: 100%;
  object-fit: contain;
  z-index: -1;
  pointer-events: none;
}
.identity .bar {
  gap: 10px 20px;
}
h2 {
  font-size: 24px;
  letter-spacing: 0.3px;
  font-weight: 650;
}
.device p {
  color: #cbdef6;
  font-size: 13px;
  letter-spacing: 0.3px;
  margin-top: 4px;
  flex-wrap: wrap;
}
.device p i {
  width: 3px;
  height: 3px;
  border-radius: 100%;
  background: #a1bddc;
}
.tags {
  align-self: flex-start;
  margin-top: 6px;
  gap: 8px;
}
.tags .el-tag {
  height: 25px;
  padding: 0 10px;
  border-radius: 20px;
  background: #ffffff14;
  color: #edf6ff;
  border-color: #ffffff30;
  font-weight: 500;
}
.tags .el-tag:before,
.session:before {
  content: '';
  width: 6px;
  height: 6px;
  background: currentColor;
  border-radius: 50%;
  margin-right: 6px;
}
.tags .el-tag--success {
  color: #a4f8da;
  background: #00c98e18;
  border-color: #62ecbb40;
}
.tags .el-tag--success:before {
  background: #50e6b0;
  box-shadow: 0 0 8px #50e6b080;
}
.tags .el-tag--danger {
  color: #ffd8d2;
  background: #eb553638;
}
.tags .el-tag--warning {
  color: #ffe2a9;
  background: #feb83926;
}
.metrics {
  margin-top: 24px;
  display: grid;
  grid-template-columns: repeat(4, minmax(0, 1fr));
  max-width: 995px;
}
.metrics > div + div {
  border-left: 1px solid #d6eaff35;
  padding-left: clamp(16px, 2.6vw, 58px);
}
.metrics span {
  color: #d0e3f9;
  font-size: 14px;
  gap: 7px;
}
.metrics .el-icon {
  color: #86d9ff;
  font-size: 17px;
}
.metrics strong {
  display: block;
  font-size: clamp(19px, 1.45vw, 26px);
  line-height: 1.35;
  margin-top: 7px;
  font-weight: 600;
}
.toolbar {
  justify-content: space-between;
  margin: 16px 0 18px;
  border-bottom: 1px solid #d8e2ef;
  gap: 8px;
}
.views {
  display: flex;
  flex-wrap: wrap;
  gap: 28px;
}
.views button {
  cursor: pointer;
  font: inherit;
  transition: color 0.15s;
  padding: 15px 2px 16px;
  border: none;
  box-shadow: none;
  border-radius: 0;
  color: #4c617e;
  background: transparent;
  font-size: 15px;
  line-height: 1.4;
  font-weight: 500;
}
.views button[aria-pressed='true'] {
  color: #135ed1;
  font-weight: 650;
  box-shadow: inset 0 -3px #1f6de5;
}
.views button:hover {
  color: #135ed1;
}
.views button:focus-visible {
  outline: 2px solid #2464bd;
  outline-offset: 2px;
}
.links {
  gap: 10px;
}
.links a {
  min-height: 34px;
  font-size: 13px;
  color: #284e79;
  gap: 7px;
  text-decoration: none;
  background: white;
  padding: 0 12px;
  border: 1px solid #d9e3f0;
  border-radius: 8px;
  transition: background 0.15s, border-color 0.15s;
}
.links .el-icon {
  font-size: 16px;
  color: #2d68ba;
}
.links .jump {
  font-size: 12px;
  color: #7389a2;
}
.links a:hover,
.links a:focus-visible {
  background: #eaf3ff;
  border-color: #9ac4fb;
  color: #175ac2;
}
.panels {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 18px;
}
h3 {
  font-size: 16px;
  font-weight: 650;
  border-bottom: 1px solid var(--line);
  padding-bottom: 15px;
  min-height: 45px;
}
h3 > .el-icon {
  background: #ebf3ff;
  color: #2264cc;
  font-size: 18px;
  width: 31px;
  height: 31px;
  border-radius: 9px;
}
article:nth-child(even) h3 > .el-icon {
  color: #06796f;
  background: #e4f7f3;
}
small {
  font-size: 13px;
  font-weight: 400;
  margin-left: auto;
  color: var(--muted);
}
.session {
  display: inline-flex;
  align-items: center;
  color: #925000;
}
.session.ready,
.verified {
  color: #078364;
}
.verified {
  font-size: 16px;
}
dl > div {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  min-height: var(--reading-height);
  border-bottom: 1px solid #edf1f6;
  padding: 7px 0;
}
dl > div:last-child {
  border: none;
}
dt {
  color: var(--muted);
  flex-shrink: 0;
}
dd {
  font-weight: 500;
  text-align: right;
  justify-content: flex-end;
  overflow-wrap: anywhere;
  gap: 7px;
}
.segments {
  display: flex;
  gap: 3px;
  margin-right: 3px;
}
.segments i {
  width: 12px;
  height: 8px;
  background: #d4dee9;
  border-radius: 2px;
}
.segments .active {
  background: #17b38b;
}
article p {
  font-size: 13px;
  color: var(--muted);
  margin: 10px 0;
}
.wide {
  grid-column: 1/-1;
}
.footer {
  color: var(--muted);
  font-size: 13px;
  gap: 16px 32px;
  padding: 13px 24px;
}
.footer b {
  font-weight: 500;
  color: #233f60;
}
.footer span i {
  font-size: 17px;
  color: #6080a6;
}
.footer span + span {
  border-left: 1px solid #dce4ee;
  padding-left: 32px;
}
.footer .el-button {
  margin-left: auto;
  border-radius: 7px;
}
.el-alert {
  margin-top: 12px;
}
.warn {
  color: #985400;
}
@media (max-width: 1200px) {
  .identity {
    padding: 22px 24px;
  }
  .illustrated {
    padding-right: 25%;
  }
  .rover {
    width: 26%;
  }
  .metrics > div + div {
    padding-left: 16px;
  }
  .metrics strong {
    font-size: 18px;
  }
  .links .jump {
    display: none;
  }
  article {
    padding-inline: 17px;
  }
  .views {
    gap: 18px;
  }
  .footer {
    gap: 14px;
  }
  .footer span + span {
    padding-left: 14px;
  }
}
@media (max-width: 1000px) {
  .illustrated {
    padding-right: 22px;
  }
  .rover {
    top: 0;
    right: 0;
    width: 150px;
    height: 92px;
  }
  .tags {
    margin-right: 110px;
  }
  .toolbar {
    padding-bottom: 9px;
  }
  .links {
    gap: 6px;
  }
  .links a {
    padding: 0 8px;
  }
  .footer span + span {
    padding: 0;
    border: 0;
  }
}
@media (max-width: 900px) {
  .panels {
    grid-template-columns: 1fr;
    gap: 14px;
  }
  .tags {
    margin-right: 0;
  }
  .identity .bar {
    padding-right: 100px;
  }
  .metrics span {
    font-size: 13px;
  }
}
@media (max-width: 660px) {
  .identity {
    padding: 18px;
  }
  .rover {
    width: 130px;
    height: 82px;
    top: 4px;
    right: -12px;
  }
  .identity .bar {
    padding: 0;
    display: block;
  }
  .device {
    padding-right: 78px;
  }
  h2 {
    font-size: 18px;
  }
  .device p {
    font-size: 12px;
    gap: 5px;
  }
  .tags {
    margin-top: 10px;
  }
  .metrics {
    grid-template-columns: 1fr 1fr;
    row-gap: 15px;
    margin-top: 20px;
  }
  .metrics > div:nth-child(3) {
    padding: 0;
    border: 0;
  }
  .metrics strong {
    margin-top: 3px;
  }
  .toolbar {
    margin: 7px 0 12px;
  }
  .views {
    gap: 20px;
  }
  .views button {
    font-size: 14px;
    padding: 12px 0;
  }
  .fleet :deep(.page-header) {
    flex-wrap: wrap;
    gap: 8px;
  }
  .fleet :deep(.page-header h2) {
    font-size: 19px;
  }
  .links {
    width: 100%;
  }
  .links a {
    flex: 1;
    justify-content: center;
    font-size: 12px;
    gap: 5px;
    padding: 0 3px;
  }
  .footer {
    padding: 14px;
    gap: 10px;
    font-size: 12px;
  }
  .footer span {
    gap: 6px;
  }
  .footer b {
    overflow-wrap: anywhere;
  }
  .fleet {
    --reading-height: 46px;
  }
  h3 {
    gap: 7px;
    font-size: 15px;
  }
  small {
    font-size: 12px;
  }
  dt {
    font-size: 13px;
  }
  dd {
    font-size: 13px;
    flex-wrap: wrap;
  }
  .segments i {
    width: 8px;
  }
}
@media (min-width: 901px) and (max-height: 830px) {
  .fleet {
    --reading-height: 42px;
  }
  .identity {
    padding-block: 17px;
  }
  .metrics {
    margin-top: 16px;
  }
  .metrics strong {
    margin-top: 4px;
    font-size: 20px;
  }
  .toolbar {
    margin: 6px 0 12px;
  }
  .panels {
    gap: 12px;
  }
  .panels article {
    padding-block: 12px 6px;
  }
  .panels .footer {
    padding-block: 10px;
  }
  h3 {
    padding-bottom: 10px;
    min-height: 38px;
  }
  .fleet :deep(.page-header-wrap) {
    margin-bottom: 10px;
  }
}
</style>
