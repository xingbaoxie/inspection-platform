<template>
  <div class="detection-page">
    <PageHeader
      title="算法检测"

      :breadcrumbs="[{ label: '基础资源' }, { label: '算法检测' }]"
    >
      <template #actions><el-button icon="Setting" @click="router.push('/algorithm-models')">算法配置</el-button></template>
    </PageHeader>
    <section class="robot-banner test-overview">
      <div><strong>{{ manualResult ? '检测记录详情' : activeModel?.name || '图片识别测试' }}</strong>
        <p v-if="manualResult">{{ manualResult.detections?.map(item => item.name).join('、') }} · {{ manualResult.createdAt ? fmt(manualResult.createdAt) : manualStatusLabel }}</p>
        <p v-else>选择图片与检测项，核对原图和标注。测试结果保留在最近检测中，不触发巡检告警。</p></div>
      <div class="test-metric"><span>可选模型</span><b>{{algorithmModels.length}}</b></div>
      <div class="test-metric"><span>检测记录</span><b>{{detectionStore.runTotal}}</b></div>
    </section>
    <el-card shadow="never" class="workbench-card">
      <template #header>
        <div class="card-header">
          <span class="table-title">图片检测</span>
          <el-button v-if="manualResult" @click="resetManualDetection">返回图片选择</el-button>
          <el-segmented v-else v-model="sourceMode" :options="sourceOptions" />
        </div>
      </template>

      <div class="detection-workbench" :class="{ comparing: manualResult }">
        <section class="media-pane">
          <el-empty v-if="manualResult && !manualResult.inputImageUrl" description="历史原图不可用" />
          <div v-else-if="manualResult?.inputImageUrl" class="archived-input">
            <strong>历史原图</strong><el-image fit="contain" :src="manualResult.inputImageUrl" :preview-src-list="[manualResult.inputImageUrl,manualResult.resultImageUrl || ''].filter(Boolean)" preview-teleported />

          </div>
          <div v-else-if="sourceMode === 'LOCAL'" class="upload-panel" @click="triggerFileInput">
            <input ref="fileInputRef" class="file-input" type="file" accept="image/jpeg,image/png,image/webp,image/bmp" @change="onFileChange" />
            <img v-if="previewUrl" :src="previewUrl" class="preview-img" alt="待检测图片" />
            <div v-else class="upload-empty">
              <el-icon><UploadFilled /></el-icon>
              <strong>选择检测图片</strong>
              <span>支持 JPG、PNG、WEBP、BMP</span>
            </div>
          </div>

          <div v-else class="robot-source-panel">
            <div class="robot-filters">
              <el-select v-model="robotFilter.taskId" clearable placeholder="最近任务" @change="onRobotTaskChange">
                <el-option v-for="item in taskStore.tasks" :key="item.id" :label="item.name" :value="item.id" />
              </el-select>
              <el-select v-model="robotFilter.checkpointId" clearable placeholder="检查点" @change="() => loadRobotImages()">
                <el-option v-for="item in robotFilterCheckpoints" :key="item.id" :label="item.name" :value="item.id" />
              </el-select>
              <el-select v-model="robotFilter.robotId" clearable placeholder="机器人" @change="() => loadRobotImages()">
                <el-option v-for="item in robotStore.robots" :key="item.id" :label="item.name" :value="item.id" />
              </el-select>
              <el-button type="primary" plain @click="openImportDialog">导入测试图片</el-button>
            </div>
            <div v-if="selectedRobotImage" class="robot-preview">
              <img v-if="selectedRobotImage.originalAvailable" :src="selectedRobotImage.imageUrl" alt="选中的机器人巡检图片" />
              <el-empty v-else description="原始图片已按保留策略清理" :image-size="48" />
              <div>{{ selectedRobotImage.checkpointName }} · {{ fmt(selectedRobotImage.capturedAt) }}</div>
            </div>
            <div class="robot-image-list">
              <button
                v-for="item in detectionStore.images"
                :key="item.id"
                type="button"
                :class="['robot-image-item', { selected: item.id === selectedRobotImageId }]"
                @click="selectRobotImage(item)"
              >
                <img v-if="item.originalAvailable" :src="item.imageUrl" alt="机器人巡检图片缩略图" />
                <span v-else>原图已清理</span>
                <small>{{ item.checkpointName }}</small>
              </button>
            </div>
            <ListPagination :total="detectionStore.imageTotal" :page="imagePage" @change="loadImagePage" />
          </div>
        </section>

        <section v-if="!manualResult" class="config-pane">
          <div class="pane-head">
            <span class="pane-title">算法模型</span>
          </div>
          <div class="config-body">
            <el-select v-model="modelId" aria-label="算法模型" placeholder="选择算法模型" filterable
              :disabled="modelLoading" @visible-change="$event && loadModels()">
              <el-option v-for="model in algorithmModels" :key="model.id" :label="model.name" :value="model.id" />
            </el-select>
            <div v-if="activeModel" class="model-items">
              <small class="model-address">{{activeModel.fastApiUrl}}</small>
              <strong>检测项</strong>
              <el-checkbox-group v-if="enabledModelItems.length" v-model="modelItemIds" :disabled="modelLoading">
                <el-checkbox v-for="item in enabledModelItems" :key="item.itemId" :value="item.itemId">
                  {{ item.name || item.type }}
                </el-checkbox>
              </el-checkbox-group>
              <el-empty v-else description="该模型暂无已启用的检测项" :image-size="52" />
            </div>
          </div>
          <div class="action-bar">
            <el-button @click="resetManualDetection">清空</el-button>
            <el-button type="primary" :loading="modelLoading"
              :disabled="!!manualResult || !modelId || !modelItemIds.length || !hasDetectionImage" @click="submitModelDetection">
              <el-icon><Search /></el-icon>
              开始检测
            </el-button>
          </div>
        </section>

        <section class="result-pane">
          <div class="pane-head">
            <span class="pane-title">检测结果</span>
            <el-tag v-if="manualResult" :type="manualStatusTagType" effect="plain">{{ manualStatusLabel }}</el-tag>
          </div>
          <div class="result-body">
            <el-alert v-if="modelError" :title="modelError" type="error" show-icon :closable="false" />
            <el-empty v-else-if="modelLoading" description="正在等待模型返回检测结果" :image-size="64" />
            <div v-else-if="modelResult" class="result-stack">
              <el-tag v-if="modelPayload?.simulation" type="warning">模拟样图</el-tag>
              <strong v-if="typeof modelPayload?.message === 'string'">{{ modelPayload.message }}</strong>
              <strong v-if="typeof modelReading === 'number'">{{ modelReading.toFixed(2) }} {{ modelUnit }}</strong>
              <el-alert v-for="check in modelResult.checks" :key="check.name"
                :type="check.thresholdMatched ? 'error' : 'success'" :closable="false" show-icon
                :title="check.name + (check.thresholdMatched ? '：' + (check.message || '已触发阈值告警') : '：未触发阈值告警')" />
              <div v-if="modelAnnotation" class="evidence-title">算法标注 · 点击放大对比原图</div>
              <el-image v-if="modelAnnotation" :src="modelAnnotation" :preview-src-list="[modelAnnotation,activePreviewUrl].filter(Boolean)"
                alt="模型检测标注图" fit="contain" preview-teleported />
              <details :open="!modelAnnotation && typeof modelReading !== 'number'">
                <summary>接口返回数据</summary><pre class="model-response">{{ modelJson }}</pre>
              </details>
            </div>
            <div v-else-if="manualResult" class="result-stack">
              <div v-if="'runId' in manualResult">
                <router-link v-if="manualResult.taskId && can('page:tasks') && can('task:view')" :to="'/tasks/'+manualResult.taskId">查看关联任务</router-link>
                <p v-for="finding in manualResult.findings" :key="finding.itemId">{{finding.label}}</p>
                <details v-if="manualResult.rawResultJson">
                  <summary>原始算法结果</summary><pre class="model-response">{{manualResult.rawResultJson}}</pre>
                </details>
              </div>
              <div
                v-if="manualResult.status === 'RUNNING'"
                class="running-progress"
                role="status"
                aria-live="polite"
              >
                <div class="running-progress__header">
                  <strong>正在检测</strong>
                  <span>{{ manualElapsedLabel }}</span>
                </div>
                <div class="running-progress__track" aria-hidden="true">
                  <span class="running-progress__indicator" />
                </div>
                <small>结果会自动刷新</small>
              </div>
              <el-alert
                v-if="manualResult.status === 'FAILED'"
                :title="manualResult.errorMessage || '图片检测失败'"
                type="error"
                show-icon
                :closable="false"
              />
              <el-alert
                v-for="(warning, index) in manualResult.warnings"
                :key="`${index}:${warning}`"
                :title="warning"
                type="warning"
                show-icon
                :closable="false"
              />
              <div v-if="manualResult.status === 'SUCCEEDED'" class="result-alarm-summary">
                <span>本次生成 {{ manualResult.alarmCount ?? 0 }} 条告警</span>
                <el-button
                  v-if="(manualResult.alarmCount ?? 0) > 0"
                  link
                  type="primary"
                  @click="openRunAlarms(manualResult)"
                >查看告警</el-button>
              </div>
              <div v-if="manualResult.resultImageUrl" class="result-image">
                <figure>
                  <figcaption>模型标注图</figcaption>
                  <div class="result-image__canvas">
                    <el-image
                      ref="resultImageRef"
                      :src="manualResult.resultImageUrl"
                      :preview-src-list="[manualResult.resultImageUrl]"
                      fit="contain"
                      class="result-image__preview"
                      alt="合并标注结果图"
                    />
                    <el-tooltip content="放大查看" placement="top">
                      <el-button
                        class="result-image__zoom"
                        circle
                        size="small"
                        aria-label="放大查看检测结果"
                        @click="openResultImagePreview"
                      >
                        <el-icon><ZoomIn /></el-icon>
                      </el-button>
                    </el-tooltip>
                  </div>
                </figure>
              </div>
              <div v-else-if="manualResult.status === 'RUNNING'" class="result-image">
                <figure>
                  <figcaption>待检测原图</figcaption>
                  <div class="result-image__canvas">
                    <el-image
                      :src="activePreviewUrl || manualResult.inputImageUrl"
                      fit="contain"
                      class="result-image__preview"
                      alt="待检测原图"
                    />
                  </div>
                </figure>
              </div>
              <el-empty v-else-if="manualResult.status === 'SUCCEEDED'" description="未返回标注图" :image-size="56" />
              <el-table :data="manualResult.findings" size="small" border>
                <el-table-column label="检测项" min-width="120">
                  <template #default="{ row }: { row: DetectionFinding }">{{ findingItemName(row) }}</template>
                </el-table-column>
                <el-table-column label="识别结果" min-width="100" show-overflow-tooltip>
                  <template #default="{ row }: { row: DetectionFinding }">{{ row.label || '-' }}</template>
                </el-table-column>
                <el-table-column v-if="manualResult.findings.some(f => f.bbox?.length)" label="目标位置" min-width="120">
                  <template #default="{ row }: { row: DetectionFinding }">{{ bboxText(row.bbox) }}</template>
                </el-table-column>
              </el-table>
            </div>
            <el-empty v-else description="上传图片并发起检测后，在此查看标注结果" :image-size="64" />
          </div>
        </section>
      </div>
    </el-card>

    <el-collapse v-model="historyPanel" class="history-panel">
      <el-collapse-item name="history">
        <template #title>
          <span class="table-title">最近检测</span>
        </template>
        <div class="history-toolbar">
          <el-button plain size="small" @click="loadRunPage(runPage)">刷新</el-button>
        </div>
          <el-table :data="detectionStore.runs" size="small">
            <el-table-column label="来源" width="110">
              <template #default="{ row }: { row: DetectionRun }">{{ runSourceLabel(row.sourceType) }}</template>
          </el-table-column>
          <el-table-column label="任务 / 检查点" min-width="180">
            <template #default="{ row }: { row: DetectionRun }">{{ runAssociation(row) }}</template>
          </el-table-column>
          <el-table-column label="状态" width="100">
            <template #default="{ row }: { row: DetectionRun }"><el-tag v-if="needsReview(row)" type="warning">待确认</el-tag><el-tag v-else :type="statusTagType(row.status)" effect="plain">{{ statusLabel(row.status) }}</el-tag></template>
          </el-table-column>
          <el-table-column label="结果" width="90">
            <template #default="{ row }: { row: DetectionRun }">{{ row.findings.length }}</template>
          </el-table-column>
          <el-table-column label="告警" width="90">
            <template #default="{ row }: { row: DetectionRun }">
              <el-button
                v-if="row.status === 'SUCCEEDED' && row.alarmCount > 0"
                link
                type="primary"
                size="small"
                @click="openRunAlarms(row)"
              >{{ row.alarmCount }}</el-button>
              <span v-else>{{ row.status === 'SUCCEEDED' ? row.alarmCount : '-' }}</span>
            </template>
          </el-table-column>
          <el-table-column label="创建时间" width="180">
            <template #default="{ row }: { row: DetectionRun }">{{ row.createdAt ? fmt(row.createdAt) : '-' }}</template>
          </el-table-column>
          <el-table-column label="操作" width="100" class-name="actions-col" fixed="right">
            <template #default="{ row }: { row: DetectionRun }">
              <el-button link type="primary" size="small" @click="openRun(row)">查看</el-button>
            </template>
          </el-table-column>
        </el-table>
        <ListPagination :total="detectionStore.runTotal" :page="runPage" @change="loadRunPage" />
      </el-collapse-item>
    </el-collapse>

    <el-dialog v-model="importDialogVisible" title="导入机器人测试图片" width="560px">
      <el-form label-width="90px">
        <el-form-item label="任务">
          <el-select v-model="importForm.taskId" style="width: 100%" @change="onImportTaskChange">
            <el-option v-for="item in taskStore.tasks" :key="item.id" :label="item.name" :value="item.id" />
          </el-select>
        </el-form-item>
        <el-form-item label="机器人"><el-input :model-value="importRobotName" disabled /></el-form-item>
        <el-form-item label="检查点">
          <el-select v-model="importForm.checkpointId" style="width: 100%">
            <el-option v-for="item in importCheckpoints" :key="item.id" :label="item.name" :value="item.id" />
          </el-select>
        </el-form-item>
        <el-form-item label="图片"><input type="file" accept="image/jpeg,image/png,image/webp,image/bmp" @change="onImportFileChange" /></el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="importDialogVisible = false">取消</el-button>
        <el-button type="primary" :loading="importingImage" @click="importRobotImage">导入</el-button>
      </template>
    </el-dialog>

  </div>
