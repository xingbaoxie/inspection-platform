package com.inspection.platform.record;

import com.inspection.platform.common.ApiResponse;
import com.inspection.platform.common.ListQuery;
import com.inspection.platform.common.PageResult;
import com.inspection.platform.data.DataCategory;
import com.inspection.platform.data.DataStoreService;
import com.inspection.platform.security.CurrentUser;
import com.inspection.platform.user.Permission;
import com.inspection.platform.user.PermissionService;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/records")
public class RecordController {
  private final DataStoreService dataStore;
  private final PermissionService permissionService;
  private final CurrentUser currentUser;

  private final InspectionRecordService summaries;

  public RecordController(DataStoreService dataStore, PermissionService permissionService, CurrentUser currentUser, InspectionRecordService summaries) {
    this.summaries = summaries;
    this.dataStore = dataStore;
    this.permissionService = permissionService;
    this.currentUser = currentUser;
  }

  @GetMapping
  public ApiResponse<PageResult<Map<String, Object>>> records(ListQuery query) {
    permissionService.require(currentUser.get(), Permission.TASK_VIEW);
    var page = dataStore.page(
      DataCategory.RECORD, query.getPage(), query.getSize(), query.getSort(), query.getDirection(),
      query.getUpdatedAfter(), query.getQ(), query.filters("routeId", "robotId", "status")
    );
    return ApiResponse.ok(new PageResult<>(page.items().stream().map(summaries::currentSummary).toList(),
        page.total(), page.page(), page.size(), page.hasMore(), page.nextCursor()));
  }

  @PostMapping("/export")
  public ResponseEntity<byte[]> exportCsv() {
    permissionService.require(currentUser.get(), Permission.RECORD_EXPORT);
    StringBuilder csv = new StringBuilder("taskName,routeName,robotName,alarmCount,checkpointCount,duration,completedAt\n");
    for (var stored : dataStore.list(DataCategory.RECORD)) {
      var record = summaries.currentSummary(stored);
      csv.append(escape(record.get("taskName"))).append(',')
        .append(escape(record.get("routeName"))).append(',')
        .append(escape(record.get("robotName"))).append(',')
        .append(record.getOrDefault("alarmCount", 0)).append(',')
        .append(record.getOrDefault("checkpointCount", 0)).append(',')
        .append(escape(record.get("duration"))).append(',')
        .append(escape(record.get("completedAt"))).append('\n');
    }
    byte[] bytes = csv.toString().getBytes(StandardCharsets.UTF_8);
    return ResponseEntity.ok()
      .contentType(new MediaType("text", "csv", StandardCharsets.UTF_8))
      .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment().filename("inspection-records.csv", StandardCharsets.UTF_8).build().toString())
      .body(bytes);
  }

  private String escape(Object value) {
    String text = value == null ? "" : value.toString();
    return "\"" + text.replace("\"", "\"\"") + "\"";
  }
}
