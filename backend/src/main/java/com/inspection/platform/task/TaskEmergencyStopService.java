package com.inspection.platform.task;

import com.inspection.platform.common.ApiException;
import com.inspection.platform.notification.NotificationService;
import com.inspection.platform.user.UserEntity;
import com.inspection.platform.user.UserRepository;
import com.inspection.platform.user.Permission;
import com.inspection.platform.user.PermissionService;
import java.util.Map;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class TaskEmergencyStopService {
  private final TaskExecutionLifecycleService executionLifecycleService;
  private final TaskExecutionControlService executionControlService;
  private final TaskService taskService;
  private final NotificationService notificationService;
  private final UserRepository userRepository;
  private final PermissionService permissions;

  public TaskEmergencyStopService(
      TaskExecutionLifecycleService executionLifecycleService,
      TaskExecutionControlService executionControlService,
      TaskService taskService,
      NotificationService notificationService,
      UserRepository userRepository, PermissionService permissions) {
    this.executionLifecycleService = executionLifecycleService;
    this.executionControlService = executionControlService;
    this.taskService = taskService;
    this.notificationService = notificationService;
    this.userRepository = userRepository;
    this.permissions = permissions;
  }

  @Transactional
  public Map<String, Object> emergencyStop(String taskId, String idempotencyKey, String reason, UserEntity operator) {
    String normalized = reason == null ? "" : reason.replaceAll("[\\r\\n]+", " ").trim();
    if (normalized.isBlank()) {
      throw ApiException.badRequest("远程急停必须提供原因");
    }
    if (normalized.length() > 500) {
      throw ApiException.badRequest("远程急停原因不能超过 500 个字符");
    }

    Map<String, Object> result;
    if (!executionLifecycleService.hasExecution(taskId)) {
      result = taskService.emergencyStop(taskId, normalized, operator);
    } else {
      result = executionControlService.request(
        taskId,
        TaskExecutionControlAction.ESTOP,
        idempotencyKey,
        normalized,
        operator
      );
      String operatorName = nonBlank(operator.getDisplayName()) ? operator.getDisplayName() : operator.getUsername();
      taskService.recordAuditEvent(
        taskId,
        "ESTOP",
        "已发起远程急停，等待机器人 ACK/确认。原因：" + normalized + "（操作人：" + operatorName + "）"
      );
    }
    notifyOperators(taskId, normalized, operator);
    return result;
  }

  private void notifyOperators(String taskId, String reason, UserEntity operator) {
    String operatorName = nonBlank(operator.getDisplayName()) ? operator.getDisplayName() : operator.getUsername();
    String title = "任务远程急停";
    String content = operatorName + " 对任务 " + taskId + " 发起远程急停：" + reason;
    String link = "/tasks/" + taskId;
    for (UserEntity user : userRepository.findByEnabledTrue()) {
      var grants = permissions.permissionValuesFor(user);
      if (grants.contains(Permission.TASK_CONTROL.value()) || grants.contains(Permission.TASK_ESTOP.value())) {
        notificationService.push(user.getId(), "TASK", title, content, link);
      }
    }
  }

  private static boolean nonBlank(String value) {
    return value != null && !value.isBlank();
  }
}