</template>
<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted, reactive, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import { Search, UploadFilled, ZoomIn } from '@element-plus/icons-vue'
import { usePermission } from '@/composables/usePermission'
import PageHeader from '@/components/PageHeader.vue'
import ListPagination from '@/components/ListPagination.vue'
import { http } from '@/api/http'
import { resourcesApi } from '@/api/resources'
import { useDetectionStore } from '@/stores/detection'
import { useRouteStore } from '@/stores/route'
import { useRobotStore } from '@/stores/robot'
import { useTaskStore } from '@/stores/task'
import { formatDetectionElapsed } from '@/utils/detectionStrategy'
import {
  DETECTION_LABELS,
  type AlgorithmModel,
  type DetectionRun,
  type DetectionFinding,
  type ManualDetectionResponse,
  type RobotInspectionImage,
} from '@/types'

const { can } = usePermission()
const detectionStore = useDetectionStore()
const route = useRoute()
const router = useRouter()
const routeStore = useRouteStore()
const robotStore = useRobotStore()
const taskStore = useTaskStore()
const imagePage = ref(0)
const runPage = ref(0)
async function loadRunPage(page: number) {
  await detectionStore.loadRuns({ page, size: 20 })
  runPage.value = page
}
const historyPanel = ref<string[]>(['history'])
const sourceMode = ref<'LOCAL' | 'ROBOT'>('LOCAL')
const sourceOptions = [
  { label: '本地上传', value: 'LOCAL' },
  { label: '机器人图片', value: 'ROBOT' },
]

