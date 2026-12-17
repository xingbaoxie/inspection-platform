<template>
  <div class="heartbeat-page">
    <PageHeader
      title="全部设备心跳"
      :breadcrumbs="[{ label: '基础资源' }, { label: '机器人管理', to: '/robots' }, { label: '全部设备心跳' }]"
    >
      <template #actions
        ><el-button :icon="Back" @click="router.push('/robots')">返回机器人管理</el-button></template
      >
    </PageHeader>

    <section class="robot-banner overview" aria-label="当前筛选页的设备连接统计">
      <img src="@/assets/inspection-rover.svg" class="rover" alt="" />
      <div class="overview-title">
        <h2>连接概况</h2>
        <span>当前筛选页</span>
      </div>
      <div class="metrics">
        <div v-for="metric in metrics" :key="metric.name">
          <span><i :class="metric.tone"></i>{{ metric.name }}</span>
          <b>{{ refreshedAt && !errorMessage ? metric.count : '—' }}</b
          ><small>台</small>
        </div>
      </div>
    </section>

    <section class="panel ledger" aria-label="心跳台账">
      <header class="ledger-header">
        <h3>
          <el-icon><List /></el-icon>心跳台账
        </h3>
        <span class="timestamp"
          ><el-icon><Timer /></el-icon>{{ refreshedAt ? '上次更新 ' + clock(refreshedAt) : '等待首次刷新' }} · 每
          15 秒刷新</span
        >
        <div class="actions">
          <el-select v-model="statusFilter" class="filter" aria-label="按连接状态筛选">
            <el-option label="全部状态" value="ALL" />
            <el-option label="已连接" value="CONNECTED" />
            <el-option label="离线" value="OFFLINE" />
            <el-option label="未知" value="UNKNOWN" />
            <el-option label="Bridge 不可达" value="BRIDGE_UNREACHABLE" />
            <el-option label="Bridge 未配置" value="BRIDGE_UNCONFIGURED" />
          </el-select>
          <el-button type="primary" :icon="Refresh" :loading="loading" @click="refresh">刷新</el-button>
        </div>
      </header>
      <el-alert v-if="errorMessage" title="无法取得机器人状态" type="error" :closable="false" show-icon>
        {{ errorMessage }} <el-button link type="primary" @click="refresh">重试</el-button>
      </el-alert>
      <el-skeleton v-else-if="loading && !items.length" :rows="3" animated />
      <el-empty
        v-else-if="listState === 'empty'"
        :description="statusFilter === 'ALL' ? '暂无已登记的设备' : '没有符合当前条件的设备'"
        :image-size="92"
      />
      <table v-else>
        <thead>
          <tr>
            <th>机器人</th>
            <th>连接状态</th>
            <th>最近心跳</th>
            <th>状态说明</th>
            <th>心跳来源</th>
            <th>操作</th>
          </tr>
        </thead>
        <tbody>
          <tr v-for="row in items" :key="row.robotId">
            <td>
              <div class="device">
                <el-icon><Cpu /></el-icon>
                <div>
                  <strong>{{ row.displayName || row.robotId }}</strong
                  ><small>{{ row.robotId }}</small>
                </div>
              </div>
            </td>
            <td>
              <span class="badge" :class="heartbeatVisual(row)">{{ statusLabel(row) }}</span>
            </td>
            <td data-label="最近心跳">{{ formatTime(row.lastHeartbeatAt) }}</td>
            <td data-label="状态说明">{{ reason(row) }}</td>
            <td data-label="心跳来源">{{ row.source?.name || '未上报' }}</td>
            <td>
              <button
                type="button"
                class="detail-link"
                :aria-label="'查看详情 · ' + (row.displayName || row.robotId)"
                @click="openDetail(row.robotId)"
              >
                详情<el-icon><ArrowRight /></el-icon>
              </button>
            </td>
          </tr>
        </tbody>
      </table>
      <div v-if="total > pageSize" class="pagination">
        <el-pagination
          v-model:current-page="page"
          :page-size="pageSize"
          :total="total"
          layout="total, prev, pager, next"
          :pager-count="5"
          @current-change="refresh"
        />
      </div>
    </section>

    <el-drawer
      v-model="drawerOpen"
      class="heartbeat-drawer"
      title="机器人心跳详情"
      size="min(560px,100vw)"
      append-to-body
      destroy-on-close
    >
      <template #header="{ titleId }">
        <h2 :id="titleId" class="drawer-title">
          <el-icon><Connection /></el-icon>机器人心跳详情
        </h2>
      </template>
      <el-skeleton v-if="detailLoading" :rows="7" animated />
      <el-alert v-else-if="detailError" type="error" title="无法读取设备详情" :closable="false" show-icon>
        {{ detailError }} <el-button link type="primary" @click="openDetail(detailId)">重试</el-button>
      </el-alert>
      <div v-else-if="selected" class="detail">
        <el-alert v-if="errorMessage" title="心跳刷新失败，以下为上次读取结果" type="warning" :closable="false" />
        <section class="robot-banner identity">
          <div class="device">
            <el-icon><Cpu /></el-icon>
            <div>
              <strong>{{ selected.displayName || selected.robotId }}</strong
              ><small>{{ selected.robotId }} · {{ selected.serialNo || '序列号未登记' }}</small>
            </div>
            <span class="badge" :class="heartbeatVisual(selected)">{{ statusLabel(selected) }}</span>
          </div>
          <div class="last-beat">
            <span>最近心跳</span><b>{{ formatTime(selected.lastHeartbeatAt) }}</b>
          </div>
        </section>
        <div v-if="supportsRobotLive(selected.softwareVersion)" role="group" aria-label="详情视图" class="views">
          <button type="button" v-for="name in tabs" :key="name" :aria-pressed="tab === name" @click="tab = name">
            {{ name }}
          </button>
        </div>
        <template v-if="tab === tabs[0] || !supportsRobotLive(selected.softwareVersion)">
          <section v-for="group in groups" :key="group.title" class="panel">
            <h3>
              <el-icon><component :is="group.icon" /></el-icon>{{ group.title }}
            </h3>
            <dl>
              <div v-for="[label, value] in group.rows" :key="label">
                <dt>{{ label }}</dt>
                <dd>{{ value || '未上报' }}</dd>
              </div>
            </dl>
          </section>
        </template>
        <template v-else-if="tab === tabs[1]">
          <el-alert v-if="unavailable" type="warning" :title="'实时接口' + liveError" :closable="false" show-icon
            ><el-button type="primary" link @click="retry">重新连接</el-button></el-alert
          >
          <el-skeleton v-else-if="!live" animated :rows="6" />
          <template v-else>
            <section class="panel">
              <h3>
                <el-icon><Odometer /></el-icon>传感器与供电<small>更新于 {{ clock(updated) }}</small>
              </h3>
              <RobotSensors :live="live" :elapsed="elapsed" />
            </section>
            <section class="panel">
              <h3>
                <el-icon><Cpu /></el-icon>驱动与进程
              </h3>
              <dl>
                <div>
                  <dt>运行入口</dt>
                  <dd>
                    {{ live.health.launches?.map((l) => l.mode + ' · PID ' + l.pid).join('，') || '未识别' }}
                  </dd>
                </div>
                <div v-for="driver in live.health.drivers" :key="driver.pid">
                  <dt>{{ driver.role }}</dt>
                  <dd>
                    PID {{ driver.pid
                    }}<small>{{ driver.launch || '父进程' }} · {{ driver.launchPid || driver.parentPid }}</small>
                  </dd>
                </div>
              </dl>
            </section>
          </template>
        </template>
        <section v-else class="panel camera" aria-label="相机预览" @keydown.esc="keepDrawer">
          <RobotRgbPreview v-if="visible && drawerOpen" :robot-id="selected.robotId" expandable />
        </section>
      </div>
      <template #footer>
        <div class="drawer-footer">
          <router-link v-if="selected" :to="{ name: 'Robots', query: { robotId: selected.robotId } }"
            >查看设备概况<el-icon><TopRight /></el-icon
          ></router-link>
          <el-button @click="drawerOpen = false">关闭</el-button>
        </div>
      </template>
    </el-drawer>
  </div>
