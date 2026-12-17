<template>
  <AdminWorkspace
    title="菜单管理"
    summary="菜单概况"
    list-title="菜单列表"
    icon="Menu"
    :metrics="metrics"
    :ready="ready"
  >
    <template #actions>
      <el-button icon="FolderAdd" @click="open(undefined, false)">新建分组</el-button>
      <el-button icon="Plus" type="primary" @click="open(undefined, true)">添加页面</el-button>
    </template>

    <template #tools>
      <el-button :icon="expanded ? 'Fold' : 'Expand'" @click="expanded = !expanded">
        {{ expanded ? '全部收起' : '全部展开' }}
      </el-button>
    </template>
    <el-table
      :key="String(expanded)"
      :row-class-name="rowClass"
      :data="tree"
      row-key="id"
      :default-expand-all="expanded"
      v-loading="loading"
    >
      <el-table-column label="菜单名称" min-width="215">
        <template #default="{ row }">
          <el-icon class="menu-symbol">
            <component :is="row.parentId ? (icons.includes(row.icon) ? row.icon : 'Document') : 'FolderOpened'" />
          </el-icon>
          <b>{{ row.name }}</b>
          <el-icon v-if="row.protectedEntry" title="系统保护" class="protected"><Lock /></el-icon>
        </template>
      </el-table-column>
      <el-table-column label="关联页面 / 入口权限" min-width="225">
        <template #default="{ row }">
          <div v-if="row.path">
            {{ row.path }}
            <small>{{ row.permission }}</small>
          </div>
          <small v-else>{{ row.children.length }} 个页面</small>
        </template>
      </el-table-column>
      <el-table-column class-name="admin-state" label="显示状态" width="115">
        <template #default="{ row }">
          <span class="admin-status" :class="{ active: row.visible }">{{ row.visible ? '显示' : '隐藏' }}</span>
        </template>
      </el-table-column>
      <el-table-column class-name="admin-order" label="排序" width="100">
        <template #default="{ row }">
          <el-button link aria-label="上移" :disabled="!canMove(row, -1) || saving" @click="move(row, -1)">
            <el-icon><Top /></el-icon>
          </el-button>
          <el-button link aria-label="下移" :disabled="!canMove(row, 1) || saving" @click="move(row, 1)">
            <el-icon><Bottom /></el-icon>
          </el-button>
        </template>
      </el-table-column>
      <el-table-column class-name="admin-actions" label="操作" width="140">
        <template #default="{ row }">
          <el-button link type="primary" @click="open(row)">编辑</el-button>
          <el-button
            link
            type="danger"
            :disabled="row.protectedEntry || !!row.children?.length"
            @click="remove(row)"
          >
            删除
          </el-button>
        </template>
      </el-table-column>
    </el-table>
  </AdminWorkspace>
  <el-dialog
    class="admin-dialog"
    v-model="editing"
    :title="editId ? '编辑菜单' : isPage ? '添加页面' : '新建分组'"
    width="min(530px, 94vw)"
  >
    <el-form label-position="top" @submit.prevent="save">
      <el-form-item label="名称" required><el-input v-model.trim="form.name" maxlength="100" /></el-form-item>
      <template v-if="isPage">
        <el-form-item label="菜单分组" required>
          <el-select v-model="form.parentId" :disabled="protectedEntry">
            <el-option v-for="group in tree" :key="group.id" :label="group.name" :value="group.id" />
          </el-select>
        </el-form-item>
        <el-form-item label="关联页面" required>
          <el-select v-model="form.routeKey" :disabled="protectedEntry">
            <el-option v-for="route in availableRoutes" :key="route.key" :label="route.name" :value="route.key" />
          </el-select>
          <small v-if="selectedRoute">
            入口权限 {{ selectedRoute.permission.toLowerCase().replace('page_', 'page:').replace(/_/g, '-') }}
          </small>
        </el-form-item>
        <el-form-item label="图标">
          <el-select v-model="form.icon">
            <el-option v-for="icon in icons" :key="icon" :label="icon" :value="icon">
              <el-icon><component :is="icon" /></el-icon>
              {{ icon }}
            </el-option>
          </el-select>
        </el-form-item>
      </template>
      <el-form-item label="显示"><el-switch v-model="form.visible" :disabled="protectedEntry" /></el-form-item>
      <el-alert v-if="error" :title="error" type="error" :closable="false" />
      <div class="footer">
        <el-button @click="editing = false">取消</el-button>
        <el-button type="primary" native-type="submit" :loading="saving">保存</el-button>
      </div>
    </el-form>
  </el-dialog>