const fileInputRef = ref<HTMLInputElement>()
const selectedFile = ref<File | null>(null)
const previewUrl = ref('')
const manualResult = ref<(ManualDetectionResponse | DetectionRun) | null>(null)
const selectedRobotImageId = ref('')
const robotFilter = reactive({ taskId: '', checkpointId: '', robotId: '' })
const importDialogVisible = ref(false)
const importingImage = ref(false)
const importForm = reactive({ taskId: '', robotId: '', checkpointId: '', file: null as File | null })
interface ModelDetectionResult {
  data: Record<string, unknown> | unknown[]
  checks: Array<{ name: string; thresholdMatched: boolean; message: string }>
}
const algorithmModels = ref<AlgorithmModel[]>([])
const modelId = ref('')
const modelItemIds = ref<string[]>([])
const modelResult = ref<ModelDetectionResult>()
const modelError = ref('')
const modelLoading = ref(false)
let modelRequest = 0

const activeModel = computed(() => algorithmModels.value.find(model => model.id === modelId.value))
const enabledModelItems = computed(() => activeModel.value?.items.filter(item => item.enabled && item.itemId) ?? [])
const hasDetectionImage = computed(() => sourceMode.value === 'LOCAL' ? Boolean(selectedFile.value)
  : selectedRobotImage.value?.originalAvailable === true)
