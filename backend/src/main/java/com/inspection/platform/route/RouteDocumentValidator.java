package com.inspection.platform.route;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;
import org.springframework.stereotype.Component;

/** 发布前的 v3 JSON 契约校验器；只给出结构和几何基础结论，不替代 Nav2 碰撞验证。 */
@Component
public class RouteDocumentValidator {
  private static final Pattern SHA256 = Pattern.compile("^[0-9a-f]{64}$");

  public List<ValidationIssue> validate(JsonNode document) {
    List<ValidationIssue> issues = new ArrayList<>();
    if (!document.isObject()) { error(issues, "ROUTE_NOT_OBJECT", "", "路线文档必须是对象"); return issues; }
    if (document.path("version").asInt(-1) != 3) error(issues, "INVALID_VERSION", "/version", "version 必须为 3");
    if (!"map".equals(document.path("frame_id").asText())) error(issues, "INVALID_FRAME_ID", "/frame_id", "frame_id 必须为 map");
    validateMap(document.path("map"), issues);
    ArrayNode routes = array(document.path("routes"));
    if (routes == null || routes.size() != 1) error(issues, "MULTIPLE_ROUTES", "/routes", "平台路线必须且只能包含一条 route");
    ArrayNode schedules = array(document.path("schedules"));
    if (schedules == null || !schedules.isEmpty()) error(issues, "NON_EMPTY_SCHEDULES", "/schedules", "schedules 必须为空数组");
    JsonNode route = routes == null || routes.isEmpty() ? null : routes.get(0);
    if (route == null || !document.path("active_route_id").asText().equals(route.path("id").asText())) error(issues, "INVALID_ACTIVE_ROUTE", "/active_route_id", "active_route_id 必须指向唯一 route");
    validatePoseLocation(document.path("start_pose"), "/start_pose", issues);
    ArrayNode targets = array(document.path("targets"));
    Set<String> ids = new HashSet<>();
    if (targets == null) error(issues, "INVALID_TARGETS", "/targets", "targets 必须为数组");
    else for (int i = 0; i < targets.size(); i++) {
      JsonNode target = targets.get(i); String id = target.path("id").asText();
      if (id.isBlank() || !ids.add(id)) error(issues, "DUPLICATE_TARGET_ID", "/targets/" + i + "/id", "目标 id 必须非空且唯一");
      validateMode(target, "travel_mode", "/targets/" + i, issues);
      validatePoseLocation(target, "/targets/" + i, issues);
    }
    validateRoute(route, ids, targets, issues);
    if (route != null) {
      validateMode(route, "return_travel_mode", "/routes/0", issues);
      if ("fixed".equals(route.path("return_travel_mode").asText()) && !route.path("return_to_start").asBoolean())
        error(issues, "INVALID_TRAVEL_MODE", "/routes/0/return_travel_mode", "请先启用返航");
    }
    if (route != null && route.has("guide_points")) validateGuides(route, ids, issues);
    ArrayNode zones = array(document.path("keepout_zones"));
    if (zones == null) error(issues, "INVALID_KEEP_OUTS", "/keepout_zones", "keepout_zones 必须为数组");
    else {
      Set<String> zoneIds = new HashSet<>();
      for (int i = 0; i < zones.size(); i++) {
        String id = zones.get(i).path("id").asText();
        if (id.isBlank() || !zoneIds.add(id)) error(issues, "DUPLICATE_KEEP_OUT_ID", "/keepout_zones/" + i + "/id", "禁行区 id 必须非空且唯一");
        validateZone(zones.get(i), i, document.path("map").path("resolution").asDouble(Double.NaN), issues);
      }
    }
    return issues;
  }

