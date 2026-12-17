package com.inspection.platform.robot;

import com.inspection.platform.common.ApiException;
import com.inspection.platform.common.ApiResponse;
import com.inspection.platform.security.CurrentUser;
import com.inspection.platform.user.Permission;
import com.inspection.platform.user.PermissionService;
import java.net.URI;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;

@RestController
public class RobotConnectionController {
  public record Connection(String deviceId, String host) {}

  private final CurrentUser user;
  private final PermissionService permissions;
  private final RobotBridgeIdMapper ids;
  private final String robotId;
  private final String previewUrl;

  public RobotConnectionController(CurrentUser user, PermissionService permissions, RobotBridgeIdMapper ids,
      @Value("${app.robot.preview-robot-id:}") String robotId,
      @Value("${app.robot.preview-url:}") String previewUrl) {
    this.user = user;
    this.permissions = permissions;
    this.ids = ids;
    this.robotId = robotId;
    this.previewUrl = previewUrl;
  }

  @GetMapping("/api/v1/robots/{id}/connection")
  public ResponseEntity<ApiResponse<Connection>> connection(@PathVariable String id) {
    var operator = user.get();
    permissions.require(operator, Permission.ROBOT_MANAGE);
    permissions.requireAdmin(operator);
    if (!id.equals(robotId)) throw ApiException.notFound("设备未配置实时接口");
    // Never return URL credentials, query parameters or the operations token.
    String host;
    try {
      host = URI.create(previewUrl).getHost();
    } catch (IllegalArgumentException e) {
      host = null;
    }
    return ResponseEntity.ok().cacheControl(CacheControl.noStore())
        .body(ApiResponse.ok(new Connection(ids.toBridgeId(id), host)));
  }
}
