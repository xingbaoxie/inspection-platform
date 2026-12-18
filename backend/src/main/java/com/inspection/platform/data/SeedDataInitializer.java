package com.inspection.platform.data;

import com.inspection.platform.alarm.AlarmService;
import com.inspection.platform.auth.AuthDtos.ChangePasswordRequest;
import com.inspection.platform.auth.AuthService;
import com.inspection.platform.robot.RobotProperties;
import com.inspection.platform.user.UserEntity;
import com.inspection.platform.user.UserPreferenceEntity;
import com.inspection.platform.user.UserPreferenceRepository;
import com.inspection.platform.user.UserRepository;
import com.inspection.platform.user.UserRole;
import jakarta.transaction.Transactional;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.core.annotation.Order;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;

@Component
@Order(2)
public class SeedDataInitializer implements ApplicationRunner {
  private static final String DEMO_PASSWORD = "Aa123456";

  private final UserRepository userRepository;
  private final UserPreferenceRepository preferenceRepository;
  private final PasswordEncoder passwordEncoder;
  private final DataStoreService dataStore;
  private final AuthService authService;
  private final RobotProperties robotProperties;
  private final AlarmService alarmService;
  private final com.inspection.platform.rbac.RbacService rbac;
  private final com.inspection.platform.user.UserAdminService userAdmin;
  @org.springframework.beans.factory.annotation.Value("${app.demo-accounts.enabled:false}")
  private boolean demoAccounts;
  @org.springframework.beans.factory.annotation.Value("${app.bootstrap-admin.username:}")
  private String bootstrapUsername;
  @org.springframework.beans.factory.annotation.Value("${app.bootstrap-admin.password:}")
  private String bootstrapPassword;

  public SeedDataInitializer(
      UserRepository userRepository,
      UserPreferenceRepository preferenceRepository,
      PasswordEncoder passwordEncoder,
      DataStoreService dataStore,
      AuthService authService,
      RobotProperties robotProperties,
      AlarmService alarmService, com.inspection.platform.rbac.RbacService rbac,
      com.inspection.platform.user.UserAdminService userAdmin) {
    this.userRepository = userRepository;
    this.preferenceRepository = preferenceRepository;
    this.passwordEncoder = passwordEncoder;
    this.dataStore = dataStore;
    this.authService = authService;
    this.robotProperties = robotProperties;
    this.alarmService = alarmService;
    this.rbac = rbac;
    this.userAdmin = userAdmin;
  }

  @Override
  @Transactional
  public void run(ApplicationArguments args) {
    if (demoAccounts) seedUsers();
    else if (!bootstrapUsername.isBlank() || !bootstrapPassword.isBlank()) {
      userAdmin.bootstrap(new com.inspection.platform.user.UserAdminService.CreateUser(
          bootstrapUsername, "系统管理员", null, bootstrapPassword, List.of("ADMIN")));
    }
    seedBusinessData();
  }

  private void seedUsers() {
    rbac.lock();
    seedUser(
        "user_admin", "admin", "Admin@123", "系统管理员", UserRole.ADMIN, "13800000001", "负责平台运维与权限管理");
    seedUser(
        "user_dispatcher",
        "dispatcher",
        "Disp@123",
        "张调度",
        UserRole.DISPATCHER,
        "13800000002",
        "日常巡检任务调度与告警处置");
    seedUser(
        "user_viewer", "viewer", "View@123", "李观察", UserRole.VIEWER, "13800000003", "只读查看监控与巡检记录");
  }

  private void seedUser(
      String id,
      String username,
      String previousDefault,
      String displayName,
      UserRole role,
      String phone,
      String bio) {
    var existing = userRepository.findByIdForUpdate(id);
    if (existing.isPresent()) {
      UserEntity user = existing.get();
      if (username.equals(user.getUsername()) && passwordEncoder.matches(previousDefault, user.getPasswordHash())) {
        authService.changePassword(user, new ChangePasswordRequest(previousDefault, DEMO_PASSWORD, DEMO_PASSWORD));
      }
      return;
    }
    if (userRepository.existsByUsername(username)) return;
    UserEntity user = new UserEntity();
    user.setId(id);
    user.setCreatedAt("2026-01-01T00:00:00Z");
    user.setPasswordHash(passwordEncoder.encode(DEMO_PASSWORD));
    user.setUsername(username);
    user.setDisplayName(displayName);
    user.setRole(role);
    user.setPhone(phone);
    user.setBio(bio);
    user.setAvatarUrl("https://api.dicebear.com/9.x/initials/svg?seed=" + displayName + "-" + id);
    user.setEnabled(true);
    userRepository.saveAndFlush(user);
    rbac.replaceUserRoles(id, List.of(role.name()));

    if (!preferenceRepository.existsById(id)) {
      UserPreferenceEntity preference = new UserPreferenceEntity();
      preference.setUserId(id);
      preferenceRepository.save(preference);
    }
  }

  private void demoModel(String key, String name, String type, String label) {
    if (dataStore.find(DataCategory.ALGORITHM_MODEL, "algorithm_" + key) != null
        || dataStore.list(DataCategory.ALGORITHM_MODEL).stream().anyMatch(m ->
            String.valueOf(m.get("fastApiUrl")).endsWith("/v1/" + key + "/read"))) return;
    var item = map("itemId", key, "type", type, "name", label, "displayLabel", label,
        "enabled", true, "prompt", label, "alarmMode", "OFF");
    dataStore.upsert(DataCategory.ALGORITHM_MODEL, map(
        "id", "algorithm_" + key, "name", name,
        "fastApiUrl", "http://192.168.50.186:18093/v1/" + key + "/read",
        "items", List.of(item), "createdAt", java.time.Instant.now().toString()));
  }

