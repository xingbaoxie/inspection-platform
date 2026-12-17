<template>
  <AdminWorkspace
    title="用户管理"
    summary="账号概况"
    list-title="账号列表"
    icon="User"
    :metrics="metrics"
    :ready="ready"
  >
    <template #actions>
      <el-button icon="Plus" type="primary" @click="open('create')">新建账号</el-button>
    </template>

    <template #tools>
      <el-input v-model="keyword" prefix-icon="Search" placeholder="搜索账号或姓名" clearable />
      <el-select v-model="roleFilter" placeholder="全部角色" clearable>
        <el-option v-for="item in roles" :key="item.id" :label="item.name" :value="item.id" />
      </el-select>
      <el-select v-model="statusFilter" placeholder="全部状态" clearable>
        <el-option label="启用" value="enabled" />
        <el-option label="停用" value="disabled" />
      </el-select>
    </template>
    <el-table :data="filtered" v-loading="loading" row-key="user.id">
      <el-table-column label="用户 / 账号" min-width="182">
        <template #default="{ row }">
          <div class="admin-identity">
            <span class="admin-avatar" aria-hidden="true">
              {{ (row.user.displayName || row.user.username).slice(0, 1) }}
            </span>
            <div>
              <strong>{{ row.user.displayName || row.user.username }}</strong>
              <small>{{ row.user.username }}</small>
            </div>
          </div>
        </template>
      </el-table-column>
      <el-table-column label="手机号" min-width="136">
        <template #default="{ row }">{{ row.user.phone || '—' }}</template>
      </el-table-column>
      <el-table-column label="角色" min-width="140">
        <template #default="{ row }">
          <el-tag
            v-for="role in row.roles"
            :key="role.id"
            :type="role.enabled ? 'primary' : 'info'"
            class="role-tag"
          >
            {{ role.name }}{{ role.enabled ? '' : '（已停用）' }}
          </el-tag>
          <span v-if="!row.roles.length">未分配</span>
        </template>
      </el-table-column>
      <el-table-column class-name="admin-state" label="状态" width="100">
        <template #default="{ row }">
          <span class="admin-status" :class="{ active: row.user.enabled }">
            {{ row.user.enabled ? '已启用' : '已停用' }}
          </span>
        </template>
      </el-table-column>
      <el-table-column class-name="admin-actions" label="操作" width="340">
        <template #default="{ row }">
          <el-button link type="primary" @click="open('edit', row)">编辑</el-button>
          <el-button link type="primary" @click="open('roles', row)">分配角色</el-button>
          <el-button link type="primary" @click="showAccess(row)">生效权限</el-button>
          <el-button link type="primary" @click="open('reset', row)">重置密码</el-button>
          <el-button
            link
            :disabled="row.user.id === auth.user?.id"
            :type="row.user.enabled ? 'danger' : 'primary'"
            @click="toggle(row)"
          >
            {{ row.user.enabled ? '停用' : '启用' }}
          </el-button>
        </template>
      </el-table-column>
    </el-table>
  </AdminWorkspace>
  <el-dialog
    class="admin-dialog"
    v-model="editing"
    :title="titles[mode]"
    width="min(520px, 94vw)"
    destroy-on-close
  >
    <el-alert
      v-if="selected"
      type="info"
      :closable="false"
      :title="selected.user.displayName + ' · ' + selected.user.username"
      class="account-info"
    />
    <el-form label-position="top" @submit.prevent="save">
      <el-form-item v-if="mode === 'create'" label="账号" required>
        <el-input v-model.trim="form.username" maxlength="20" />
      </el-form-item>
      <template v-if="mode === 'create' || mode === 'edit'">
        <el-form-item label="姓名" required>
          <el-input v-model.trim="form.displayName" maxlength="100" />
        </el-form-item>
        <el-form-item label="手机号"><el-input v-model.trim="form.phone" maxlength="32" /></el-form-item>
      </template>
      <el-form-item v-if="mode === 'create' || mode === 'reset'" label="密码" required>
        <el-input
          v-model="form.password"
          type="password"
          show-password
          autocomplete="new-password"
          placeholder="至少 8 位，包含字母和数字"
        />
      </el-form-item>
      <el-form-item v-if="mode === 'create' || mode === 'roles'" label="角色">
        <el-select v-model="form.roleIds" multiple filterable placeholder="选择角色">
          <el-option
            v-for="role in roles"
            :key="role.id"
            :label="role.name"
            :value="role.id"
            :disabled="
              (!role.enabled && !selected?.roles.some((item) => item.id === role.id)) ||
              (selected?.user.id === auth.user?.id && role.code === 'ADMIN')
            "
          />
        </el-select>
      </el-form-item>
      <el-form-item v-if="mode === 'reset'">
        <el-alert type="warning" :closable="false" title="保存后，该账号的现有会话会失效。" />
      </el-form-item>
      <el-alert v-if="error" :title="error" type="error" :closable="false" />
      <div class="footer">
        <el-button @click="editing = false">取消</el-button>
        <el-button type="primary" native-type="submit" :loading="saving">保存</el-button>
      </div>
    </el-form>
  </el-dialog>
  <el-dialog
    class="admin-dialog"
    v-model="accessVisible"
    :title="accessTitle"
    width="min(650px, 94vw)"
    destroy-on-close
  >
    <el-table :data="accessRows" empty-text="暂无生效权限" max-height="450">
      <el-table-column prop="code" label="权限码" min-width="190" />
      <el-table-column prop="name" label="权限名称" min-width="160" />
      <el-table-column prop="source" label="来源角色" min-width="150" />
    </el-table>
  </el-dialog>
