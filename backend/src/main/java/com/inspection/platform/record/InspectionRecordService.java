package com.inspection.platform.record;

import com.inspection.platform.common.Ids;
import com.inspection.platform.data.DataCategory;
import com.inspection.platform.data.DataStoreService;
import jakarta.transaction.Transactional;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import org.springframework.stereotype.Service;

@Service
public class InspectionRecordService {
  private final DataStoreService dataStore;

  private final com.inspection.platform.alarm.AlarmRepository alarms;

  public InspectionRecordService(DataStoreService dataStore, com.inspection.platform.alarm.AlarmRepository alarms) {
    this.alarms = alarms;
    this.dataStore = dataStore;
  }

  @Transactional
  public Map<String, Object> createForCompletedTask(
      Map<String, Object> task,
      Map<String, Object> route,
      int checkpointCount,
      String startedAt,
      String completedAt,
      String executionId) {
    return createTerminalRecord(task, route, checkpointCount, startedAt, completedAt, executionId, "COMPLETED", "");
  }

  @Transactional
  public Map<String, Object> createTerminalRecord(Map<String, Object> task, Map<String, Object> route,
      int checkpointCount, String startedAt, String completedAt, String executionId, String status, String reason) {
    String taskId = text(task.get("id"));
    if (executionId != null && !executionId.isBlank()) {
      Map<String, Object> existing = dataStore.find(DataCategory.RECORD, recordId(executionId));
      if (existing != null) return existing;
    } else {
      var existing = dataStore.page(DataCategory.RECORD, 0, 1, "createdAt", "desc", null, null, Map.of("taskId", taskId));
      if (!existing.items().isEmpty()) return existing.items().get(0);
    }

    Map<String, Object> robot = dataStore.find(DataCategory.ROBOT, text(task.get("robotId")));
    long alarmCount = executionId != null && !executionId.isBlank() ? alarms.countForExecution(executionId) :
        dataStore.count(DataCategory.ALARM, null, null, Map.of("taskId", taskId));
    String routeName = fallback(route.get("name"), "-");
    String robotName = robot == null ? "-" : fallback(robot.get("name"), "-");

    Map<String, Object> record = new LinkedHashMap<>();
    record.put("id", recordId(executionId));
    record.put("taskId", taskId);
    record.put("routeId", text(route.get("id")));
    record.put("robotId", text(task.get("robotId")));
    record.put("taskName", fallback(task.get("name"), taskId));
    record.put("routeName", routeName);
    record.put("robotName", robotName);
    record.put("alarmCount", alarmCount);
    record.put("checkpointCount", checkpointCount);
    record.put("duration", duration(startedAt, completedAt));
    record.put(
        "summary",
        "完成 " + routeName + " 巡检，共 " + checkpointCount + " 个检查点，触发 " + alarmCount + " 条告警");
    record.put("status", status);
    if (!"COMPLETED".equals(status)) {
      record.put("summary", status + (reason == null || reason.isBlank() ? "" : " · " + reason));
    }
    record.put("completedAt", completedAt);
    record.put("createdAt", completedAt);
    if (executionId != null && !executionId.isBlank()) {
      record.put("executionId", executionId);
    }
    return dataStore.upsert(DataCategory.RECORD, record);
  }

  public Map<String, Object> currentSummary(Map<String, Object> record) {
    String executionId = text(record.get("executionId"));
    if (executionId == null || executionId.isBlank()) return record;
    var current = new LinkedHashMap<>(record);
    long count = alarms.countForExecution(executionId);
    current.put("alarmCount", count);
    if ("COMPLETED".equals(record.get("status"))) current.put("summary", "完成 " + record.get("routeName")
        + " 巡检，共 " + record.get("checkpointCount") + " 个检查点，触发 " + count + " 条告警");
    return current;
  }

  private static String recordId(String executionId) {
    return executionId == null || executionId.isBlank()
        ? Ids.next("record")
        : "record_" + executionId;
  }

  private static String duration(String startedAt, String completedAt) {
    try {
      long seconds = Math.max(0, Duration.between(Instant.parse(startedAt), Instant.parse(completedAt)).getSeconds());
      long minutes = seconds / 60;
      if (seconds > 0 && minutes == 0) return "不足 1 分钟";
      long hours = minutes / 60;
      long remainingMinutes = minutes % 60;
      return hours > 0 ? hours + " 小时 " + remainingMinutes + " 分钟" : minutes + " 分钟";
    } catch (Exception ignored) {
      return "-";
    }
  }

  private static String fallback(Object value, String fallback) {
    String text = text(value);
    return text == null || text.isBlank() ? fallback : text;
  }

  private static String text(Object value) {
    return value == null ? null : value.toString();
  }
}