  private void seedBusinessData() {
    ensureSingleRobot();
    if (demoAccounts) {
      demoModel("gauge", "仪表盘数据检测", "METER_READING", "表计读数");
      demoModel("lamp", "灯光开关检测", "SWITCH_STATE", "指示灯亮灭");
      demoModel("level", "水位识别", "METER_READING", "水位刻度估读");
    }
    if (demoAccounts && dataStore.find(DataCategory.ALGORITHM_MODEL, "algorithm_floor") == null
        && dataStore.list(DataCategory.ALGORITHM_MODEL).stream().noneMatch(model ->
            String.valueOf(model.get("fastApiUrl")).endsWith("/v1/floor/read"))) {
      var floor = map("itemId", "floor", "type", "CUSTOM", "name", "地面积水",
          "displayLabel", "疑似地面积水", "enabled", true,
          "prompt", "对比 B2 干地参考图，定位管道下方疑似水迹，强反光或未标定时待复核");
      dataStore.upsert(DataCategory.ALGORITHM_MODEL, map(
          "id", "algorithm_floor", "name", "地面积水识别（B2）",
          "fastApiUrl", "http://192.168.50.186:18093/v1/floor/read",
          "items", List.of(floor), "createdAt", java.time.Instant.now().toString()));
      org.slf4j.LoggerFactory.getLogger(SeedDataInitializer.class).info("Registered B2 floor model algorithm_floor");
    }
    if (demoAccounts && Boolean.parseBoolean(System.getenv("B2_MIGRATE_LOCAL_ENDPOINT"))) {
      var existing = dataStore.find(DataCategory.ALGORITHM_MODEL, "algorithm_floor");
      if (existing != null && "http://127.0.0.1:18094/v1/floor/read".equals(existing.get("fastApiUrl"))) {
        var updated = new LinkedHashMap<>(existing);
        updated.put("fastApiUrl", "http://192.168.50.186:18093/v1/floor/read");
        dataStore.upsert(DataCategory.ALGORITHM_MODEL, updated);
        org.slf4j.LoggerFactory.getLogger(SeedDataInitializer.class).info("B2 model migrated to {}", updated.get("fastApiUrl"));
      }
    }
    if (dataStore.list(DataCategory.DETECTION_TEMPLATE).isEmpty()) {
      template(
          "tpl_route_001",
          "路线标准检测",
          "ROUTE",
          List.of("PERSON", "HELMET", "OBSTACLE", "FIRE"),
          "行进过程中持续检测人员、安全帽、障碍物与火源",
          map(),
          "2026-01-10T08:00:00Z");
      template(
          "tpl_cp_001",
          "设备开关检测",
          "CHECKPOINT",
          List.of("SWITCH", "METER"),
          "检查点开关状态与仪表读数",
          map("SWITCH", "设备开关的操作手柄、连杆和状态标识所在区域", "METER", "圆形机械压力表的完整表盘和指针区域"),
          "2026-01-10T08:00:00Z");
      template(
          "tpl_cp_002",
          "设备渗漏检测",
          "CHECKPOINT",
          List.of("OIL_LEAK", "FOREIGN_OBJECT", "FIRE"),
          "设备渗漏、异物与烟火",
          map(
              "OIL_LEAK",
              "设备表面、法兰、阀门、接口或底部可见的油渍、油迹或积油区域",
              "FOREIGN_OBJECT",
              "设备操作区域内不属于设备本体的遗留物，例如工具、纸箱、塑料袋、布料或其他杂物",
              "FIRE",
              "图像中清晰可见的火焰、火光或明显烟雾区域"),
          "2026-02-15T08:00:00Z");
    }
  }

  /**
   * Adds a complete, non-destructive demonstration scenario. Every record has a stable id and is
   * inserted only when absent, so restarting the service neither duplicates nor overwrites
   * operational data created during a demo.
   */
  private void seedDemoScenarios() {
    seedDemoRobots();
    seedDemoRoutes();
    seedDemoTasksAndEvents();
    seedDemoAlarms();
    seedDemoRecords();
    seedDemoWorkOrders();
    seedDemoNotifications();
    seedDemoAgentSession();
    ensureSingleRobot();
  }

  private void seedDemoRobots() {
    insertIfMissing(
        DataCategory.ROBOT,
        demoRobot(
            "robot_demo_004",
            "巡检机器人 D4",
            "轮式巡检机器人",
            "UT-B2W-2025-014",
            "BUSY",
            68,
            latLng(30.2598, 120.1198),
            "task_demo_active"));
    insertIfMissing(
        DataCategory.ROBOT,
        demoRobot(
            "robot_demo_005",
            "巡检机器人 E5",
            "四足巡检机器人",
            "DR-X30-2025-021",
            "BUSY",
            76,
            latLng(30.1851, 120.2650),
            "task_demo_paused"));
    insertIfMissing(
        DataCategory.ROBOT,
        demoRobot(
            "robot_demo_006",
            "巡检机器人 F6",
            "轻型四足巡检机器人",
            "UT-G2P-2025-032",
            "OFFLINE",
            12,
            null,
            null));
    insertIfMissing(
        DataCategory.ROBOT,
        demoRobot(
            "robot_demo_007",
            "巡检机器人 G7",
            "便携式四足巡检机器人",
            "DR-L3-2026-006",
            "ONLINE",
            93,
            latLng(30.1849, 120.2649),
            null));
  }

  private Map<String, Object> demoRobot(
      String id,
      String name,
      String model,
      String serialNo,
      String status,
      int battery,
      Map<String, Object> position,
      String currentTaskId) {
    Map<String, Object> item =
        map(
            "id",
            id,
            "name",
            name,
            "model",
            model,
            "serialNo",
            serialNo,
            "status",
            status,
            "battery",
            battery,
            "firmware",
            "v3.2.0",
            "lastOnlineAt",
            minutesAgo(status.equals("OFFLINE") ? 180 : 2),
            "createdAt",
            daysAgo(30));
    if (position != null) item.put("position", position);
    if (currentTaskId != null) item.put("currentTaskId", currentTaskId);
    return item;
  }

  private void seedDemoRoutes() {
    if (!dataStore.exists(DataCategory.ROUTE, "route_demo_001")) {
      routeDemo();
    }
    List<Map<String, Object>> equipmentAreaPath =
        List.of(
            latLng(30.2599, 120.1198),
            latLng(30.2601, 120.1201),
            latLng(30.2598, 120.1204),
            latLng(30.2594, 120.1202));
    insertIfMissing(
        DataCategory.ROUTE,
        demoRoute(
            "route_demo_002",
            "城西控制室日常巡检",
            "覆盖控制室、设备连接区和户外辅助设备组",
            equipmentAreaPath,
            List.of(
                demoCheckpoint(
                    "cp_demo_101",
                    "route_demo_002",
                    "控制柜 A 区",
                    1,
                    equipmentAreaPath.get(1),
                    30,
                    -15,
                    "SWITCH",
                    "METER"),
                demoCheckpoint(
                    "cp_demo_102",
                    "route_demo_002",
                    "设备连接区",
                    2,
                    equipmentAreaPath.get(2),
                    75,
                    -20,
                    "FIRE",
                    "FOREIGN_OBJECT"),
                demoCheckpoint(
                    "cp_demo_103",
                    "route_demo_002",
                    "2# 辅助设备组",
                    3,
                    equipmentAreaPath.get(3),
                    120,
                    -25,
                    "OIL_LEAK",
                    "METER")),
            daysAgo(15)));

    List<Map<String, Object>> outdoorPath =
        List.of(
            latLng(30.1850, 120.2650),
            latLng(30.1853, 120.2654),
            latLng(30.1848, 120.2657),
            latLng(30.1843, 120.2652));
    insertIfMissing(
        DataCategory.ROUTE,
        demoRoute(
            "route_demo_003",
            "城南户外设备巡检",
            "核心设备、防护装置与控制设备红外巡检",
            outdoorPath,
            List.of(
                demoCheckpoint(
                    "cp_demo_201",
                    "route_demo_003",
                    "1# 核心设备测温点 A",
                    1,
                    outdoorPath.get(1),
                    45,
                    -18,
                    "OIL_LEAK",
                    "FIRE"),
                demoCheckpoint(
                    "cp_demo_202",
                    "route_demo_003",
                    "户外防护装置",
                    2,
                    outdoorPath.get(2),
                    90,
                    -12,
                    "METER",
                    "FOREIGN_OBJECT"),
                demoCheckpoint(
                    "cp_demo_203",
                    "route_demo_003",
                    "设备接口区",
                    3,
                    outdoorPath.get(3),
                    130,
                    -22,
                    "SWITCH",
                    "FIRE")),
            daysAgo(12)));
  }