</template>

<script setup lang="ts">
import { computed, onMounted, reactive, ref } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import AdminWorkspace from '@/components/AdminWorkspace.vue'
import { rbacApi, type UserAccount } from '@/api/rbac'
import type { AccessDetail, Role } from '@/types/rbac'
import { useAuthStore } from '@/stores/auth'

const auth = useAuthStore()
const accounts = ref<UserAccount[]>([])
const roles = ref<Role[]>([])
const keyword = ref('')
const roleFilter = ref('')
const statusFilter = ref('')
const ready = ref(false)
const loading = ref(false)
const editing = ref(false)
const saving = ref(false)
const error = ref('')
const mode = ref<'create' | 'edit' | 'roles' | 'reset'>('create')
const titles = { create: '新建账号', edit: '编辑账号', roles: '分配角色', reset: '重置密码' }
const selected = ref<UserAccount>()
const form = reactive({ username: '', displayName: '', phone: '', password: '', roleIds: [] as string[] })
const accessVisible = ref(false)
const accessTitle = ref('')
const access = ref<AccessDetail>()
const permissionNames = ref<Record<string, string>>({})
const message = (e: unknown) => (e instanceof Error ? e.message : '操作失败')
const filtered = computed(() => {
  const q = keyword.value.trim().toLowerCase()
  return accounts.value.filter(
    ({ user, roles }) =>
      (!q || `${user.username} ${user.displayName}`.toLowerCase().includes(q)) &&
      (!roleFilter.value || roles.some((role) => role.id === roleFilter.value)) &&
      (!statusFilter.value || Boolean(user.enabled) === (statusFilter.value === 'enabled'))
  )
})
const accessRows = computed(
  () =>
    access.value?.permissions.map((code) => ({
      code,
      name: permissionNames.value[code] || code,
      source: access.value?.sources[code]?.join('、'),
    })) ?? []
)

const metrics = computed(() => [
  { icon: 'User', label: '账号总数', value: accounts.value.length },
  { icon: 'CircleCheck', label: '已启用', value: accounts.value.filter((a) => a.user.enabled).length },
  { icon: 'CircleClose', label: '已停用', value: accounts.value.filter((a) => !a.user.enabled).length },
  { icon: 'Key', label: '未分配角色', value: accounts.value.filter((a) => !a.roles.length).length },
])
async function load() {
  loading.value = true
  try {
    const [users, items] = await Promise.all([rbacApi.users(), rbacApi.roles()])
    accounts.value = users
    roles.value = items.map((item) => item.role)
    ready.value = true
  } catch (e) {
    ElMessage.error(message(e))
  } finally {
    loading.value = false
  }
}
function open(next: typeof mode.value, row?: UserAccount) {
  mode.value = next
  selected.value = row
  Object.assign(form, {
    username: row?.user.username ?? '',
    displayName: row?.user.displayName ?? '',
    phone: row?.user.phone ?? '',
    password: '',
    roleIds: row?.roles.map((role) => role.id) ?? ['VIEWER'],
  })
  error.value = ''
  editing.value = true
}
async function save() {
  const id = selected.value?.user.id ?? ''
  saving.value = true
  error.value = ''
  try {
    if (mode.value === 'create') await rbacApi.createUser({ ...form })
    if (mode.value === 'edit') await rbacApi.updateUser(id, { displayName: form.displayName, phone: form.phone })
    if (mode.value === 'roles') await rbacApi.setRoles(id, form.roleIds)
    if (mode.value === 'reset') await rbacApi.resetPassword(id, form.password)
    editing.value = false
    ElMessage.success('已保存')
    await load()
  } catch (e) {
    error.value = message(e)
  } finally {
    saving.value = false
  }
}
async function toggle(row: UserAccount) {
  const enabled = !row.user.enabled
  try {
    await ElMessageBox.confirm(`确定${enabled ? '启用' : '停用'}账号「${row.user.username}」？`, '账号状态')
  } catch {
    return
  }
  try {
    await rbacApi.setEnabled(row.user.id, enabled)
    await load()
  } catch (e) {
    ElMessage.error(message(e))
  }
}
async function showAccess(row: UserAccount) {
  try {
    const [result, definitions] = await Promise.all([rbacApi.access(row.user.id), rbacApi.permissions()])
    permissionNames.value = Object.fromEntries(definitions.map((p) => [p.code, p.name]))
    access.value = result
    accessTitle.value = `${row.user.displayName}的生效权限`
    accessVisible.value = true
  } catch (e) {
    ElMessage.error(message(e))
  }
}
onMounted(load)
</script>

<style scoped>
.account-info {
  margin-bottom: 16px;
}
.admin-avatar {
  border-radius: 50%;
  width: 36px;
  height: 36px;
}
:deep(tr:nth-child(3n + 2) .admin-avatar) {
  color: #087666;
  background: #dcf6f1;
}
:deep(tr:nth-child(3n) .admin-avatar) {
  color: #654bbf;
  background: #f0ecff;
}
</style>
