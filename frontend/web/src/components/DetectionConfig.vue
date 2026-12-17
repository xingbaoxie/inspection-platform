<template>
  <div class="detection-config">
    <div class="config-toolbar">
      <span>检测项</span>
      <el-button type="primary" plain size="small" :disabled="saving" @click="openAdd">
        <el-icon><Plus /></el-icon>
        添加检测项
      </el-button>
    </div>
    <el-alert
      v-if="!modelConfiguration" class="confidence-notice"
      title="告警规则只决定模型命中后是否创建告警，不使用未校准的置信度。"
      type="info"
      :closable="false"
      show-icon
    />
    <el-table :data="items" size="small" border class="config-table">
      <el-table-column label="检测项" min-width="120">
        <template #default="{ row }: { row: DetectionItem }">
          {{ row.name || DETECTION_LABELS[row.type] || row.type }}
        </template>
      </el-table-column>
      <el-table-column label="启用" width="70" align="center">
        <template #default="{ row, $index }: { row: DetectionItem; $index: number }">
          <el-switch :model-value="row.enabled" size="small" :disabled="saving" @change="setEnabled($index, $event === true)" />
        </template>
      </el-table-column>
      <el-table-column v-if="!modelConfiguration" label="告警规则" :min-width="modelConfiguration ? 180 : 150" align="center">
        <template #default="{ row }: { row: DetectionItem }">
          <el-select v-model="row.alarmMode" size="small" @change="emitChange">
            <el-option v-for="option in alarmModeOptions" :key="option.value" :label="option.label" :value="option.value" />
          </el-select>
        </template>
      </el-table-column>
      <el-table-column v-if="!modelConfiguration" label="框上目标名称" min-width="130">
        <template #default="{ row }: { row: DetectionItem }">
          <el-input
            v-model="row.displayLabel"
            size="small"
            placeholder="例如：压力表"
            @change="emitChange"
          />
        </template>
      </el-table-column>
      <el-table-column v-if="!modelConfiguration" label="Prompt" min-width="140" show-overflow-tooltip>
        <template #default="{ row }: { row: DetectionItem }">{{ row.prompt || '-' }}</template>
      </el-table-column>
      <el-table-column label="操作" :width="modelConfiguration ? 150 : 92" fixed="right">
        <template #default="{ row, $index }: { row: DetectionItem; $index: number }">
          <el-button v-if="modelConfiguration" link type="primary" size="small" @click="viewedItem = row">查看</el-button>
          <el-button link type="primary" size="small" :disabled="saving" @click="openEdit(row, $index)">{{ modelConfiguration ? '修改' : '编辑' }}</el-button>
          <el-button link type="danger" size="small" :disabled="saving" @click="removeItem($index)">删除</el-button>
        </template>
      </el-table-column>
    </el-table>

    <el-dialog v-model="dialogVisible" :title="editingIndex === null ? '添加检测项' : '编辑检测项'" width="520px"
      :show-close="!saving" :close-on-press-escape="!saving" :close-on-click-modal="!saving" append-to-body>
      <el-form label-width="100px" :disabled="saving">
        <el-form-item label="检测类型" required>
          <el-select v-model="draft.type" style="width: 100%">
            <el-option v-for="option in DETECTION_TYPE_OPTIONS" :key="option.value" :label="option.label" :value="option.value" />
          </el-select>
        </el-form-item>
        <el-form-item label="检测项名称" required>
          <el-input v-model="draft.name" placeholder="例如：人员检测" maxlength="60" />
        </el-form-item>
        <el-form-item v-if="!modelConfiguration" label="框上名称" required>
          <el-input v-model="draft.displayLabel" placeholder="例如：人员" maxlength="40" />
        </el-form-item>
        <el-form-item v-if="!modelConfiguration" label="Prompt" required>
          <el-input
            v-model="draft.prompt"
            type="textarea"
            :rows="4"
            maxlength="500"
            show-word-limit
            placeholder="例如：定位图像中所有清晰可见的人员"
          />
        </el-form-item>
        <el-form-item label="启用"><el-switch v-model="draft.enabled" /></el-form-item>
        <el-form-item v-if="!modelConfiguration" label="告警规则">
          <el-select v-model="rule" style="width: 100%">
            <el-option v-for="option in alarmModeOptions" :key="option.value" :label="option.label" :value="option.value" />
          </el-select>
        </el-form-item>
        <el-form-item v-if="!modelConfiguration" label="告警级别">
          <el-select v-model="draft.alarmSeverity" :disabled="rule === 'OFF'">
            <el-option
              v-for="option in alarmSeverityOptions"
              :key="option.value"
              :label="option.label"
              :value="option.value"
            />
          </el-select>
        </el-form-item>
        <el-form-item v-if="!modelConfiguration" label="告警消息">
          <el-input
            v-model="draft.alarmMessage"
            type="textarea"
            :rows="2"
            maxlength="200"
            show-word-limit
            :disabled="rule === 'OFF'"
            placeholder="可选，留空时使用检测项默认描述"
          />
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button :disabled="saving" @click="dialogVisible = false">取消</el-button>
        <el-button type="primary" :loading="saving" @click="saveItem">{{ modelConfiguration ? '保存' : '确定' }}</el-button>
      </template>
    </el-dialog>
    <el-dialog :model-value="Boolean(viewedItem)" title="查看检测项" width="520px" append-to-body
      @update:model-value="viewedItem = null">
      <el-descriptions v-if="viewedItem" :column="1" border>
        <el-descriptions-item label="检测项名称">{{ viewedItem.name || viewedItem.type }}</el-descriptions-item>
        <el-descriptions-item label="检测类型">{{ DETECTION_LABELS[viewedItem.type] || viewedItem.type }}</el-descriptions-item>
        <el-descriptions-item label="启用">{{ viewedItem.enabled ? '已启用' : '已停用' }}</el-descriptions-item>
      </el-descriptions>
      <template #footer><el-button @click="viewedItem = null">关闭</el-button></template>
    </el-dialog>
  </div>