  private Map<String, Object> demoRoute(
      String id,
      String name,
      String description,
      List<Map<String, Object>> path,
      List<Map<String, Object>> checkpoints,
      String createdAt) {
    return map(
        "id",
        id,
        "name",
        name,
        "description",
        description,
        "path",
        path,
        "mapMode",
        "2d",
        "routeDetections",
        detectionItems("PERSON", "HELMET", "OBSTACLE", "FIRE"),
        "checkpoints",
        checkpoints,
        "createdAt",
        createdAt);
  }

  private Map<String, Object> demoCheckpoint(
      String id,
      String routeId,
      String name,
      int seq,
      Map<String, Object> position,
      int pan,
      int tilt,
      String... detections) {
    return map(
        "id",
        id,
        "routeId",
        routeId,
        "name",
        name,
        "seq",
        seq,
        "position",
        position,
        "pan",
        pan,
        "tilt",
        tilt,
        "dwellSeconds",
        25,
        "detections",
        detectionItems(detections));
  }

  private void seedDemoTasksAndEvents() {
    insertIfMissing(
        DataCategory.TASK,
        map(
            "id",
            "task_demo_active",
            "name",
            "控制室异常复核巡检",
            "routeId",
            "route_demo_002",
            "robotId",
            "robot_demo_004",
            "status",
            "MANUAL_TAKEOVER",
            "progress",
            68,
            "currentCheckpointSeq",
            2,
            "startedAt",
            minutesAgo(42),
            "createdAt",
            minutesAgo(55),
            "note",
            "设备连接区检测到人员作业，调度员已人工接管机器人"));
    insertIfMissing(
        DataCategory.TASK,
        map(
            "id",
            "task_demo_paused",
            "name",
            "核心设备红外测温巡检",
            "routeId",
            "route_demo_003",
            "robotId",
            "robot_demo_005",
            "status",
            "PAUSED",
            "progress",
            43,
            "currentCheckpointSeq",
            1,
            "startedAt",
            minutesAgo(78),
            "createdAt",
            minutesAgo(95),
            "note",
            "等待现场值班员确认核心设备测温点 A 的温升告警"));
    insertIfMissing(
        DataCategory.TASK,
        map(
            "id",
            "task_demo_planned",
            "name",
            "城东核心设备区晚间例行巡检",
            "routeId",
            "route_demo_001",
            "robotId",
            robotProperties.getRobotId(),
            "status",
            "CREATED",
            "progress",
            0,
            "currentCheckpointSeq",
            0,
            "createdAt",
            minutesAgo(18)));
    insertIfMissing(
        DataCategory.TASK,
        map(
            "id",
            "task_demo_cancelled",
            "name",
            "城西辅助设备组专项巡检",
            "routeId",
            "route_demo_002",
            "robotId",
            "robot_demo_006",
            "status",
            "CANCELLED",
            "progress",
            15,
            "currentCheckpointSeq",
            0,
            "createdAt",
            daysAgo(1),
            "completedAt",
            hoursAgo(22),
            "note",
            "受雷雨天气影响取消，已改期"));
    // Historical completed tasks referenced by demo records/alarms (satisfy FK integrity when
    // present).
    insertIfMissing(
        DataCategory.TASK,
        map(
            "id",
            "task_hist_demo_001",
            "name",
            "城东核心设备区例行巡检",
            "routeId",
            "route_demo_001",
            "robotId",
            "robot_demo_007",
            "status",
            "COMPLETED",
            "progress",
            100,
            "createdAt",
            daysAgo(1),
            "completedAt",
            daysAgo(1)));
    insertIfMissing(
        DataCategory.TASK,
        map(
            "id",
            "task_hist_demo_002",
            "name",
            "城西控制室日常巡检",
            "routeId",
            "route_demo_002",
            "robotId",
            "robot_demo_006",
            "status",
            "COMPLETED",
            "progress",
            100,
            "createdAt",
            daysAgo(2),
            "completedAt",
            daysAgo(2)));
    insertIfMissing(
        DataCategory.TASK,
        map(
            "id",
            "task_hist_demo_003",
            "name",
            "城东控制设备专项巡检",
            "routeId",
            "route_demo_001",
            "robotId",
            "robot_demo_007",
            "status",
            "COMPLETED",
            "progress",
            100,
            "createdAt",
            daysAgo(3),
            "completedAt",
            daysAgo(3)));
    insertIfMissing(
        DataCategory.TASK,
        map(
            "id",
            "task_hist_demo_004",
            "name",
            "户外设备巡检",
            "routeId",
            "route_demo_003",
            "robotId",
            "robot_demo_005",
            "status",
            "COMPLETED",
            "progress",
            100,
            "createdAt",
            daysAgo(4),
            "completedAt",
            daysAgo(4)));
    insertIfMissing(
        DataCategory.TASK,
        map(
            "id",
            "task_hist_demo_005",
            "name",
            "控制室夜间巡检",
            "routeId",
            "route_demo_002",
            "robotId",
            "robot_demo_004",
            "status",
            "COMPLETED",
            "progress",
            100,
            "createdAt",
            daysAgo(5),
            "completedAt",
            daysAgo(5)));
    insertIfMissing(
        DataCategory.TASK,
        map(
            "id",
            "task_hist_demo_006",
            "name",
            "城东安全专项巡检",
            "routeId",
            "route_demo_001",
            "robotId",
            robotProperties.getRobotId(),
            "status",
            "COMPLETED",
            "progress",
            100,
            "createdAt",
            daysAgo(6),
            "completedAt",
            daysAgo(6)));
    insertIfMissing(
        DataCategory.TASK,
        map(
            "id",
            "task_hist_demo_007",
            "name",
            "防护装置例行巡检",
            "routeId",
            "route_demo_003",
            "robotId",
            "robot_demo_007",
            "status",
            "COMPLETED",
            "progress",
            100,
            "createdAt",
            daysAgo(7),
            "completedAt",
            daysAgo(7)));
    insertIfMissing(
        DataCategory.TASK,
        map(
            "id",
            "task_hist_demo_008",
            "name",
            "城东核心设备区历史巡检",
            "routeId",
            "route_demo_001",
            "robotId",
            robotProperties.getRobotId(),
            "status",
            "COMPLETED",
            "progress",
            100,
            "createdAt",
            daysAgo(7),
            "completedAt",
            daysAgo(7)));

    event(
        "evt_demo_001",
        "task_demo_active",
        "DISPATCH",
        "任务已下发至巡检机器人 D4",
        null,
        null,
        minutesAgo(42));
    event(
        "evt_demo_002",
        "task_demo_active",
        "ARRIVE",
        "已到达检查点“控制柜 A 区”",
        "控制柜 A 区",
        null,
        minutesAgo(36));
    event(
        "evt_demo_003",
        "task_demo_active",
        "DETECT",
        "已完成控制柜状态与仪表读数识别",
        "控制柜 A 区",
        "https://picsum.photos/seed/demo-switchgear/400/240",
        minutesAgo(33));
    event(
        "evt_demo_004",
        "task_demo_active",
        "ARRIVE",
        "已到达检查点“设备连接区”",
        "设备连接区",
        null,
        minutesAgo(25));
    event(
        "evt_demo_005",
        "task_demo_active",
        "ALARM",
        "检测到现场作业人员，任务转人工接管",
        "设备连接区",
        "https://picsum.photos/seed/demo-helmet/400/240",
        minutesAgo(22));
    event(
        "evt_demo_006",
        "task_demo_paused",
        "PAUSE",
        "等待现场值班员确认核心设备测温点 A 的温升情况",
        "1# 核心设备测温点 A",
        null,
        minutesAgo(16));
  }

