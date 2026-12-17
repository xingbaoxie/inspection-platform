<template>
  <main class="dashboard">
    <div class="banner">
      <div>
        <h1>{{ auth.user?.displayName }}，{{ greeting }}</h1>
        <span>{{ day }} · {{ overview?.counts.routes ?? '—' }} 条巡检路线</span>
      </div>
      <div class="actions">
        <span v-if="updated">更新于 {{ clock(updated) }}</span>
        <el-button :loading="loading" :icon="Refresh" @click="refresh">刷新</el-button>
        <el-button v-if="can('page:monitor')" :icon="Monitor" @click="go('/monitor')">实时监控</el-button>
      </div>
    </div>
    <el-alert
      v-if="errors.length"
      type="warning"
      :closable="false"
      :title="errors.join('、') + '加载失败，部分数据不可用'"
    />
    <section class="stats">
      <button
        v-for="stat in stats"
        :key="stat.label"
        :style="{ '--accent': stat.color }"
        :disabled="!stat.path"
        @click="go(stat.path)"
      >
        <el-icon><component :is="stat.icon" /></el-icon>
        <div>
          <span>{{ stat.label }}</span
          ><strong>{{ stat.value }}</strong
          ><small>{{ stat.note }}</small>
        </div>
      </button>
    </section>

    <section class="split">
      <article>
        <header>
          <h2>巡检任务 <small>按创建时间统计</small></h2>
          <router-link v-if="can('page:tasks')" to="/tasks">任务调度 ›</router-link>
        </header>
        <div class="summary">
          <strong>{{
            summary && !summary.today.length ? '今日暂无新建任务' : '今日新建 ' + (summary?.today.length ?? '—')
          }}</strong>
          <span>已完成 {{ summary?.completed ?? '—' }}</span>
          <span>跨日执行 {{ ongoing.length }}</span>
        </div>
        <div class="scroll">
          <p v-if="!summary" class="empty">{{ loading ? '正在加载任务' : '任务数据不可用' }}</p>
          <p v-else-if="!visibleTasks.length" class="empty">近 7 日暂无任务</p>
          <div v-if="visibleTasks.length" class="table-wrap">
            <small v-if="showingRecent" class="mobile-label">近 7 日任务</small>
            <table>
              <thead>
                <tr>
                  <th>{{ showingRecent ? '近 7 日任务' : '任务名称' }}</th>
                  <th>机器人</th>
                  <th>创建时间</th>
                  <th>执行进度</th>
                  <th>状态</th>
                </tr>
              </thead>
              <tbody>
                <tr v-for="task in visibleTasks" :key="task.id">
                  <td>
                    <button class="task-name" :disabled="!can('page:tasks')" @click="go(taskPath(task))">
                      {{ task.name }}
                    </button>
                  </td>
                  <td>{{ robotName(task.robotId) }}</td>
                  <td>{{ stamp(task.createdAt) }}</td>
                  <td>
                    <el-progress :percentage="task.progress ?? 0" :status="taskProgress(task)" :stroke-width="6"
                      ><span>{{ task.progress ?? 0 }}%</span></el-progress
                    >
                  </td>
                  <td>
                    <el-tag size="small" :type="taskTag(task)">{{
                      TASK_STATUS_LABELS[task.status] || task.status
                    }}</el-tag>
                  </td>
                </tr>
              </tbody>
            </table>
          </div>
        </div>
      </article>
      <article>
        <header>
          <h2 class="red">风险与待办</h2>
          <router-link v-if="can('page:alarms')" to="/alarms?acknowledged=false">告警中心 ›</router-link>
        </header>
        <div class="risks">
          <div v-for="risk in risks" :key="risk.id" class="risk">
            <el-tag size="small" :type="risk.urgent ? 'danger' : 'warning'">{{ risk.label }}</el-tag>
            <button :disabled="!risk.path" @click="go(risk.path)">{{ risk.text }}</button>
            <el-button v-if="risk.alarm && can('alarm:ack')" size="small" plain @click="confirmAlarm(risk.alarm)"
              >确认</el-button
            >
          </div>
          <div v-if="!risks.length" class="empty">
            <template v-if="loading && !updated">正在加载待办</template>
            <template v-else-if="errors.length">部分数据不可用，请刷新重试</template>
            <template v-else
              ><el-icon><CircleCheckFilled /></el-icon>暂无待处理风险</template
            >
          </div>
        </div>
        <footer>
          <span>今日异常任务 {{ summary ? failedToday.length : '—' }}</span>
          <span>异常机器人 {{ overview ? unhealthy.length : '—' }}</span>
        </footer>
      </article>
    </section>

    <article>
      <header>
        <h2 class="green">机器人运行状态 <small>异常优先</small></h2>
        <router-link v-if="can('page:robots') && can('robot:manage')" to="/robots">机器人管理 ›</router-link>
      </header>
      <div v-if="robots.length" class="table-wrap">
        <table class="fleet">
          <thead>
            <tr>
              <th>机器人名称</th>
              <th>运行状态</th>
              <th>电池电压</th>
              <th>当前任务</th>
              <th>通信状态</th>
              <th>最后心跳</th>
            </tr>
          </thead>
          <tbody>
            <tr v-for="row in robots" :key="row.robot.id">
              <td>
                <router-link v-if="can('page:robots') && can('robot:manage')" :to="{name:'Robots',query:{robotId:row.robot.id}}">{{ row.robot.name }}</router-link>
                <strong v-else>{{ row.robot.name }}</strong>
              </td>
              <td>
                <el-tag :type="row.problem ? 'danger' : row.online ? 'success' : 'info'" size="small">{{
                  row.problem || (row.busy ? '执行中' : row.online ? '在线' : '未知')
                }}</el-tag>
              </td>
              <td data-label="电池电压">{{ voltages[row.robot.id] || '—' }}</td>
              <td data-label="当前任务">{{ row.task?.name || (row.busy ? '执行中' : '—') }}</td>
              <td data-label="通信状态">{{ row.connection }}</td>
              <td data-label="最后心跳">{{ row.heartbeat ? stamp(row.heartbeat, true) : '—' }}</td>
            </tr>
          </tbody>
        </table>
      </div>
      <p v-else class="empty">{{ overview ? '暂未接入机器人' : '暂无机器人数据' }}</p>
    </article>
    <DashboardResults v-if="resultsVersion" :refresh="resultsVersion" :first-day="days[0]!" />
    <section class="trends">
      <article v-for="chart in charts" :key="chart.name">
        <header>
          <h2 :class="{ red: chart.alarm }">{{ chart.name }}</h2>
          <small v-if="chart.values"
            >共 {{ chart.values.reduce((sum, n) => sum + n, 0) }} {{ chart.alarm ? '条' : '项' }}</small
          >
        </header>
        <ChartCard v-if="chart.values" :option="chart.option" :height="186" />
        <p v-else class="empty">统计数据不可用</p>
      </article>
    </section>
  </main>
