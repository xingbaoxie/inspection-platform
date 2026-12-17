<template>
  <AdminWorkspace
    title="角色管理"
    summary="角色概况"
    list-title="角色列表"
    icon="Lock"
    :metrics="metrics"
    :ready="ready"
  >
    <template #actions><el-button icon="Plus" type="primary" @click="open()">新建角色</el-button></template>

    <template #tools>
      <el-input v-model="keyword" prefix-icon="Search" clearable placeholder="搜索角色名称或编码" />
    </template>
    <el-table :data="filtered" v-loading="loading" row-key="role.id">
      <el-table-column label="角色 / 编码" min-width="212">
        <template #default="{ row }">
          <div class="admin-identity">
            <el-icon class="admin-avatar">
              <Lock v-if="row.role.builtin" />
              <Key v-else />
            </el-icon>
            <div>
              <strong>{{ row.role.name }}</strong>
              <el-tag size="small" class="role-tag">{{ row.role.builtin ? '内置' : '自定义' }}</el-tag>
              <small>{{ row.role.code }}</small>
            </div>
          </div>
        </template>
      </el-table-column>
      <el-table-column label="说明" min-width="184">
        <template #default="{ row }">{{ row.role.description || '—' }}</template>
      </el-table-column>
      <el-table-column class-name="admin-state" label="状态" width="110">
        <template #default="{ row }">
          <span class="admin-status" :class="{ active: row.role.enabled }">
            {{ row.role.enabled ? '已启用' : '已停用' }}
          </span>
        </template>
      </el-table-column>
      <el-table-column class-name="admin-count" prop="userCount" label="用户数" width="90" />
      <el-table-column class-name="admin-actions" label="操作" width="245">
        <template #default="{ row }">
          <el-button link type="primary" @click="openGrants(row)">
            {{ row.role.code === 'ADMIN' ? '查看授权' : '配置授权' }}
          </el-button>
          <template v-if="row.role.code !== 'ADMIN'">
            <el-button link type="primary" @click="open(row)">编辑</el-button>
            <el-button link type="primary" @click="open(row, true)">复制</el-button>
            <el-button link type="danger" :disabled="row.role.builtin || row.userCount > 0" @click="remove(row)">
              删除
            </el-button>
          </template>
        </template>
      </el-table-column>
    </el-table>
  </AdminWorkspace>
  <el-dialog
    class="admin-dialog"
    v-model="editing"
    :title="editId ? '编辑角色' : copyFrom ? '复制角色' : '新建角色'"
    width="min(530px, 94vw)"
  >
    <el-form label-position="top" @submit.prevent="save">
      <el-form-item label="角色名称" required><el-input v-model.trim="form.name" maxlength="100" /></el-form-item>
      <el-form-item label="角色编码" required>
        <el-input v-model.trim="form.code" :disabled="!!editId" placeholder="例如 MAINTAINER" />
      </el-form-item>
      <el-form-item label="说明">
        <el-input v-model.trim="form.description" type="textarea" maxlength="500" />
      </el-form-item>
      <el-form-item label="启用"><el-switch v-model="form.enabled" :disabled="builtin" /></el-form-item>
      <el-alert v-if="error" :title="error" type="error" :closable="false" />
      <div class="footer">
        <el-button @click="editing = false">取消</el-button>
        <el-button type="primary" native-type="submit" :loading="saving">保存</el-button>
      </div>
    </el-form>
  </el-dialog>
  <el-dialog
    class="admin-dialog"
    v-model="grantsVisible"
    :title="`${editingRole?.role.name ?? ''}的授权`"
    width="min(850px, 94vw)"
    destroy-on-close
  >
    <el-alert v-if="readOnly" title="管理员自动拥有已登记的全部权限。" :closable="false" />
    <el-input v-model="filter" prefix-icon="Search" clearable placeholder="搜索权限名称或编码" class="search" />
    <el-scrollbar max-height="50vh">
      <el-empty v-if="!groups.length" description="没有匹配的权限" />
      <el-checkbox-group :model-value="chosen" :disabled="readOnly" @change="setChosen">
        <section v-for="group in groups" :key="group.module" class="group">
          <h4>{{ group.module }}</h4>
          <div v-for="item in group.items" :key="item.code" class="grant">
            <el-checkbox :value="item.code" :disabled="systemOnly(item.code)">{{ item.name }}</el-checkbox>
            <small>
              {{ item.kind === 'PAGE' ? '页面入口' : '操作' }} · {{ item.code
              }}{{ systemOnly(item.code) ? ' · 仅管理员' : '' }}
            </small>
            <p v-if="item.description !== item.name">{{ item.description }}</p>
          </div>
        </section>
      </el-checkbox-group>
    </el-scrollbar>
    <el-alert v-if="error" :title="error" type="error" :closable="false" />
    <template #footer>
      <el-button @click="grantsVisible = false">{{ readOnly ? '关闭' : '取消' }}</el-button>
      <el-button v-if="!readOnly" type="primary" :loading="saving" @click="saveGrants">保存授权</el-button>
    </template>
  </el-dialog>
</template>
<script setup lang="ts">
import { computed, onMounted, reactive, ref } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { rbacApi } from '@/api/rbac'
import AdminWorkspace from '@/components/AdminWorkspace.vue'
import type { PermissionEntry, RoleDetail } from '@/types/rbac'