  private void validateMap(JsonNode map, List<ValidationIssue> issues) {
    if (!map.isObject()) { error(issues, "INVALID_MAP", "/map", "map 必须为对象"); return; }
    if (map.path("yaml").asText().isBlank() || map.path("image").asText().isBlank()) error(issues, "INVALID_MAP", "/map", "map 必须包含 yaml 和 image");
    if (!finitePositive(map.path("resolution"))) error(issues, "INVALID_MAP_RESOLUTION", "/map/resolution", "resolution 必须为有限正数");
    JsonNode origin = map.path("origin");
    boolean validOrigin = origin.isArray() && origin.size() == 3;
    if (validOrigin) for (JsonNode value : origin) validOrigin = validOrigin && finite(value);
    if (!validOrigin) error(issues, "INVALID_MAP_ORIGIN", "/map/origin", "origin 必须为三个有限数");
    for (String key : List.of("width", "height")) if (!map.path(key).canConvertToInt() || map.path(key).asInt() <= 0) error(issues, "INVALID_MAP_SIZE", "/map/" + key, key + " 必须为正整数");
    if (!SHA256.matcher(map.path("image_sha256").asText()).matches()) error(issues, "INVALID_MAP_SHA256", "/map/image_sha256", "image_sha256 必须为 64 位小写十六进制");
  }

  private void validatePoseLocation(JsonNode node, String pointer, List<ValidationIssue> issues) {
    JsonNode pose = node.path("pose"), location = node.path("location");
    for (String key : List.of("x", "y", "yaw")) {
      if (!finite(pose.path(key))) error(issues, "INVALID_POSE", pointer + "/pose/" + key, "pose 坐标必须为有限数");
      if (!finite(location.path(key)) || (finite(pose.path(key)) && Math.abs(pose.path(key).asDouble() - location.path(key).asDouble()) > 1e-6)) error(issues, "INVALID_LOCATION", pointer + "/location/" + key, "location 必须与 pose 一致");
    }
    if (!"map_pose".equals(location.path("type").asText())) error(issues, "INVALID_LOCATION_TYPE", pointer + "/location/type", "location.type 必须为 map_pose");
    if (!"map".equals(location.path("frame_id").asText())) error(issues, "INVALID_LOCATION_FRAME", pointer + "/location/frame_id", "location.frame_id 必须为 map");
  }

  private void validateRoute(JsonNode route, Set<String> targetIds, ArrayNode targets, List<ValidationIssue> issues) {
    if (route == null) return;
    ArrayNode ids = array(route.path("target_ids"));
    if (ids == null) { error(issues, "INVALID_TARGET_ORDER", "/routes/0/target_ids", "target_ids 必须为数组"); return; }
    Set<String> seen = new HashSet<>();
    for (int i = 0; i < ids.size(); i++) {
      String id = ids.get(i).asText();
      if (!targetIds.contains(id)) error(issues, "UNKNOWN_TARGET_REFERENCE", "/routes/0/target_ids/" + i, "引用了不存在的目标");
      if (!seen.add(id)) error(issues, "DUPLICATE_TARGET_REFERENCE", "/routes/0/target_ids/" + i, "target_ids 不得重复");
      if (targets != null && (i >= targets.size() || !id.equals(targets.get(i).path("id").asText()))) error(issues, "TARGET_ORDER_MISMATCH", "/routes/0/target_ids", "target_ids 必须与目标数组顺序一致");
    }
    if (targets != null && ids.size() != targets.size()) error(issues, "TARGET_ORDER_MISMATCH", "/routes/0/target_ids", "target_ids 必须与目标数组顺序一致");
    if (!finitePositive(route.path("goal_timeout_sec"))) error(issues, "INVALID_GOAL_TIMEOUT", "/routes/0/goal_timeout_sec", "goal_timeout_sec 必须为正数");
    if (!nonNegativeInteger(route.path("max_retries_per_checkpoint"))) error(issues, "INVALID_RETRIES", "/routes/0/max_retries_per_checkpoint", "max_retries_per_checkpoint 必须为非负整数");
    JsonNode loop = route.path("loop");
    if (!finite(loop.path("wait_sec")) || loop.path("wait_sec").asDouble() < 0) error(issues, "INVALID_LOOP_WAIT", "/routes/0/loop/wait_sec", "loop.wait_sec 必须为非负数");
    if (!nonNegativeInteger(loop.path("max_cycles"))) error(issues, "INVALID_LOOP_CYCLES", "/routes/0/loop/max_cycles", "loop.max_cycles 必须为非负整数");
    if (!List.of("abort", "abort_and_return_home").contains(route.path("failure_policy").asText())) error(issues, "INVALID_FAILURE_POLICY", "/routes/0/failure_policy", "failure_policy 不合法");
  }