  private void event(
      String id,
      String taskId,
      String type,
      String message,
      String checkpointName,
      String imageUrl,
      String createdAt) {
    Map<String, Object> item =
        map("id", id, "taskId", taskId, "type", type, "message", message, "createdAt", createdAt);
    if (checkpointName != null) item.put("checkpointName", checkpointName);
    if (imageUrl != null) item.put("imageUrl", imageUrl);
    insertIfMissing(DataCategory.EVENT, item);
  }

  private void seedDemoAlarms() {
    currentDemoAlarm(
        "alarm_demo_001",
        "task_demo_active",
        "城西控制室日常巡检",
        "设备连接区",
        "HELMET",
        "HIGH",
        "检测到作业人员未佩戴安全帽，已转人工接管",
        "https://picsum.photos/seed/demo-helmet/400/240",
        false,
        minutesAgo(22));
    currentDemoAlarm(
        "alarm_demo_002",
        "task_demo_paused",
        "城南户外设备巡检",
        "1# 核心设备测温点 A",
        "FIRE",
        "CRITICAL",
        "红外画面出现疑似局部过热热点，需立即复核",
        "https://picsum.photos/seed/demo-hotspot/400/240",
        false,
        minutesAgo(16));
    currentDemoAlarm(
        "alarm_demo_003",
        "task_demo_paused",
        "城南户外设备巡检",
        "1# 核心设备测温点 A",
        "OIL_LEAK",
        "HIGH",
        "核心设备底部疑似存在渗油痕迹",
        "https://picsum.photos/seed/demo-oil-leak/400/240",
        false,
        hoursAgo(5));
    currentDemoAlarm(
        "alarm_demo_004",
        "task_demo_cancelled",
        "城西控制室日常巡检",
        "2# 辅助设备组",
        "METER",
        "LOW",
        "压力表读数处于预警区间，建议下次巡检复核",
        "https://picsum.photos/seed/demo-meter/400/240",
        true,
        daysAgo(1));
    currentDemoAlarm(
        "alarm_demo_policy_critical",
        "task_demo_paused",
        "城南户外设备巡检",
        "1# 核心设备测温点 A",
        "FIRE",
        "CRITICAL",
        "【测试】CRITICAL 告警，应自动创建 URGENT 工单",
        "https://picsum.photos/seed/policy-critical/400/240",
        false,
        minutesAgo(1));
    currentDemoAlarm(
        "alarm_demo_policy_high",
        "task_demo_active",
        "城西控制室日常巡检",
        "设备连接区",
        "HELMET",
        "HIGH",
        "【测试】HIGH 告警，等待人工转工单",
        "https://picsum.photos/seed/policy-high/400/240",
        false,
        minutesAgo(2));
    currentDemoAlarm(
        "alarm_demo_policy_low",
        "task_demo_cancelled",
        "城西控制室日常巡检",
        "2# 辅助设备组",
        "METER",
        "LOW",
        "【测试】LOW 告警，等待人工转工单",
        "https://picsum.photos/seed/policy-low/400/240",
        false,
        minutesAgo(3));
    historicalDemoAlarm(
        "alarm_demo_005",
        "task_hist_demo_003",
        "城东核心设备区例行巡检",
        "设备开关",
        "SWITCH",
        "HIGH",
        "设备开关状态与计划状态不一致",
        "https://picsum.photos/seed/demo-switch/400/240",
        true,
        daysAgo(2));
    historicalDemoAlarm(
        "alarm_demo_006",
        "task_hist_demo_004",
        "城南户外设备巡检",
        null,
        "OBSTACLE",
        "MEDIUM",
        "机器人前方发现临时施工围栏，已减速绕行",
        "https://picsum.photos/seed/demo-obstacle/400/240",
        true,
        daysAgo(3));
    historicalDemoAlarm(
        "alarm_demo_007",
        "task_hist_demo_005",
        "城西控制室日常巡检",
        "设备连接区",
        "FOREIGN_OBJECT",
        "MEDIUM",
        "发现设备防护罩附近悬挂异物",
        "https://picsum.photos/seed/demo-foreign-object/400/240",
        false,
        daysAgo(4));
    historicalDemoAlarm(
        "alarm_demo_008",
        "task_hist_demo_006",
        "城东核心设备区例行巡检",
        null,
        "PERSON",
        "MEDIUM",
        "检测到未授权人员进入设备区",
        "https://picsum.photos/seed/demo-person/400/240",
        true,
        daysAgo(5));
    historicalDemoAlarm(
        "alarm_demo_009",
        "task_hist_demo_007",
        "城南户外设备巡检",
        "户外防护装置",
        "METER",
        "LOW",
        "防护装置监测读数轻微波动",
        "https://picsum.photos/seed/demo-arrester/400/240",
        true,
        daysAgo(6));
    historicalDemoAlarm(
        "alarm_demo_policy_history_pending",
        "task_hist_demo_008",
        "城东核心设备区例行巡检",
        "设备开关",
        "SWITCH",
        "MEDIUM",
        "【测试】历史告警，无关联工单",
        "https://picsum.photos/seed/policy-history-pending/400/240",
        true,
        daysAgo(7));
    historicalDemoAlarm(
        "alarm_demo_policy_history",
        "task_hist_demo_008",
        "城东核心设备区例行巡检",
        "设备开关",
        "SWITCH",
        "MEDIUM",
        "【测试】历史告警，未应用转工单规则",
        "https://picsum.photos/seed/policy-history/400/240",
        true,
        daysAgo(7));
    refreshDemoAlarmTimelines();
  }

