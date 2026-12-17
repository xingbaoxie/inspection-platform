import { useAlarmStore } from '@/stores/alarm'
import { setPageRealtimeResources } from '@/stores/bootstrap'
import { useDetectionStore } from '@/stores/detection'
import { useNotificationStore } from '@/stores/notification'
import { useRobotStore } from '@/stores/robot'
import { useRouteStore } from '@/stores/route'
import { useTaskStore } from '@/stores/task'
import { useWorkOrderStore } from '@/stores/workOrder'

export async function loadRouteData(routeName: unknown, params: Record<string, unknown> = {}, robotId?: string) {
  const name = String(routeName ?? '')
  const loaders: Array<Promise<unknown>> = []
  const realtime: Array<'task' | 'taskEvent' | 'robot' | 'alarm'> = []

  if (['Monitor', 'Tasks', 'Statistics', 'BigScreen'].includes(name)) {
    loaders.push(useRouteStore().load())
  }
  if (['Monitor', 'Tasks', 'Statistics', 'BigScreen', 'RobotOperations'].includes(name)) {
    const robots = useRobotStore()
    loaders.push(robots.load().then(async () => {
      if (robotId && !robots.getRobotById(robotId)) await robots.loadOne(robotId)
    }))
  }
  if (name === 'Routes') loaders.push(useRobotStore().load())
  if (['Monitor', 'Tasks', 'Statistics', 'BigScreen'].includes(name)) {
    loaders.push(useTaskStore().loadDynamic(name === 'Tasks' && robotId ? { robotId, size: 20 } : undefined))
    realtime.push('task', 'robot')
  }
  if (['Monitor', 'Statistics', 'BigScreen'].includes(name)) {
    loaders.push(useAlarmStore().load({ size: 10 }))
  }
  if (['Alarms', 'Monitor', 'Statistics', 'BigScreen'].includes(name)) {
    realtime.push('alarm')
  }
  if (name === 'WorkOrders') loaders.push(useWorkOrderStore().load())
  if (name === 'Notifications') loaders.push(useNotificationStore().load())

  if (name === 'Detection') {
    loaders.push(
      useDetectionStore().load(),
      useDetectionStore().loadImages(),
      useDetectionStore().loadRuns(),
      useTaskStore().loadDynamic({ size: 100 }),
      useRouteStore().load(),
      useRobotStore().load({ size: 100 }),
    )
  }
  if (name === 'Records') loaders.push(useTaskStore().loadRecords())
  if (name === 'Dashboard') realtime.push('task', 'robot', 'alarm')
  if (name === 'TaskDetail' && typeof params.id === 'string') {
    const task = await useTaskStore().loadOne(params.id)
    await useRouteStore().loadOne(task.routeId)
    await Promise.all([
      useRobotStore().loadOne(task.robotId),
      useAlarmStore().load({ taskId: task.id }),
    ])
    realtime.push('task', 'robot', 'alarm')
  }

  await Promise.allSettled(loaders)
  setPageRealtimeResources([...new Set(realtime)])
}