</template>
<script setup lang="ts">
import { computed, onMounted, onUnmounted, ref, watch } from 'vue'
import {
  Back,
  List,
  Refresh,
  Timer,
  Cpu,
  Connection,
  ArrowRight,
  TopRight,
  Odometer,
  DocumentChecked,
} from '@element-plus/icons-vue'
import { useRouter } from 'vue-router'
import RobotSensors from '@/components/RobotSensors.vue'
import { useVisiblePage, useSampleAge } from '@/composables/useRobotRead'
import RobotRgbPreview from '@/components/RobotRgbPreview.vue'
import PageHeader from '@/components/PageHeader.vue'
import { useRobotLive } from '@/composables/useRobotLive'
import { resourcesApi } from '@/api/resources'
import type { RobotConnectionStatus, RobotHeartbeatStatus } from '@/types/robotHeartbeat'
import {
  connectionLabel,
  heartbeatListState,
  heartbeatVisual,
  offlineReasonLabel,
  supportsRobotLive,
} from '@/utils/robotHeartbeatStatus'

// Let the native dialog handle Escape before the drawer's document listener.
function keepDrawer(event: KeyboardEvent) {
  if (event.target instanceof Element && event.target.closest('dialog[open]')) event.stopPropagation()
}

const router = useRouter()
const tabs = ['心跳信息', '实车健康', '相机预览']
const tab = ref(tabs[0])
const detailError = ref('')
const detailId = ref('')
const pageSize = 20
const items = ref<RobotHeartbeatStatus[]>([])
const total = ref(0)
const page = ref(1)
const statusFilter = ref<'ALL' | RobotConnectionStatus>('ALL')
const loading = ref(false)
const detailLoading = ref(false)
const errorMessage = ref('')
const refreshedAt = ref<string>()
const drawerOpen = ref(false)
const selected = ref<RobotHeartbeatStatus>()

