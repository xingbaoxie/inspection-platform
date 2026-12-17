package com.inspection.platform.record;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.inspection.platform.alarm.AlarmRepository;
import com.inspection.platform.detection.*;
import com.inspection.platform.route.RouteRevisionRepository;
import com.inspection.platform.task.RobotExecutionEventEntity;
import java.util.*;
import java.util.stream.Collectors;
import org.springframework.stereotype.Service;

@Service
public class CheckpointReportService {
  public record Result(String runId, String status, String detail, String resultImageUrl, List<String> alarms) {}
  public record Photo(String id, String time, String originalUrl, List<Result> results) {}
  public record Point(Integer cycle, Integer sequence, String checkpoint, String name, String action,
      String arrival, String photoStatus, String template, List<String> items, List<Photo> photos) {}
  private record Visit(int cycle, int index) {}
  private static class Progress {
    boolean arrived, captured;
    String failure = "";
    List<Photo> photos = new ArrayList<>();
  }

  private final RouteRevisionRepository revisions;
  private final DetectionRunRepository runs;
  private final AlarmRepository alarms;
  private final ObjectMapper mapper;

  public CheckpointReportService(RouteRevisionRepository revisions, DetectionRunRepository runs,
      AlarmRepository alarms, ObjectMapper mapper) {
    this.revisions = revisions;
    this.runs = runs;
    this.alarms = alarms;
    this.mapper = mapper;
  }

  private JsonNode json(String raw) {
    try { return raw == null ? mapper.nullNode() : mapper.readTree(raw); }
    catch (Exception e) { throw new IllegalStateException("巡检记录数据无法解析", e); }
  }

  public List<Point> read(String revisionId, String executorRouteId, String publicBase, List<RobotExecutionEventEntity> events, List<RobotInspectionImageEntity> images) {
    var doc = revisions.findById(revisionId).map(r -> json(r.getExecutorJson())).orElse(mapper.nullNode());
    String selected = executorRouteId == null ? doc.path("active_route_id").asText() : executorRouteId;
    JsonNode route = mapper.nullNode();
    for (var candidate : doc.path("routes")) {
      if (candidate.path("id").asText().equals(selected)) { route = candidate; break; }
    }
    Map<String, JsonNode> targets = new LinkedHashMap<>();
    doc.path("targets").forEach(t -> targets.put(t.path("id").asText(), t));
    List<String> order = new ArrayList<>();
    route.path("target_ids").forEach(id -> order.add(id.asText()));

    boolean loop = route.path("loop").path("enabled").asBoolean();
    var cycles = new TreeSet<>(Set.of(1));
    Map<Visit, Progress> progress = new HashMap<>();
    for (var event : events) {
      if (!Set.of("APPLIED", "AUDITED").contains(event.getProcessingResult())) continue;
      var payload = json(event.getPayloadSummary());
      int cycle = payload.path("cycle").asInt(loop ? 0 : 1);
      int index = payload.path("target_index").asInt(-1);
      if (cycle < 1 || index < 0 || index >= order.size()
          || !order.get(index).equals(payload.path("target_id").asText(order.get(index)))) continue;
      cycles.add(cycle);
      var state = progress.computeIfAbsent(new Visit(cycle, index), k -> new Progress());
      switch (event.getEventType()) {
        case "target_reached" -> state.arrived = true;
        case "target_task_finished" -> {
          state.arrived = true;
          if (!payload.path("capture_task_id").asText("").isBlank()) { state.captured = true; state.failure = ""; }
        }
        case "route_interrupted" -> {
          if (payload.path("capture_failed").asBoolean()) state.failure = payload.path("reason").asText("采集失败");
        }
      }
    }
    var results = results(images, publicBase);
    List<Point> unmatched = new ArrayList<>();
    for (var image : images) {
      var photo = new Photo(image.getId(), image.getCapturedAt(),
          image.getStorageKey() == null ? null : publicBase + image.getStorageKey(),
          results.getOrDefault(image.getId(), List.of()));
      Integer cycle = image.getCycle(), index = image.getTargetIndex();
      if (cycle == null && !loop && Collections.frequency(order, image.getCheckpointId()) == 1) {
        cycle = 1; index = order.indexOf(image.getCheckpointId());
      }
      if (cycle == null || index == null || index < 0 || index >= order.size()
          || !order.get(index).equals(image.getCheckpointId())) {
        unmatched.add(new Point(null, null, image.getCheckpointId(), image.getCheckpointName(), "点序未确认",
            "无到达回执", "已回传", "", List.of(), List.of(photo)));
      } else {
        cycles.add(cycle);
        progress.computeIfAbsent(new Visit(cycle, index), k -> new Progress()).photos.add(photo);
      }
    }
    List<Point> points = new ArrayList<>();
    for (int cycle : cycles) {
      for (int index = 0; index < order.size(); index++) {
        var id = order.get(index);
        var target = targets.get(id);
        var state = progress.getOrDefault(new Visit(cycle, index), new Progress());
        var snapshot = target.path("detection_snapshot");
        boolean capture = target.path("capture_photo").asBoolean();
        String action = snapshot.isObject() ? "拍照并识别" : capture ? "拍照留档" : "仅停留";
        List<String> items = new ArrayList<>();
        snapshot.path("items").forEach(i -> { if (i.path("enabled").asBoolean(true)) items.add(i.path("name").asText()); });
        String status = !state.photos.isEmpty() ? "已回传" : !capture ? "无需拍照" : !state.failure.isBlank()
            ? "采集失败 · " + state.failure : state.captured ? "已拍待传" : "无采集回执";
        points.add(new Point(cycle, index + 1, id, target.path("name").asText(id), action,
            state.arrived ? "已到达" : "无到达回执", status, snapshot.path("name").asText(""), items, state.photos));
      }
    }
    points.addAll(unmatched);
    return points;
  }