  /** 演示告警时间轴随启动刷新，保证 7 日趋势图在远程演示环境可见 */
  private void refreshDemoAlarmTimelines() {
    refreshDemoAlarmCreatedAt("alarm_demo_001", minutesAgo(22));
    refreshDemoAlarmCreatedAt("alarm_demo_002", minutesAgo(16));
    refreshDemoAlarmCreatedAt("alarm_demo_003", hoursAgo(5));
    refreshDemoAlarmCreatedAt("alarm_demo_004", daysAgo(1));
    refreshDemoAlarmCreatedAt("alarm_demo_policy_critical", minutesAgo(1));
    refreshDemoAlarmCreatedAt("alarm_demo_policy_high", minutesAgo(2));
    refreshDemoAlarmCreatedAt("alarm_demo_policy_low", minutesAgo(3));
    refreshDemoAlarmCreatedAt("alarm_demo_005", daysAgo(2));
    refreshDemoAlarmCreatedAt("alarm_demo_006", daysAgo(3));
    refreshDemoAlarmCreatedAt("alarm_demo_007", daysAgo(4));
    refreshDemoAlarmCreatedAt("alarm_demo_008", daysAgo(5));
    refreshDemoAlarmCreatedAt("alarm_demo_009", daysAgo(6));
    refreshDemoAlarmCreatedAt("alarm_demo_policy_history_pending", daysAgo(7));
    refreshDemoAlarmCreatedAt("alarm_demo_policy_history", daysAgo(7));
  }

  private void refreshDemoAlarmCreatedAt(String id, String createdAt) {
    if (!dataStore.exists(DataCategory.ALARM, id)) {
      return;
    }
    Map<String, Object> alarm = new LinkedHashMap<>(dataStore.get(DataCategory.ALARM, id));
    alarm.put("createdAt", createdAt);
    dataStore.upsert(DataCategory.ALARM, alarm);
  }

  private void currentDemoAlarm(
      String id,
      String taskId,
      String routeName,
      String checkpointName,
      String type,
      String severity,
      String message,
      String imageUrl,
      boolean acknowledged,
      String createdAt) {
    if (!dataStore.exists(DataCategory.ALARM, id)) {
      alarmService.create(
          demoAlarmItem(
              id,
              taskId,
              routeName,
              checkpointName,
              type,
              severity,
              message,
              imageUrl,
              acknowledged,
              createdAt));
    }
  }

  private void historicalDemoAlarm(
      String id,
      String taskId,
      String routeName,
      String checkpointName,
      String type,
      String severity,
      String message,
      String imageUrl,
      boolean acknowledged,
      String createdAt) {
    insertIfMissing(
        DataCategory.ALARM,
        demoAlarmItem(
            id,
            taskId,
            routeName,
            checkpointName,
            type,
            severity,
            message,
            imageUrl,
            acknowledged,
            createdAt));
  }

  private Map<String, Object> demoAlarmItem(
      String id,
      String taskId,
      String routeName,
      String checkpointName,
      String type,
      String severity,
      String message,
      String imageUrl,
      boolean acknowledged,
      String createdAt) {
    Map<String, Object> item =
        map(
            "id",
            id,
            "taskId",
            taskId,
            "routeName",
            routeName,
            "type",
            type,
            "severity",
            severity,
            "message",
            message,
            "imageUrl",
            imageUrl,
            "acknowledged",
            acknowledged,
            "createdAt",
            createdAt);
    if (checkpointName != null) item.put("checkpointName", checkpointName);
    return item;
  }

  private void seedDemoRecords() {
    demoRecord(
        "record_demo_001",
        "task_hist_demo_001",
        "城东核心设备区例行巡检",
        "Main transformer patrol",
        "巡检机器人 A1",
        1,
        3,
        "31 分钟",
        "完成核心设备区全路线巡检，设备运行正常。",
        daysAgo(1));
    demoRecord(
        "record_demo_002",
        "task_hist_demo_002",
        "城西控制室日常巡检",
        "城西控制室日常巡检",
        "巡检机器人 C3",
        0,
        3,
        "26 分钟",
        "完成控制室与辅助设备组巡检，未发现新增异常。",
        daysAgo(2));
    demoRecord(
        "record_demo_003",
        "task_hist_demo_003",
        "城东控制设备专项巡检",
        "Main transformer patrol",
        "巡检机器人 B2",
        1,
        3,
        "38 分钟",
        "发现设备开关状态异常，已生成复核告警。",
        daysAgo(3));
    demoRecord(
        "record_demo_004",
        "task_hist_demo_004",
        "户外设备巡检",
        "城南户外设备巡检",
        "巡检机器人 E5",
        1,
        3,
        "42 分钟",
        "因施工围栏绕行，已完成设备区巡检。",
        daysAgo(4));
    demoRecord(
        "record_demo_005",
        "task_hist_demo_005",
        "控制室夜间巡检",
        "城西控制室日常巡检",
        "巡检机器人 D4",
        1,
        3,
        "29 分钟",
        "识别到设备防护罩附近异物，已通知现场清理。",
        daysAgo(5));
    demoRecord(
        "record_demo_006",
        "task_hist_demo_006",
        "城东安全专项巡检",
        "Main transformer patrol",
        "巡检机器人 A1",
        1,
        3,
        "33 分钟",
        "发现未授权人员进入设备区，安保已处置。",
        daysAgo(6));
    demoRecord(
        "record_demo_007",
        "task_hist_demo_007",
        "防护装置例行巡检",
        "城南户外设备巡检",
        "巡检机器人 G7",
        1,
        3,
        "36 分钟",
        "防护装置读数轻微波动，已纳入趋势观察。",
        daysAgo(7));
  }

  private void demoRecord(
      String id,
      String taskId,
      String taskName,
      String routeName,
      String robotName,
      int alarmCount,
      int checkpointCount,
      String duration,
      String summary,
      String completedAt) {
    insertIfMissing(
        DataCategory.RECORD,
        map(
            "id",
            id,
            "taskId",
            taskId,
            "taskName",
            taskName,
            "routeName",
            routeName,
            "robotName",
            robotName,
            "alarmCount",
            alarmCount,
            "checkpointCount",
            checkpointCount,
            "duration",
            duration,
            "summary",
            summary,
            "completedAt",
            completedAt,
            "createdAt",
            completedAt));
  }