</template>

<script setup lang="ts">
import { computed, onMounted, onUnmounted, ref, shallowRef } from 'vue'
import { useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import {
  CircleCheckFilled,
  Cpu,
  Document,
  Monitor,
  Refresh,
  Tickets,
  WarningFilled,
} from '@element-plus/icons-vue'
import ChartCard from '@/components/ChartCard.vue'
import DashboardResults from '@/components/DashboardResults.vue'
import { resourcesApi } from '@/api/resources'
import { http } from '@/api/http'
import { robotProblem, liveProblem, voltage } from '@/utils/robotHealth'
import { supportsRobotLive } from '@/utils/robotHeartbeatStatus'
import type { LiveState } from '@/composables/useRobotLive'
import { usePermission } from '@/composables/usePermission'
import { useAuthStore } from '@/stores/auth'
import { useRobotHeartbeatStore } from '@/stores/robotHeartbeat'
import { setPageRealtimeResources } from '@/stores/bootstrap'
import { TASK_STATUS_LABELS, type Alarm, type InspectionTask } from '@/types'
import type { DashboardOverview, PageResult } from '@/types/pagination'
import type { WorkOrder } from '@/types/workOrder'
import { WORK_ORDER_PRIORITY_LABELS } from '@/types/workOrder'
import { dayKey, failedStates, readWeek, taskSummary, weekDays } from '@/utils/dashboard'

const auth = useAuthStore()
const { can } = usePermission()
const router = useRouter()
const heartbeat = useRobotHeartbeatStore()
const overview = shallowRef<DashboardOverview>()
const tasks = shallowRef<InspectionTask[]>()
const alarms = shallowRef<Alarm[]>([])
const orders = shallowRef<PageResult<WorkOrder>>()
const errors = ref<string[]>([])
const updated = ref(0)
const loading = ref(false)
const resultsVersion = ref(0)
const liveIssues = ref<Record<string, string>>({})
const voltages = ref<Record<string, string>>({})
const days = computed(() => weekDays(updated.value || Date.now()))
const day = computed(() => days.value[6]!)
const greeting = computed(() => {
  const hour = Number(clock(updated.value || Date.now()).slice(0, 2))
  return hour < 12 ? '上午好' : hour < 18 ? '下午好' : '晚上好'
})
function clock(time: number) {
  return new Date(time).toLocaleTimeString('zh-CN', { timeZone: 'Asia/Shanghai', hour12: false })
}
function stamp(iso: string, seconds = false) {
  return dayKey(iso).slice(5) + ' ' + clock(Date.parse(iso)).slice(0, seconds ? 8 : 5)
}
function go(path: string) {
  if (path) void router.push(path)
}
const taskPath = (t: InspectionTask) => (can('page:tasks') ? '/tasks/' + encodeURIComponent(t.id) : '')
const robotName = (id: string) => overview.value?.robotItems.find((r) => r.id === id)?.name || id || '未分配'
function taskProgress(t: InspectionTask) {
  if (failedStates.includes(t.status)) return 'exception'
  if (t.status === 'COMPLETED') return 'success'
  return undefined
}
function taskTag(t: InspectionTask) {
  if (failedStates.includes(t.status)) return 'danger'
  if (t.status === 'COMPLETED') return 'success'
  return ['CREATED', 'CANCELLED'].includes(t.status) ? 'info' : 'primary'
}
const summary = computed(() => tasks.value && taskSummary(tasks.value, days.value))
const failedToday = computed(() => summary.value?.today.filter((t) => failedStates.includes(t.status)) ?? [])
const active = shallowRef<InspectionTask[]>([])
const ongoing = computed(() => active.value.filter((t) => dayKey(t.createdAt) < day.value))
const showingRecent = computed(() => !summary.value?.today.length && !ongoing.value.length)
const visibleTasks = computed(() =>
  showingRecent.value ? tasks.value?.slice(0, 4) ?? [] : [...ongoing.value, ...(summary.value?.today ?? [])]
)

const robots = computed(() =>
  (overview.value?.robotItems ?? [])
    .map((robot) => {
      const h = heartbeat.byRobotId.get(robot.id)
      const online = h?.online ?? robot.status !== 'OFFLINE'
      const task = active.value.find((t) => t.robotId === robot.id)
      const busy = !!task || robot.status === 'BUSY'
      const telemetry = robot.telemetry
      const disconnected = !online || (!supportsRobotLive(h?.softwareVersion) && telemetry?.bridgeReachable === false)
      const problem = robotProblem(robot, h, liveIssues.value[robot.id], busy)
      return {
        robot,
        online,
        busy,
        task,
        problem,
        heartbeat: h?.lastHeartbeatAt,
        connection: disconnected ? '通信中断' : h?.connectionStatus === 'CONNECTED' ? '正常' : '未知',
      }
    })
    .sort((a, b) => Number(!!b.problem) - Number(!!a.problem))
)
const unhealthy = computed(() => robots.value.filter((r) => r.problem))
const stats = computed(() => {
  const counts = overview.value?.counts
  const path = can('page:tasks') ? '/tasks' : ''
  return [
    {
      label: '今日任务',
      icon: Tickets,
      color: '#226ff2',
      value: summary.value?.today.length ?? '—',
      note: '进行中 ' + (counts ? active.value.length : '—') + ' 项（含跨日）',
      path,
    },
    {
      label: '今日完成率',
      icon: CircleCheckFilled,
      color: '#0aa47d',
      value: summary.value?.rate ?? '—',
      note: '已完成 ' + (summary.value?.completed ?? '—') + ' 项',
      path,
    },
    {
      label: '在线机器人',
      icon: Cpu,
      color: '#5369da',
      value: counts ? counts.onlineRobots + ' / ' + counts.robots : '—',
      note: '异常 ' + (counts ? unhealthy.value.length : '—') + ' 台',
      path: can('page:robots') && can('robot:manage')
        ? '/robots'
        : can('page:monitor') ? '/monitor' : '',
    },
    {
      label: '未确认告警',
      icon: WarningFilled,
      color: '#e84b44',
      value: counts?.unacknowledgedAlarms ?? '—',
      note: !counts ? '数据不可用' : counts.unacknowledgedAlarms ? '查看未确认告警' : '暂无未确认告警',
      path: can('page:alarms') ? '/alarms?acknowledged=false' : '',
    },
    ...(can('workorder:view')
      ? [
          {
            label: '待处理工单',
            icon: Document,
            color: '#ea8b15',
            value: orders.value?.total ?? '—',
            note: !orders.value ? '数据不可用' : orders.value.total ? '查看待办清单' : '暂无待处理工单',
            path: can('page:workorders') ? '/workorders?status=PENDING' : '',
          },
        ]
      : []),
  ]
})
type Risk = { id: string; label: string; text: string; urgent: boolean; path: string; alarm?: Alarm }
const risks = computed(() => {
  const items: Risk[] = []
  for (const a of alarms.value)
    items.push({
      id: a.id,
      alarm: a,
      label: { CRITICAL: '严重', HIGH: '较重', MEDIUM: '一般', LOW: '提示' }[a.severity] + '告警',
      text: a.message,
      urgent: ['CRITICAL', 'HIGH'].includes(a.severity),
      path: can('page:alarms') ? '/alarms?acknowledged=false&severity=' + a.severity : '',
    })
  for (const row of unhealthy.value)
    items.push({
      id: row.robot.id,
      label: '设备异常',
      text: row.robot.name + ' · ' + row.problem,
      urgent: true,
      path: can('page:robots') && can('robot:manage')
        ? '/robots?status=ABNORMAL&robotId=' + encodeURIComponent(row.robot.id)
        : can('page:monitor') ? '/monitor?robotId=' + encodeURIComponent(row.robot.id) : '',
    })
  for (const t of failedToday.value)
    items.push({ id: t.id, label: TASK_STATUS_LABELS[t.status], text: t.name, urgent: true, path: taskPath(t) })
  for (const w of orders.value?.items ?? [])
    items.push({
      id: w.id,
      label: WORK_ORDER_PRIORITY_LABELS[w.priority] + '优先级工单',
      text: w.title,
      urgent: ['URGENT', 'HIGH'].includes(w.priority),
      path: can('page:workorders') ? '/workorders?status=PENDING' : '',
    })
  const priority = (item: Risk) => (item.alarm?.severity === 'CRITICAL' ? 2 : Number(item.urgent))
  return items.sort((a, b) => priority(b) - priority(a))
})
async function confirmAlarm(alarm: Alarm) {
  try {
    await resourcesApi.acknowledgeAlarm(alarm.id)
    ElMessage.success('告警已确认')
    scheduleRefresh()
  } catch {
    ElMessage.error('告警确认失败')
  }
}
const charts = computed(() =>
  [false, true].map((alarm) => {
    const values = alarm ? overview.value?.weeklyAlarmCounts : summary.value?.counts
    const name = alarm ? '近 7 日告警趋势' : '近 7 日新建任务'
    return {
      name,
      values,
      alarm,
      option: {
        grid: { left: 32, right: 18, top: 16, bottom: 28 },
        tooltip: { trigger: 'axis' },
        xAxis: {
          type: 'category',
          data: days.value.map((d) => d.slice(5)),
          axisTick: { show: false },
          axisLine: { show: false },
        },
        yAxis: { type: 'value', minInterval: 1, splitLine: { lineStyle: { color: '#edf2f8' } } },
        series: [
          {
            name,
            data: values,
            type: alarm ? 'line' : 'bar',
            barMaxWidth: 32,
            symbolSize: 7,
            itemStyle: { color: alarm ? '#ed6658' : '#3885f6', borderRadius: [4, 4, 0, 0] },
            areaStyle: alarm ? { opacity: 0.08 } : undefined,
          },
        ],
      },
    }
  })
)

let timer: number
let debounce: number
let disposed = false
let queued = false
const revisions = new Map<string, string>()
async function loadVoltage() {
  const issues: Record<string, string> = {}
  const readings: Record<string, string> = {}
  if (can('robot:manage'))
    await Promise.all(
      robots.value.map(async ({ robot, online }) => {
        if (!online || !supportsRobotLive(heartbeat.byRobotId.get(robot.id)?.softwareVersion)) return
        try {
          const data = await http.get<LiveState>(
            '/robots/' + encodeURIComponent(robot.id) + '/live?known=' + (revisions.get(robot.id) ?? '')
          )
          revisions.set(robot.id, data.revision)
          issues[robot.id] = liveProblem(data)
          readings[robot.id] = voltage(data)
        } catch {
          issues[robot.id] = '实时接口中断'
          revisions.delete(robot.id)
        }
      })
    )
  liveIssues.value = issues
  voltages.value = readings
}
async function refresh() {
  if (disposed) return
  if (loading.value) {
    queued = true
    return
  }
  loading.value = true
  const now = Date.now()
  const failures: string[] = []
  async function read<T>(name: string, operation: Promise<T>) {
    try {
      return await operation
    } catch {
      failures.push(name)
      return undefined
    }
  }
  const [data, weekly, notices, pending, current] = await Promise.all([
    read('总览', resourcesApi.getDashboardOverview()),
    read(
      '任务',
      readWeek(
        (page) => resourcesApi.listTasks({ page, size: 100, sort: 'createdAt', direction: 'desc' }),
        weekDays(now)[0]!
      )
    ),
    read('告警', resourcesApi.listAlarms({ size: 100, acknowledged: false })),
    can('workorder:view')
      ? read('工单', resourcesApi.listWorkOrders({ size: 100, status: 'PENDING' }))
      : undefined,
    read(
      '进行中任务',
      resourcesApi.listTasks({
        size: 200,
        status:
          'DISPATCHED,STARTING,WAITING_LOCAL_CONFIRM,RUNNING,PAUSING,PAUSED,RESUMING,CANCELLING,ESTOPPING,TAKEOVER_PENDING,MANUAL_TAKEOVER,DISCONNECTED,RECOVERING',
      })
    ),
    heartbeat.refresh(),
  ])
  if (disposed) return
  overview.value = data
  active.value = current?.items ?? data?.activeTaskItems ?? []
  tasks.value = weekly
  alarms.value = notices?.items ?? []
  orders.value = pending
  updated.value = now
  if (heartbeat.loadFailed) failures.push('心跳')
  errors.value = failures
  resultsVersion.value++
  await loadVoltage()
  loading.value = false
  if (queued) {
    queued = false
    scheduleRefresh()
  }
}
function scheduleRefresh() {
  if (disposed || debounce) return
  debounce = window.setTimeout(() => {
    debounce = 0
    void refresh()
  }, 800)
}
onMounted(() => {
  void refresh()
  timer = window.setInterval(() => {
    if (!document.hidden) void refresh()
  }, 30000)
  setPageRealtimeResources(['task', 'robot', 'alarm'], scheduleRefresh)
})
onUnmounted(() => {
  disposed = true
  clearInterval(timer)
  clearTimeout(debounce)
})
</script>

<style scoped>
.dashboard {
  --ink: #172f50;
  --muted: #657b96;
  --line: #e0e8f3;
  --blue: #1768e4;
  display: grid;
  gap: 14px;
  grid-template-columns: minmax(0, 1fr);
  color: var(--ink);
  font-size: 13px;
  font-variant-numeric: tabular-nums;
}
.banner,
.actions,
.stats button,
.dashboard :deep(article > header),
.summary,
footer,
.risk,
.dashboard :deep(h2) {
  display: flex;
  align-items: center;
}
.banner {
  justify-content: space-between;
  gap: 12px;
  padding: 16px 22px;
  border-radius: 12px;
  color: white;
  background: linear-gradient(90deg, #075779b8, #0b50995c), url('/img/dashboard.png') center 72% / cover;
}
h1 {
  font-size: 19px;
  margin: 0 0 5px;
}
.banner span {
  color: #e2f4ff;
  font-size: 12px;
}
.actions {
  gap: 10px;
}
.actions .el-button {
  margin: 0;
  border: 1px solid #ffffff65;
  background: #ffffff20;
  color: white;
}
.actions .el-button:hover {
  background: #ffffff40;
}
.stats,
.split,
.trends {
  display: grid;
  gap: 14px;
}
.stats {
  grid-template-columns: repeat(auto-fit, minmax(165px, 1fr));
}
.stats button,
.dashboard :deep(.split > article),
.dashboard > article,
.trends article {
  min-width: 0;
  border: 1px solid var(--line);
  background: white;
  padding: 17px 19px;
  border-radius: 12px;
  box-shadow: 0 4px 14px #23395406;
}
button {
  border: 0;
  background: transparent;
  text-align: left;
  color: inherit;
  font: inherit;
  padding: 0;
}
button:not(:disabled) {
  cursor: pointer;
}
.stats button {
  gap: 14px;
  font-weight: 600;
  color: #455e7c;
}
.stats button:not(:disabled):hover {
  border-color: var(--accent);
}
.stats .el-icon {
  flex-shrink: 0;
  width: 42px;
  height: 42px;
  color: var(--accent);
  background: color-mix(in srgb, var(--accent) 10%, white);
  border-radius: 12px;
  font-size: 23px;
}
.stats strong {
  display: block;
  font-size: 27px;
  line-height: 1.35;
  color: var(--ink);
}
.dashboard :deep(small) {
  font-size: 12px;
  color: var(--muted);
  font-weight: 400;
}
.split {
  grid-template-columns: minmax(0, 1.85fr) minmax(335px, 1fr);
}
.trends {
  grid-template-columns: repeat(2, minmax(0, 1fr));
}
.dashboard :deep(article > header) {
  justify-content: space-between;
  gap: 8px;
  margin-bottom: 15px;
}
.dashboard :deep(h2) {
  margin: 0;
  font-size: 16px;
  gap: 9px;
  flex-wrap: wrap;
}
.dashboard :deep(h2::before) {
  content: '';
  width: 4px;
  height: 17px;
  border-radius: 2px;
  background: var(--blue);
}
.dashboard h2.red::before {
  background: #ee564c;
}
.dashboard h2.green::before {
  background: #0aaf80;
}
.dashboard :deep(a) {
  color: var(--blue);
  text-decoration: none;
  font-weight: 500;
  white-space: nowrap;
}
.dashboard :deep(a:hover),
.task-name:enabled:hover,
.risk button:enabled:hover {
  text-decoration: underline;
  color: var(--blue);
}
.summary,
footer {
  gap: 22px;
  padding: 10px 13px;
  border-radius: 7px;
  background: #f3f7fd;
  font-size: 12px;
  color: #516986;
}
.summary strong {
  color: #1768de;
}
.scroll,
.risks {
  max-height: 250px;
  overflow: auto;
}
.summary {
  margin-bottom: 12px;
}
.table-wrap {
  overflow: auto;
}
table {
  border-collapse: collapse;
  width: 100%;
  text-align: left;
  white-space: nowrap;
}
th,
td {
  padding: 10px 12px;
}
th {
  background: #f6f9fc;
  font-weight: 500;
  color: var(--muted);
  font-size: 12px;
}
td {
  font-size: 13px;
}
tr + tr {
  border-top: 1px solid #edf1f7;
}
tbody tr:hover {
  background: #f9fbfe;
}
.task-name {
  max-width: clamp(130px, 16vw, 295px);
  overflow: hidden;
  white-space: nowrap;
  text-overflow: ellipsis;
  vertical-align: middle;
}
.task-name:enabled {
  color: #205ebb;
}
.el-progress {
  min-width: 100px;
}
.el-progress :deep(.el-progress__text) {
  min-width: 32px;
  font-size: 12px !important;
}
.split > article {
  display: flex;
  flex-direction: column;
}
.risks {
  flex: 1;
  display: flex;
  flex-direction: column;
  min-height: 140px;
}
.risk {
  gap: 10px;
  padding: 11px 0;
  border-bottom: 1px solid var(--line);
}
.risk > button:first-of-type {
  flex: 1;
  overflow-wrap: anywhere;
}
.dashboard :deep(.empty) {
  text-align: center;
  color: var(--muted);
  margin: auto;
  padding: 24px 0;
}
.empty .el-icon {
  display: block;
  margin: 0 auto 10px;
  color: #10ab7a;
  font-size: 32px;
}
footer {
  margin-top: 12px;
  justify-content: space-between;
}
.mobile-label {
  display: none;
}
@media (max-width: 1280px) {
  .stats {
    gap: 9px;
    grid-template-columns: repeat(5, minmax(0, 1fr));
  }
  .stats button {
    padding: 13px 11px;
    gap: 9px;
  }
  .stats .el-icon {
    width: 30px;
    height: 30px;
    font-size: 18px;
  }
  .stats strong {
    font-size: 23px;
  }
  .stats :deep(small) {
    font-size: 11px;
  }
  td,
  th {
    padding-inline: 7px;
  }
}
@media (max-width: 1100px) {
  .split {
    grid-template-columns: minmax(0, 1fr);
  }
  .stats .el-icon {
    display: none;
  }
}
@media (max-width: 760px) {
  .stats {
    grid-template-columns: repeat(2, minmax(0, 1fr));
  }
  .stats button:last-child:nth-child(odd) {
    grid-column: 1/-1;
  }
  .stats .el-icon {
    display: grid;
  }
  .banner {
    flex-wrap: wrap;
    padding: 14px;
  }
  .trends {
    grid-template-columns: minmax(0, 1fr);
  }
  .dashboard :deep(.split > article),
  .dashboard > article,
  .trends article {
    padding: 14px;
  }
  .summary {
    flex-wrap: wrap;
    gap: 10px;
  }
  .actions {
    flex-wrap: wrap;
  }
}
@media (max-width: 650px) {
  .mobile-label {
    display: block;
    padding-top: 4px;
  }
  table,
  tbody {
    display: block;
    white-space: normal;
  }
  tr {
    display: grid;
    grid-template-columns: minmax(0, 1fr) auto;
    align-items: center;
    gap: 7px 12px;
    padding: 11px 0;
  }
  td {
    padding: 0;
    overflow-wrap: anywhere;
  }
  thead {
    display: none;
  }
  .scroll td:nth-child(5) {
    grid-column: 2;
    grid-row: 1;
    text-align: right;
  }
  .scroll td:nth-child(4) {
    grid-column: 1/-1;
  }
  .task-name {
    max-width: 100%;
    white-space: normal;
  }
  .fleet td:nth-child(2) {
    text-align: right;
  }
  .fleet td[data-label] {
    grid-column: 1/-1;
    display: flex;
    justify-content: space-between;
    gap: 12px;
  }
  td[data-label]::before {
    content: attr(data-label);
    color: var(--muted);
    flex-shrink: 0;
  }
}
</style>
