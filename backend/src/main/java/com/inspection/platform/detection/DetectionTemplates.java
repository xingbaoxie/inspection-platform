package com.inspection.platform.detection;

import com.inspection.platform.common.ApiException;
import com.inspection.platform.model.DetectionItems;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

public final class DetectionTemplates {
  private DetectionTemplates() {}
  private static final Set<String> SCOPES = Set.of("ROUTE", "CHECKPOINT");
  private static final Map<String, String> DEFAULT_PROMPTS =
      Map.ofEntries(
          Map.entry("PERSON", "巡检区域内的人员"),
          Map.entry("HELMET", "人员头部佩戴的安全帽"),
          Map.entry("NO_HELMET", "定位未佩戴安全帽的人员头部"),
          Map.entry("OBSTACLE", "机器人行进路线上的障碍物"),
          Map.entry("FIRE", "图像中清晰可见的火焰、火光或明显烟雾区域"),
          Map.entry("FIRE_SMOKE", "图像中清晰可见的火焰、火光或明显烟雾区域"),
          Map.entry("SWITCH", "设备开关的操作手柄、连杆和状态标识所在区域"),
          Map.entry("SWITCH_STATE", "定位设备开关并识别其当前状态"),
          Map.entry("METER", "圆形机械压力表的完整表盘和指针区域"),
          Map.entry("METER_READING", "定位表计并读取当前数值或状态"),
          Map.entry("OIL_LEAK", "设备表面、法兰、阀门、接口或底部可见的油渍、油迹或积油区域"),
          Map.entry("FOREIGN_OBJECT", "设备操作区域内不属于设备本体的遗留物，例如工具、纸箱、塑料袋、布料或其他杂物"));
  /** 创建/更新请求体：仅把 legacy `types` 升级为 `items`，不替客户端补默认提示词。 */
  static Map<String, Object> upgradeInputShape(Map<String, Object> source) {
    if (source.get("items") instanceof List<?> storedItems && !storedItems.isEmpty()) {
      return source;
    }
    Map<String, Object> upgraded = new LinkedHashMap<>(source);
    Map<?, ?> prompts = source.get("prompts") instanceof Map<?, ?> map ? map : Map.of();
    List<Map<String, Object>> items = new ArrayList<>();
    if (source.get("types") instanceof List<?> types) {
      for (Object rawType : types) {
        String type = text(rawType);
        Object configuredPrompt = prompts.get(type);
        items.add(
            item(
                type,
                true,
                configuredPrompt == null ? DEFAULT_PROMPTS.get(type) : text(configuredPrompt),
                null));
      }
    }
    upgraded.put("items", items);
    return upgraded;
  }

  public static Map<String, Object> normalizeStored(Map<String, Object> source) {
    Map<String, Object> upgraded = new LinkedHashMap<>(source);
    Map<?, ?> prompts = source.get("prompts") instanceof Map<?, ?> map ? map : Map.of();
    List<Map<String, Object>> items = new ArrayList<>();
    if (source.get("items") instanceof List<?> storedItems) {
      for (Object value : storedItems) {
        if (!(value instanceof Map<?, ?> raw)) {
          continue;
        }
        String type = text(raw.get("type"));
        boolean enabled = !Boolean.FALSE.equals(raw.get("enabled"));
        String prompt = text(raw.get("prompt"));
        String displayLabel = text(raw.get("displayLabel"));
        if (enabled && (prompt == null || prompt.isBlank())) {
          prompt = DEFAULT_PROMPTS.get(type);
        }
        items.add(
            item(
                text(raw.get("itemId")),
                type,
                text(raw.get("name")),
                enabled,
                prompt,
                displayLabel,
                raw));
      }
    } else if (source.get("types") instanceof List<?> types) {
      for (Object rawType : types) {
        String type = text(rawType);
        Object configuredPrompt = prompts.get(type);
        items.add(
            item(
                type,
                true,
                configuredPrompt == null ? DEFAULT_PROMPTS.get(type) : text(configuredPrompt),
                null,
                Map.of()));
      }
    }
    upgraded.put("items", items);
    return normalizeForSave(upgraded);
  }

