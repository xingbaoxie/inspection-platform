package com.inspection.platform.mapasset;

import com.inspection.platform.common.ApiException;
import com.inspection.platform.common.ApiResponse;
import com.inspection.platform.data.DataCategory;
import com.inspection.platform.data.DataStoreService;
import com.inspection.platform.robot.RobotBridgeIdMapper;
import java.io.IOException;
import java.net.URI;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.Map;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

@RestController
@RequestMapping("/api/v1/internal/robot-map-assets")
public class RobotMapAssetController {
  private final MapAssetService mapAssetService;
  private final RobotBridgeIdMapper robotBridgeIdMapper;
  private final DataStoreService dataStore;

  public RobotMapAssetController(MapAssetService mapAssetService, RobotBridgeIdMapper robotBridgeIdMapper,
      DataStoreService dataStore) {
    this.mapAssetService = mapAssetService;
    this.robotBridgeIdMapper = robotBridgeIdMapper;
    this.dataStore = dataStore;
  }

  @org.springframework.web.bind.annotation.GetMapping("/{assetId}/{part}")
  public ResponseEntity<?> download(@org.springframework.web.bind.annotation.PathVariable String assetId,
      @org.springframework.web.bind.annotation.PathVariable String part,
      @RequestHeader(value = "Authorization", required = false) String authorization,
      @RequestHeader(value = "X-Bridge-Robot-Id", required = false) String bridgeRobotId) {
    requireRobot(authorization, bridgeRobotId);
    mapAssetService.get(assetId);
    if ("manifest".equals(part)) return ResponseEntity.ok(ApiResponse.ok(mapAssetService.getForManagement(assetId)));
    var path = switch (part) {
      case "yaml" -> mapAssetService.yamlPath(assetId);
      case "pgm" -> mapAssetService.pgmPath(assetId);
      default -> throw ApiException.notFound("未知地图文件");
    };
    return ResponseEntity.ok().contentType(MediaType.APPLICATION_OCTET_STREAM)
        .body(new org.springframework.core.io.FileSystemResource(path));
  }

  @PostMapping(consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
  public ResponseEntity<ApiResponse<Map<String, Object>>> upload(
      @RequestHeader(value = "Authorization", required = false) String authorization,
      @RequestHeader(value = "X-Bridge-Robot-Id", required = false) String bridgeRobotId,
      @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey,
      @RequestPart("yaml") MultipartFile yaml,
      @RequestPart("pgm") MultipartFile pgm,
      @RequestParam(value = "capturedAt", required = false) String capturedAt,
      @RequestParam(value = "contentIdentitySha256", required = false) String contentIdentitySha256) throws IOException {
    String robotId = requireRobot(authorization, bridgeRobotId);
    String normalizedBridgeId = bridgeRobotId.trim();

    RobotMapUploadResult result = mapAssetService.createForRobot(
      robotId, normalizedBridgeId, idempotencyKey, contentIdentitySha256,
      parseCapturedAt(capturedAt), yaml, pgm);
    ResponseEntity.BodyBuilder response = result.created()
      ? ResponseEntity.created(URI.create("/api/v1/map-assets/" + result.asset().get("id")))
      : ResponseEntity.ok();
    return response.body(ApiResponse.ok(result.asset()));
  }

  private String requireRobot(String authorization, String bridgeRobotId) {
    if (!robotBridgeIdMapper.isBridgePlatformRequest(authorization)) {
      throw ApiException.unauthorized("Bridge 服务凭据无效");
    }
    String normalizedBridgeId = requiredHeader(bridgeRobotId, "缺少 X-Bridge-Robot-Id");
    String robotId = robotBridgeIdMapper.findPlatformId(normalizedBridgeId)
      .orElseThrow(() -> ApiException.notFound("Bridge 机器人 ID 未配置映射"));
    Map<String, Object> robot = dataStore.find(DataCategory.ROBOT, robotId);
    if (robot == null) throw ApiException.notFound("机器人不存在");
    return robotId;
  }

  private String requiredHeader(String value, String message) {
    String normalized = text(value);
    if (normalized == null) throw ApiException.badRequest(message);
    if (normalized.length() > 160) throw ApiException.badRequest("请求头长度超过限制");
    return normalized;
  }

  private Instant parseCapturedAt(String value) {
    String normalized = text(value);
    if (normalized == null) return null;
    try {
      return Instant.parse(normalized);
    } catch (DateTimeParseException ex) {
      throw ApiException.badRequest("capturedAt 必须是带时区的 ISO-8601 时间");
    }
  }

  private String text(Object value) {
    if (value == null || value.toString().isBlank() || "null".equals(value.toString())) return null;
    return value.toString().trim();
  }
}
