package com.inspection.platform.detection;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.Map;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class PointAlarmRulesTests {
  private final ObjectMapper json = new ObjectMapper();

  @Test void independentReadings() {
    var model = json.createObjectNode().put("type", "METER_READING").put("alarmMode", "ON_FINDING");
    var a = model.deepCopy();
    var b = model.deepCopy();
    var rule = json.createObjectNode().put("mode", "GT").put("value", 50).put("message", "A");
    assertTrue(PointAlarmRules.bind(a, rule, "gauge"));
    assertTrue(PointAlarmRules.bind(b, rule.put("value", 80).put("message", "B"), "gauge"));
    assertEquals("A", a.path("alarmMessage").asText());
    var first = json.convertValue(a, Map.class);
    var second = json.convertValue(b, Map.class);
    assertTrue(PointAlarmRules.matches(first, Map.of("reading", 60)));
    assertFalse(PointAlarmRules.matches(second, Map.of("reading", 60)));
    assertFalse(PointAlarmRules.matches(first, Map.of("reading", 50)));
    assertTrue(PointAlarmRules.matches(second, Map.of("reading", 81)));
    assertTrue(PointAlarmRules.bind(model, null, "gauge"));
    assertFalse(PointAlarmRules.matches(json.convertValue(model, Map.class), Map.of("reading", 99)));
    rule.remove("value");
    assertFalse(PointAlarmRules.bind(model, rule, "gauge"));
  }

  @Test void lampRules() {
    for (String mode : new String[]{"ON", "OFF"}) {
      var item = json.createObjectNode().put("type", "SWITCH_STATE");
      assertTrue(PointAlarmRules.bind(item, json.createObjectNode().put("mode", mode), "lamp"));
      var config = json.convertValue(item, Map.class);
      assertEquals(mode.equals("ON"), PointAlarmRules.matches(config, Map.of("state", "on")));
      assertEquals(mode.equals("OFF"), PointAlarmRules.matches(config, Map.of("state", "off")));
      assertFalse(PointAlarmRules.matches(config, Map.of("state", "unknown")));
      assertFalse(PointAlarmRules.matches(config, Map.of()));
    }
  }
}
