package com.inspection.platform.route;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.inspection.platform.alarm.AlarmRepository;
import com.inspection.platform.alarm.AlarmService;
import com.inspection.platform.data.DataCategory;
import com.inspection.platform.data.DataStoreService;
import com.inspection.platform.detection.DetectionAlarmService;
import com.inspection.platform.model.LocateAnythingFinding;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class PointAlarmPublicationTests {
  private final ObjectMapper json = new ObjectMapper();
  private final DataStoreService store = mock(DataStoreService.class);
  private final RouteRevisionService routes = new RouteRevisionService(store, null, null, null, null, json, null);

  @Test void publishedRulesAndMessagesFollowTheCheckpoint() throws Exception {
    when(store.find(DataCategory.ALGORITHM_MODEL, "gauge")).thenReturn(Map.of(
        "name", "Gauge", "items", List.of(Map.of("itemId", "dial", "type", "METER_READING",
            "alarmMode", "ON_FINDING", "alarmMessage", "obsolete"))));
    var doc = json.readTree("""
        {"targets":[
          {"name":"A","capture_photo":true,"detection_template_id":"gauge",
           "alarm_rules":{"dial":{"mode":"GT","value":50,"severity":"HIGH","message":"{checkpointName} > 50"}}},
          {"name":"B","capture_photo":true,"detection_template_id":"gauge",
           "alarm_rules":{"dial":{"mode":"GT","value":80,"severity":"LOW","message":"{checkpointName} > 80"}}},
          {"name":"C","capture_photo":true,"detection_template_id":"gauge"}
        ]}
        """);
    assertThat(routes.resolveInspections(doc, false)).isEmpty();
    assertThat(routes.resolveInspections(doc, true)).isEmpty();
    var alarms = mock(AlarmService.class);
    when(alarms.create(any())).thenAnswer(call -> call.getArgument(0));
    var service = new DetectionAlarmService(alarms, mock(AlarmRepository.class));
    for (var point : json.readTree(json.writeValueAsBytes(doc)).path("targets")) {
      String name = point.path("name").asText();
      List<Map<String,Object>> items = json.convertValue(point.at("/detection_snapshot/items"), new TypeReference<>() {});
      assertThat(items).hasSize(1);
      for (int value : new int[]{50,60,80,81}) {
        var finding = new LocateAnythingFinding("dial", "METER_READING", "", 1.0, List.of(),
            "Gauge", "/photo.jpg", Map.of("reading", value));
        var result = service.createAlarms(name + value, "ROUTE_SNAPSHOT", Map.of("checkpointName", name),
            items, List.of(finding));
        if (name.equals("A") && value > 50 || name.equals("B") && value > 80) {
          assertThat(result).hasSize(1);
          assertThat(result.get(0)).containsEntry("message", name.equals("A") ? "A > 50" : "B > 80")
              .containsEntry("severity", name.equals("A") ? "HIGH" : "LOW");
        } else {
          assertThat(result).isEmpty();
        }
      }
    }
  }

  @Test void rulesWithoutAModelCannotBePublished() throws Exception {
    var doc = json.readTree("""
        {"targets":[{"name":"A","capture_photo":true,"alarm_rules":{"dial":{"mode":"GT","value":50}}}]}
        """);
    assertThat(routes.resolveInspections(doc, true)).hasSize(1);
  }
}