  private void seedDemoWorkOrders() {
    // CRITICAL auto-conversion may already create wo_alarm_{alarmId}; skip duplicate alarm links.
    insertWorkOrderIfAlarmFree(
        map(
            "id",
            "wo_demo_001",
            "alarmId",
            "alarm_demo_002",
            "title",
            "核心设备测温点 A过热热点紧急复核",
            "description",
            "立即安排现场人员复核红外热点及温升数据。",
            "locationDescription",
            "城南作业区 / 户外核心设备区 / 1# 核心设备测温点 A / 接线区域",
            "source",
            "AUTO",
            "status",
            "PROCESSING",
            "priority",
            "URGENT",
            "assigneeId",
            "user_dispatcher",
            "assigneeName",
            "张调度",
            "createdById",
            "user_admin",
            "createdByName",
            "系统管理员",
            "createdAt",
            minutesAgo(14),
            "updatedAt",
            minutesAgo(6)));
    insertWorkOrderIfAlarmFree(
        map(
            "id",
            "wo_demo_002",
            "alarmId",
            "alarm_demo_003",
            "title",
            "核心设备渗油痕迹现场检查",
            "description",
            "检查核心设备底部油位、密封件与地面油迹。",
            "locationDescription",
            "城南作业区 / 户外核心设备区 / 1# 核心设备测温点 A / 本体底部",
            "source",
            "MANUAL",
            "status",
            "REVIEW",
            "priority",
            "HIGH",
            "assigneeName",
            "王运维",
            "createdById",
            "user_dispatcher",
            "createdByName",
            "张调度",
            "resolution",
            "现场未发现持续渗漏，已清洁油迹并安排 24 小时复测。",
            "review",
            map(
                "conclusion",
                "PARTIALLY_RESOLVED",
                "onsiteFinding",
                "复核核心设备本体底部、油位计和密封件，未发现持续渗漏。",
                "handlingMeasures",
                "已清洁历史油迹并完成油位复测，当前读数正常。",
                "followUpPlan",
                "安排 24 小时后复测油位与地面油迹。",
                "submittedById",
                "user_dispatcher",
                "submittedByName",
                "王运维",
                "submittedAt",
                hoursAgo(2)),
            "createdAt",
            hoursAgo(5),
            "updatedAt",
            hoursAgo(2)));
    insertWorkOrderIfAlarmFree(
        map(
            "id",
            "wo_demo_003",
            "alarmId",
            "alarm_demo_005",
            "title",
            "设备开关状态核验",
            "description",
            "核对调度指令、开关位置与状态反馈。",
            "locationDescription",
            "城东 设备操作区 / 设备开关 / 控制端子箱",
            "source",
            "MANUAL",
            "status",
            "CLOSED",
            "priority",
            "HIGH",
            "assigneeName",
            "陈检修",
            "createdById",
            "user_dispatcher",
            "createdByName",
            "张调度",
            "resolution",
            "二次辅助接点误报，已完成更换并验证。",
            "createdAt",
            daysAgo(2),
            "updatedAt",
            daysAgo(1),
            "closedAt",
            daysAgo(1)));
    insertWorkOrderIfAlarmFree(
        map(
            "id",
            "wo_demo_004",
            "alarmId",
            "alarm_demo_007",
            "title",
            "设备防护罩异物清理",
            "description",
            "安排现场人员清理设备防护罩附近悬挂异物。",
            "locationDescription",
            "城西作业区 / 控制室 / 设备连接区 / 设备防护罩附近",
            "source",
            "MANUAL",
            "status",
            "PENDING",
            "priority",
            "MEDIUM",
            "createdById",
            "user_dispatcher",
            "createdByName",
            "张调度",
            "createdAt",
            daysAgo(4),
            "updatedAt",
            daysAgo(4)));
    insertWorkOrderIfAlarmFree(
        map(
            "id",
            "wo_demo_policy_history",
            "alarmId",
            "alarm_demo_policy_history",
            "title",
            "历史告警工单",
            "description",
            "【测试】用于验证缺少转单来源时的“已有工单”展示。",
            "source",
            "MANUAL",
            "status",
            "CLOSED",
            "priority",
            "MEDIUM",
            "assigneeName",
            "陈检修",
            "createdById",
            "user_dispatcher",
            "createdByName",
            "张调度",
            "createdAt",
            daysAgo(7),
            "updatedAt",
            daysAgo(6),
            "closedAt",
            daysAgo(6)));
  }

  private void insertWorkOrderIfAlarmFree(Map<String, Object> item) {
    String id = String.valueOf(item.get("id"));
    if (dataStore.exists(DataCategory.WORK_ORDER, id)) {
      return;
    }
    Object alarmId = item.get("alarmId");
    if (alarmId != null) {
      boolean alarmTaken =
          dataStore.list(DataCategory.WORK_ORDER).stream()
              .anyMatch(
                  order -> String.valueOf(alarmId).equals(String.valueOf(order.get("alarmId"))));
      if (alarmTaken) {
        return;
      }
    }
    dataStore.upsert(DataCategory.WORK_ORDER, item);
  }

  private void seedDemoNotifications() {
    demoNotification(
        "ntf_demo_001",
        "user_dispatcher",
        "ALARM",
        "核心设备热点待复核",
        "城南作业区 1# 核心设备测温点 A 出现疑似过热热点。",
        "/alarms",
        false,
        minutesAgo(15));
    demoNotification(
        "ntf_demo_002",
        "user_dispatcher",
        "WORKORDER",
        "紧急工单已自动创建",
        "工单 wo_alarm_alarm_demo_002 已由系统自动创建，待调度员处理。",
        "/workorders",
        false,
        minutesAgo(12));
    demoNotification(
        "ntf_demo_003",
        "user_admin",
        "SYSTEM",
        "今日巡检运行概览",
        "当前 2 项任务处于人工干预状态，请关注处置进展。",
        "/dashboard",
        false,
        minutesAgo(10));
    demoNotification(
        "ntf_demo_004",
        "user_dispatcher",
        "TASK",
        "夜间例行巡检待下发",
        "城东核心设备区晚间例行巡检已创建。",
        "/tasks",
        true,
        minutesAgo(18));
  }

  private void demoNotification(
      String id,
      String userId,
      String type,
      String title,
      String content,
      String link,
      boolean read,
      String createdAt) {
    insertIfMissing(
        DataCategory.NOTIFICATION,
        map(
            "id",
            id,
            "userId",
            userId,
            "type",
            type,
            "title",
            title,
            "content",
            content,
            "read",
            read,
            "link",
            link,
            "createdAt",
            createdAt));
  }