const modelPayload = computed(() =>
  modelResult.value?.data && !Array.isArray(modelResult.value.data) ? modelResult.value.data : undefined)
const modelReading = computed(() => modelPayload.value?.reading)
const modelUnit = computed(() => typeof modelPayload.value?.unit === 'string' ? modelPayload.value.unit : '')
const modelAnnotation = computed(() => typeof modelPayload.value?.annotated_jpeg_base64 === 'string'
  ? 'data:image/jpeg;base64,' + modelPayload.value.annotated_jpeg_base64 : '')
const modelJson = computed(() => JSON.stringify(modelResult.value?.data, (key, value: unknown) =>
  key === 'annotated_jpeg_base64' ? undefined : value, 2))

const resultImageRef = ref<{ showPreview?: () => void } | null>(null)
const manualRunStartedAt = ref<number | null>(null)
const elapsedNow = ref(Date.now())
let manualPollingTimer: ReturnType<typeof setInterval> | null = null
let manualElapsedTimer: ReturnType<typeof setInterval> | null = null

const selectedRobotImage = computed(() => detectionStore.images.find((item) => item.id === selectedRobotImageId.value))
const activePreviewUrl = computed(() => sourceMode.value === 'LOCAL' ? previewUrl.value : selectedRobotImage.value?.imageUrl ?? '')
const robotFilterTask = computed(() => taskStore.getTaskById(robotFilter.taskId))
const robotFilterRoute = computed(() => robotFilterTask.value ? routeStore.getRouteById(robotFilterTask.value.routeId) : undefined)
const robotFilterCheckpoints = computed(() => robotFilterRoute.value?.checkpoints ?? [])
const importTask = computed(() => taskStore.getTaskById(importForm.taskId))
const importRoute = computed(() => importTask.value ? routeStore.getRouteById(importTask.value.routeId) : undefined)
const importCheckpoints = computed(() => importRoute.value?.checkpoints ?? [])
const importRobotName = computed(() => robotStore.getRobotById(importForm.robotId)?.name ?? importForm.robotId)

const manualStatusLabel = computed(() => {
  if (!manualResult.value) return ''
  if (manualResult.value.status === 'ALARM_PENDING') return '告警处理中'
  if (needsReview(manualResult.value)) return '结果待确认'
  if (manualResult.value.status === 'RUNNING') return '检测中'
  if (manualResult.value.status === 'SUCCEEDED') return `${manualResult.value.findings.length} 个结果`
  return '检测失败'
})

const manualStatusTagType = computed(() => {
  if (!manualResult.value) return 'info'
  if (needsReview(manualResult.value)) return 'warning'
  if (manualResult.value.status === 'SUCCEEDED') return 'success'
  if (manualResult.value.status === 'FAILED') return 'danger'
  return 'warning'
})

