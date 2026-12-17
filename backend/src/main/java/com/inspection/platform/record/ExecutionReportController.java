package com.inspection.platform.record;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.inspection.platform.common.ApiException;
import com.inspection.platform.common.ApiResponse;
import com.inspection.platform.detection.RobotInspectionImageRepository;
import com.inspection.platform.security.CurrentUser;
import com.inspection.platform.task.RobotExecutionEventRepository;
import com.inspection.platform.task.TaskExecutionRepository;
import com.inspection.platform.user.Permission;
import com.inspection.platform.user.PermissionService;
import java.util.ArrayList;
import java.util.List;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/records/executions")
public class ExecutionReportController {
  public record Row(String time, String type, String checkpoint, String result, String evidence) {}
  public record Report(String executionId, String revisionId, String status, String reason, List<Row> rows, List<CheckpointReportService.Point> points) {}
  private final CheckpointReportService checkpoints;
  private final TaskExecutionRepository executions;
  private final RobotExecutionEventRepository events;
  private final RobotInspectionImageRepository images;
  private final ObjectMapper mapper;
  private final PermissionService permissions;
  private final CurrentUser currentUser;

  public ExecutionReportController(TaskExecutionRepository executions, RobotExecutionEventRepository events,
      RobotInspectionImageRepository images, ObjectMapper mapper, PermissionService permissions, CurrentUser currentUser, CheckpointReportService checkpoints) {
    this.checkpoints = checkpoints;
    this.executions = executions;
    this.events = events;
    this.images = images;
    this.mapper = mapper;
    this.permissions = permissions;
    this.currentUser = currentUser;
  }

  private Report read(String id) {
    var execution = executions.findByExecutionId(id).orElseThrow(() -> ApiException.notFound("执行记录不存在"));
    List<Row> rows = new ArrayList<>();
    var eventList = events.findByExecutionIdOrderBySequenceAsc(id);
    var imageList = images.findByExecutionIdOrderByCapturedAtAsc(id);
    for (var event : eventList) {
      JsonNode details;
      try { details = mapper.readTree(event.getPayloadSummary()); }
      catch (Exception ignored) { details = null; }
      String point = details == null ? "" : details.path("target_id").asText("");
      rows.add(new Row(event.getOccurredAt(), event.getEventType(), point,
          event.getErrorMessage() == null ? event.getProcessingResult() : event.getErrorMessage(), event.getEventId()));
    }
    for (var image : imageList) {
      rows.add(new Row(image.getCapturedAt(), "inspection_image", image.getCheckpointId(), image.getStatus(), image.getId()));
    }
    var publicBase = org.springframework.web.servlet.support.ServletUriComponentsBuilder.fromCurrentContextPath()
        .path("/model-files/").toUriString();
    return new Report(id, execution.getRouteRevisionId(), execution.getStatus(), execution.getLastErrorMessage(), rows,
        checkpoints.read(execution.getRouteRevisionId(), execution.getExecutorRouteId(), publicBase, eventList, imageList));
  }

  @GetMapping("/{id}")
  public ApiResponse<Report> report(@PathVariable String id) {
    permissions.require(currentUser.get(), Permission.TASK_VIEW);
    return ApiResponse.ok(read(id));
  }

  @GetMapping("/{id}/export")
  public ResponseEntity<String> export(@PathVariable String id) {
    permissions.require(currentUser.get(), Permission.RECORD_EXPORT);
    Report report = read(id);
    var csv = new StringBuilder("executionId,routeRevisionId,status,reason,time,type,checkpoint,result,evidence,cycle,sequence,name,action,arrival,photoStatus,template,items,originalUrl,runId,recognitionStatus,recognitionDetail,resultImageUrl,alarms\r\n");
    for (var point : report.points()) {
      if (point.photos().isEmpty()) appendPoint(csv, report, point, null, null);
      for (var photo : point.photos()) {
        if (photo.results().isEmpty()) appendPoint(csv, report, point, photo, null);
        for (var result : photo.results()) appendPoint(csv, report, point, photo, result);
      }
    }
    for (var row : report.rows()) {
      append(csv, id, report.revisionId(), report.status(), report.reason(), row.time(), row.type(), row.checkpoint(),
          row.result(), row.evidence(), "", "", "", "", "", "", "", "", "", "", "", "", "", "");
    }
    return ResponseEntity.ok().contentType(MediaType.parseMediaType("text/csv;charset=UTF-8"))
        .header("Content-Disposition", "attachment; filename=execution.csv").body(csv.toString());
  }

  private static void appendPoint(StringBuilder csv, Report report, CheckpointReportService.Point p,
      CheckpointReportService.Photo photo, CheckpointReportService.Result result) {
    append(csv, report.executionId(), report.revisionId(), report.status(), report.reason(), photo == null ? "" : photo.time(),
        "checkpoint", p.checkpoint(), "", photo == null ? "" : photo.id(), p.cycle(), p.sequence(), p.name(),
        p.action(), p.arrival(), p.photoStatus(), p.template(), String.join("；", p.items()), photo == null ? "" : photo.originalUrl(),
        result == null ? "" : result.runId(), result == null ? "" : result.status(), result == null ? "" : result.detail(),
        result == null ? "" : result.resultImageUrl(), result == null ? "" : String.join("；", result.alarms()));
  }

  private static void append(StringBuilder csv, Object... values) {
    csv.append(java.util.Arrays.stream(values).map(v -> csvField(java.util.Objects.toString(v, "")))
        .collect(java.util.stream.Collectors.joining(","))).append("\r\n");
  }

  private static String csvField(String value) {
    String text = value == null ? "" : value;
    if (text.stripLeading().matches("(?s)^[=+@-].*")) text = "'" + text;
    return "\"" + text.replace("\"", "\"\"") + "\"";
  }
}