  private void seedDemoAgentSession() {
    String sessionId = "agent_session_demo_001";
    String runId = "agent_run_demo_001";
    insertIfMissing(
        DataCategory.AGENT_SESSION,
        map(
            "id",
            sessionId,
            "title",
            "告警处置：核心设备测温点 A过热热点",
            "inputType",
            "ALARM",
            "taskId",
            "task_demo_paused",
            "alarmId",
            "alarm_demo_002",
            "prompt",
            "优先判断是否需要安排现场紧急复核。",
            "status",
            "SUCCEEDED",
            "createdById",
            "user_dispatcher",
            "createdAt",
            hoursAgo(3),
            "updatedAt",
            hoursAgo(2)));
    insertIfMissing(
        DataCategory.AGENT_RUN,
        map(
            "id",
            runId,
            "sessionId",
            sessionId,
            "status",
            "SUCCEEDED",
            "startedAt",
            hoursAgo(3),
            "completedAt",
            hoursAgo(2),
            "steps",
            List.of(
                agentStep(
                    "agent_step_demo_001",
                    runId,
                    sessionId,
                    "RUN_STARTED",
                    "Agent 开始巡检处置分析",
                    hoursAgo(3)),
                agentStep(
                    "agent_step_demo_002",
                    runId,
                    sessionId,
                    "TOOL_COMPLETED",
                    "已完成任务、告警与工单上下文查询",
                    hoursAgo(3)),
                agentStep(
                    "agent_step_demo_003",
                    runId,
                    sessionId,
                    "LLM_ANALYZED",
                    "已生成缺陷研判：核心设备局部过热风险",
                    hoursAgo(2)),
                agentStep(
                    "agent_step_demo_004",
                    runId,
                    sessionId,
                    "RUN_SUCCEEDED",
                    "Agent 分析完成，等待人工确认建议动作",
                    hoursAgo(2))),
            "summary",
            map(
                "defectLevel",
                "CRITICAL",
                "cause",
                "红外画面显示核心设备测温点 A接线区域温度异常升高，存在局部过热风险。",
                "recommendedActions",
                List.of("立即安排现场红外复测", "核查设备运行参数和连接件紧固状态", "复测前保持该区域重点监视"),
                "citations",
                List.of("告警截图", "巡检任务上下文", "红外复核结果"),
                "confidence",
                0.91)));
    insertIfMissing(
        DataCategory.AGENT_EVIDENCE,
        map(
            "id",
            "agent_ev_demo_001",
            "sessionId",
            sessionId,
            "runId",
            runId,
            "type",
            "ALARM",
            "sourceId",
            "alarm_demo_002",
            "title",
            "告警证据",
            "content",
            "核心设备测温点 A 出现疑似局部过热热点，告警等级为 CRITICAL。",
            "imageUrl",
            "https://picsum.photos/seed/demo-hotspot/400/240",
            "payload",
            map("alarmId", "alarm_demo_002"),
            "createdAt",
            hoursAgo(3)));
    insertIfMissing(
        DataCategory.AGENT_EVIDENCE,
        map(
            "id",
            "agent_ev_demo_002",
            "sessionId",
            sessionId,
            "runId",
            runId,
            "type",
            "TASK",
            "sourceId",
            "task_demo_paused",
            "title",
            "任务上下文",
            "content",
            "任务已在 1# 核心设备测温点 A检查点暂停，等待现场值班员确认。",
            "payload",
            map("taskId", "task_demo_paused"),
            "createdAt",
            hoursAgo(3)));
    insertIfMissing(
        DataCategory.AGENT_EVIDENCE,
        map(
            "id",
            "agent_ev_demo_003",
            "sessionId",
            sessionId,
            "runId",
            runId,
            "type",
            "LOCATE_ANYTHING",
            "sourceId",
            "alarm_demo_002",
            "title",
            "告警图像复核",
            "content",
            "热点区域置信度 0.91，建议紧急现场复核。",
            "imageUrl",
            "https://picsum.photos/seed/demo-hotspot/400/240",
            "payload",
            map("score", 0.91),
            "createdAt",
            hoursAgo(2)));
    insertIfMissing(
        DataCategory.AGENT_ACTION,
        map(
            "id",
            "agent_act_demo_001",
            "sessionId",
            sessionId,
            "runId",
            runId,
            "type",
            "PUSH_NOTIFICATION",
            "status",
            "PENDING",
            "title",
            "推送核心设备热点处置通知",
            "description",
            "向调度员推送 Agent 研判摘要，等待人工确认。",
            "payload",
            map(
                "userId",
                "user_dispatcher",
                "type",
                "AGENT",
                "title",
                "核心设备热点处置建议",
                "content",
                "请立即安排现场红外复测。",
                "link",
                "/agents"),
            "createdAt",
            hoursAgo(2),
            "updatedAt",
            hoursAgo(2)));
  }

  private Map<String, Object> agentStep(
      String id, String runId, String sessionId, String type, String message, String createdAt) {
    return map(
        "id",
        id,
        "runId",
        runId,
        "sessionId",
        sessionId,
        "type",
        type,
        "message",
        message,
        "payload",
        map(),
        "createdAt",
        createdAt);
  }

  private void insertIfMissing(String category, Map<String, Object> item) {
    String id = String.valueOf(item.get("id"));
    if (!dataStore.exists(category, id)) {
      dataStore.upsert(category, item);
    }
  }

  private String daysAgo(int days) {
    return Instant.now().minusSeconds(days * 86400L).toString();
  }

  private String hoursAgo(int hours) {
    return Instant.now().minusSeconds(hours * 3600L).toString();
  }

  private String minutesAgo(int minutes) {
    return Instant.now().minusSeconds(minutes * 60L).toString();
  }

  private void ensureSingleRobot() {
    String robotId = robotProperties.getRobotId();
    if (dataStore.find(DataCategory.ROBOT, robotId) != null) return;
    // Simulation keeps seed ONLINE for dispatch demos/tests; bridge starts OFFLINE until heartbeat.
    String status = robotProperties.isBridgeMode() ? "OFFLINE" : "ONLINE";
    robot(
        robotId,
        "智能巡检机器人",
        "Jetson Orin + ZLAC8015D",
        "YLHB-001",
        status,
        null,
        "ROS2 Humble");
  }

  private void robot(
      String id,
      String name,
      String model,
      String serialNo,
      String status,
      Map<String, Object> position,
      String firmware) {
    Map<String, Object> item =
        map(
            "id",
            id,
            "name",
            name,
            "model",
            model,
            "serialNo",
            serialNo,
            "status",
            status,
            "firmware",
            firmware,
            "lastOnlineAt",
            Instant.now().toString(),
            "createdAt",
            Instant.now().toString());
    if (position != null) {
      item.put("position", position);
    }
    dataStore.upsert(DataCategory.ROBOT, item);
  }

  private void template(
      String id,
      String name,
      String scope,
      List<String> types,
      String description,
      Map<String, Object> prompts,
      String createdAt) {
    dataStore.upsert(
        DataCategory.DETECTION_TEMPLATE,
        map(
            "id",
            id,
            "name",
            name,
            "scope",
            scope,
            "types",
            types,
            "description",
            description,
            "prompts",
            prompts,
            "createdAt",
            createdAt));
  }

