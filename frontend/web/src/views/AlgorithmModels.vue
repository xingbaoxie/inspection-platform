<template>
  <div>
    <PageHeader title="算法配置" :breadcrumbs="[{ label: '基础资源' }, { label: '算法配置' }]" />
    <el-card shadow="never" v-loading="loading">
      <el-tabs v-model="tab">
        <el-tab-pane label="算法模型" name="models">
          <div class="toolbar">
            <el-button type="primary" :disabled="savingItems" @click="openModel()">新建算法模型</el-button>
          </div>
          <el-table :data="models" empty-text="暂无算法模型">
            <el-table-column prop="name" label="模型名称" min-width="180" />
            <el-table-column prop="fastApiUrl" label="FastAPI URL" min-width="260" show-overflow-tooltip />
            <el-table-column label="配置项" width="100">
              <template #default="{ row }">{{ row.items.length }} 项</template>
            </el-table-column>
            <el-table-column label="操作" width="190">
              <template #default="{ row }">
                <el-button link type="primary" :disabled="savingItems" @click="openModel(row)">修改</el-button>
                <el-button link type="primary" :disabled="savingItems" @click="configure(row.id)">配置检测项</el-button>
              </template>
            </el-table-column>
          </el-table>
        </el-tab-pane>
        <el-tab-pane label="配置项" name="items">
          <div class="toolbar">
            <el-select v-model="selectedId" placeholder="选择已保存的算法模型" aria-label="算法模型"
              filterable :disabled="savingItems">
              <el-option v-for="model in models" :key="model.id" :label="model.name" :value="model.id" />
            </el-select>
          </div>
          <div v-if="selectedId" v-loading="savingItems">
            <DetectionConfig :key="selectedId" :items="items" model-configuration :persist="saveItems" :saving="savingItems" />
          </div>
          <el-empty v-else description="请先选择已保存的算法模型" />
        </el-tab-pane>
      </el-tabs>
    </el-card>
    <el-dialog v-model="dialog" :title="editingId ? '修改算法模型' : '新建算法模型'" width="min(520px, 94vw)"
      :close-on-click-modal="false" :close-on-press-escape="!savingModel" :show-close="!savingModel">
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
        <el-button type="primary" :loading="savingModel" :disabled="!form.name.trim() || !form.fastApiUrl.trim()"
          @click="saveModel">保存</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import { ElMessage } from 'element-plus'
import PageHeader from '@/components/PageHeader.vue'
import DetectionConfig from '@/components/DetectionConfig.vue'
import { http } from '@/api/http'
import type { AlgorithmModel, DetectionItem } from '@/types'
import { cloneDetectionItems } from '@/utils/detectionStrategy'

const endpoint = '/algorithm-models'
const tab = ref('models')
const models = ref<AlgorithmModel[]>([])
const selectedId = ref('')
const items = computed(() => models.value.find(model => model.id === selectedId.value)?.items ?? [])
const loading = ref(false)
const savingItems = ref(false)
const editingId = ref('')
const savingModel = ref(false)
const dialog = ref(false)
const form = ref({ name: '', fastApiUrl: '' })

onMounted(async () => {
  loading.value = true
  try {
    models.value = await http.get<AlgorithmModel[]>(endpoint)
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
      const saved = await http.put<AlgorithmModel>(`${endpoint}/${encodeURIComponent(editingId.value)}`, form.value)
      models.value = models.value.map(model => model.id === saved.id ? saved : model)
    } else {
      const saved = await http.post<AlgorithmModel>(endpoint, form.value)
      models.value = [saved, ...models.value]
      configure(saved.id)
    }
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
    models.value = models.value.map(model => model.id === saved.id ? saved : model)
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
.toolbar { display: flex; flex-wrap: wrap; align-items: center; gap: 12px; margin-bottom: 16px; }
.toolbar .el-select { width: min(100%, 360px); }
</style>
