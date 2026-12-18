package com.inspection.platform.robot;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.inspection.platform.common.ApiException;
import com.inspection.platform.data.DataCategory;
import com.inspection.platform.data.DataStoreService;
import com.inspection.platform.detection.AlgorithmModelInference;
import com.inspection.platform.route.RouteRevisionEntity;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.HashSet;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

@Service
public class InspectionPreflight {
  private final ObjectMapper mapper;
  private final DataStoreService store;
  private final AlgorithmModelInference models;
  private final ObjectProvider<RobotBridgeHeartbeatClient> heartbeat;
  private final RobotBridgeIdMapper ids;
  private final String robotId, previewUrl, token;
  private final HttpClient client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(2)).build();

  public InspectionPreflight(ObjectMapper mapper, DataStoreService store, AlgorithmModelInference models,
      ObjectProvider<RobotBridgeHeartbeatClient> heartbeat, RobotBridgeIdMapper ids,
      @Value("${app.robot.preview-robot-id:}") String robotId,
      @Value("${app.robot.preview-url:}") String previewUrl,
      @Value("${app.robot.operations-token:}") String token) {
    this.mapper = mapper;
    this.store = store;
    this.models = models;
    this.heartbeat = heartbeat;
    this.ids = ids;
    this.robotId = robotId;
    this.previewUrl = previewUrl;
    this.token = token;
  }

  public void verify(String robot, RouteRevisionEntity revision, String deploymentId) {
    try {
      JsonNode doc = mapper.readTree(revision.getExecutorJson());
      var selected = new HashSet<String>();
      for (var route : doc.path("routes")) {
        if (route.path("id").equals(doc.path("active_route_id")))
          route.path("target_ids").forEach(id -> selected.add(id.asText()));
      }
      var checked = new HashSet<String>();
      boolean capture = false;
      for (var point : doc.path("targets")) {
        if (!selected.isEmpty() && !selected.contains(point.path("id").asText())) continue;
        capture |= point.path("capture_photo").asBoolean();
        var snapshot = point.path("detection_snapshot");
        String id = snapshot.path("algorithm_model_id").asText("");
        if (id.isBlank() || !checked.add(id)) continue;
        var model = store.find(DataCategory.ALGORITHM_MODEL, id);
        if (model == null) throw ApiException.conflict("航点绑定的算法模型已不存在，请重新发布路线");
        var health = models.check(String.valueOf(model.get("fastApiUrl")));
        if (!health.reachable()) throw ApiException.conflict(model.get("name") + " · " + health.message());
      }
      if (!robot.equals(robotId)) return;
      if (capture) {
        var health = mapper.valueToTree(heartbeat.getObject().robot(ids.toBridgeId(robot)).health());
        var images = health.path("inspectionImages");
        if (!images.path("enabled").asBoolean() ||
            !java.util.Set.of("IDLE", "PENDING", "UPLOADING").contains(images.path("state").asText()))
          throw ApiException.conflict("巡检照片上传服务未就绪");
        if (health.path("topics").path("/ascamera/camera_publisher/rgb0/image").path("ageMs").asLong(9999) > 1000)
          throw ApiException.conflict("车端 RGB 相机未返回新画面");
      }
      if (previewUrl.isBlank() || token.isBlank()) throw ApiException.conflict("设备导航接口未配置");
      var request = HttpRequest.newBuilder(URI.create(previewUrl).resolve("/adapter/v1/operations?active=true"))
          .timeout(Duration.ofSeconds(3)).header("Authorization", "Bearer " + token)
          .header("X-Operator", "inspection-preflight").build();
      var response = RobotHttpRead.get(client, request, HttpResponse.BodyHandlers.ofString());
      if (response.statusCode() != 200) throw ApiException.conflict("无法读取导航状态");
      var nav = mapper.readTree(response.body());
      if (!"MANAGED_NAVIGATION".equals(nav.path("mode").asText()) || !nav.path("ready").asBoolean())
        throw ApiException.conflict("请在路线规划中准备导航并完成定位");
      var map = nav.path("navigationMap");
      if (!revision.getMapAssetId().equals(map.path("assetId").asText())
          || !revision.getMapImageSha256().equals(map.path("pgmSha256").asText()))
        throw ApiException.conflict("导航地图与路线版本不一致");
      boolean keepout = nav.hasNonNull("keepout");
      for (var zone : doc.path("keepout_zones")) keepout |= zone.path("enabled").asBoolean();
      if (keepout && (!deploymentId.equals(nav.path("keepout").path("deploymentId").asText())
          || !nav.path("filterReady").asBoolean()))
        throw ApiException.conflict("请按本次路线部署重新加载禁行区");
      if (!nav.path("stationary").asBoolean() || !nav.path("safety").path("ready").asBoolean())
        throw ApiException.conflict("请确认车辆已静止且导航安全检查通过");
    } catch (InterruptedException ex) {
      Thread.currentThread().interrupt();
      throw ApiException.conflict("巡检启动检查中断");
    } catch (IOException | BridgeRobotClientException ex) {
      throw ApiException.conflict("车端巡检状态读取失败，请检查设备连接");
    }
  }
}
