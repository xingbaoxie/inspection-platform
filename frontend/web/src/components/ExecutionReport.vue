<template>
  <section>
    <div class="actions">
      <strong>巡检点执行进度</strong>
      <el-button link @click="load">刷新</el-button>
      <el-button v-if="can('record:export')" link @click="download">导出本次执行 CSV</el-button>
    </div>
    <el-alert v-if="error" type="error" :title="error" :closable="false" />
    <template v-if="report">
      <div class="inspection-strip">
        <strong>巡检进度</strong>
        <span>拍照回传 <b>{{progress.photos}} / {{progress.capture}}</b></span>
        <span>检测完成 <b>{{progress.done}} / {{progress.plan}}</b></span>
        <span>检测失败 <b>{{progress.failed}}</b></span>
        <span>关联告警 <b>{{progress.alarms}}</b></span>
      </div>
      <p>{{ report.status }} · {{ report.revisionId }} <span v-if="report.reason"> · {{ report.reason }}</span></p>
      <el-table :data="report.points" empty-text="本次路线没有巡检点" size="small">
        <el-table-column label="圈次 / 点位" min-width="140">
          <template #default="{ row }">
            <small>{{ row.cycle ? '第 ' + row.cycle + ' 圈 · 第 ' + row.sequence + ' 点' : '圈次待确认' }}</small>
            <div>{{ row.name || row.checkpoint }}</div>
          </template>
        </el-table-column>
        <el-table-column label="计划动作" min-width="125">
          <template #default="{ row }">{{ row.action }}<div v-if="row.template">{{ row.template }}</div></template>
        </el-table-column>
        <el-table-column prop="arrival" label="到达情况" min-width="100" />
        <el-table-column label="照片" min-width="125">
          <template #default="{ row }">{{ row.photoStatus }}
            <div v-for="photo in row.photos" :key="photo.id">
              <el-button v-if="photo.originalUrl" link type="primary" @click="preview(photo.originalUrl)">查看原图</el-button>
              <span v-else>原图已清理</span>
              <small>{{ new Date(photo.time).toLocaleString('zh-CN') }}</small>
            </div>
          </template>
        </el-table-column>
        <el-table-column label="检测项 / 识别结果" min-width="170">
          <template #default="{ row }">
            <div>{{ row.items.join('、') }}</div>
            <span v-if="!row.photos.some(hasResults)">{{ row.action === '拍照并识别' ? '暂无识别结果' : '—' }}</span>
            <template v-for="photo in row.photos" :key="photo.id">
              <div v-for="result in photo.results" :key="result.runId">
                {{ statusLabel(result.status) }} {{ result.detail }}
                <router-link v-if="can('detection:manage')" :to="{path:'/detection',query:{runId:result.runId}}">查看识别详情</router-link>
                <router-link v-if="result.alarms.length && can('page:alarms')" :to="{path:'/alarms',query:{detectionRunId:result.runId}}">查看告警</router-link>
                <el-button v-if="result.resultImageUrl" link type="primary" @click="preview(result.resultImageUrl)">查看标注图</el-button>
              </div>
            </template>
          </template>
        </el-table-column>
        <el-table-column label="告警" min-width="145">
          <template #default="{ row }">
            <div v-for="alarm in alarmMessages(row)" :key="alarm">{{ alarm }}</div>
            <span v-if="!alarmMessages(row).length">暂无告警</span>
          </template>
        </el-table-column>
      </el-table>
      <details><summary>车端事件与照片流水</summary>
      <el-table :data="report.rows" empty-text="尚无车端事件或照片" size="small">
        <el-table-column prop="time" label="发生时间" min-width="170" />
        <el-table-column prop="checkpoint" label="巡检点" />
        <el-table-column prop="type" label="事件" min-width="145" />
        <el-table-column prop="result" label="处理结果" />
        <el-table-column label="证据" min-width="120">
          <template #default="{ row }">
            <el-button v-if="row.type === 'inspection_image'" link @click="openImage(row.evidence)">查看原图</el-button>
            <span v-else>{{ row.evidence }}</span>
          </template>
        </el-table-column>
      </el-table>
      </details>
    </template>
    <el-dialog v-model="showImage" append-to-body title="巡检图片"><img v-if="imageUrl" :src="imageUrl" alt="巡检原图" style="max-width:100%" /></el-dialog>
  </section>
