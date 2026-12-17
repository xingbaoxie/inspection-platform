import { http } from './http'
import type { User } from '@/types/auth'
import type { AccessDetail, MenuEntry, PermissionEntry, Role, RoleDetail } from '@/types/rbac'

export interface UserAccount { user: User; roles: Role[] }
interface UserEdit { displayName: string; phone: string }
export interface UserCreate extends UserEdit { username: string; password: string; roleIds: string[] }
export interface RoleEdit { code?: string; name: string; description: string; enabled?: boolean; copyFrom?: string }
export type MenuEdit = Pick<MenuEntry, 'parentId' | 'name' | 'icon' | 'routeKey' | 'sortOrder' | 'visible'>
export interface RegisteredRoute { key: string; name: string; permission: string; required: string | null }

export const rbacApi = {
  users: () => http.get<UserAccount[]>('/users'),
  createUser: (body: UserCreate) => http.post<UserAccount>('/users', body),
  updateUser: (id: string, body: UserEdit) => http.patch<UserAccount>(`/users/${id}`, body),
  setRoles: (id: string, roleIds: string[]) => http.put<UserAccount>(`/users/${id}/roles`, { roleIds }),
  setEnabled: (id: string, enabled: boolean) => http.patch<User>(`/users/${id}/enabled`, { enabled }),
  resetPassword: (id: string, password: string) => http.post<void>(`/users/${id}/password-reset`, { password }),
  access: (id: string) => http.get<AccessDetail>(`/users/${id}/access`),
  roles: () => http.get<RoleDetail[]>('/roles'),
  createRole: (body: RoleEdit) => http.post<RoleDetail>('/roles', body),
  updateRole: (id: string, body: RoleEdit) => http.patch<RoleDetail>(`/roles/${id}`, body),
  deleteRole: (id: string) => http.delete<void>(`/roles/${id}`),
  grants: (id: string, permissions: string[]) => http.put<RoleDetail>(`/roles/${id}/permissions`, { permissions }),
  menus: () => http.get<MenuEntry[]>('/menus'),
  routes: () => http.get<RegisteredRoute[]>('/menus/routes'),
  createMenu: (body: MenuEdit) => http.post<MenuEntry>('/menus', body),
  updateMenu: (id: string, body: MenuEdit) => http.patch<MenuEntry>(`/menus/${id}`, body),
  deleteMenu: (id: string) => http.delete<void>(`/menus/${id}`),
  order: (items: Pick<MenuEntry, 'id' | 'parentId' | 'sortOrder'>[]) => http.put<MenuEntry[]>('/menus/order', { items }),
  permissions: () => http.get<PermissionEntry[]>('/permissions'),
}