const manualElapsedLabel = computed(() => formatDetectionElapsed(
  manualResult.value?.startedAt ?? manualRunStartedAt.value ?? undefined,
  elapsedNow.value,
))

function openResultImagePreview() {
  resultImageRef.value?.showPreview?.()
}

function resultRunId(result: ManualDetectionResponse | DetectionRun) {
  return 'runId' in result ? result.runId : result.requestId
}

function openRunAlarms(result: ManualDetectionResponse | DetectionRun) {
  void router.push({ path: '/alarms', query: { detectionRunId: resultRunId(result) } })
}

async function loadModels() {
  try {
    algorithmModels.value = await http.get<AlgorithmModel[]>('/algorithm-models')
    const availableIds = modelItemIds.value.filter(id => enabledModelItems.value.some(item => item.itemId === id))
    if (availableIds.length !== modelItemIds.value.length) modelItemIds.value = availableIds
  } catch (error) {
    ElMessage.error(error instanceof Error ? error.message : '加载算法模型失败')
  }
}

function clearModelResult() {
  modelRequest++
  modelLoading.value = false
  modelResult.value = undefined
  modelError.value = ''
}

async function submitModelDetection() {
  if (!hasDetectionImage.value || !modelId.value || !modelItemIds.value.length || modelLoading.value) return
  stopManualDetectionPolling()
  stopManualElapsedTimer()
  manualResult.value = null
  const serial = ++modelRequest
  modelLoading.value = true
  modelError.value = ''
  modelResult.value = undefined
  const id = modelId.value
  const ids = [...modelItemIds.value]
  try {
    let image: Blob | null = selectedFile.value
    if (sourceMode.value === 'ROBOT') {
      const imageUrl = selectedRobotImage.value?.imageUrl
      if (!imageUrl) throw new Error('机器人原图不可用')
      const original = await fetch(imageUrl)
      if (!original.ok) throw new Error('无法读取机器人原图')
      image = await original.blob()
    }
    if (!image?.size || !image.type.startsWith('image/')) throw new Error('请选择有效图片')
    if (image.size > 10 * 1024 * 1024) throw new Error('图片不能超过 10 MiB')
    if (serial !== modelRequest) return
    const form = new FormData()
    form.append('archive', 'true')
    form.append('image', image, selectedFile.value?.name || 'robot.' + image.type.split('/')[1])
    ids.forEach(itemId => form.append('itemIds', itemId))
    const result = await http.postForm<ModelDetectionResult>('/algorithm-models/' + encodeURIComponent(id) + '/detect', form)
    if (serial === modelRequest) modelResult.value = result
    void loadRunPage(0).catch(()=>ElMessage.warning('检测记录刷新失败'))
  } catch (error) {
    if (serial === modelRequest) modelError.value = error instanceof Error ? error.message : '图片检测失败'
  } finally {
    if (serial === modelRequest) modelLoading.value = false
  }
}

function triggerFileInput() {
  fileInputRef.value?.click()
}

function onFileChange(event: Event) {
  const input = event.target as HTMLInputElement
  const file = input.files?.[0]
  if (!file) return
  if (!['image/jpeg', 'image/png', 'image/webp', 'image/bmp'].includes(file.type)) {
    ElMessage.warning('仅支持 JPG、PNG、WEBP、BMP 图片')
    input.value = ''
    return
  }
  clearModelResult()
  selectedFile.value = file
  manualResult.value = null
  if (previewUrl.value) URL.revokeObjectURL(previewUrl.value)
  previewUrl.value = URL.createObjectURL(file)
}

function startManualDetectionPolling(requestId: string) {
  stopManualDetectionPolling()
  manualRunStartedAt.value ??= Date.now()
  elapsedNow.value = Date.now()
  if (!manualElapsedTimer) {
    manualElapsedTimer = setInterval(() => {
      elapsedNow.value = Date.now()
    }, 1000)
  }
  manualPollingTimer = setInterval(() => {
    void refreshManualDetection(requestId)
  }, 3000)
  void refreshManualDetection(requestId)
}

async function refreshManualDetection(requestId: string) {
  try {
    const result = requestId.startsWith('manual_det_')
      ? await resourcesApi.getManualLocateDetection(requestId)
      : await detectionStore.getRun(requestId)
    manualResult.value = result
    if (result.status === 'RUNNING') return
    stopManualDetectionPolling()
    stopManualElapsedTimer()
    manualRunStartedAt.value = null
    if (result.status === 'SUCCEEDED') {
      ElMessage.success('图片检测完成')
    } else {
      ElMessage.error(result.errorMessage || '图片检测失败')
    }
  } catch (error) {
    stopManualDetectionPolling()
    stopManualElapsedTimer()
    manualRunStartedAt.value = null
    ElMessage.error(error instanceof Error ? error.message : '查询检测结果失败')
  }
}

function stopManualElapsedTimer() {
  if (manualElapsedTimer) {
    clearInterval(manualElapsedTimer)
    manualElapsedTimer = null
  }
}

function stopManualDetectionPolling() {
  if (manualPollingTimer) {
    clearInterval(manualPollingTimer)
    manualPollingTimer = null
  }
}