const items = ref<RoleDetail[]>([])
const definitions = ref<PermissionEntry[]>([])
const ready = ref(false)
const loading = ref(false)
const editing = ref(false)
const grantsVisible = ref(false)
const saving = ref(false)
const error = ref('')
const editId = ref('')
const copyFrom = ref('')
const builtin = ref(false)
const form = reactive({ name: '', code: '', description: '', enabled: true })
const editingRole = ref<RoleDetail>()
const readOnly = computed(() => editingRole.value?.role.code === 'ADMIN')
const chosen = ref<string[]>([])
const filter = ref('')
const message = (e: unknown) => (e instanceof Error ? e.message : '操作失败')
const systemOnly = (code: string) => ['user:manage', 'page:users', 'page:roles', 'page:menus'].includes(code)

const groups = computed(() => {
  const groups = new Map<string, PermissionEntry[]>()
  const q = filter.value.trim().toLowerCase()
  for (const item of definitions.value) {
    if (!`${item.name} ${item.code}`.toLowerCase().includes(q)) continue
    const options = groups.get(item.module) ?? []
    options.push(item)
    groups.set(item.module, options)
  }
  return [...groups].map(([module, items]) => ({ module, items }))
})
const keyword = ref('')
const filtered = computed(() => {
  const q = keyword.value.trim().toLowerCase()
  return items.value.filter(({ role }) => [role.name, role.code].some((v) => v.toLowerCase().includes(q)))
})
const metrics = computed(() => [
  { icon: 'Key', label: '角色总数', value: items.value.length },
  { icon: 'Lock', label: '内置角色', value: items.value.filter((a) => a.role.builtin).length },
  { icon: 'EditPen', label: '自定义角色', value: items.value.filter((a) => !a.role.builtin).length },
  { icon: 'CircleCheck', label: '已启用', value: items.value.filter((a) => a.role.enabled).length },
])
async function load() {
  loading.value = true
  try {
    ;[items.value, definitions.value] = await Promise.all([rbacApi.roles(), rbacApi.permissions()])
    ready.value = true
  } catch (e) {
    ElMessage.error(message(e))
  } finally {
    loading.value = false
  }
}
function open(item?: RoleDetail, copy = false) {
  editId.value = copy ? '' : item?.role.id ?? ''
  copyFrom.value = copy ? item?.role.id ?? '' : ''
  builtin.value = Boolean(editId.value && item?.role.builtin)
  Object.assign(form, {
    name: copy ? `${item?.role.name}副本` : item?.role.name ?? '',
    code: copy ? '' : item?.role.code ?? '',
    description: item?.role.description ?? '',
    enabled: item?.role.enabled ?? true,
  })
  error.value = ''
  editing.value = true
}
function openGrants(item: RoleDetail) {
  editingRole.value = item
  chosen.value = [...item.permissions]
  filter.value = ''
  error.value = ''
  grantsVisible.value = true
}
function setChosen(values: Array<string | number | boolean>) {
  const selected = new Set(values.map(String))
  for (const code of selected) {
    definitions.value.find((item) => item.code === code)?.prerequisites.forEach((value) => selected.add(value))
  }
  chosen.value = [...selected]
}
async function save() {
  saving.value = true
  error.value = ''
  try {
    if (editId.value) await rbacApi.updateRole(editId.value, form)
    else await rbacApi.createRole({ ...form, copyFrom: copyFrom.value || undefined })
    editing.value = false
    await load()
  } catch (e) {
    error.value = message(e)
  } finally {
    saving.value = false
  }
}
async function saveGrants() {
  if (!editingRole.value) return
  saving.value = true
  error.value = ''
  try {
    const updated = await rbacApi.grants(editingRole.value.role.id, chosen.value)
    chosen.value = [...updated.permissions]
    ElMessage.success('授权已保存')
    grantsVisible.value = false
    await load()
  } catch (e) {
    error.value = message(e)
  } finally {
    saving.value = false
  }
}
async function remove(item: RoleDetail) {
  try {
    await ElMessageBox.confirm(`删除角色「${item.role.name}」？`, '删除角色')
  } catch {
    return
  }
  try {
    await rbacApi.deleteRole(item.role.id)
    await load()
  } catch (e) {
    ElMessage.error(message(e))
  }
}
onMounted(load)
</script>
<style scoped>
.search {
  margin: 10px 0 14px;
}
.group {
  line-height: 1.5;
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 12px;
  padding: 14px;
  margin: 0 8px 14px 0;
  border-radius: 12px;
  border: 1px solid #dfebfa;
}
.group h4 {
  grid-column: 1/-1;
  margin: 0;
  background: #eef5ff;
  color: #173f70;
  padding: 8px 12px;
  border-radius: 7px;
  font-size: 15px;
}
.grant {
  overflow-wrap: anywhere;
  font-size: 14px;
}
.grant small,
.grant p {
  margin: 0 0 2px 22px;
  font-size: 12px;
  color: #536c88;
}
.grant :deep(.el-checkbox__label) {
  white-space: normal;
  line-height: 1.45;
}
.grant :deep(.is-disabled .el-checkbox__label) {
  color: #55677e;
}
.grant :deep(.el-checkbox) {
  height: auto;
  min-height: 30px;
}
@media (max-width: 640px) {
  .group {
    grid-template-columns: minmax(0, 1fr);
  }
}
</style>