  private void validateMode(JsonNode node, String field, String at, List<ValidationIssue> issues) {
    if (node.has(field) && !Set.of("auto", "fixed").contains(node.path(field).asText()))
      error(issues, "INVALID_TRAVEL_MODE", at + "/" + field, "行驶模式仅支持自主导航或固定路径跟踪");
  }

  public static boolean usesFixedPath(JsonNode doc) {
    var route = doc.path("routes").path(0);
    if ("fixed".equals(route.path("return_travel_mode").asText())) return true;
    for (var points : List.of(doc.path("targets"), route.path("guide_points")))
      for (var point : points) if ("fixed".equals(point.path("travel_mode").asText())) return true;
    return false;
  }

  private void validateGuides(JsonNode route, Set<String> targets, List<ValidationIssue> issues) {
    String base = "/routes/0/guide_points";
    JsonNode guides = route.path("guide_points");
    if (!guides.isArray()) {
      error(issues, "INVALID_GUIDES", base, "引导点必须是数组");
      return;
    }
    List<String> chain = new ArrayList<>();
    chain.add("start_pose");
    route.path("target_ids").forEach(id -> chain.add(id.asText()));
    if (route.path("return_to_start").asBoolean()) chain.add("start_pose");
    Set<String> used = new HashSet<>(chain);
    int leg = 0;
    for (int i = 0; i < guides.size(); i++) {
      var guide = guides.get(i);
      String id = guide.path("id").asText("");
      String at = base + "/" + i;
      validateMode(guide, "travel_mode", at, issues);
      String name = "引导点 G" + (i + 1);
      if (!guide.path("id").isTextual() || id.isBlank() || !used.add(id))
        error(issues, "INVALID_GUIDE_ID", at, name + " 的 ID 为空或重复");
      while (leg + 1 < chain.size() && !(chain.get(leg).equals(guide.path("from_id").asText())
          && chain.get(leg + 1).equals(guide.path("to_id").asText()))) leg++;
      if (targets.isEmpty() || targets.contains("start_pose") || leg + 1 >= chain.size())
        error(issues, "INVALID_GUIDE_LEG", at, name + " 所属路段无效，请删除后重新添加");
      var pose = guide.path("pose");
      if (pose.size() != 3 || !finite(pose.path("x")) || !finite(pose.path("y")) ||
          !finite(pose.path("yaw")) || Math.abs(pose.path("yaw").asDouble()) > Math.PI ||
          !guide.path("auto_yaw").isBoolean() || !guide.path("name").isTextual() ||
          guide.has("capture_photo") || guide.has("detection_template_id") || guide.has("task_duration_sec") ||
          guide.has("alarm_rules") || guide.has("detection_snapshot"))
        error(issues, "INVALID_GUIDE", at, name + " 需要有效的坐标和朝向，不能配置巡检动作");
    }
  }

