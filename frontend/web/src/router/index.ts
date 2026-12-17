import { createRouter, createWebHistory } from 'vue-router'
import type { Permission } from '@/utils/permission'

declare module 'vue-router' {
  interface RouteMeta {
    title?: string
    public?: boolean
    requiresAuth?: boolean
    permissions?: Permission[]
    breadcrumbs?: { label: string; to?: string }[]
    supportsFocusMode?: boolean
  }
}

const router = createRouter({
  history: createWebHistory(),
  routes: [
    {
      path: '/',
      redirect: '/login',
    },
    {
      path: '/login',
      component: () => import('@/layouts/AuthLayout.vue'),
      meta: { public: true, title: '登录' },
      children: [{ path: '', name: 'Login', component: () => import('@/views/auth/Login.vue') }],
    },
    {
      path: '/forgot-password',
      component: () => import('@/layouts/AuthLayout.vue'),
      meta: { public: true, title: '找回密码' },
      children: [{ path: '', name: 'ForgotPassword', component: () => import('@/views/auth/ForgotPassword.vue') }],
    },
    {
      path: '/',
      component: () => import('@/layouts/MainLayout.vue'),
      meta: { requiresAuth: true },
      children: [
        {
          path: 'dashboard',
          name: 'Dashboard',
          component: () => import('@/views/Dashboard.vue'),
          meta: { title: '运行总览', requiresAuth: true, permissions: ['page:dashboard', 'task:view'], breadcrumbs: [{ label: '监控中心' }, { label: '运行总览' }] },
        },
        {
          path: 'monitor',
          name: 'Monitor',
          component: () => import('@/views/Monitor.vue'),
          meta: { title: '实时监控', requiresAuth: true, permissions: ['page:monitor', 'task:view'], supportsFocusMode: true, breadcrumbs: [{ label: '监控中心' }, { label: '实时监控' }] },
        },
        {
          path: 'alarms',
          name: 'Alarms',
          component: () => import('@/views/AlarmCenter.vue'),
          meta: { title: '告警中心', requiresAuth: true, permissions: ['page:alarms', 'task:view'], breadcrumbs: [{ label: '监控中心' }, { label: '告警中心' }] },
        },
        {
          path: 'workorders',
          name: 'WorkOrders',
          component: () => import('@/views/WorkOrderManage.vue'),
          meta: { title: '工单管理', requiresAuth: true, permissions: ['page:workorders', 'workorder:view'], breadcrumbs: [{ label: '运维中心' }, { label: '工单管理' }] },
        },
        {
          path: 'notifications',
          name: 'Notifications',
          component: () => import('@/views/NotificationCenter.vue'),
          meta: { title: '消息中心', requiresAuth: true, permissions: ['page:notifications'], breadcrumbs: [{ label: '运维中心' }, { label: '消息中心' }] },
        },
        {
          path: 'agents',
          name: 'Agents',
          component: () => import('@/views/AgentDisposition.vue'),
          meta: { title: '巡检处置 Agent', requiresAuth: true, permissions: ['page:agents', 'agent:view'], breadcrumbs: [{ label: '运维中心' }, { label: '巡检处置 Agent' }] },
        },
        {
          path: 'robot-operations',
          name: 'RobotOperations',
          component: () => import('@/views/RobotOperations.vue'),
          meta: { title: '建图管理', requiresAuth: true, permissions: ['page:robot-operations', 'task:view'], breadcrumbs: [{ label: '巡检作业' }, { label: '建图管理' }] },
        },
        {
          path: 'routes',
          name: 'Routes',
          component: () => import('@/views/RoutePlan.vue'),
          meta: { title: '巡检规划', requiresAuth: true, permissions: ['page:routes', 'route:edit'], supportsFocusMode: true, breadcrumbs: [{ label: '巡检业务' }, { label: 'ROS 地图路线标注' }] },
        },
        {
          path: 'tasks',
          name: 'Tasks',
          component: () => import('@/views/TaskManage.vue'),
          meta: { title: '任务调度', requiresAuth: true, permissions: ['page:tasks', 'task:view'], breadcrumbs: [{ label: '巡检业务' }, { label: '任务调度' }] },
        },
        {
          path: 'tasks/:id',
          name: 'TaskDetail',
          component: () => import('@/views/TaskDetail.vue'),
          meta: { title: '任务详情', requiresAuth: true, permissions: ['page:tasks', 'task:view'], breadcrumbs: [{ label: '巡检业务' }, { label: '任务调度', to: '/tasks' }, { label: '任务详情' }] },
        },
        {
          path: 'robots',
          name: 'Robots',
          component: () => import('@/views/RobotManage.vue'),
          meta: { title: '机器人管理', requiresAuth: true, permissions: ['page:robots', 'robot:manage'], breadcrumbs: [{ label: '基础资源' }, { label: '机器人管理' }] },
        },
        {
          path: 'robots/status',
          name: 'RobotStatus',
          component: () => import('@/views/RobotStatus.vue'),
          meta: { title: '全部设备心跳', requiresAuth: true, permissions: ['page:robots', 'robot:manage'], breadcrumbs: [{ label: '基础资源' }, { label: '全部设备心跳' }] },
        },
        {
          path: 'detection',
          name: 'Detection',
          component: () => import('@/views/DetectionStrategy.vue'),
          meta: { title: '算法检测', requiresAuth: true, permissions: ['page:detection', 'detection:manage'], breadcrumbs: [{ label: '基础资源' }, { label: '算法检测' }] },
        },
        {
          path: 'algorithm-models',
          name: 'AlgorithmModels',
          component: () => import('@/views/AlgorithmModels.vue'),
          meta: { title: '算法配置', requiresAuth: true, permissions: ['page:detection', 'detection:manage'], breadcrumbs: [{ label: '基础资源' }, { label: '算法配置' }] },
        },
        {
          path: 'records',
          name: 'Records',
          component: () => import('@/views/RecordList.vue'),
          meta: { title: '巡检记录', requiresAuth: true, permissions: ['page:records', 'task:view'], breadcrumbs: [{ label: '数据中心' }, { label: '巡检记录' }] },
        },
        {
          path: 'statistics',
          name: 'Statistics',
          component: () => import('@/views/Statistics.vue'),
          meta: { title: '统计分析', requiresAuth: true, permissions: ['page:statistics', 'task:view'], breadcrumbs: [{ label: '数据中心' }, { label: '统计分析' }] },
        },
        {
          path: 'profile',
          component: () => import('@/layouts/ProfileLayout.vue'),
          redirect: '/profile/info',
          meta: { title: '个人中心', requiresAuth: true, breadcrumbs: [{ label: '系统管理' }, { label: '个人中心' }] },
          children: [
            {
              path: 'info',
              name: 'ProfileInfo',
              component: () => import('@/views/profile/ProfileInfo.vue'),
              meta: { title: '我的信息', requiresAuth: true },
            },
            {
              path: 'avatar',
              name: 'ProfileAvatar',
              component: () => import('@/views/profile/ProfileAvatar.vue'),
              meta: { title: '我的头像', requiresAuth: true },
            },
            {
              path: 'security',
              name: 'ProfileSecurity',
              component: () => import('@/views/profile/ProfileSecurity.vue'),
              meta: { title: '账号安全', requiresAuth: true },
            },
            {
              path: 'activity',
              name: 'ProfileActivity',
              component: () => import('@/views/profile/ProfileActivity.vue'),
              meta: { title: '我的记录', requiresAuth: true },
            },
            {
              path: 'settings',
              name: 'ProfileSettings',
              component: () => import('@/views/profile/ProfileSettings.vue'),
              meta: { title: '偏好设置', requiresAuth: true },
            },
          ],
        },
        {
          path: 'users',
          name: 'Users',
          component: () => import('@/views/UserManage.vue'),
          meta: { title: '用户管理', requiresAuth: true, permissions: ['page:users', 'user:manage'], breadcrumbs: [{ label: '系统管理' }, { label: '用户管理' }] },
        },
        {
          path: 'roles', name: 'RoleManage', component: () => import('@/views/RoleManage.vue'),
          meta: { title: '角色管理', requiresAuth: true, permissions: ['page:roles', 'user:manage'] },
        },
        {
          path: 'menus', name: 'MenuManage', component: () => import('@/views/MenuManage.vue'),
          meta: { title: '菜单管理', requiresAuth: true, permissions: ['page:menus', 'user:manage'] },
        },
        {
          path: 'access-empty', name: 'AccessEmpty', component: () => import('@/views/AccessEmpty.vue'),
          meta: { title: '访问权限', requiresAuth: true },
        },
        {
          path: '403',
          name: 'Forbidden',
          component: () => import('@/views/Forbidden.vue'),
          meta: { title: '无权限', requiresAuth: true },
        },
      ],
    },
    {
      path: '/bigscreen',
      name: 'BigScreen',
      component: () => import('@/views/BigScreen.vue'),
      meta: { title: '集控大屏', requiresAuth: true, permissions: ['page:monitor', 'task:view'] },
    },
  ],
})

router.afterEach((to) => {
  const title = to.meta.title as string
  document.title = title ? `${title} - 智能巡检平台` : '智能巡检平台'
})

export default router