function resetManualDetection() {
  clearModelResult()
  stopManualDetectionPolling()
  stopManualElapsedTimer()
  manualRunStartedAt.value = null
  selectedFile.value = null
  selectedRobotImageId.value = ''
  manualResult.value = null
  if (previewUrl.value) URL.revokeObjectURL(previewUrl.value)
  previewUrl.value = ''
  if (fileInputRef.value) fileInputRef.value.value = ''
}

function loadImagePage(page: number) {
  imagePage.value = page
  void loadRobotImages()
}

async function loadRobotImages() {
  await detectionStore.loadImages({
    page: imagePage.value,
    size: 12,
    taskId: robotFilter.taskId,
    checkpointId: robotFilter.checkpointId,
    robotId: robotFilter.robotId,
  })
}

function onRobotTaskChange() {
  const task = taskStore.getTaskById(robotFilter.taskId)
  robotFilter.robotId = task?.robotId ?? ''
  robotFilter.checkpointId = ''
  imagePage.value = 0
  void loadRobotImages()
}

function selectRobotImage(image: RobotInspectionImage) {
  clearModelResult()
  stopManualDetectionPolling()
  stopManualElapsedTimer()
  selectedRobotImageId.value = image.id
  manualResult.value = null
}

function openImportDialog() {
  const task = taskStore.getTaskById(robotFilter.taskId) ?? taskStore.tasks[0]
  importForm.taskId = task?.id ?? ''
  importForm.robotId = task?.robotId ?? ''
  importForm.checkpointId = importCheckpoints.value[0]?.id ?? ''
  importForm.file = null
  importDialogVisible.value = true
}

function onImportTaskChange() {
  importForm.robotId = importTask.value?.robotId ?? ''
  importForm.checkpointId = importCheckpoints.value[0]?.id ?? ''
}

function onImportFileChange(event: Event) {
  importForm.file = (event.target as HTMLInputElement).files?.[0] ?? null
}

async function importRobotImage() {
  if (!importForm.taskId || !importForm.robotId || !importForm.checkpointId || !importForm.file) {
    ElMessage.warning('请选择任务、检查点和图片')
    return
  }
  const payload = new FormData()
  payload.append('image', importForm.file)
  payload.append('taskId', importForm.taskId)
  payload.append('robotId', importForm.robotId)
  payload.append('checkpointId', importForm.checkpointId)
  payload.append('capturedAt', new Date().toISOString())
  importingImage.value = true
  try {
    const saved = await detectionStore.importImage(payload)
    robotFilter.taskId = saved.taskId
    robotFilter.robotId = saved.robotId
    robotFilter.checkpointId = saved.checkpointId
    selectedRobotImageId.value = saved.id
    importDialogVisible.value = false
    await loadRobotImages()
    await selectRobotImage(saved)
    ElMessage.success('测试图片已导入')
  } catch (error) {
    ElMessage.error(error instanceof Error ? error.message : '测试图片导入失败')
  } finally {
    importingImage.value = false
  }
}

function fmt(value: string) {
  return new Date(value).toLocaleString('zh-CN')
}

function needsReview(run: DetectionRun | ManualDetectionResponse) {
  return run.status === 'SUCCEEDED' && (run.warnings.length > 0 ||
    run.findings.some(finding => finding.rawResult?.state === 'unknown'))
}

function statusLabel(status: DetectionRun['status']) {
  if (status === 'ALARM_PENDING') return '告警处理中'
  return status === 'RUNNING' ? '检测中' : status === 'SUCCEEDED' ? '成功' : '失败'
}

function statusTagType(status: DetectionRun['status']) {
  return status === 'SUCCEEDED' ? 'success' : status === 'FAILED' ? 'danger' : 'warning'
}

function runSourceLabel(sourceType: DetectionRun['sourceType']) {
  if (sourceType === 'MODEL_TEST') return '算法测试'
  if (sourceType === 'ROBOT_IMAGE') return '机器人图片'
  if (sourceType === 'TASK_CHECKPOINT' || sourceType === 'ROUTE_SNAPSHOT') return '正式任务'
  return '本地上传'
}

function runAssociation(run: DetectionRun) {
  if (!run.taskId) return run.detections.map(d=>d.name).join('、') || '-'
  const task = taskStore.getTaskById(run.taskId)
  const taskName = task?.name ?? run.taskId
  const route = task && routeStore.getRouteById(task.routeId)
  const checkpointName = route?.checkpoints?.find(item => item.id === run.checkpointId)?.name ?? run.checkpointId ?? '-'
  return `${taskName} / ${checkpointName}`
}

async function openRun(run: DetectionRun) {
  clearModelResult()
  stopManualDetectionPolling()
  stopManualElapsedTimer()
  manualRunStartedAt.value = null
  try {
    manualResult.value = await detectionStore.getRun(run.runId)
    document.querySelector('.detection-page')?.scrollIntoView({block:'start'})
  } catch { ElMessage.error('获取检测详情失败'); return }
  if (run.status === 'RUNNING') startManualDetectionPolling(run.runId)
}

function bboxText(bbox: number[]) {
  return bbox && bbox.length ? bbox.join(', ') : '-'
}

