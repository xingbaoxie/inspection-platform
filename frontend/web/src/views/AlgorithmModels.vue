<template>
  <div>
    <AdminWorkspace
      title="算法配置"
      category="基础资源"
      icon="Cpu"
      summary="算法服务概况"
      :list-title="tab === 'models' ? '算法模型' : '检测项配置'"
      :metrics="metrics"
      :ready="ready"
    >
      <template #actions>
        <el-button icon="Refresh" :loading="checking" @click="checkAll">检查连接</el-button>
        <el-button type="primary" icon="Plus" :disabled="savingItems" @click="openModel()">新建算法模型</el-button>
      </template>
      <template #tools>
        <el-segmented
          v-model="tab"
          :options="[
            { label: '算法模型', value: 'models' },
            { label: '配置项', value: 'items' },
          ]"
        />
      </template>
      <div v-loading="loading" v-if="tab === 'models'">
        <el-table :data="models" empty-text="暂无算法模型">
          <el-table-column label="模型名称" min-width="210">
            <template #default="{ row }">
              <div class="admin-identity">
                <span class="admin-avatar">
                  <el-icon size="18"><component :is="modelIcon(row.id)" /></el-icon>
                </span>
                <div>
                  <strong>{{ row.name }}</strong>
                  <small>{{ row.items.map((i: DetectionItem) => i.name).join('、') || '尚未配置检测项' }}</small>
                </div>
              </div>
            </template>
          </el-table-column>
          <el-table-column label="接口状态" class-name="admin-state" width="136">
            <template #default="{ row }">
              <el-tooltip :content="health[row.id]?.message || '正在检查接口'" placement="top">
                <span
                  class="admin-status"
                  :class="{
                    active: health[row.id]?.reachable,
                    fault: health[row.id] && !health[row.id].reachable,
                  }"
                >
                  {{ health[row.id] ? (health[row.id].reachable ? '可达' : '连接异常') : '检查中' }}
                </span>
              </el-tooltip>
            </template>
          </el-table-column>
          <el-table-column prop="fastApiUrl" label="FastAPI 地址" min-width="252" />
          <el-table-column label="启用 / 总项" width="110">
            <template #default="{ row }">
              {{ row.items.filter((i: DetectionItem) => i.enabled).length }} / {{ row.items.length }}
            </template>
          </el-table-column>
          <el-table-column label="操作" width="250" class-name="admin-actions">
            <template #default="{ row }">
              <el-button
                link
                type="primary"
                @click="router.push({ path: '/detection', query: { modelId: row.id } })"
              >
                测试
              </el-button>
              <el-button link type="primary" :disabled="savingItems" @click="configure(row.id)">
                配置检测项
              </el-button>
              <el-button link type="primary" :disabled="savingItems" @click="openModel(row)">修改</el-button>
            </template>
          </el-table-column>
        </el-table>
        <p class="footnote">
          {{
            checkedAt ? '最近检查 ' + checkedAt + ' · ' : ''
          }}连接检查只验证接口是否可达。请使用对应场景的图片测试识别效果。
        </p>
      </div>
      <div v-else>
        <div class="toolbar">
          <el-select
            v-model="selectedId"
            placeholder="选择已保存的算法模型"
            aria-label="算法模型"
            filterable
            :disabled="savingItems"
          >
            <el-option v-for="model in models" :key="model.id" :label="model.name" :value="model.id" />
          </el-select>
        </div>
        <div v-if="selectedId" v-loading="savingItems">
          <DetectionConfig
            :key="selectedId"
            :items="items"
            model-configuration
            :persist="saveItems"
            :saving="savingItems"
          />
        </div>
        <el-empty v-else description="请先选择已保存的算法模型" />
      </div>
    </AdminWorkspace>
    <el-dialog
      class="admin-dialog"
      v-model="dialog"
      :title="editingId ? '修改算法模型' : '新建算法模型'"
      width="min(520px, 94vw)"
      :close-on-click-modal="false"
      :close-on-press-escape="!savingModel"
      :show-close="!savingModel"
    >
      <el-form label-position="top" :disabled="savingModel" @submit.prevent="saveModel">
        <el-form-item label="模型名称" required>
          <el-input v-model="form.name" maxlength="80" placeholder="输入模型名称" />
        </el-form-item>
        <el-form-item label="FastAPI URL" required>
          <el-input v-model="form.fastApiUrl" maxlength="2048" placeholder="http://服务器地址:端口/接口路径" />
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button :disabled="savingModel" @click="dialog = false">取消</el-button>
        <el-button
          type="primary"
          :loading="savingModel"
          :disabled="!form.name.trim() || !form.fastApiUrl.trim()"
          @click="saveModel"
        >
          保存
        </el-button>
      </template>
    </el-dialog>
  </div>
</template>