  private void routeDemo() {
    Map<String, Object> c = latLng(30.2741, 120.1551);
    double d = 0.0003;
    List<Map<String, Object>> path =
        List.of(
            c,
            latLng(30.2741 + d, 120.1551 + d * 0.5),
            latLng(30.2741 + d * 0.5, 120.1551 + d),
            latLng(30.2741 - d * 0.3, 120.1551 + d * 0.8));
    List<Map<String, Object>> cps =
        List.of(
            map(
                "id",
                "cp_demo_001",
                "routeId",
                "route_demo_001",
                "name",
                "1# 核心设备",
                "seq",
                1,
                "position",
                path.get(1),
                "pan",
                45,
                "tilt",
                -20,
                "dwellSeconds",
                25,
                "detections",
                detectionItems("SWITCH", "METER", "OIL_LEAK", "FIRE", "FOREIGN_OBJECT")),
            map(
                "id",
                "cp_demo_002",
                "routeId",
                "route_demo_001",
                "name",
                "设备开关",
                "seq",
                2,
                "position",
                path.get(2),
                "pan",
                90,
                "tilt",
                -15,
                "dwellSeconds",
                30,
                "detections",
                detectionItems("SWITCH", "METER", "OIL_LEAK", "FIRE", "FOREIGN_OBJECT")),
            map(
                "id",
                "cp_demo_003",
                "routeId",
                "route_demo_001",
                "name",
                "辅助设备组",
                "seq",
                3,
                "position",
                path.get(3),
                "pan",
                120,
                "tilt",
                -25,
                "dwellSeconds",
                20,
                "detections",
                detectionItems("SWITCH", "METER", "OIL_LEAK", "FIRE", "FOREIGN_OBJECT")));
    Map<String, Object> executorJson = rosRouteDemo();
    dataStore.upsert(
        DataCategory.ROUTE,
        map(
            "id",
            "route_demo_001",
            "name",
            "Main transformer patrol",
            "description",
            "ROS demo route",
            "path",
            path,
            "mapMode",
            "ros2d",
            "routeDetections",
            detectionItems("PERSON", "HELMET", "OBSTACLE", "FIRE"),
            "checkpoints",
            cps,
            "executorJson",
            executorJson,
            "rosRoute",
            executorJson,
            "createdAt",
            "2026-03-01T08:00:00Z"));
  }

  private Map<String, Object> rosRouteDemo() {
    return map(
        "version", 2,
        "frame_id", "map",
        "active_route_id", "route_patrol_001",
        "start_pose",
            map(
                "name",
                "Initial pose",
                "pose",
                map("x", 0.5, "y", -0.5, "yaw", 0.2),
                "publish_initial_pose",
                true,
                "covariance",
                map("x", 0.25, "y", 0.25, "yaw", 0.0685)),
        "targets",
            List.of(
                map(
                    "id",
                    "target_001",
                    "name",
                    "Target 1",
                    "pose",
                    map("x", 2.5, "y", 0.8, "yaw", 1.2),
                    "task_duration_sec",
                    25),
                map(
                    "id",
                    "target_002",
                    "name",
                    "Target 2",
                    "pose",
                    map("x", 4.2, "y", -0.6, "yaw", 0.5),
                    "task_duration_sec",
                    30),
                map(
                    "id",
                    "target_003",
                    "name",
                    "Target 3",
                    "pose",
                    map("x", 1.8, "y", 1.5, "yaw", -0.8),
                    "task_duration_sec",
                    20)),
        "routes",
            List.of(
                map(
                    "id",
                    "route_patrol_001",
                    "name",
                    "Main patrol route",
                    "target_ids",
                    List.of("target_001", "target_002", "target_003"),
                    "return_to_start",
                    true,
                    "loop",
                    map("enabled", false, "wait_sec", 600, "max_cycles", 0),
                    "goal_timeout_sec",
                    120,
                    "max_retries_per_checkpoint",
                    1,
                    "failure_policy",
                    "abort_and_return_home")),
        "schedules", List.of());
  }

  private void alarm(
      String id,
      String taskId,
      String routeName,
      String checkpointName,
      String type,
      String severity,
      String message,
      String imageUrl,
      boolean acknowledged) {
    Map<String, Object> item =
        map(
            "id",
            id,
            "taskId",
            taskId,
            "routeName",
            routeName,
            "type",
            type,
            "severity",
            severity,
            "message",
            message,
            "imageUrl",
            imageUrl,
            "acknowledged",
            acknowledged,
            "createdAt",
            Instant.now().minusSeconds(3600).toString());
    if (checkpointName != null) {
      item.put("checkpointName", checkpointName);
    }
    dataStore.upsert(DataCategory.ALARM, item);
  }

  private void record(
      String id,
      String taskId,
      String taskName,
      String routeName,
      String robotName,
      int alarmCount,
      int checkpointCount,
      String duration,
      String summary) {
    dataStore.upsert(
        DataCategory.RECORD,
        map(
            "id",
            id,
            "taskId",
            taskId,
            "taskName",
            taskName,
            "routeName",
            routeName,
            "robotName",
            robotName,
            "alarmCount",
            alarmCount,
            "checkpointCount",
            checkpointCount,
            "duration",
            duration,
            "summary",
            summary,
            "completedAt",
            Instant.now().minusSeconds(172800).toString(),
            "createdAt",
            Instant.now().minusSeconds(172800).toString()));
  }

  private void notification(
      String id, String userId, String type, String title, String content, String link) {
    dataStore.upsert(
        DataCategory.NOTIFICATION,
        map(
            "id",
            id,
            "userId",
            userId,
            "type",
            type,
            "title",
            title,
            "content",
            content,
            "read",
            false,
            "link",
            link,
            "createdAt",
            Instant.now().toString()));
  }

  private List<Map<String, Object>> detectionItems(String... types) {
    return List.of(types).stream()
        .map(
            type -> {
              Map<String, Object> item = map("type", type, "enabled", true, "threshold", 0.75);
              if ("SWITCH".equals(type)) {
                item.put("prompt", "设备开关的操作手柄、连杆和状态标识所在区域");
              } else if ("METER".equals(type)) {
                item.put("prompt", "圆形机械压力表的完整表盘和指针区域");
              } else if ("OIL_LEAK".equals(type)) {
                item.put("prompt", "设备表面、法兰、阀门、接口或底部可见的油渍、油迹或积油区域");
              } else if ("FIRE".equals(type)) {
                item.put("prompt", "图像中清晰可见的火焰、火光或明显烟雾区域");
              } else if ("FOREIGN_OBJECT".equals(type)) {
                item.put("prompt", "设备操作区域内不属于设备本体的遗留物，例如工具、纸箱、塑料袋、布料或其他杂物");
              }
              return item;
            })
        .toList();
  }

  private Map<String, Object> latLng(double lat, double lng) {
    return map("lat", lat, "lng", lng);
  }

  private Map<String, Object> map(Object... values) {
    Map<String, Object> item = new LinkedHashMap<>();
    for (int i = 0; i + 1 < values.length; i += 2) {
      item.put(values[i].toString(), values[i + 1]);
    }
    return item;
  }
}