function findingItemName(finding: DetectionFinding) {
  const item = manualResult.value?.detections?.find((candidate) => candidate.itemId === finding.itemId)
  return item?.name || DETECTION_LABELS[finding.type] || finding.label || '检测项'
}

async function openRunFromQuery() {
  const rawRunId = route.query.runId
  const runId = Array.isArray(rawRunId) ? rawRunId[0] : rawRunId
  if (!runId) return
  clearModelResult()
  stopManualDetectionPolling()
  try {
    const result = runId.startsWith('manual_det_')
      ? await resourcesApi.getManualLocateDetection(runId)
      : await detectionStore.getRun(runId)
    manualResult.value = result
    if (result.status === 'RUNNING') startManualDetectionPolling(result.requestId)
  } catch (error) {
    ElMessage.error(error instanceof Error ? error.message : '查询检测结果失败')
  }
}

onMounted(() => {
  void loadModels().then(()=>{
    const requested=route.query.modelId
    if(typeof requested==='string' && algorithmModels.value.some(m=>m.id===requested)) modelId.value=requested
  })
  void loadRunPage(0)
})

watch(() => route.query.runId, () => void openRunFromQuery(), { immediate: true })

onBeforeUnmount(() => {
  stopManualDetectionPolling()
  stopManualElapsedTimer()
  if (previewUrl.value) URL.revokeObjectURL(previewUrl.value)
})

watch(modelId, () => {
  modelItemIds.value = enabledModelItems.value.map(i=>i.itemId!)
  clearModelResult()
})
watch(modelItemIds, clearModelResult)

