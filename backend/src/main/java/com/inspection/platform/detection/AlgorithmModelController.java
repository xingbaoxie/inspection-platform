package com.inspection.platform.detection;

import com.inspection.platform.business.CrudSupport;
import com.inspection.platform.common.ApiException;
import com.inspection.platform.common.ApiResponse;
import com.inspection.platform.data.DataCategory;
import com.inspection.platform.data.DataStoreService;
import com.inspection.platform.security.CurrentUser;
import com.inspection.platform.user.Permission;
import com.inspection.platform.user.PermissionService;
import java.io.IOException;
import java.net.URI;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

@RestController
@RequestMapping("/api/v1/algorithm-models")
public class AlgorithmModelController extends CrudSupport {
  private static final Logger log = LoggerFactory.getLogger(AlgorithmModelController.class);
  private static final String CATEGORY = DataCategory.ALGORITHM_MODEL;
  private final PermissionService permissions;
  private final CurrentUser user;
  private final AlgorithmModelInference inference;
  private final DetectionRunService runs;

  public AlgorithmModelController(DataStoreService store, PermissionService permissions, CurrentUser user,
      AlgorithmModelInference inference, DetectionRunService runs) {
    super(store);
    this.permissions = permissions;
    this.user = user;
    this.inference = inference;
    this.runs = runs;
  }

  @GetMapping("/{id}/health")
  public ApiResponse<AlgorithmModelInference.Health> health(@PathVariable String id) {
    permissions.require(user.get(), Permission.DETECTION_MANAGE);
    return ApiResponse.ok(inference.check(String.valueOf(dataStore.get(CATEGORY, id).get("fastApiUrl"))));
  }

  @PostMapping(value = "/{id}/detect", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
  public ApiResponse<AlgorithmModelInference.Result> detect(@PathVariable String id,
      @RequestParam("itemIds") List<String> itemIds, @RequestParam(defaultValue = "false") boolean archive, @RequestPart("image") MultipartFile image) throws IOException {
    permissions.require(user.get(), Permission.DETECTION_MANAGE);
    try {
      var model = dataStore.get(CATEGORY, id);
      var result = inference.detect(model, itemIds, image);
      if (archive) runs.archiveTest(model, itemIds, image, result.data(), user.get().getId());
      return ApiResponse.ok(result);
    } catch (ApiException ex) {
      throw ex;
    } catch (RuntimeException | IOException ex) {
      log.error("Algorithm model detection failed for {}", id, ex);
      throw ex;
    }
  }

  public record ModelInput(String name, String fastApiUrl) {}
  public record ItemsInput(List<Map<String, Object>> items) {}

  @GetMapping
  public ApiResponse<List<Map<String, Object>>> models() {
    permissions.require(user.get(), Permission.DETECTION_MANAGE);
    return ApiResponse.ok(list(CATEGORY));
  }

  @GetMapping("/checkpoint-options")
  public ApiResponse<List<Map<String, Object>>> checkpointOptions() {
    permissions.require(user.get(), Permission.ROUTE_EDIT);
    return ApiResponse.ok(list(CATEGORY).stream().map(model -> Map.of(
        "id", model.get("id"), "name", model.get("name"), "items", model.get("items"))).toList());
  }

  @PostMapping
  public ApiResponse<Map<String, Object>> add(@RequestBody ModelInput input) {
    permissions.require(user.get(), Permission.DETECTION_MANAGE);
    var fields = new LinkedHashMap<>(modelFields(input));
    fields.put("items", List.of());
    return ApiResponse.ok(create(CATEGORY, "algorithm", fields));
  }

  @PutMapping("/{id}")
  public ApiResponse<Map<String, Object>> edit(@PathVariable String id, @RequestBody ModelInput input) {
    permissions.require(user.get(), Permission.DETECTION_MANAGE);
    return ApiResponse.ok(update(CATEGORY, id, modelFields(input)));
  }

  private static Map<String, Object> modelFields(ModelInput input) {
    String name = input.name() == null ? "" : input.name().strip();
    if (name.isEmpty() || name.length() > 80) {
      throw ApiException.badRequest("模型名称须为 1 至 80 个字符");
    }
    String url = input.fastApiUrl() == null ? "" : input.fastApiUrl().strip();
    try {
      URI uri = URI.create(url);
      if (url.length() > 2048 || uri.getHost() == null || uri.getUserInfo() != null
          || uri.getFragment() != null || uri.getPort() > 65535
          || !("http".equalsIgnoreCase(uri.getScheme()) || "https".equalsIgnoreCase(uri.getScheme()))) {
        throw new IllegalArgumentException();
      }
    } catch (IllegalArgumentException ex) {
      throw ApiException.badRequest("请输入有效的 HTTP 或 HTTPS FastAPI URL");
    }
    return Map.of("name", name, "fastApiUrl", url);
  }

  @PutMapping("/{id}/items")
  public ApiResponse<Map<String, Object>> saveItems(@PathVariable String id, @RequestBody ItemsInput input) {
    permissions.require(user.get(), Permission.DETECTION_MANAGE);
    Map<String, Object> model = dataStore.get(CATEGORY, id);
    if (input.items() == null) throw ApiException.badRequest("请提交检测项列表");
    List<Map<String, Object>> items = input.items().isEmpty() ? List.of() : normalizeItems(model, input.items());
    return ApiResponse.ok(update(CATEGORY, id, Map.of("items", items)));
  }

  @SuppressWarnings("unchecked")
  private static List<Map<String, Object>> normalizeItems(Map<String, Object> model, List<Map<String, Object>> rawItems) {
    var configuration = DetectionTemplates.normalizeForSave(
        Map.of("name", model.get("name"), "scope", "CHECKPOINT", "items", rawItems));
    var items = (List<Map<String, Object>>) configuration.get("items");
    items.forEach(item -> item.keySet().removeAll(PointAlarmRules.FIELDS));
    return items;
  }
}
