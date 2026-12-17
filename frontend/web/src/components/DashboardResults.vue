<template>
  <section class="split">
    <article>
      <header>
        <h2>最新巡检成果</h2>
        <router-link v-if="can('page:records')" to="/records">巡检记录 ›</router-link>
      </header>
      <div v-if="photos.length" class="photos">
        <button v-for="{ image, run, error } in photos" :key="image.id" @click="selected = { image, run, error }">
          <el-image :src="run?.resultImageUrl || image.imageUrl" fit="cover" :alt="image.checkpointName">
            <template #error>原图不可用</template>
          </el-image>
          <div>
            <strong>{{ image.checkpointName || image.taskName }}</strong>
            <span :class="{ danger: run?.alarmCount || run?.status === 'FAILED' }">{{
              resultLabel(run, error)
            }}</span>
            <small
              >{{ image.source === 'ADMIN_IMPORT' ? '手动导入' : image.robotName }} ·
              {{ time(image.capturedAt) }}</small
            >
          </div>
        </button>
      </div>
      <p v-else class="empty">
        {{ !ready ? '正在加载巡检成果' : photoError ? '巡检照片加载失败' : '暂无巡检照片' }}
      </p>
      <button v-if="record" class="report" @click="reportVisible = true">
        <el-icon><Document /></el-icon>
        <strong>{{ record.taskName }}</strong
        ><span>{{ record.checkpointCount }} 个巡检点 · {{ record.alarmCount }} 条告警</span>
        <b>查看报告 ›</b>
      </button>
      <p v-else-if="recordError" class="empty">巡检报告加载失败</p>
    </article>
    <article>
      <header>
        <h2>AI 检测 <small>近 7 日 · 全部来源</small></h2>
        <router-link v-if="can('page:detection') && can('detection:manage')" to="/detection"
          >AI 检测 ›</router-link
        >
      </header>
      <p v-if="!ready" class="empty">正在加载检测统计</p>
      <p v-else-if="runsError" class="empty">检测数据加载失败</p>
      <div v-else class="metrics">
        <div class="ring" :style="{ background: ring }">
          <div>
            <strong>{{ runs.length }}</strong
            >检测次数
          </div>
        </div>
        <div class="legend">
          <div v-for="item in distribution" :key="item.label">
            <i :style="{ background: item.color }" />{{ item.label }}<strong>{{ item.value }}</strong>
          </div>
        </div>
      </div>
    </article>
    <el-dialog v-model="reportVisible" title="巡检报告" width="min(1100px, 94vw)" destroy-on-close>
      <template v-if="record">
        <h3>{{ record.taskName }} · {{ time(record.completedAt) }}</h3>
        <ExecutionReport v-if="record.executionId" :execution-id="record.executionId" />
        <p v-else>{{ record.summary }}</p>
      </template>
    </el-dialog>
    <el-dialog
      v-model="imageVisible"
      :title="selected?.image.checkpointName"
      width="min(760px, 94vw)"
      destroy-on-close
    >
      <template v-if="selected">
        <img class="preview" :src="selected.run?.resultImageUrl || selected.image.imageUrl" alt="巡检照片" />
        <p>
          {{ selected.image.taskName }} · {{ selected.image.robotName }} · {{ time(selected.image.capturedAt) }}
        </p>
        <p>{{ resultLabel(selected.run, selected.error) }}</p>
        <router-link v-if="can('page:tasks')" :to="'/tasks/' + encodeURIComponent(selected.image.taskId)"
          >查看任务详情 ›</router-link
        >
      </template>
    </el-dialog>
  </section>
</template>

<script setup lang="ts">
import { computed, ref, watch } from 'vue'
import { Document } from '@element-plus/icons-vue'
import { resourcesApi } from '@/api/resources'
import { usePermission } from '@/composables/usePermission'
import { detectionSummary, readWeek } from '@/utils/dashboard'
import type { DetectionRun, InspectionRecord, RobotInspectionImage } from '@/types'
import ExecutionReport from '@/components/ExecutionReport.vue'

const props = defineProps<{ refresh: number; firstDay: string }>()
const { can } = usePermission()
type Photo = { image: RobotInspectionImage; run?: DetectionRun; error?: boolean }
const photos = ref<Photo[]>([])
const selected = ref<Photo>()
const imageVisible = computed({
  get: () => !!selected.value,
  set: (value) => {
    if (!value) selected.value = undefined
  },
})
const record = ref<InspectionRecord>()
const reportVisible = ref(false)
const runs = ref<DetectionRun[]>([])
const ready = ref(false)
const runsError = ref(false)
const photoError = ref(false)
const recordError = ref(false)
const time = (iso: string) =>
  new Date(iso).toLocaleString('zh-CN', {
    timeZone: 'Asia/Shanghai',
    month: '2-digit',
    day: '2-digit',
    hour: '2-digit',
    minute: '2-digit',
  })
