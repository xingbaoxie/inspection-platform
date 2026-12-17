package com.inspection.platform.user;

public enum Permission {
  TASK_VIEW("task:view"),
  TASK_CREATE("task:create"),
  TASK_DISPATCH("task:dispatch"),
  TASK_START_LOCAL("task:start-local"),
  TASK_START_REMOTE("task:start-remote"),
  TASK_CONTROL("task:control"),
  TASK_TAKEOVER("task:takeover"),
  TASK_ESTOP("task:estop"),
  ROUTE_EDIT("route:edit"),
  ALARM_ACK("alarm:ack"),
  ROBOT_MANAGE("robot:manage"),
  ROBOT_LOCATION_VIEW("robot:location:view"),
  ROBOT_TRACK_VIEW("robot:track:view"),
  DETECTION_MANAGE("detection:manage"),
  USER_MANAGE("user:manage"),
  RECORD_EXPORT("record:export"),
  WORKORDER_VIEW("workorder:view"),
  WORKORDER_CREATE("workorder:create"),
  WORKORDER_PROCESS("workorder:process"),
  WORKORDER_REVIEW("workorder:review"),
  ALARM_POLICY("alarm:policy"),
  AGENT_VIEW("agent:view"),
  AGENT_RUN("agent:run"),
  AGENT_APPROVE("agent:approve"),
  AGENT_ADMIN("agent:admin"),
  WORKORDER_VIEW_ALL("workorder:view-all"),
  PAGE_DASHBOARD("page:dashboard"),
  PAGE_MONITOR("page:monitor"),
  PAGE_ALARMS("page:alarms"),
  PAGE_WORKORDERS("page:workorders"),
  PAGE_AGENTS("page:agents"),
  PAGE_NOTIFICATIONS("page:notifications"),
  PAGE_ROBOT_OPERATIONS("page:robot-operations"),
  PAGE_TASKS("page:tasks"),
  PAGE_ROUTES("page:routes"),
  PAGE_ROBOTS("page:robots"),
  PAGE_DETECTION("page:detection"),
  PAGE_RECORDS("page:records"),
  PAGE_STATISTICS("page:statistics"),
  PAGE_USERS("page:users"),
  PAGE_ROLES("page:roles"),
  PAGE_MENUS("page:menus"),
  PAGE_PERMISSIONS("page:permissions");

  private final String value;

  Permission(String value) {
    this.value = value;
  }

  public String value() {
    return value;
  }
}