const visible = useVisiblePage()
const liveId = computed(() =>
  visible.value &&
  tab.value === tabs[1] &&
  drawerOpen.value &&
  selected.value &&
  supportsRobotLive(selected.value.softwareVersion)
    ? selected.value.robotId
    : ''
)
const { state: live, unavailable, updated, retry, error: liveError } = useRobotLive(liveId)
const elapsed = useSampleAge(updated)
const listState = computed(() => heartbeatListState(items.value, Boolean(errorMessage.value)))
const summary = computed(() => ({
  online: items.value.filter((item) => item.online).length,
  offline: items.value.filter(
    (item) => !item.online && ['OFFLINE', 'BRIDGE_UNREACHABLE'].includes(item.connectionStatus)
  ).length,
  unknown: items.value.filter(
    (item) => !item.online && !['OFFLINE', 'BRIDGE_UNREACHABLE'].includes(item.connectionStatus)
  ).length,
}))

const metrics = computed(() => [
  { name: '设备总数', tone: 'all', count: items.value.length },
  { name: '在线', tone: 'success', count: summary.value.online },
  { name: '离线', tone: 'danger', count: summary.value.offline },
  { name: '未知 / 配置异常', tone: 'warning', count: summary.value.unknown },
])
const statusLabel = (row: RobotHeartbeatStatus) => (row.online ? '在线' : connectionLabel(row.connectionStatus))
const reason = (row: RobotHeartbeatStatus) => (row.online ? '心跳正常' : offlineReasonLabel(row.offlineReason))
const clock = (value: string | number) => new Date(value).toLocaleTimeString('zh-CN', { hour12: false })
const groups = computed(() => {
  const row = selected.value
  if (!row) return []
  return [
    {
      title: '连接记录',
      icon: Connection,
      rows: [
        ['连接状态', connectionLabel(row.connectionStatus)],
        ['状态说明', reason(row)],
        ['最后在线', formatTime(row.lastOnlineAt)],
        ['状态更新', formatTime(row.statusUpdatedAt)],
        ['心跳来源', row.source?.name],
      ],
    },
    {
      title: '协议与诊断',
      icon: DocumentChecked,
      rows: [
        ['心跳协议', row.protocolVersion],
        ['车端软件', row.softwareVersion],
        ['心跳原始状态', row.robotState],
        ['诊断摘要', row.diagnosticSummary],
      ],
    },
  ] as const
})
let sequence = 0
async function refresh() {
  if (!visible.value) return
  const request = ++sequence
  loading.value = true
  try {
    const result = await resourcesApi.listRobotHeartbeatStatus({
      connectionStatus: statusFilter.value === 'ALL' ? undefined : statusFilter.value,
      sort: 'lastHeartbeatAt',
      direction: 'desc',
      page: page.value - 1,
      size: pageSize,
    })
    if (request !== sequence) return
    errorMessage.value = ''
    items.value = result.items
    if (drawerOpen.value && selected.value) {
      const next = result.items.find((item) => item.robotId === selected.value?.robotId)
      if (next) selected.value = next
      else void openDetail(selected.value.robotId)
    }
    total.value = result.total
    refreshedAt.value = new Date().toISOString()
  } catch (error) {
    if (request !== sequence) return
    items.value = []
    total.value = 0
    errorMessage.value = error instanceof Error ? error.message : '状态接口暂不可用'
  } finally {
    if (request === sequence) loading.value = false
  }
}