<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import { ElMessage } from 'element-plus'
import AdminWorkspace from '@/components/AdminWorkspace.vue'
import { useRouter } from 'vue-router'
import DetectionConfig from '@/components/DetectionConfig.vue'
import { http } from '@/api/http'
import type { AlgorithmModel, DetectionItem } from '@/types'
import { cloneDetectionItems } from '@/utils/detectionStrategy'

const endpoint = '/algorithm-models'
const tab = ref('models')
const models = ref<AlgorithmModel[]>([])
const selectedId = ref('')
const items = computed(() => models.value.find((model) => model.id === selectedId.value)?.items ?? [])
const loading = ref(false)
const savingItems = ref(false)
const editingId = ref('')
const savingModel = ref(false)
const dialog = ref(false)
const form = ref({ name: '', fastApiUrl: '' })

const router = useRouter()
const ready = ref(false)
const checking = ref(false)
const checkedAt = ref('')
const health = ref<Record<string, { reachable: boolean; message: string }>>({})
const icons: Record<string, string> = {
  algorithm_lamp: 'Sunny',
  algorithm_floor: 'Drizzling',
  algorithm_level: 'DataLine',
  algorithm_gauge: 'Odometer',
}
const modelIcon = (id: string) => icons[id] || 'Cpu'
const metrics = computed(() => [
  { icon: 'Cpu', label: '模型总数', value: models.value.length },
  {
    icon: 'Connection',
    label: '接口可达',
    value: models.value.filter((m) => health.value[m.id]?.reachable).length,
  },
  {
    icon: 'Warning',
    label: '连接异常',
    value: models.value.filter((m) => health.value[m.id]?.reachable === false).length,
  },
  {
    icon: 'CircleCheck',
    label: '已启用检测项',
    value: models.value.flatMap((m) => m.items).filter((i) => i.enabled).length,
  },
])
async function check(model: AlgorithmModel) {
  const url = model.fastApiUrl
  try {
    const result = await http.get<{ reachable: boolean; message: string }>(
      endpoint + '/' + encodeURIComponent(model.id) + '/health'
    )
    if (models.value.some((m) => m.id === model.id && m.fastApiUrl === url)) health.value[model.id] = result
  } catch {
    if (models.value.some((m) => m.id === model.id && m.fastApiUrl === url))
      health.value[model.id] = { reachable: false, message: '状态查询失败' }
  }
}
async function checkAll() {
  checking.value = true
  await Promise.all(models.value.map(check))
  checkedAt.value = new Date().toLocaleTimeString('zh-CN')
  checking.value = false
}
onMounted(async () => {
  loading.value = true
  try {
    models.value = await http.get<AlgorithmModel[]>(endpoint)
    ready.value = true
    void checkAll()
  } catch (error) {
    ElMessage.error(error instanceof Error ? error.message : '加载算法模型失败')
  } finally {
    loading.value = false
  }
})

function configure(id: string) {
  selectedId.value = id
  tab.value = 'items'
}

function openModel(model?: AlgorithmModel) {
  editingId.value = model?.id ?? ''
  form.value = { name: model?.name ?? '', fastApiUrl: model?.fastApiUrl ?? '' }
  dialog.value = true
}

async function saveModel() {
  if (savingModel.value) return
  savingModel.value = true
  try {
    if (editingId.value) {
      const saved = await http.put<AlgorithmModel>(
        `${endpoint}/${encodeURIComponent(editingId.value)}`,
        form.value
      )
      models.value = models.value.map((model) => (model.id === saved.id ? saved : model))
    } else {
      const saved = await http.post<AlgorithmModel>(endpoint, form.value)
      models.value = [saved, ...models.value]
      configure(saved.id)
    }
    void checkAll()
    dialog.value = false
    ElMessage.success('算法模型已保存')
  } catch (error) {
    ElMessage.error(error instanceof Error ? error.message : '保存算法模型失败')
  } finally {
    savingModel.value = false
  }
}

async function saveItems(nextItems: DetectionItem[]) {
  if (!selectedId.value || savingItems.value) return false
  savingItems.value = true
  try {
    const saved = await http.put<AlgorithmModel>(`${endpoint}/${encodeURIComponent(selectedId.value)}/items`, {
      items: cloneDetectionItems(nextItems),
    })
    models.value = models.value.map((model) => (model.id === saved.id ? saved : model))
    ElMessage.success('配置项已保存')
    return true
  } catch (error) {
    ElMessage.error(error instanceof Error ? error.message : '保存配置项失败')
    return false
  } finally {
    savingItems.value = false
  }
}
</script>

<style scoped>
.footnote {
  color: #536b86;
  font-size: 13px;
  margin: 16px 0 6px;
}
.fault {
  color: #ad3f24;
  background: #fff1e9;
}
@media (max-width: 1160px) {
  :deep(.admin-list .el-table__row .cell) {
    overflow-wrap: anywhere;
  }
}

.toolbar {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 12px;
  margin-bottom: 16px;
}
.toolbar .el-select {
  width: min(100%, 360px);
}
</style>
