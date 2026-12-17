package com.inspection.platform.robot;

import com.inspection.platform.business.CrudSupport;
import com.inspection.platform.common.ApiException;
import com.inspection.platform.common.ApiResponse;
import com.inspection.platform.common.ListQuery;
import com.inspection.platform.common.PageResult;
import com.inspection.platform.common.ResourceChangeEvent;
import com.inspection.platform.data.DataCategory;
import com.inspection.platform.data.DataStoreService;
import com.inspection.platform.security.CurrentUser;
import com.inspection.platform.user.Permission;
import com.inspection.platform.user.PermissionService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/robots")
public class RobotController extends CrudSupport {
  private static final Set<String> PROTECTED_CAPABILITY_FIELDS = Set.of(
    "localConfirmStartEnabled", "supportsLocalConfirmStart", "supportsRemoteImmediateStart",
    "reportedSupportsLocalConfirmStart", "reportedSupportsRemoteImmediateStart",
    "localConfirmProtocolVersion", "localConfirmProtocolCompatible",
    "localConfirmStartReady", "localConfirmStartError", "capabilityReportedAt");

  private final PermissionService permissionService;
  private final CurrentUser currentUser;
  private final SimpMessagingTemplate messagingTemplate;
  private final RobotProperties robotProperties;
  private final RobotLocalConfirmPolicyService localConfirmPolicyService;

  public RobotController(DataStoreService dataStore, PermissionService permissionService, CurrentUser currentUser,
      SimpMessagingTemplate messagingTemplate, RobotProperties robotProperties,
      RobotLocalConfirmPolicyService localConfirmPolicyService) {
    super(dataStore);
    this.permissionService = permissionService;
    this.currentUser = currentUser;
    this.messagingTemplate = messagingTemplate;
    this.robotProperties = robotProperties;
    this.localConfirmPolicyService = localConfirmPolicyService;
  }

  @GetMapping
  public ApiResponse<PageResult<Map<String, Object>>> listRobots(ListQuery query) {
    permissionService.require(currentUser.get(), Permission.TASK_VIEW);
    PageResult<Map<String, Object>> result = page(DataCategory.ROBOT, query, "status");
    return ApiResponse.ok(new PageResult<>(
      result.items().stream().map(localConfirmPolicyService::decorate).toList(),
      result.total(), result.page(), result.size(), result.hasMore(), result.nextCursor()));
  }

  @GetMapping("/{id}")
  public ApiResponse<Map<String, Object>> robot(@PathVariable String id) {
    return ApiResponse.ok(localConfirmPolicyService.decorate(dataStore.get(DataCategory.ROBOT, id)));
  }

  @PostMapping
  public ApiResponse<Map<String, Object>> createRobot(@RequestBody Map<String, Object> body) {
    permissionService.require(currentUser.get(), Permission.ROBOT_MANAGE);
    if (!robotProperties.isAllowRegistration()) {
      throw ApiException.badRequest("当前为单机器人管理模式，不支持注册新机器人");
    }
    rejectProtectedCapabilityFields(body);
    body.putIfAbsent("status", "OFFLINE");
    body.put("localConfirmStartEnabled", false);
    Map<String, Object> robot = create(DataCategory.ROBOT, "robot", body);
    publishRobot(robot);
    return ApiResponse.ok(localConfirmPolicyService.decorate(robot));
  }

  @PatchMapping("/{id}")
  public ApiResponse<Map<String, Object>> updateRobot(@PathVariable String id, @RequestBody Map<String, Object> body) {
    permissionService.require(currentUser.get(), Permission.ROBOT_MANAGE);
    rejectProtectedCapabilityFields(body);
    Map<String, Object> robot = update(DataCategory.ROBOT, id, body);
    publishRobot(robot);
    return ApiResponse.ok(localConfirmPolicyService.decorate(robot));
  }

  @PatchMapping("/{id}/local-confirm-start-policy")
  public ApiResponse<Map<String, Object>> updateLocalConfirmStartPolicy(
      @PathVariable String id, @Valid @RequestBody LocalConfirmStartPolicyRequest request) {
    permissionService.require(currentUser.get(), Permission.ROBOT_MANAGE);
    Map<String, Object> robot = localConfirmPolicyService.update(id, request.enabled(), currentUser.get());
    publishRobot(robot);
    return ApiResponse.ok(robot);
  }

  @DeleteMapping("/{id}")
  public ApiResponse<Void> deleteRobot(@PathVariable String id) {
    permissionService.require(currentUser.get(), Permission.ROBOT_MANAGE);
    if (!robotProperties.isAllowRegistration()) {
      throw ApiException.badRequest("当前为单机器人管理模式，不支持删除机器人");
    }
    ensureRobotNotBusy(id, "删除");
    delete(DataCategory.ROBOT, id);
    return ApiResponse.ok();
  }

  @GetMapping("/{id}/telemetry")
  public ApiResponse<Map<String, Object>> telemetry(@PathVariable String id) {
    return ApiResponse.ok(dataStore.get(DataCategory.ROBOT, id));
  }

  private void rejectProtectedCapabilityFields(Map<String, Object> body) {
    if (body.keySet().stream().anyMatch(PROTECTED_CAPABILITY_FIELDS::contains)) {
      throw ApiException.badRequest("启动能力和管理员审批只能通过设备 heartbeat 与专用审批接口修改");
    }
  }

  private String text(Object value) {
    if (value == null || value.toString().isBlank() || "null".equals(value.toString())) return null;
    return value.toString();
  }

  private void ensureRobotNotBusy(String robotId, String operation) {
    boolean active = dataStore.list(DataCategory.TASK).stream()
      .anyMatch(task -> robotId.equals(String.valueOf(task.get("robotId"))) && isActiveStatus(String.valueOf(task.get("status"))));
    if (active) {
      throw ApiException.badRequest("机器人正在执行任务，不能" + operation);
    }
  }

  private boolean isActiveStatus(String status) {
    return List.of("DISPATCHED", "RUNNING", "PAUSED", "MANUAL_TAKEOVER").contains(status);
  }

  private void publishRobot(Map<String, Object> robot) {
    ResourceChangeEvent event = ResourceChangeEvent.updated("robot", robot.get("id"));
    messagingTemplate.convertAndSend("/topic/robots/" + robot.get("id"), event);
    messagingTemplate.convertAndSend("/topic/robots", event);
  }

  public record LocalConfirmStartPolicyRequest(@NotNull(message = "enabled 不能为空") Boolean enabled) {}
}