function resultLabel(run?: DetectionRun, error?: boolean) {
  if (error) return '检测结果加载失败'
  if (!run) return '暂无检测记录'
  if (run.status === 'FAILED') return '检测失败'
  if (run.status !== 'SUCCEEDED') return '检测处理中'
  const label = run.findings
    ?.map((item) => item.label)
    .filter(Boolean)
    .join('、')
  return [label, run.alarmCount ? run.alarmCount + ' 条告警' : '无告警'].filter(Boolean).join(' · ')
}
const distribution = computed(() => {
  const counts = detectionSummary(runs.value)
  return [
    { label: '无告警', value: counts.clear, color: '#12b886' },
    { label: '触发告警', value: counts.alarm, color: '#ef5350' },
    { label: '检测失败', value: counts.failed, color: '#f59e0b' },
    { label: '处理中', value: counts.pending, color: '#3481f8' },
  ]
})
const ring = computed(() => {
  if (!runs.value.length) return '#edf2f8'
  let offset = 0
  const stops = distribution.value.map((item) => {
    const start = offset
    offset += (100 * item.value) / runs.value.length
    return item.color + ' ' + start + '% ' + offset + '%'
  })
  return 'conic-gradient(' + stops.join(',') + ')'
})

async function loadPhotos() {
  const { items } = await resourcesApi.listRobotInspectionImages({ size: 3 })
  return Promise.all(
    items.map(async (image) => {
      try {
        const page = await resourcesApi.listDetectionRuns({ imageId: image.id, size: 1 })
        return { image, run: page.items[0] }
      } catch {
        return { image, error: true }
      }
    })
  )
}

watch(
  () => props.refresh,
  async (_, __, onCleanup) => {
    let active = true
    onCleanup(() => {
      active = false
    })
    const [images, detections, reports] = await Promise.allSettled([
      loadPhotos(),
      readWeek((page) => resourcesApi.listDetectionRuns({ page, size: 50 }), props.firstDay),
      resourcesApi.listRecords({ size: 1, sort: 'createdAt', direction: 'desc' }),
    ])
    if (!active) return
    ready.value = true
    photoError.value = images.status === 'rejected'
    runsError.value = detections.status === 'rejected'
    recordError.value = reports.status === 'rejected'
    photos.value = images.status === 'fulfilled' ? images.value : []
    runs.value = detections.status === 'fulfilled' ? detections.value : []
    if (!reportVisible.value) record.value = reports.status === 'fulfilled' ? reports.value.items[0] : undefined
  },
  { immediate: true }
)
</script>

<style scoped>
.photos {
  display: flex;
  gap: 12px;
  overflow-x: auto;
}
button {
  border: 0;
  color: inherit;
  text-align: left;
  background: none;
  font: inherit;
  cursor: pointer;
}
.photos button {
  display: flex;
  flex: 1;
  min-width: 235px;
  align-items: center;
  gap: 14px;
  padding: 0;
}
.el-image {
  flex: 0 0 40%;
  max-width: 195px;
  height: 116px;
  border-radius: 8px;
  background: #f1f5fa;
}
.photos button div {
  display: grid;
  gap: 9px;
  min-width: 0;
}
.photos strong,
.photos span,
.report strong {
  overflow: hidden;
  white-space: nowrap;
  text-overflow: ellipsis;
}
.photos strong {
  font-size: 15px;
}
.photos span {
  color: #098562;
}
.photos .danger {
  color: #d34538;
}
.report {
  display: flex;
  width: 100%;
  align-items: center;
  gap: 12px;
  margin-top: 14px;
  border-radius: 8px;
  padding: 12px;
  background: #f2f7ff;
}
.report b,
.report i {
  color: #1768e4;
  flex-shrink: 0;
}
.report span {
  margin-left: auto;
  color: #607693;
  font-size: 12px;
  flex-shrink: 0;
}
.metrics {
  display: flex;
  align-items: center;
  justify-content: space-evenly;
  gap: 20px;
  padding: 10px 0;
}
.ring,
.ring div {
  display: grid;
  place-content: center;
  text-align: center;
  border-radius: 50%;
}
.ring {
  width: clamp(105px, 11vw, 150px);
  aspect-ratio: 1;
}
.ring div {
  width: clamp(78px, 8.5vw, 118px);
  aspect-ratio: 1;
  background: white;
  color: #657b96;
  font-size: 12px;
}
.ring strong {
  font-size: 28px;
  color: #183152;
}
.legend {
  width: 42%;
  display: grid;
  gap: 16px;
}
.legend div {
  display: flex;
  align-items: center;
  gap: 9px;
  color: #556b87;
}
.legend strong {
  margin-left: auto;
  color: #183152;
  font-size: 15px;
}
.legend i {
  width: 9px;
  height: 9px;
  border-radius: 3px;
}
.preview {
  width: 100%;
  max-height: 55vh;
  object-fit: contain;
}
@media (max-width: 650px) {
  .report span {
    display: none;
  }
  .report b {
    margin-left: auto;
  }
}
</style>