  void validateGuideMap(JsonNode doc, String mapId, com.inspection.platform.mapasset.MapAssetService maps,
                        List<ValidationIssue> issues) {
    JsonNode guides = doc.path("routes").path(0).path("guide_points");
    if (!issues.isEmpty()) return;
    if (usesFixedPath(doc)) validateFixedPath(doc, mapId, maps, issues);
    if (guides.isEmpty()) return;
    var map = doc.path("map");
    var origin = map.path("origin");
    double yaw = origin.get(2).asDouble(), res = map.path("resolution").asDouble();
    int w = map.path("width").asInt(), h = map.path("height").asInt();
    int[] cols = new int[guides.size()], rows = new int[guides.size()];
    for (int i = 0; i < guides.size(); i++) {
      var pose = guides.get(i).get("pose");
      double x = pose.get("x").asDouble(), y = pose.get("y").asDouble();
      double dx = x - origin.get(0).asDouble(), dy = y - origin.get(1).asDouble();
      cols[i] = (int) Math.floor((dx * Math.cos(yaw) + dy * Math.sin(yaw)) / res);
      rows[i] = h - 1 - (int) Math.floor((dy * Math.cos(yaw) - dx * Math.sin(yaw)) / res);
      for (var zone : doc.path("keepout_zones")) {
        if (!zone.path("enabled").asBoolean()) continue;
        var polygon = new java.awt.geom.Path2D.Double();
        int j = 0;
        for (var pt : zone.path("polygon")) {
          double u = pt.path("x").asDouble(), v = pt.path("y").asDouble();
          if (j++ == 0) polygon.moveTo(u, v); else polygon.lineTo(u, v);
        }
        polygon.closePath();
        double pad = Math.max(1e-6, zone.path("mask_padding_m").asDouble(res));
        if (polygon.intersects(x - pad, y - pad, pad * 2, pad * 2))
          error(issues, "GUIDE_KEEPOUT", "/routes/0/guide_points/" + i, "引导点 G" + (i + 1) + " 位于禁行区或边界");
      }
    }
    boolean[] free = maps.freeCells(mapId, w, h, cols, rows);
    for (int i = 0; i < free.length; i++) {
      if (!free[i]) error(issues, "GUIDE_NOT_FREE", "/routes/0/guide_points/" + i,
          "引导点 G" + (i + 1) + " 位于障碍、未知区域或地图外");
    }
  }

  // Check the entire swept corridor, including both endpoint turns. The local
  // controller does not call the global planner for these segments.
  private void validateFixedPath(JsonNode doc, String mapId, com.inspection.platform.mapasset.MapAssetService maps,
                                 List<ValidationIssue> issues) {
    var route = doc.path("routes").path(0);
    var guides = route.path("guide_points");
    var targets = doc.path("targets");
    var previous = doc.path("start_pose");
    int cursor = 0;
    for (int i = 0; i < targets.size() + (route.path("return_to_start").asBoolean() ? 1 : 0); i++) {
      boolean home = i == targets.size();
      var dest = home ? doc.path("start_pose") : targets.get(i);
      String id = home ? "start_pose" : dest.path("id").asText();
      while (cursor < guides.size() && id.equals(guides.get(cursor).path("to_id").asText())) {
        var guide = guides.get(cursor++);
        if ("fixed".equals(guide.path("travel_mode").asText()))
          checkSegment(doc, mapId, maps, issues, previous, guide, "/routes/0/guide_points/" + (cursor - 1));
        if (!issues.isEmpty()) return;
        previous = guide;
      }
      var mode = home ? route.path("return_travel_mode") : dest.path("travel_mode");
      if ("fixed".equals(mode.asText()))
        checkSegment(doc, mapId, maps, issues, previous, dest, home ? "/routes/0/return_travel_mode" : "/targets/" + i);
      if (!issues.isEmpty()) return;
      previous = dest;
    }
  }