</template>
<script setup lang="ts">
import { computed, onMounted, reactive, ref } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { rbacApi, type MenuEdit, type RegisteredRoute } from '@/api/rbac'
import AdminWorkspace from '@/components/AdminWorkspace.vue'
import { useAuthStore } from '@/stores/auth'
import type { MenuEntry } from '@/types/rbac'
const auth = useAuthStore()
const entries = ref<MenuEntry[]>([])
const routes = ref<RegisteredRoute[]>([])
const icons = [
  'Menu',
  'Odometer',
  'Monitor',
  'Bell',
  'Tickets',
  'Connection',
  'Message',
  'Aim',
  'VideoPlay',
  'MapLocation',
  'Cpu',
  'View',
  'Document',
  'DataAnalysis',
  'User',
  'UserFilled',
  'Lock',
]
const ready = ref(false)
const loading = ref(false)
const editing = ref(false)
const saving = ref(false)
const error = ref('')
const editId = ref('')
const isPage = ref(false)
const protectedEntry = ref(false)
const form = reactive<MenuEdit>({
  name: '',
  routeKey: null,
  parentId: null,
  icon: null,
  visible: true,
  sortOrder: 0,
})
const message = (e: unknown) => (e instanceof Error ? e.message : '操作失败')
const tree = computed(() =>
  entries.value
    .filter((i) => !i.parentId)
    .map((group) => ({
      ...group,
      children: entries.value.filter((i) => i.parentId === group.id),
    }))
)
const availableRoutes = computed(() =>
  routes.value.filter((r) => !entries.value.some((i) => i.routeKey === r.key && i.id !== editId.value))
)
const selectedRoute = computed(() => routes.value.find((route) => route.key === form.routeKey))
const pages = computed(() => entries.value.filter((e) => e.routeKey))
const metrics = computed(() => [
  { icon: 'Folder', label: '菜单分组', value: tree.value.length },
  { icon: 'Document', label: '页面入口', value: pages.value.length },
  { icon: 'View', label: '显示页面', value: pages.value.filter((e) => e.visible).length },
  { icon: 'Hide', label: '隐藏页面', value: pages.value.filter((e) => !e.visible).length },
])
const expanded = ref(true)
const rowClass = ({ row }: { row: MenuEntry }) => (row.parentId ? '' : 'menu-section')

async function load() {
  loading.value = true
  try {
    ;[entries.value, routes.value] = await Promise.all([rbacApi.menus(), rbacApi.routes()])
    ready.value = true
  } catch (e) {
    ElMessage.error(message(e))
  } finally {
    loading.value = false
  }
}
function open(row?: MenuEntry, page = false) {
  editId.value = row?.id ?? ''
  isPage.value = row ? !!row.routeKey : page
  protectedEntry.value = !!row?.protectedEntry
  Object.assign(form, {
    name: row?.name ?? '',
    routeKey: row?.routeKey ?? null,
    parentId: row?.parentId ?? (page ? tree.value[0]?.id ?? null : null),
    icon: row?.icon ?? (page ? 'Menu' : null),
    sortOrder: row?.sortOrder ?? Math.max(0, ...entries.value.map((item) => item.sortOrder)) + 1,
    visible: row?.visible ?? true,
  })
  error.value = ''
  editing.value = true
}
async function save() {
  saving.value = true
  error.value = ''
  try {
    if (isPage.value && !form.routeKey) throw new Error('请选择关联页面')
    if (editId.value) await rbacApi.updateMenu(editId.value, form)
    else await rbacApi.createMenu(form)
    editing.value = false
    await Promise.all([load(), auth.refreshMe()])
  } catch (e) {
    error.value = message(e)
  } finally {
    saving.value = false
  }
}
function siblings(row: MenuEntry) {
  return entries.value.filter((i) => i.parentId === row.parentId)
}
function canMove(row: MenuEntry, delta: number) {
  const group = siblings(row)
  const to = group.findIndex((i) => i.id === row.id) + delta
  return to >= 0 && to < group.length
}
async function move(row: MenuEntry, delta: number) {
  if (!canMove(row, delta)) return
  const group = siblings(row)
  const index = group.findIndex((i) => i.id === row.id)
  group.splice(index + delta, 0, ...group.splice(index, 1))
  saving.value = true
  try {
    entries.value = await rbacApi.order(group.map(({ id, parentId }, sortOrder) => ({ id, parentId, sortOrder })))
    await auth.refreshMe()
  } catch (e) {
    ElMessage.error(message(e))
  } finally {
    saving.value = false
  }
}
async function remove(row: MenuEntry) {
  try {
    await ElMessageBox.confirm(`删除菜单「${row.name}」？`, '删除菜单')
  } catch {
    return
  }
  try {
    await rbacApi.deleteMenu(row.id)
    await Promise.all([load(), auth.refreshMe()])
  } catch (e) {
    ElMessage.error(message(e))
  }
}
onMounted(load)
</script>
<style scoped>
.menu-symbol,
.protected {
  vertical-align: middle;
  color: #597696;
  font-size: 17px;
  margin-right: 9px;
}
.protected {
  font-size: 14px;
  margin-left: 6px;
}
:deep(.menu-section) {
  --el-table-tr-bg-color: #f2f7fe;
}
:deep(.menu-section .menu-symbol) {
  color: #1765d4;
}
:deep(.menu-section td.el-table__cell) {
  height: 48px;
}
</style>