  static Map<String, Object> normalizeForSave(Map<String, Object> source) {
    String name = text(source.get("name"));
    String scope = text(source.get("scope"));
    if (name == null || name.isBlank()) {
      throw ApiException.badRequest("检测模板名称不能为空");
    }
    if (!SCOPES.contains(scope)) {
      throw ApiException.badRequest("检测模板范围必须是 ROUTE 或 CHECKPOINT");
    }
    if (!(source.get("items") instanceof List<?> rawItems) || rawItems.isEmpty()) {
      throw ApiException.badRequest("检测模板至少需要一个检测项");
    }

    List<Map<String, Object>> items = new ArrayList<>();
    Set<String> itemIds = new LinkedHashSet<>();
    Set<String> types = new LinkedHashSet<>();
    Map<String, String> prompts = new LinkedHashMap<>();
    for (Object value : rawItems) {
      if (!(value instanceof Map<?, ?> raw)) {
        throw ApiException.badRequest("检测项格式错误");
      }
      String rawType = text(raw.get("type"));
      if (rawType == null || rawType.isBlank()) {
        throw ApiException.badRequest("检测项类型不能为空");
      }
      String type = rawType.trim();
      types.add(type);
      String itemId = text(raw.get("itemId"));
      String normalizedItemId = itemId == null || itemId.isBlank() ? type : itemId.trim();
      if (!itemIds.add(normalizedItemId)) {
        throw ApiException.badRequest("检测项标识不能重复：" + normalizedItemId);
      }
      String itemName = text(raw.get("name"));
      String normalizedName =
          itemName == null || itemName.isBlank() ? detectionName(type) : itemName.trim();
      boolean enabled = !Boolean.FALSE.equals(raw.get("enabled"));
      String prompt = text(raw.get("prompt"));
      if (enabled && (prompt == null || prompt.isBlank())) {
        throw ApiException.badRequest("已启用检测项 " + normalizedName + " 必须填写提示词");
      }
      String normalizedPrompt = prompt == null ? "" : prompt.trim();
      String displayLabel = text(raw.get("displayLabel"));
      String normalizedDisplayLabel =
          displayLabel == null || displayLabel.isBlank()
              ? DetectionItems.displayLabel(type)
              : displayLabel.trim();
      items.add(
          item(
              normalizedItemId,
              type,
              normalizedName,
              enabled,
              normalizedPrompt,
              normalizedDisplayLabel,
              raw));
      if (!normalizedPrompt.isBlank()) {
        prompts.put(type, normalizedPrompt);
      }
    }

    Map<String, Object> normalized = new LinkedHashMap<>();
    copyIfPresent(source, normalized, "id");
    normalized.put("name", name.trim());
    normalized.put("scope", scope);
    normalized.put(
        "description",
        text(source.get("description")) == null ? "" : text(source.get("description")).trim());
    normalized.put("items", items);
    normalized.put("types", List.copyOf(types));
    normalized.put("prompts", prompts);
    copyIfPresent(source, normalized, "createdAt");
    return normalized;
  }

  static Map<String, Object> item(
      String type, boolean enabled, String prompt, String displayLabel) {
    return item(type, type, detectionName(type), enabled, prompt, displayLabel, Map.of());
  }

  static Map<String, Object> item(
      String type, boolean enabled, String prompt, String displayLabel, Map<?, ?> source) {
    return item(type, type, detectionName(type), enabled, prompt, displayLabel, source);
  }

  static Map<String, Object> item(
      String itemId,
      String type,
      String name,
      boolean enabled,
      String prompt,
      String displayLabel,
      Map<?, ?> source) {
    Map<String, Object> item = new LinkedHashMap<>();
    item.put("itemId", itemId == null || itemId.isBlank() ? type : itemId.trim());
    item.put("type", type);
    item.put("name", name == null || name.isBlank() ? detectionName(type) : name.trim());
    item.put("enabled", enabled);
    item.put(
        "displayLabel",
        displayLabel == null || displayLabel.isBlank()
            ? DetectionItems.displayLabel(type)
            : displayLabel.trim());
    item.put("prompt", prompt == null ? "" : prompt);
    item.put("threshold", 0.75);
    DetectionRiskRules.normalize(source, item);
    return item;
  }

  static String detectionName(String type) {
    return switch (type == null ? "" : type) {
      case "PERSON" -> "人员检测";
      case "HELMET" -> "安全帽检测";
      case "NO_HELMET" -> "未佩戴安全帽";
      case "OBSTACLE" -> "障碍物检测";
      case "FIRE" -> "火源/烟雾检测";
      case "FIRE_SMOKE" -> "明火/烟雾风险";
      case "SWITCH" -> "设备开关状态";
      case "SWITCH_STATE" -> "设备开关状态";
      case "METER" -> "表计/指示灯";
      case "METER_READING" -> "表计读数";
      case "OIL_LEAK" -> "漏油检测";
      case "FOREIGN_OBJECT" -> "异物检测";
      case "CUSTOM" -> "自定义检测项";
      default -> type == null || type.isBlank() ? "自定义检测项" : type;
    };
  }

  static void copyIfPresent(Map<String, Object> source, Map<String, Object> target, String key) {
    if (source.get(key) != null) {
      target.put(key, source.get(key));
    }
  }

  static String text(Object value) {
    return value == null ? null : value.toString();
  }
}