  private void checkSegment(JsonNode doc, String mapId, com.inspection.platform.mapasset.MapAssetService maps,
                            List<ValidationIssue> issues, JsonNode from, JsonNode to, String pointer) {
    var grid = doc.path("map");
    var origin = grid.path("origin");
    int w = grid.path("width").asInt(), h = grid.path("height").asInt();
    double res = grid.path("resolution").asDouble(), yaw = origin.get(2).asDouble();
    double x = from.at("/pose/x").asDouble(), y = from.at("/pose/y").asDouble();
    double dx = to.at("/pose/x").asDouble() - x, dy = to.at("/pose/y").asDouble() - y;
    double length = Math.hypot(dx, dy);
    String name = from.path("name").asText("起点") + " → " + to.path("name").asText("起点");
    if (!(length >= 0.12 && length <= 100) || length / res > 5000 || res < 0.005) {
      error(issues, "FIXED_LENGTH", pointer, name + " 固定段长度或地图分辨率超出支持范围");
      return;
    }
    double radius = 0.22;
    for (var zone : doc.path("keepout_zones")) {
      if (!zone.path("enabled").asBoolean()) continue;
      var polygon = new java.awt.geom.Path2D.Double();
      int j = 0;
      for (var pt : zone.path("polygon")) {
        double u = pt.path("x").asDouble(), v = pt.path("y").asDouble();
        if (j++ == 0) polygon.moveTo(u, v); else polygon.lineTo(u, v);
      }
      polygon.closePath();
      double pad = radius + zone.path("mask_padding_m").asDouble(res) + res / Math.sqrt(2);
      var stroke = new java.awt.BasicStroke((float)(2 * pad), java.awt.BasicStroke.CAP_ROUND, java.awt.BasicStroke.JOIN_ROUND);
      var area = new java.awt.geom.Area(stroke.createStrokedShape(new java.awt.geom.Line2D.Double(x, y, x + dx, y + dy)));
      area.intersect(new java.awt.geom.Area(polygon));
      if (!area.isEmpty()) {
        error(issues, "FIXED_KEEPOUT", pointer, name + " 固定段经过禁行区或其安全边界");
        return;
      }
    }
    // Sweep the padded ROSOrin rectangle along the segment and through
    // the endpoint turns. Keep the larger circular margin for forbidden zones.
    double step = res/2, heading = Math.atan2(dy, dx);
    int sides = (int)Math.ceil(.26 / step), front = (int)Math.ceil(.32 / step);
    int travel = (int)Math.ceil((length + .32) / step);
    int maxTurns = (int)Math.ceil(Math.PI * .22 / step) + 1;
    int size = (sides+1) * (travel+1 + 2 * maxTurns * (front+1));
    if (size > 2_000_000) {
      error(issues, "FIXED_GRID_SIZE", pointer, "固定段采样量过大，请缩短路段或调整地图分辨率");
      return;
    }
    int[] cols = new int[size], rows = new int[size];
    int k = 0;
    for (int part = 0; part < 3; part++) {
      boolean straight = part == 0;
      double cx = x + (part == 2 ? dx : 0) - origin.get(0).asDouble();
      double cy = y + (part == 2 ? dy : 0) - origin.get(1).asDouble();
      double diff = (part == 2 ? to : from).at("/pose/yaw").asDouble() - heading;
      double turn = straight ? 0 : Math.atan2(Math.sin(diff), Math.cos(diff));
      int turns = (int)Math.ceil(Math.abs(turn) * radius / step);
      int n = straight ? travel : front;
      for (int angle = 0; angle <= turns; angle++) {
        double theta = heading + turn * angle / Math.max(1, turns);
        double c = Math.cos(theta), s = Math.sin(theta);
        for (int i = 0; i <= n; i++) {
          double along = -.155 + ((straight ? length : 0) + .32) * i / n;
          for (int j = 0; j <= sides; j++) {
            double side = -.13 + .26 * j / sides;
            double u = cx + along*c - side*s, v = cy + along*s + side*c;
            cols[k] = (int)Math.floor((u * Math.cos(yaw) + v * Math.sin(yaw)) / res);
            rows[k++] = h - 1 - (int)Math.floor((v * Math.cos(yaw) - u * Math.sin(yaw)) / res);
          }
        }
      }
    }
    for (boolean free : maps.freeCells(mapId, w, h, java.util.Arrays.copyOf(cols,k), java.util.Arrays.copyOf(rows,k))) {
      if (!free) {
        error(issues, "FIXED_NOT_FREE", pointer, name + " 固定段车身范围内有障碍、未知区或越界，请调整连线或更新地图");
        return;
      }
    }
  }

