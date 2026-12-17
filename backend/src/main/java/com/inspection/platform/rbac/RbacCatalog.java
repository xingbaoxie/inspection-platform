package com.inspection.platform.rbac;

import com.inspection.platform.user.Permission;
import java.util.List;
import java.util.Map;
import java.util.Set;

public final class RbacCatalog {
  private RbacCatalog() {}

  public record RouteEntry(String key, String name, Permission permission, Permission required) {
    public String path() { return "/" + key; }
    public boolean accessible(Set<String> grants) {
      return grants.contains(permission.value()) && (required == null || grants.contains(required.value()));
    }
  }

  public static final List<RouteEntry> ROUTES = List.of(
      new RouteEntry("dashboard", "运行总览", Permission.PAGE_DASHBOARD, Permission.TASK_VIEW),
      new RouteEntry("monitor", "实时监控", Permission.PAGE_MONITOR, Permission.TASK_VIEW),
      new RouteEntry("alarms", "告警中心", Permission.PAGE_ALARMS, Permission.TASK_VIEW),
      new RouteEntry("workorders", "工单管理", Permission.PAGE_WORKORDERS, Permission.WORKORDER_VIEW),
      new RouteEntry("agents", "智能研判", Permission.PAGE_AGENTS, Permission.AGENT_VIEW),
      new RouteEntry("notifications", "通知中心", Permission.PAGE_NOTIFICATIONS, null),
      new RouteEntry("robot-operations", "建图管理", Permission.PAGE_ROBOT_OPERATIONS, Permission.TASK_VIEW),
      new RouteEntry("tasks", "任务调度", Permission.PAGE_TASKS, Permission.TASK_VIEW),
      new RouteEntry("routes", "路线规划", Permission.PAGE_ROUTES, Permission.ROUTE_EDIT),
      new RouteEntry("robots", "机器人管理", Permission.PAGE_ROBOTS, Permission.ROBOT_MANAGE),
      new RouteEntry("detection", "AI 检测", Permission.PAGE_DETECTION, Permission.DETECTION_MANAGE),
      new RouteEntry("records", "巡检记录", Permission.PAGE_RECORDS, Permission.TASK_VIEW),
      new RouteEntry("statistics", "统计分析", Permission.PAGE_STATISTICS, Permission.TASK_VIEW),
      new RouteEntry("users", "用户管理", Permission.PAGE_USERS, Permission.USER_MANAGE),
      new RouteEntry("roles", "角色管理", Permission.PAGE_ROLES, Permission.USER_MANAGE),
      new RouteEntry("menus", "菜单管理", Permission.PAGE_MENUS, Permission.USER_MANAGE),
      new RouteEntry("permissions", "权限管理", Permission.PAGE_PERMISSIONS, Permission.USER_MANAGE));

  public static final Set<String> PROTECTED = Set.of("system", "users", "roles", "menus", "permissions");
  public static final Set<String> ICONS = Set.of("Menu", "Odometer", "Monitor", "Bell", "Tickets", "Connection",
      "Message", "Aim", "VideoPlay", "MapLocation", "Cpu", "View", "Document", "DataAnalysis", "User", "UserFilled", "Lock");

  private static final Map<String, String> OPERATION_PAGES = Map.ofEntries(
      Map.entry("task", "tasks"), Map.entry("route", "routes"), Map.entry("alarm", "alarms"),
      Map.entry("robot", "robots"), Map.entry("detection", "detection"), Map.entry("record", "records"),
      Map.entry("workorder", "workorders"), Map.entry("agent", "agents"));

  public static List<String> interfaces(String code) {
    return switch (code) {
      case "task:view" -> List.of("GET /api/v1/tasks", "GET /api/v1/dashboard/overview", "GET /api/v1/alarms", "GET /api/v1/records");
      case "task:create" -> List.of("POST /api/v1/tasks");
      case "task:dispatch" -> List.of("POST /api/v1/tasks/{id}/dispatch", "POST /api/v1/route-revisions/{id}/deployments");
      case "task:start-local", "task:start-remote" -> List.of("POST /api/v1/tasks/{id}/start");
      case "task:control", "task:takeover", "task:estop" -> List.of("/api/v1/tasks/{id} 执行控制");
      case "route:edit" -> List.of("/api/v1/routes 草稿与发布");
      case "alarm:ack" -> List.of("POST /api/v1/alarms/{id}/ack");
      case "alarm:policy" -> List.of("/api/v1/alarms/work-order-policy");
      case "workorder:view", "workorder:view-all" -> List.of("GET /api/v1/work-orders", "GET /api/v1/work-orders/{id}");
      case "workorder:process" -> List.of("POST /api/v1/work-orders/{id}/claim", "PATCH /api/v1/work-orders/{id}/status");
      case "workorder:review" -> List.of("PATCH /api/v1/work-orders/{id}/status");
      case "workorder:create" -> List.of("POST /api/v1/work-orders");
      case "record:export" -> List.of("POST /api/v1/records/export", "GET /api/v1/records/executions/{id}/export");
      case "user:manage" -> List.of("/api/v1/users", "/api/v1/roles", "/api/v1/menus", "/api/v1/permissions");
      case "detection:manage" -> List.of("/api/v1/detection-templates", "/api/v1/detection-runs");
      case "robot:manage", "robot:location:view", "robot:track:view" -> List.of("/api/v1/robots");
      case "agent:view", "agent:run", "agent:approve", "agent:admin" -> List.of("/api/v1/agent");
      default -> List.of();
    };
  }

  public static RouteEntry route(String key) {
    return ROUTES.stream().filter(route -> route.key().equals(key)).findFirst().orElse(null);
  }

  public static RouteEntry operationPage(String code) {
    if (Set.of("task:view", "robot:location:view", "robot:track:view", "workorder:view", "agent:view").contains(code)) return null;
    return route(OPERATION_PAGES.get(code.split(":")[0]));
  }
}