  private Map<String, List<Result>> results(List<RobotInspectionImageEntity> images, String publicBase) {
    if (images.isEmpty()) return Map.of();
    var detected = runs.findBySourceTypeAndImageIdInOrderByCreatedAtAsc("ROUTE_SNAPSHOT",
        images.stream().map(RobotInspectionImageEntity::getId).toList());
    if (detected.isEmpty()) return Map.of();
    var alarmsByRun = alarms.findByDetectionRunIdInOrderByCreatedAtAsc(detected.stream().map(DetectionRunEntity::getId).toList())
        .stream().map(a -> a.toMap()).collect(Collectors.groupingBy(a -> a.get("detectionRunId").toString()));
    Map<String, List<Result>> byImage = new HashMap<>();
    for (var run : detected) {
      List<String> details = new ArrayList<>();
      Map<String, String> names = new LinkedHashMap<>();
      for (var item : json(run.getDetectionsJson())) names.put(item.path("itemId").asText(), item.path("name").asText());
      Set<String> hits = new HashSet<>();
      for (var finding : json(run.getFindingsJson())) {
        String itemId = finding.path("itemId").asText("");
        hits.add(itemId);
        details.add(names.getOrDefault(itemId, itemId) + " " + finding.path("label").asText(finding.path("type").asText())
            + (finding.hasNonNull("score") ? " (" + finding.get("score") + ")" : ""));
      }
      if (Set.of("SUCCEEDED", "ALARM_PENDING").contains(run.getStatus())) {
        for (var name : names.entrySet()) {
          if (!hits.contains(name.getKey()) && !hits.contains("")) details.add(name.getValue() + " 未发现目标");
        }
      }
      if (run.getErrorMessage() != null) details.add(run.getErrorMessage());
      var messages = alarmsByRun.getOrDefault(run.getId(), List.of()).stream()
          .map(a -> a.get("id") + " · " + a.get("severity") + " · " + a.get("message")).toList();
      String resultUrl = run.getResultImageUrl();
      if (resultUrl != null && resultUrl.startsWith("/model-files/"))
        resultUrl = publicBase + resultUrl.substring("/model-files/".length());
      byImage.computeIfAbsent(run.getImageId(), k -> new ArrayList<>()).add(new Result(run.getId(),
          run.getStatus(), String.join("；", details), resultUrl, messages));
    }
    return byImage;
  }
}