  private void validateZone(JsonNode zone, int index, double resolution, List<ValidationIssue> issues) {
    String base = "/keepout_zones/" + index; ArrayNode points = array(zone.path("polygon"));
    if (zone.path("id").asText().isBlank()) error(issues, "INVALID_KEEP_OUT_ID", base + "/id", "禁行区 id 不得为空");
    if (!"hard_keepout".equals(zone.path("type").asText())) error(issues, "INVALID_KEEP_OUT_TYPE", base + "/type", "type 必须为 hard_keepout");
    if (!zone.path("enabled").isBoolean()) error(issues, "INVALID_KEEP_OUT_ENABLED", base + "/enabled", "enabled 必须为布尔值");
    if (points == null || points.size() < 3) error(issues, "INVALID_POLYGON", base + "/polygon", "polygon 至少包含三个点");
    else {
      for (int i = 0; i < points.size(); i++) if (!finite(points.get(i).path("x")) || !finite(points.get(i).path("y"))) error(issues, "INVALID_POLYGON_POINT", base + "/polygon/" + i, "坐标必须为有限数");
      if (selfIntersects(points)) error(issues, "SELF_INTERSECTING_POLYGON", base + "/polygon", "polygon 不得自交");
      if (Math.abs(area(points)) <= 1e-9) error(issues, "ZERO_AREA_POLYGON", base + "/polygon", "polygon 面积必须大于零");
    }
    double padding = zone.path("mask_padding_m").asDouble(Double.NaN); if (!Double.isFinite(padding) || padding < 0 || padding > resolution) error(issues, "INVALID_MASK_PADDING", base + "/mask_padding_m", "mask_padding_m 必须在 0 到 map.resolution 之间");
  }

  private ArrayNode array(JsonNode node) { return node instanceof ArrayNode result ? result : null; }
  private boolean finite(JsonNode node) { return node.isNumber() && Double.isFinite(node.asDouble()); }
  private boolean finitePositive(JsonNode node) { return finite(node) && node.asDouble() > 0; }
  private boolean nonNegativeInteger(JsonNode node) { return node.isIntegralNumber() && node.asLong() >= 0; }
  private boolean selfIntersects(ArrayNode points) {
    for (int i = 0; i < points.size(); i++) for (int j = i + 1; j < points.size(); j++) {
      if (j == i + 1 || (i == 0 && j == points.size() - 1)) continue;
      if (intersects(points.get(i), points.get((i + 1) % points.size()), points.get(j), points.get((j + 1) % points.size()))) return true;
    }
    return false;
  }
  private boolean intersects(JsonNode a, JsonNode b, JsonNode c, JsonNode d) {
    double abC = cross(a, b, c), abD = cross(a, b, d), cdA = cross(c, d, a), cdB = cross(c, d, b);
    return abC * abD < -1e-9 && cdA * cdB < -1e-9;
  }
  private double cross(JsonNode a, JsonNode b, JsonNode c) { return (b.path("x").asDouble() - a.path("x").asDouble()) * (c.path("y").asDouble() - a.path("y").asDouble()) - (b.path("y").asDouble() - a.path("y").asDouble()) * (c.path("x").asDouble() - a.path("x").asDouble()); }
  private double area(ArrayNode points) { double area = 0; for (int i = 0; i < points.size(); i++) { JsonNode a = points.get(i), b = points.get((i + 1) % points.size()); area += a.path("x").asDouble() * b.path("y").asDouble() - a.path("y").asDouble() * b.path("x").asDouble(); } return area / 2; }
  private void error(List<ValidationIssue> issues, String code, String pointer, String message) { issues.add(new ValidationIssue(code, pointer, message, "ERROR")); }
  public record ValidationIssue(String code, String jsonPointer, String message, String severity) { }
}