watch(visible, (show) => {
  if (show) void refresh()
})
let detailSequence = 0
async function openDetail(robotId: string) {
  const request = ++detailSequence
  if (!drawerOpen.value || detailId.value !== robotId) tab.value = tabs[0]
  detailError.value = ''
  detailId.value = robotId
  drawerOpen.value = true
  detailLoading.value = true
  selected.value = undefined
  try {
    const next = await resourcesApi.getRobotHeartbeatStatus(robotId)
    if (request === detailSequence) selected.value = next
  } catch (error) {
    if (request === detailSequence) detailError.value = error instanceof Error ? error.message : '无法加载详情'
  } finally {
    if (request === detailSequence) detailLoading.value = false
  }
}

function formatTime(value?: string | null) {
  if (!value) return '-'
  const date = new Date(value)
  return Number.isNaN(date.getTime()) ? '-' : date.toLocaleString('zh-CN', { hour12: false })
}

watch(statusFilter, () => {
  items.value = []
  total.value = 0
  errorMessage.value = ''
  refreshedAt.value = undefined
  page.value = 1
  void refresh()
})

let pollTimer: number | undefined
onMounted(() => {
  void refresh()
  pollTimer = window.setInterval(() => void refresh(), 15_000)
})
onUnmounted(() => {
  if (pollTimer) window.clearInterval(pollTimer)
})
</script>
<style scoped src="@/assets/robot-banner.css"></style>
<style scoped>
.heartbeat-page,
.detail {
  color: #132e50;
  font-size: 14px;
  line-height: 1.5;
  font-variant-numeric: tabular-nums;
}
.heartbeat-page :deep(.page-header-wrap) {
  margin-bottom: 16px;
}
.heartbeat-page :deep(.page-header h2) {
  font-size: 22px;
}
.heartbeat-page :deep(.page-header .el-button) {
  border-radius: 8px;
  color: #24466f;
  height: 36px;
}
.overview,
.identity {
  border-radius: 15px;
  box-shadow: 0 5px 14px #173e7314;
}
.overview {
  padding: 26px 29% 26px 32px;
  margin-bottom: 20px;
}
.rover {
  position: absolute;
  right: 0;
  top: 0;
  width: 30%;
  height: 100%;
  object-fit: contain;
  z-index: -1;
}
.overview-title,
.ledger-header,
.actions,
.device,
.last-beat,
.views,
h3,
.drawer-title,
.drawer-footer,
.drawer-footer a,
.timestamp,
.detail-link,
.badge,
.metrics span {
  display: flex;
  align-items: center;
  gap: 10px;
}
h2,
h3,
dd,
dl {
  margin: 0;
}
.overview-title h2 {
  font-size: 24px;
  font-weight: 650;
}
.overview-title span {
  background: #ffffff12;
  border: 1px solid #ffffff33;
  border-radius: 20px;
  color: #dceeff;
  font-size: 12px;
  padding: 2px 10px;
}
.metrics {
  display: grid;
  grid-template-columns: repeat(4, 1fr);
  margin-top: 24px;
  max-width: 995px;
}
.metrics > div + div {
  border-left: 1px solid #d6eaff35;
  padding-left: clamp(15px, 2.6vw, 58px);
}
.metrics span {
  color: #d0e3f9;
  gap: 8px;
}
.metrics b {
  font-size: 28px;
  font-weight: 600;
  line-height: 1.25;
  display: inline-block;
  margin-top: 6px;
}
.metrics small {
  color: #cfdef2;
  font-size: 13px;
  margin-left: 7px;
}
.metrics i,
.badge:before {
  display: block;
  content: '';
  width: 7px;
  height: 7px;
  border-radius: 50%;
  background: currentColor;
  flex-shrink: 0;
}
.metrics .success {
  color: #50e6b0;
  box-shadow: 0 0 8px #50e6b080;
}
.metrics .all {
  color: #82ceff;
}
.metrics .danger {
  color: #ff9a94;
}
.metrics .warning {
  color: #ffd080;
}
.panel {
  background: #fff;
  border: 1px solid #dfe7f1;
  border-radius: 15px;
  box-shadow: 0 3px 10px #18386106, 0 1px 2px #18386105;
  overflow: hidden;
}
.ledger-header {
  padding: 18px 24px;
  gap: 12px 18px;
  flex-wrap: wrap;
}
h3 {
  font-size: 16px;
  font-weight: 650;
}
h3 > .el-icon,
.device > .el-icon {
  background: #ebf3ff;
  color: #2264cc;
  font-size: 18px;
  width: 31px;
  height: 31px;
  border-radius: 9px;
  flex-shrink: 0;
}
.timestamp,
h3 small,
dd small,
.device small {
  color: #566c87;
  font-size: 13px;
  font-weight: 400;
}
.timestamp {
  gap: 5px;
}
.actions,
h3 small {
  margin-left: auto;
}
.actions .filter {
  width: 164px;
}
.actions :deep(.el-select__wrapper),
.actions .el-button,
.drawer-footer .el-button {
  border-radius: 8px;
  min-height: 36px;
}
.ledger > .el-skeleton,
.pagination {
  padding: 20px 24px;
}
.pagination {
  display: flex;
  justify-content: flex-end;
  overflow: auto;
}
table {
  border-spacing: 0;
  width: 100%;
  text-align: left;
  table-layout: fixed;
  overflow-wrap: anywhere;
}
th {
  font-size: 13px;
  color: #516680;
  background: #f5f8fc;
  font-weight: 550;
  line-height: 24px;
  padding: 10px 12px;
  border-block: 1px solid #e7edf5;
}
th:first-child,
td:first-child {
  width: 23%;
  padding-left: 24px;
}
th:nth-child(2) {
  width: 15%;
}
th:nth-child(3) {
  width: 20%;
}
th:last-child,
td:last-child {
  width: 94px;
  padding-right: 24px;
  text-align: right;
}
td {
  padding: 17px 12px;
  color: #304966;
  transition: background 0.15s;
}
tbody tr + tr td {
  border-top: 1px solid #e8eef6;
}
tbody tr:hover td {
  background: #f8fbff;
}
.device {
  overflow-wrap: anywhere;
  gap: 12px;
}
.device > .el-icon {
  width: 40px;
  height: 40px;
  font-size: 21px;
}
.device strong {
  color: #132e50;
  font-weight: 600;
  font-size: 15px;
}
.device small,
dd small {
  display: block;
  margin-top: 3px;
}
.badge {
  display: inline-flex;
  gap: 6px;
  font-size: 12px;
  border-radius: 16px;
  padding: 4px 10px;
  font-weight: 550;
  line-height: 1.4;
  color: #53667f;
  background: #edf2f8;
}
.badge.success {
  color: #067252;
  background: #e7f8f1;
}
.badge.danger {
  color: #ae3838;
  background: #fff0ee;
}
.badge.warning {
  color: #965300;
  background: #fff2da;
}
.views button,
.detail-link {
  cursor: pointer;
  color: #155fc9;
  border: 0;
  background: none;
  font: inherit;
}
.detail-link {
  margin-left: auto;
  padding: 6px 0 6px 8px;
  gap: 4px;
  min-height: 38px;
  font-weight: 550;
}
.detail-link:hover,
.drawer-footer a:hover {
  text-decoration: underline;
}
button:focus-visible {
  outline: 2px solid #2464bd;
  outline-offset: 2px;
}
:global(.el-drawer.heartbeat-drawer) {
  background: #f4f7fc;
  border: 0;
  border-radius: 16px 0 0 16px;
  --el-drawer-padding-primary: 20px;
}
:global(.heartbeat-drawer .el-drawer__header) {
  padding: 18px 22px;
  background: #fff;
  margin: 0;
  border-bottom: 1px solid #dfe7f1;
}
:global(.heartbeat-drawer .el-drawer__footer) {
  padding: 14px 22px;
  background: #fff;
  border-top: 1px solid #dfe7f1;
}
.drawer-title {
  font-size: 18px;
  color: #132e50;
  font-weight: 650;
}
.drawer-title > .el-icon {
  color: #2467cf;
  font-size: 21px;
}
.detail {
  display: grid;
  gap: 14px;
  grid-template-columns: minmax(0, 1fr);
  --reading-height: 44px;
}
.identity {
  padding: 20px 22px;
}
.identity .device {
  flex-wrap: wrap;
}
.identity .device > div {
  flex: 1;
  min-width: 125px;
}
.identity .device > .el-icon {
  color: #c7e7ff;
  background: #ffffff15;
  border: 1px solid #ffffff36;
}
.identity strong {
  color: white;
  font-size: 18px;
}
.identity small,
.last-beat span {
  color: #d1e4fa;
}
.identity .badge {
  color: white;
  background: #ffffff12;
  border: 1px solid #ffffff30;
}
.identity .success {
  color: #acffdf;
  background: #00c98e18;
  border-color: #62ecbb40;
}
.identity .danger {
  color: #ffd8d2;
  background: #eb553638;
}
.identity .warning {
  color: #ffe2a9;
  background: #feb83926;
}
.last-beat {
  justify-content: space-between;
  border-top: 1px solid #ffffff30;
  margin-top: 16px;
  padding-top: 13px;
  flex-wrap: wrap;
  font-size: 13px;
}
.last-beat b {
  font-size: 15px;
  font-weight: 550;
}
.views {
  border-bottom: 1px solid #d8e2ef;
  gap: 24px;
}
.views button {
  color: #4c617e;
  font-size: 15px;
  font-weight: 500;
  padding: 6px 2px 13px;
}
.views button[aria-pressed='true'] {
  color: #135ed1;
  font-weight: 650;
  box-shadow: inset 0 -3px #1f6de5;
}
.views button:hover {
  color: #135ed1;
}
.detail .panel:not(.camera) {
  padding: 15px 20px 6px;
}
.detail h3 {
  padding-bottom: 12px;
  border-bottom: 1px solid #e5ebf3;
}
.detail .panel + .panel h3 > .el-icon {
  background: #e4f7f3;
  color: #06796f;
}
dl > div {
  display: flex;
  align-items: center;
  justify-content: space-between;
  padding: 10px 0;
  min-height: 44px;
  gap: 12px;
}
dl > div + div {
  border-top: 1px solid #edf1f6;
}
dt {
  color: #566b85;
  flex-shrink: 0;
}
dd {
  font-weight: 500;
  text-align: right;
  overflow-wrap: anywhere;
}
.drawer-footer {
  justify-content: space-between;
}
.drawer-footer a {
  color: #175eca;
  text-decoration: none;
  gap: 6px;
  font-size: 14px;
  font-weight: 550;
}
.drawer-footer .el-button {
  margin-left: auto;
}
@media (max-width: 1200px) {
  .overview {
    padding: 22px 24% 22px 24px;
  }
  .rover {
    width: 25%;
  }
  .metrics > div + div {
    padding-left: 14px;
  }
  th,
  td {
    padding-inline: 8px;
  }
  td {
    font-size: 13px;
  }
  td:first-child,
  th:first-child {
    padding-left: 16px;
  }
}
@media (max-width: 1040px) {
  .overview {
    padding-right: 20px;
  }
  .rover {
    height: 86px;
    top: 0;
    width: 155px;
  }
  table,
  tbody {
    display: block;
  }
  thead {
    position: absolute;
    clip-path: inset(50%);
    width: 1px;
    height: 1px;
    overflow: hidden;
  }
  tbody tr {
    display: grid;
    grid-template-columns: 1fr auto;
    border-top: 1px solid #e5ebf3;
    padding: 10px 18px;
  }
  tbody tr + tr td {
    border: 0;
  }
  td,
  td:first-child,
  td:last-child {
    width: auto;
    padding: 6px 0;
  }
  td:nth-child(2) {
    align-self: center;
  }
  td[data-label] {
    display: flex;
    justify-content: space-between;
    gap: 12px;
    grid-column: 1/-1;
    text-align: right;
  }
  td[data-label]:before {
    content: attr(data-label);
    color: #566b85;
    flex-shrink: 0;
  }
  td:last-child {
    grid-column: 1/-1;
    padding: 0;
  }
}
@media (max-width: 660px) {
  .overview {
    padding: 18px;
    margin-bottom: 14px;
  }
  .overview-title h2 {
    font-size: 19px;
  }
  .rover {
    width: 118px;
    right: -10px;
    height: 70px;
  }
  .metrics {
    grid-template-columns: 1fr 1fr;
    gap: 15px 0;
    margin-top: 20px;
  }
  .metrics > div:nth-child(3) {
    padding: 0;
    border: 0;
  }
  .metrics b {
    font-size: 23px;
  }
  .metrics span {
    font-size: 13px;
  }
  .ledger-header {
    padding: 15px;
    gap: 10px;
    justify-content: space-between;
  }
  .timestamp {
    font-size: 12px;
  }
  .actions {
    width: 100%;
  }
  .actions .filter {
    flex: 1;
    min-width: 0;
  }
  .heartbeat-page :deep(.page-header) {
    flex-wrap: wrap;
    gap: 7px;
  }
  .heartbeat-page :deep(.page-header h2) {
    font-size: 19px;
  }
  .device > .el-icon {
    width: 32px;
    height: 32px;
  }
  .device {
    gap: 8px;
  }
  .identity {
    padding: 16px;
  }
  :global(.el-drawer.heartbeat-drawer) {
    --el-drawer-padding-primary: 12px;
    border-radius: 0;
  }
  .detail .panel:not(.camera) {
    padding: 12px 14px 6px;
  }
  .views {
    gap: 18px;
  }
  .views button {
    font-size: 14px;
  }
  .last-beat b {
    font-size: 14px;
  }
  .pagination {
    justify-content: flex-start;
  }
}
</style>