watch(sourceMode, (mode) => {
  resetManualDetection()
  if (mode === 'ROBOT') void loadRobotImages()
})
</script>
<style scoped src="@/assets/robot-banner.css"></style>
<style scoped>
.test-overview{display:flex;gap:40px;align-items:center;border-radius:15px;padding:22px 26px;margin:0 0 16px}
.test-overview div:first-child{flex:1}
.test-overview strong{font-size:21px}
.test-overview p{font-size:13px;color:#dcecff;margin:8px 0 0}
.test-metric{display:grid;gap:6px;border-left:1px solid #ffffff50;padding:0 32px;color:#dcecff;font-size:14px}
.test-metric b{font-size:24px;color:white}
.model-address{color:#546b86;display:block;overflow-wrap:anywhere;margin-bottom:18px}
.archived-input{display:grid;gap:14px;padding:18px;text-align:center}
.archived-input .el-image { height: clamp(280px, 45vh, 540px); width: 100%; }
@media (min-width: 1000px) {
  .detection-workbench.comparing { grid-template-columns: repeat(2, minmax(0, 1fr)); }
}
.evidence-title{font-size:13px;color:#4e6987}
.detection-page .workbench-card{border-radius:15px}
.detection-page .pane-title,.detection-page .table-title{color:#132e50}
@media(max-width:890px){.test-metric{display:none}}

.model-items { margin: 16px 0; }
.model-items .el-checkbox-group { display: grid; }
.model-response { white-space: pre-wrap; overflow-wrap: anywhere; max-height: 480px; overflow: auto; }
.detection-page {
  --panel-border: var(--pi-border-soft, #d7dde8);
  --panel-soft: #f6f8fb;
}

.workbench-card {
  border: 1px solid var(--pi-border-soft);
  border-radius: 10px;
}

.workbench-card :deep(.el-card__header) {
  padding: 12px 16px;
  border-bottom: 1px solid var(--pi-border-soft);
  background: #fafbfc;
}

.workbench-card :deep(.el-card__body) {
  padding: 16px;
}

.card-header {
  display: flex;
  flex-wrap: wrap;
  align-items: flex-start;
  justify-content: space-between;
  gap: 16px;
}

.card-header p {
  margin: 6px 0 0;
  color: var(--pi-muted);
  font-size: 13px;
}

.detection-workbench {
  display: grid;
  grid-template-columns: minmax(280px, 1fr) minmax(300px, 1fr) minmax(300px, 1fr);
  gap: 16px;
  align-items: stretch;
}

.media-pane,
.config-pane,
.result-pane {
  display: flex;
  flex-direction: column;
  min-width: 0;
  min-height: 480px;
  border: 1px solid var(--panel-border);
  border-radius: 8px;
  background: #fff;
  overflow: hidden;
}

.config-pane,
.result-pane {
  background: var(--panel-soft);
}

.pane-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  padding: 10px 14px;
  border-bottom: 1px solid var(--panel-border);
  background: #fafbfc;
  flex-shrink: 0;
}

.pane-title {
  font-size: 14px;
  font-weight: 600;
  color: var(--pi-text, #1f2a37);
}

.config-body,
.result-body {
  flex: 1;
  min-height: 0;
  padding: 12px 14px;
  overflow: auto;
}

.config-body {
  display: flex;
  flex-direction: column;
}

.action-bar {
  display: flex;
  justify-content: flex-end;
  gap: 8px;
  padding: 10px 14px;
  border-top: 1px solid var(--panel-border);
  background: #fafbfc;
  flex-shrink: 0;
}

.upload-panel {
  flex: 1;
  min-height: 0;
  border: none;
  background: var(--panel-soft);
  cursor: pointer;
  display: flex;
  align-items: center;
  justify-content: center;
  overflow: hidden;
}

.robot-source-panel {
  flex: 1;
  min-height: 0;
  min-width: 0;
  display: flex;
  flex-direction: column;
  padding: 12px;
  overflow: auto;
}

.robot-filters {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 8px;
  margin-bottom: 10px;
  flex-shrink: 0;
}

.robot-preview {
  border: 1px solid var(--panel-border);
  background: var(--panel-soft);
  margin-bottom: 10px;
  flex-shrink: 0;
}

.robot-preview img {
  display: block;
  width: 100%;
  height: 180px;
  object-fit: contain;
  background: #0f172a;
}

.robot-preview > div {
  padding: 7px 9px;
  font-size: 12px;
  color: #667085;
}

.robot-image-list {
  display: grid;
  grid-template-columns: repeat(3, minmax(0, 1fr));
  gap: 8px;
  flex-shrink: 0;
}

.robot-image-item {
  min-width: 0;
  height: 92px;
  padding: 0;
  overflow: hidden;
  border: 1px solid var(--panel-border);
  background: #f8fafc;
  cursor: pointer;
  color: #667085;
}

.robot-image-item.selected {
  border: 2px solid #2f6fed;
}

.robot-image-item img {
  display: block;
  width: 100%;
  height: 64px;
  object-fit: cover;
}

.robot-image-item small {
  display: block;
  padding: 5px;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.file-input {
  display: none;
}

.upload-empty {
  display: flex;
  flex-direction: column;
  align-items: center;
  gap: 8px;
  color: #667085;
}

.upload-empty .el-icon {
  font-size: 34px;
  color: #2f6fed;
}

.upload-empty strong {
  color: #1f2a37;
}

.preview-img {
  width: 100%;
  height: 100%;
  object-fit: contain;
  background: #0f172a;
}

.result-stack {
  display: flex;
  flex-direction: column;
  gap: 14px;
}

.result-alarm-summary {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  min-height: 32px;
  padding: 6px 10px;
  border: 1px solid #b3e19d;
  border-radius: 6px;
  background: #f0f9eb;
  color: #529b2e;
  font-size: 13px;
}

.running-progress {
  padding: 12px 14px;
  border: 1px solid #a0cfff;
  border-radius: 6px;
  background: #ecf5ff;
  color: #337ecc;
}

.running-progress__header {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 16px;
  margin-bottom: 10px;
}

.running-progress__header span,
.running-progress small {
  font-size: 12px;
}

.running-progress__track {
  height: 6px;
  overflow: hidden;
  border-radius: 999px;
  background: #d9ecff;
}

.running-progress__indicator {
  display: block;
  width: 28%;
  height: 100%;
  border-radius: inherit;
  background: #409eff;
  animation: running-progress-slide 1.5s ease-in-out infinite;
}

.running-progress small {
  display: block;
  margin-top: 8px;
  color: #606266;
}

@keyframes running-progress-slide {
  from {
    transform: translateX(-110%);
  }

  to {
    transform: translateX(360%);
  }
}

.result-image figure {
  margin: 0;
  overflow: hidden;
  border: 1px solid var(--panel-border);
  background: #f8fafc;
}

.result-image figcaption {
  display: flex;
  align-items: center;
  justify-content: space-between;
  padding: 8px 10px;
  font-size: 12px;
  color: #667085;
  border-bottom: 1px solid var(--panel-border);
}

.result-image__canvas {
  position: relative;
  width: 100%;
  aspect-ratio: 4 / 3;
  overflow: hidden;
  background: #0f172a;
}

.result-image__preview {
  display: block;
  width: 100%;
  height: 100%;
}

.result-image__preview :deep(img) {
  display: block;
  width: 100%;
  height: 100%;
  object-fit: contain;
}

.result-image__zoom {
  position: absolute;
  top: 10px;
  right: 10px;
  z-index: 1;
  border-color: rgba(255, 255, 255, 0.8);
  background: rgba(15, 23, 42, 0.7);
  color: #fff;
}

.result-image__zoom:hover,
.result-image__zoom:focus-visible {
  border-color: #fff;
  background: rgba(15, 23, 42, 0.9);
  color: #fff;
}

.history-panel {
  margin-top: 16px;
  border: 1px solid var(--pi-border-soft);
  border-radius: 10px;
  overflow: hidden;
}

.history-panel :deep(.el-collapse-item__header) {
  padding: 0 16px;
  height: 48px;
  background: #fafbfc;
  border-bottom: 1px solid var(--pi-border-soft);
}

.history-panel :deep(.el-collapse-item__wrap) {
  border: none;
}

.history-panel :deep(.el-collapse-item__content) {
  padding: 12px 16px 16px;
}

.history-toolbar {
  display: flex;
  justify-content: flex-end;
  margin-bottom: 10px;
}

@media (max-width: 1200px) {
  .detection-workbench {
    grid-template-columns: 1fr;
  }

  .media-pane,
  .config-pane,
  .result-pane {
    min-height: auto;
  }

  .upload-panel {
    min-height: 280px;
  }

  .robot-source-panel {
    min-height: 360px;
  }
}
</style>