</template>

<script setup lang="ts">
import { reactive, ref } from 'vue'
import { ElMessage } from 'element-plus'
import { Plus } from '@element-plus/icons-vue'
import type { AlarmMode, AlarmSeverity, DetectionItem } from '@/types'
import { ALARM_SEVERITY_LABELS, DETECTION_LABELS, DETECTION_TYPE_OPTIONS } from '@/types'
import { uid } from '@/utils/storage'

const props = defineProps<{
  items: DetectionItem[]
  modelConfiguration?: boolean
  saving?: boolean
  persist?: (items: DetectionItem[]) => Promise<boolean>
}>()
const emit = defineEmits<{ change: [DetectionItem[]] }>()
const alarmSeverityOptions = (Object.entries(ALARM_SEVERITY_LABELS) as [AlarmSeverity, string][])
  .map(([value, label]) => ({ value, label }))
const alarmModeOptions: Array<{ value: AlarmMode; label: string }> = [
  { value: 'OFF', label: '不告警' },
  { value: 'ON_FINDING', label: '检测到目标时告警' },
]
const dialogVisible = ref(false)
const viewedItem = ref<DetectionItem | null>(null)
const editingIndex = ref<number | null>(null)
const draft = reactive<DetectionItem>(emptyItem())
const rule = ref<AlarmMode>('OFF')



function emptyItem(): DetectionItem {
  return {
    itemId: uid('det'),
    type: 'CUSTOM',
    name: '',
    enabled: true,
    displayLabel: '',
    prompt: '',
    threshold: 0.75,
    alarmMode: 'OFF',
    alarmSeverity: 'MEDIUM',
    alarmMessage: '',
  }
}

function assignDraft(item: DetectionItem) {
  Object.assign(draft, item, {
    alarmMode: item.alarmMode
      ?? (item.alarmEnabled === true && item.alarmOnFinding === true ? 'ON_FINDING' : 'OFF'),
    alarmSeverity: item.alarmSeverity ?? 'MEDIUM',
    alarmMessage: item.alarmMessage ?? '',
  })
  rule.value = props.modelConfiguration ? 'OFF' : draft.alarmMode ?? 'OFF'
}

function openAdd() {
  editingIndex.value = null
  assignDraft(emptyItem())
  dialogVisible.value = true
}

function openEdit(item: DetectionItem, index: number) {
  editingIndex.value = index
  assignDraft({ ...item })
  dialogVisible.value = true
}

async function saveItem() {
  if (props.saving) return
  const name = draft.name?.trim()
  if (!draft.type || !name || (!props.modelConfiguration && (!draft.displayLabel.trim() || !draft.prompt?.trim()))) {
    ElMessage.warning(props.modelConfiguration ? '请填写检测项名称' : '请填写检测项名称、框上名称和 Prompt')
    return
  }
  if (!alarmSeverityOptions.some((option) => option.value === draft.alarmSeverity)) {
    ElMessage.warning('请选择有效的告警级别')
    return
  }
  const items = props.items.map((item) => ({ ...item }))
  const saved: DetectionItem = {
    ...draft, name, displayLabel: draft.displayLabel.trim() || name, prompt: draft.prompt?.trim() || name,
    alarmMode: rule.value,
  }
  delete saved.readingCondition
  delete saved.alarmEnabled
  delete saved.alarmOnFinding
  if (editingIndex.value === null) items.push(saved)
  else items[editingIndex.value] = saved
  if (await applyItems(items)) dialogVisible.value = false
}

function removeItem(index: number) {
  void applyItems(props.items.filter((_, itemIndex) => itemIndex !== index))
}

function setEnabled(index: number, enabled: boolean) {
  void applyItems(props.items.map((item, itemIndex) => itemIndex === index ? { ...item, enabled } : item))
}

async function applyItems(items: DetectionItem[]) {
  if (props.saving) return false
  if (props.persist) return props.persist(items)
  emit('change', items)
  return true
}

function emitChange() {
  emit('change', [...props.items])
}
</script>

<style scoped>
.detection-config {
  display: flex;
  flex-direction: column;
  flex: 1;
  min-height: 0;
}

.confidence-notice {
  margin-bottom: 10px;
  flex-shrink: 0;
}

.config-toolbar {
  display: flex;
  align-items: center;
  justify-content: space-between;
  margin-bottom: 10px;
  color: #303133;
  font-size: 13px;
  font-weight: 600;
}

.config-table {
  flex: 1;
}
</style>
