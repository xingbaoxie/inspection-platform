package com.inspection.platform.detection;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.util.List;
import java.util.Map;
import java.util.Set;

public final class PointAlarmRules {
  private PointAlarmRules() {}

  static final List<String> FIELDS = List.of("alarmMode", "alarmSeverity", "alarmMessage",
      "alarmEnabled", "alarmOnFinding", "readingCondition", "pointCondition", "algorithmModelId");

  public static boolean bind(ObjectNode item, JsonNode rule, String modelId) {
    item.remove(FIELDS);
    item.put("algorithmModelId", modelId);
    item.put("alarmMode", "OFF");
    if (rule == null) return true;
    String mode = rule.path("mode").asText();
    String severity = rule.path("severity").asText("MEDIUM");
    String message = rule.path("message").asText("").trim();
    if (!Set.of("LOW", "MEDIUM", "HIGH", "CRITICAL").contains(severity) || message.length() > 200) return false;
    boolean valid = switch (item.path("type").asText()) {
      case "METER", "METER_READING" -> Set.of("GT", "LT", "EQ").contains(mode)
          && rule.path("value").isNumber() && Double.isFinite(rule.get("value").doubleValue());
      case "SWITCH_STATE" -> Set.of("ON", "OFF").contains(mode);
      default -> "FOUND".equals(mode);
    };
    if (!valid) return false;
    item.set("pointCondition", rule.deepCopy());
    item.put("alarmSeverity", severity);
    item.put("alarmMessage", message);
    return true;
  }

  static boolean matches(Map<?, ?> item, Map<?, ?> result) {
    if (!(item.get("pointCondition") instanceof Map<?, ?> rule) || result == null
        || "unknown".equalsIgnoreCase(String.valueOf(result.get("state")))) return false;
    String mode = String.valueOf(rule.get("mode"));
    if ("ON".equals(mode) || "OFF".equals(mode)) return mode.equalsIgnoreCase(String.valueOf(result.get("state")));
    if ("FOUND".equals(mode)) return Boolean.TRUE.equals(result.get("detected"));
    if (!(result.get("reading") instanceof Number reading) || !(rule.get("value") instanceof Number limit)
        || !Double.isFinite(reading.doubleValue())) return false;
    return switch (mode) {
      case "GT" -> reading.doubleValue() > limit.doubleValue();
      case "LT" -> reading.doubleValue() < limit.doubleValue();
      case "EQ" -> reading.doubleValue() == limit.doubleValue();
      default -> false;
    };
  }
}
