package com.inspection.platform.robot;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.inspection.platform.common.ApiException;
import com.inspection.platform.common.ApiResponse;
import com.inspection.platform.security.CurrentUser;
import com.inspection.platform.user.Permission;
import com.inspection.platform.user.PermissionService;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/robots/{id}/operations")
public class RobotMappingController {
  private final HttpClient client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(2)).build();
  private final CurrentUser user;
  private final PermissionService permissions;
  private final ObjectMapper mapper;
  private final String robotId, token;
  private final RobotEndpoint endpoint;

  public RobotMappingController(CurrentUser user, PermissionService permissions, ObjectMapper mapper,
      @Value("${app.robot.preview-robot-id:}") String robotId, RobotEndpoint endpoint,
      @Value("${app.robot.operations-token:}") String token) {
    this.user = user;
    this.permissions = permissions;
    this.mapper = mapper;
    this.robotId = robotId;
    this.endpoint = endpoint;
    this.token = token;
  }

  @GetMapping(params = "active=true")
  public ResponseEntity<ApiResponse<JsonNode>> active(@PathVariable String id) {
    return forward(id, "?active=true", null);
  }

  @GetMapping("/{opId}")
  public ResponseEntity<ApiResponse<JsonNode>> detail(@PathVariable String id, @PathVariable UUID opId) {
    return forward(id, "/" + opId, null);
  }

  @PostMapping
  public ResponseEntity<ApiResponse<JsonNode>> submit(@PathVariable String id, @RequestBody JsonNode body) {
    UUID requestId;
    try {
      requestId = UUID.fromString(body.path("requestId").asText());
    } catch (IllegalArgumentException e) {
      throw ApiException.badRequest("requestId 必须为 UUID");
    }
    var operation = mapper.createObjectNode();
    operation.set("kind", body.path("kind"));
    operation.set("params", body.path("params"));
    return forward(id, "/" + requestId, operation);
  }

  private ResponseEntity<ApiResponse<JsonNode>> forward(String id, String suffix, JsonNode body) {
    var operator = user.get();
    permissions.require(operator, Permission.ROBOT_MANAGE);
    if (body != null) permissions.require(operator, Permission.ROUTE_EDIT);
    if (body != null && "AUTO_LOCALIZE".equals(body.path("kind").asText()))
      permissions.require(operator, Permission.TASK_START_REMOTE);
    if (!id.equals(robotId)) throw ApiException.notFound("设备未配置建图接口");
    String previewUrl = endpoint.url(id);
    if (previewUrl.isBlank() || token.isBlank()) throw ApiException.serviceUnavailable("未启用建图作业");
    var req = HttpRequest.newBuilder(URI.create(previewUrl).resolve("/adapter/v1/operations" + suffix))
        .timeout(Duration.ofSeconds(5)).header("Authorization", "Bearer " + token)
        .header("X-Operator", operator.getId());
    if (body != null) req.header("Content-Type", "application/json").PUT(HttpRequest.BodyPublishers.ofString(body.toString()));
    try {
      var response = body == null
          ? RobotHttpRead.get(client, req.build(), HttpResponse.BodyHandlers.ofString())
          : client.send(req.build(), HttpResponse.BodyHandlers.ofString());
      var payload = mapper.readTree(response.body());
      int status = response.statusCode();
      if (status >= 400) {
        String reason = payload.path("reason").asText("ADAPTER_UNAVAILABLE");
        return ResponseEntity.status(status).body(new ApiResponse<>(status, reason, payload));
      }
      return ResponseEntity.status(status).body(ApiResponse.ok(payload));
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
    } catch (IOException e) {
      throw ApiException.serviceUnavailable("设备通信中断，可用原请求编号查询作业");
    }
    throw ApiException.serviceUnavailable("建图请求中断");
  }
}