</template>
<script setup lang="ts">
import { computed, ref, watch, onUnmounted } from 'vue'
import { ElMessage } from 'element-plus'
import { http } from '@/api/http'
import { usePermission } from '@/composables/usePermission'
import type { RobotInspectionImage } from '@/types'
const props = defineProps<{ executionId: string; lastEventAt?: string | null; live?: boolean }>()
const emit = defineEmits<{ loaded: [summary: { executionId: string; alarmCount: number; alarmPoints: string[] }] }>()
const { can } = usePermission()
type Row = {time:string; type:string; checkpoint:string; result:string; evidence:string}
type Result = {runId:string; status:string; detail:string; resultImageUrl?:string; alarms:string[]}
type Photo = {id:string; time:string; originalUrl?:string; results:Result[]}
type Point = {cycle:number|null; sequence:number|null; name:string; checkpoint:string; action:string; arrival:string;
  photoStatus:string; template:string; items:string[]; photos:Photo[]}
const hasResults = (photo: Photo) => photo.results.length > 0
const alarmMessages = (point: Point) => point.photos.flatMap(p => p.results.flatMap(r => r.alarms))
const statusLabel = (status: string) => ({RUNNING:'识别中', SUCCEEDED:'识别完成', FAILED:'识别失败',
  ALARM_PENDING:'识别完成 · 告警处理中'}[status] || status)
function preview(url: string) {
  imageUrl.value = url
  showImage.value = true
}
type Report = {executionId:string; revisionId:string; status:string; reason:string; rows:Row[]; points:Point[]}
const report = ref<Report>()
const progress=computed(()=>{
  const points=report.value?.points ?? []
  const photos=points.filter(p=>p.action==='拍照并识别'||p.action==='拍照留档')
  const planned=photos.filter(p=>p.action==='拍照并识别')
  const count=(status:string)=>planned.filter(p=>p.photos.some(photo=>photo.results.some(r=>r.status===status))).length
  return {photos:photos.filter(p=>p.photos.length).length,capture:photos.length,plan:planned.length,
    done:count('SUCCEEDED'),failed:count('FAILED'),alarms:points.reduce((n,p)=>n+alarmMessages(p).length,0)}
})
const error = ref('')
const imageUrl = ref('')
const showImage = ref(false)
let request = 0
let timer: ReturnType<typeof setTimeout>
onUnmounted(() => { ++request; clearTimeout(timer) })
async function load() {
  clearTimeout(timer)
  const current = ++request
  error.value = ''
  try {
    const data = await http.get<Report>(`/records/executions/${encodeURIComponent(props.executionId)}`)
    if (request === current) {
      report.value = data
      const alarmPoints = data.points.filter(p => alarmMessages(p).length)
      emit('loaded', { executionId: data.executionId, alarmCount: alarmPoints.reduce((n, p) => n + alarmMessages(p).length, 0),
        alarmPoints: alarmPoints.map(p => p.checkpoint) })
    }
  } catch (e) {
    if (request === current) error.value = e instanceof Error ? e.message : '读取执行明细失败'
  } finally {
    if (props.live && current === request) timer = setTimeout(load, 6000)
  }
}
watch(() => [props.executionId, props.lastEventAt], () => {
  if (report.value?.executionId !== props.executionId) { report.value = undefined; showImage.value = false }
  void load()
}, { immediate: true })
async function download() {
  const id = props.executionId
  try {
    const blob = await http.get<Blob>(`/records/executions/${encodeURIComponent(id)}/export`)
    const url = URL.createObjectURL(blob)
    const link = document.createElement('a')
    link.href = url
    link.download = `巡检执行-${id}.csv`
    link.click()
    setTimeout(() => URL.revokeObjectURL(url), 1000)
  } catch { ElMessage.error('导出执行明细失败') }
}
async function openImage(id:string) {
  const execution = props.executionId
  try {
    const image = await http.get<RobotInspectionImage>(`/robot-inspection-images/${encodeURIComponent(id)}`)
    if (props.executionId !== execution) return
    if (!image.imageUrl) { ElMessage.warning('原图已清理'); return }
    imageUrl.value = image.imageUrl
    showImage.value = true
  } catch { ElMessage.error('读取原图失败') }
}
</script>
<style scoped>
.inspection-strip{display:flex;align-items:center;flex-wrap:wrap;gap:12px 26px;padding:16px 20px;color:#dbedff;background:linear-gradient(105deg,#102d52,#195996);border-radius:12px;margin:12px 0;font-size:14px}
.inspection-strip strong,.inspection-strip b{color:white;font-size:16px}
a{display:inline-block;color:#145fc9;margin:2px 8px 2px 0}
</style>
<style scoped>
summary { cursor:pointer; margin:12px 0 }
small { color:var(--el-text-color-secondary); display:block }
.actions { display:flex; align-items:center; gap:12px; margin:12px 0 }
</style>
