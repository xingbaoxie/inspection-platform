package com.inspection.platform.detection;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.springframework.web.multipart.MultipartFile;
import java.util.Base64;
import com.inspection.platform.common.ApiException;
import com.inspection.platform.common.Ids;
import com.inspection.platform.config.ModelFileWebConfig;
import com.inspection.platform.model.DetectionItems;
import com.inspection.platform.model.LocateAnythingFinding;
import com.inspection.platform.model.LocateAnythingGateway;
import com.inspection.platform.model.LocateAnythingRequest;
import com.inspection.platform.model.LocateAnythingResult;
import com.inspection.platform.model.ModelProperties;
import com.inspection.platform.model.ModelServiceException;
import com.inspection.platform.notification.NotificationService;
import com.inspection.platform.robot.RobotInspectionImage;
import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import java.io.IOException;
import org.springframework.context.event.EventListener;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

@Service
public class DetectionRunService {
  private static final TypeReference<List<Map<String, Object>>> DETECTION_LIST = new TypeReference<>() {};
  private static final TypeReference<List<LocateAnythingFinding>> FINDING_LIST = new TypeReference<>() {};
  private static final TypeReference<List<String>> STRING_LIST = new TypeReference<>() {};
  private static final Path RESULT_ROOT = ModelFileWebConfig.MODEL_FILE_ROOT.resolve("detection-runs").normalize();
  private static final int MAX_RESULT_BYTES = 20 * 1024 * 1024;

  @org.springframework.beans.factory.annotation.Autowired
  private AlgorithmModelInference inference;
  @org.springframework.beans.factory.annotation.Autowired
  private com.inspection.platform.data.DataStoreService modelStore;
  private final DetectionRunRepository repository;
  private final RobotInspectionImageService imageService;
  private final LocateAnythingGateway gateway;
  private final ObjectMapper objectMapper;
  private final DetectionAlarmService detectionAlarmService;
  private final URI modelBaseUri;
  private final Duration timeout;
  private final HttpClient httpClient;
  private final NotificationService notificationService;
  private final ExecutorService executor = Executors.newSingleThreadExecutor(runnable -> {
    Thread thread = new Thread(runnable, "detection-run-worker");
    thread.setDaemon(true);
    return thread;
  });

  @org.springframework.beans.factory.annotation.Autowired
  public DetectionRunService(DetectionRunRepository repository, RobotInspectionImageService imageService,
      LocateAnythingGateway gateway, ObjectMapper objectMapper, ModelProperties properties,
      DetectionAlarmService detectionAlarmService, NotificationService notificationService) {
    this.repository = repository;
    this.imageService = imageService;
    this.gateway = gateway;
    this.objectMapper = objectMapper;
    this.detectionAlarmService = detectionAlarmService;
    this.modelBaseUri = URI.create(properties.getLocateAnything().getBaseUrl());
    this.timeout = Duration.ofSeconds(properties.getLocateAnything().getTimeoutSeconds());
    this.httpClient = HttpClient.newBuilder().connectTimeout(timeout).build();
    this.notificationService = notificationService;
  }

  public DetectionRunService(DetectionRunRepository repository, RobotInspectionImageService imageService,
      LocateAnythingGateway gateway, ObjectMapper objectMapper, ModelProperties properties,
      DetectionAlarmService detectionAlarmService) {
    this(repository, imageService, gateway, objectMapper, properties, detectionAlarmService, null);
  }

  @PostConstruct
  void recoverInterruptedRuns() {
    String now = Instant.now().toString();
    for (DetectionRunEntity run : repository.findByStatus("RUNNING")) {
      if ("ROUTE_SNAPSHOT".equals(run.getSourceType())) {
        executor.submit(() -> execute(run.getId()));
        continue;
      }
      run.setStatus("FAILED");
      run.setErrorMessage("后端重启，未完成的检测运行已终止，请重新提交");
      run.setCompletedAt(now);
      run.setUpdatedAt(now);
      repository.save(run);
      notifyFailure(run, "DETECTION_RUN_INTERRUPTED", "检测任务已中断", "检测运行 " + run.getId() + " 因后端重启被终止。", "recovered");
    }
  }

  public DetectionRunEntity submitRobotImage(String imageId, List<Map<String, Object>> rawDetections, String createdBy,
      String publicModelFileBaseUrl) {
    RobotInspectionImageEntity image = imageService.requireAvailable(imageId);
    List<Map<String, Object>> detections = normalizeDetections(rawDetections);
    if (detections.isEmpty()) throw ApiException.badRequest("请至少启用一个检测项");
    DetectionRunEntity saved = newImageRun(image, detections, "ROBOT_IMAGE", createdBy,
      imageService.publicImageUrl(image, publicModelFileBaseUrl));
    executor.submit(() -> execute(saved.getId()));
    return saved;
  }

  @EventListener
  public void queueCapturedImage(RobotInspectionImageService.InspectionCaptured event) {
    var image = event.image();
    var run = newImageRun(image, event.detections(), "ROUTE_SNAPSHOT", image.getRobotId(),
        imageService.publicImageUrl(image, null));
    // The run and the original image must become visible in the same commit.
    TransactionSynchronizationManager.registerSynchronization(
      new TransactionSynchronization() {
        @Override public void afterCommit() { executor.submit(() -> execute(run.getId())); }
      });
  }

  private DetectionRunEntity newImageRun(RobotInspectionImageEntity image, List<Map<String, Object>> detections,
      String source, String createdBy, String inputUrl) {
    String now = Instant.now().toString();
    DetectionRunEntity run = new DetectionRunEntity();
    run.setId(Ids.next("det_run"));
    run.setSourceType(source);
    run.setImageId(image.getId());
    run.setTaskId(image.getTaskId());
    run.setCheckpointId(image.getCheckpointId());
    run.setStatus("RUNNING");
    run.setDetectionsJson(json(detections));
    run.setFindingsJson("[]");
    run.setWarningsJson("[]");
    run.setInputImageUrl(inputUrl);
    run.setCreatedBy(createdBy);
    run.setCreatedAt(now);
    run.setUpdatedAt(now);
    return repository.saveAndFlush(run);
  }

  public DetectionRunEntity recordTaskResult(
      Map<String, Object> task,
      Map<String, Object> route,
      Map<String, Object> checkpoint,
      RobotInspectionImage image,
      List<Map<String, Object>> detections,
      LocateAnythingResult modelResult) {
    String now = Instant.now().toString();
    DetectionRunEntity run = new DetectionRunEntity();
    run.setId(Ids.next("det_run"));
    run.setSourceType("TASK_CHECKPOINT");
    run.setImageId(image == null ? null : image.id());
    run.setTaskId(text(task.get("id")));
    run.setCheckpointId(text(checkpoint.get("id")));
    run.setStatus("SUCCEEDED");
    run.setDetectionsJson(json(detections == null ? List.of() : detections));
    List<LocateAnythingFinding> findings = modelResult == null || modelResult.findings() == null
        ? List.of() : modelResult.findings();
    List<String> warnings = modelResult == null || modelResult.warnings() == null
        ? List.of() : modelResult.warnings();
    run.setFindingsJson(json(findings));
    run.setWarningsJson(json(warnings));
    run.setInputImageUrl(image == null ? null : image.url());
    run.setResultImageUrl(modelResult == null ? null : modelResult.resultImageUrl());
    run.setCreatedBy(text(task.get("robotId")));
    run.setCreatedAt(now);
    run.setStartedAt(now);
    run.setCompletedAt(now);
    run.setUpdatedAt(now);
    DetectionRunEntity saved = repository.saveAndFlush(run);

    Map<String, Object> context = new LinkedHashMap<>();
    copy(task, context, "robotId", "taskId");
    context.put("taskId", run.getTaskId());
    context.put("routeId", text(route.get("id")));
    context.put("routeName", route.get("name"));
    context.put("checkpointId", run.getCheckpointId());
    context.put("checkpointName", checkpoint.get("name"));
    context.put("imageId", run.getImageId());
    try {
      detectionAlarmService.createAlarms(run.getId(), "DETECTION_RUN", context,
          detections == null ? List.of() : detections, findings);
    } catch (RuntimeException ignored) {
      // 告警链路失败不改变已完成的模型检测状态。
    }
    return saved;
  }

  public DetectionRunEntity get(String id) {
    return repository.findById(id).orElseThrow(() -> ApiException.notFound("检测运行不存在"));
  }

  public Page<DetectionRunEntity> search(int page, int size, String taskId, String imageId, String status) {
    return repository.search(text(taskId), text(imageId), text(status),
      PageRequest.of(Math.max(0, page), Math.max(1, Math.min(size, 100)), Sort.by(Sort.Direction.DESC, "createdAt")));
  }

  public Map<String, Object> view(DetectionRunEntity run, String publicModelFileBaseUrl) {
    Map<String, Object> result = new LinkedHashMap<>();
    result.put("requestId", run.getId());
    result.put("runId", run.getId());
    result.put("sourceType", run.getSourceType());
    result.put("imageId", run.getImageId());
    result.put("taskId", run.getTaskId());
    result.put("checkpointId", run.getCheckpointId());
    result.put("status", run.getStatus());
    result.put("detections", read(run.getDetectionsJson(), DETECTION_LIST, List.of()));
    boolean originalAvailable = true;
    if (StringUtils.hasText(run.getImageId())) {
      RobotInspectionImageEntity image = imageService.find(run.getImageId());
      originalAvailable = image != null && "AVAILABLE".equals(image.getStatus()) && StringUtils.hasText(image.getStorageKey());
    }
    result.put("originalAvailable", originalAvailable);
    result.put("inputImageUrl", originalAvailable ? publicImageUrl(run.getInputImageUrl(), publicModelFileBaseUrl) : null);
    result.put("resultImageUrl", publicImageUrl(run.getResultImageUrl(), publicModelFileBaseUrl));
    result.put("findings", read(run.getFindingsJson(), FINDING_LIST, List.of()));
    result.put("warnings", read(run.getWarningsJson(), STRING_LIST, List.of()));
    result.put("errorMessage", run.getErrorMessage());
    result.put("createdAt", run.getCreatedAt());
    result.put("startedAt", run.getStartedAt());
    result.put("completedAt", run.getCompletedAt());
    result.put("alarmCount", detectionAlarmService.countForRun(run.getId()));
    return result;
  }

  public void archiveTest(Map<String, Object> model, List<String> ids, MultipartFile image, JsonNode data,
      String operator) throws IOException {
    List<Map<String, Object>> items = objectMapper.convertValue(model.get("items"), DETECTION_LIST);
    items.removeIf(item -> !ids.contains(text(item.get("itemId"))));
    items.forEach(item -> item.put("algorithmModelId", model.get("id")));
    var run = new DetectionRunEntity();
    String now = Instant.now().toString();
    run.setId(Ids.next("det_run"));
    run.setCreatedBy(operator);
    run.setCreatedAt(now);
    run.setStartedAt(now);
    run.setCompletedAt(now);
    run.setUpdatedAt(now);
    run.setStatus("SUCCEEDED");
    run.setSourceType("MODEL_TEST");
    run.setDetectionsJson(json(items));
    String suffix = switch (image.getContentType()) {
      case "image/png" -> ".png";
      case "image/webp" -> ".webp";
      case "image/bmp" -> ".bmp";
      default -> ".jpg";
    };
    var input = saveImage(run.getId(), "_input" + suffix, image.getBytes());
    run.setInputStorageKey(input.storageKey());
    run.setInputImageUrl(input.publicUrl());
    try {
      var parsed = parseModel(run, items, data, input.publicUrl());
      run.setFindingsJson(json(withResultImage(parsed.findings(), run.getResultImageUrl())));
      run.setWarningsJson(json(parsed.warnings()));
      repository.saveAndFlush(run);
    } catch (IOException | RuntimeException failure) {
      Files.deleteIfExists(ModelFileWebConfig.MODEL_FILE_ROOT.resolve(input.storageKey()));
      if (run.getResultStorageKey() != null)
        Files.deleteIfExists(ModelFileWebConfig.MODEL_FILE_ROOT.resolve(run.getResultStorageKey()));
      throw failure;
    }
  }

  private StoredResult saveImage(String runId, String suffix, byte[] bytes) throws IOException {
    String key = "detection-runs/" + runId + suffix;
    Path file = ModelFileWebConfig.MODEL_FILE_ROOT.resolve(key).normalize();
    if (!file.startsWith(RESULT_ROOT)) throw new IOException("检测图片路径无效");
    Files.createDirectories(RESULT_ROOT);
    Files.write(file, bytes);
    return new StoredResult(key, "/model-files/" + key);
  }

  private LocateAnythingResult runPointModel(DetectionRunEntity run, String id, List<Map<String, Object>> items,
      RobotInspectionImageEntity image, String imageUrl) throws java.io.IOException {
    var model = modelStore.get(com.inspection.platform.data.DataCategory.ALGORITHM_MODEL, id);
    var config = Map.<String, Object>of("fastApiUrl", model.get("fastApiUrl"), "items", items);
    var ids = items.stream().map(item -> text(item.get("itemId"))).toList();
    var data = inference.detect(config, ids, java.nio.file.Files.readAllBytes(imageService.resolve(image.getStorageKey())),
        image.getContentType()).data();
    return parseModel(run, items, data, imageUrl);
  }

  private LocateAnythingResult parseModel(DetectionRunEntity run, List<Map<String, Object>> items, JsonNode data,
      String imageUrl) throws IOException {
    JsonNode rawData = data.deepCopy();
    var warnings = new java.util.ArrayList<String>();
    if (rawData instanceof ObjectNode object) {
      JsonNode encoded = object.remove("annotated_jpeg_base64");
      if (encoded != null && encoded.isTextual()) {
        try {
          byte[] jpeg = Base64.getDecoder().decode(encoded.asText());
          if (jpeg.length < 4 || jpeg.length > MAX_RESULT_BYTES || jpeg[0] != -1 || jpeg[1] != -40)
            throw new IllegalArgumentException();
          var stored = saveImage(run.getId(), "_annotated.jpg", jpeg);
          run.setResultStorageKey(stored.storageKey());
          run.setResultImageUrl(stored.publicUrl());
        } catch (IllegalArgumentException invalid) {
          warnings.add("模型标注图格式无效");
        }
      }
    }
    run.setRawResultJson(json(rawData));
    var findings = new java.util.ArrayList<LocateAnythingFinding>();
    for (var item : items) {
      String itemId = text(item.get("itemId"));
      var results = data.isArray() ? data : data.path("results");
      var result = data;
      if (results.isArray()) {
        result = null;
        for (var entry : results) {
          if (itemId.equals(entry.path("itemId").asText())) { result = entry; break; }
        }
      }
      if (result == null || !result.isObject() || (items.size() > 1 && !results.isArray())
          || (result.has("itemId") && !itemId.equals(result.path("itemId").asText()))) {
        warnings.add(itemId + "：未返回对应检测结果");
        continue;
      }
      Map<String, Object> raw = new LinkedHashMap<>();
      for (String key : List.of("reading", "unit", "state", "message", "detected", "action", "simulation", "candidate_fraction", "boxes")) {
        if (result.hasNonNull(key)) raw.put(key, objectMapper.convertValue(result.get(key), Object.class));
      }
      String label = text(item.get("name"));
      if (result.path("reading").isNumber()) label += " " + result.get("reading") + result.path("unit").asText("");
      else label += " " + result.path("message").asText(result.path("state").asText(""));
      if ("unknown".equalsIgnoreCase(result.path("state").asText())) warnings.add(itemId + "：状态未知，请复核");
      findings.add(new LocateAnythingFinding(itemId, text(item.get("type")), text(item.get("prompt")),
          result.path("score").asDouble(), List.of(), label, imageUrl, raw));
    }
    return new LocateAnythingResult(findings, warnings, null);
  }

  private void execute(String runId) {
    DetectionRunEntity run = repository.findById(runId).orElse(null);
    if (run == null) return;
    String startedAt = Instant.now().toString();
    run.setStartedAt(startedAt);
    run.setUpdatedAt(startedAt);
    run = repository.saveAndFlush(run);
    try {
      RobotInspectionImageEntity image = imageService.requireAvailable(run.getImageId());
      RobotInspectionImageService.DetectionContext context = imageService.detectionContext(image);
      List<Map<String, Object>> detections = read(run.getDetectionsJson(), DETECTION_LIST, List.of());
      String modelId = "ROUTE_SNAPSHOT".equals(run.getSourceType()) && !detections.isEmpty()
          ? text(detections.get(0).get("algorithmModelId")) : null;
      LocateAnythingResult modelResult = modelId != null
          ? runPointModel(run, modelId, detections, image, run.getInputImageUrl())
          : gateway.detectCheckpoint(new LocateAnythingRequest(
        context.task(), context.route(), context.checkpoint(), imageService.modelImageUrl(image),
        image.getWidth(), image.getHeight(), detections, run.getId()));
      String advertised = firstText(modelResult.resultImageUrl(), modelResult.findings().stream()
        .map(LocateAnythingFinding::imageUrl).filter(StringUtils::hasText).findFirst().orElse(null));
      StoredResult stored = modelId == null ? storeAnnotatedImage(runId, advertised)
          : new StoredResult(run.getResultStorageKey(), run.getResultImageUrl());
      List<LocateAnythingFinding> findings = withResultImage(modelResult.findings(), stored == null ? null : stored.publicUrl());
      run.setStatus("SUCCEEDED");
      run.setFindingsJson(json(findings));
      run.setWarningsJson(json(modelResult.warnings()));
      run.setResultImageUrl(stored == null ? null : stored.publicUrl());
      run.setResultStorageKey(stored == null ? null : stored.storageKey());
      run.setErrorMessage(null);
      if ("ROUTE_SNAPSHOT".equals(run.getSourceType())) {
        run.setStatus("ALARM_PENDING");
        repository.saveAndFlush(run);
        deliverSnapshotAlarms(run.getId());
        return;
      }
      createAlarms(run, image, context, detections, findings);
    } catch (Exception ex) {
      run.setStatus("FAILED");
      run.setErrorMessage(safeMessage(ex));
      run.setWarningsJson(json(List.of(safeMessage(ex))));
    }
    String completedAt = Instant.now().toString();
    run.setCompletedAt(completedAt);
    run.setUpdatedAt(completedAt);
    repository.save(run);
    if ("FAILED".equals(run.getStatus())) {
      notifyFailure(run, "DETECTION_RUN_FAILED", "检测任务失败", "检测运行 " + run.getId() + " 执行失败：" + run.getErrorMessage(), "failed");
    }
  }

  @Scheduled(fixedDelay = 30000)
  public void retryPendingAlarms() {
    for (var run : repository.findByStatus("ALARM_PENDING")) {
      deliverSnapshotAlarms(run.getId());
    }
  }

  private synchronized void deliverSnapshotAlarms(String id) {
    var run = repository.findById(id).orElseThrow();
    if (!"ALARM_PENDING".equals(run.getStatus())) return;
    try {
      var image = imageService.get(run.getImageId());
      createAlarms(run, image, imageService.detectionContext(image), read(run.getDetectionsJson(), DETECTION_LIST, List.of()),
          read(run.getFindingsJson(), FINDING_LIST, List.of()));
    } catch (RuntimeException ex) {
      run.setErrorMessage("告警待补发：" + safeMessage(ex));
      repository.save(run);
      return;
    }
    run.setErrorMessage(null);
    run.setStatus("SUCCEEDED");
    run.setCompletedAt(Instant.now().toString());
    run.setUpdatedAt(run.getCompletedAt());
    repository.save(run);
  }

  private void notifyFailure(DetectionRunEntity run, String eventCode, String title, String content, String suffix) {
    if (notificationService == null) return;
    String recipient = StringUtils.hasText(run.getCreatedBy()) ? run.getCreatedBy() : "*";
    notificationService.pushEvent(recipient, "SYSTEM", eventCode, "DETECTION_RUN", run.getId(), title, content,
        "/detections/runs/" + run.getId(), "detection-run:" + run.getId() + ":" + eventCode + ":" + suffix);
  }

  private void createAlarms(
      DetectionRunEntity run,
      RobotInspectionImageEntity image,
      RobotInspectionImageService.DetectionContext context,
      List<Map<String, Object>> detections,
      List<LocateAnythingFinding> findings) {
    Map<String, Object> alarmContext = new LinkedHashMap<>();
    copy(context.task(), alarmContext, "robotId", "taskId");
    alarmContext.put("taskId", run.getTaskId());
    alarmContext.put("routeId", image.getRouteId());
    alarmContext.put("routeName", context.route().get("name"));
    alarmContext.put("robotId", image.getRobotId());
    alarmContext.put("checkpointId", run.getCheckpointId());
    alarmContext.put("checkpointName", image.getCheckpointName());
    alarmContext.put("imageId", run.getImageId());
    if ("ROUTE_SNAPSHOT".equals(run.getSourceType())) {
      detectionAlarmService.createAlarms(run.getId(), "DETECTION_RUN", alarmContext, detections, findings);
      return;
    }
    try {
      detectionAlarmService.createAlarms(run.getId(), "DETECTION_RUN", alarmContext, detections, findings);
    } catch (RuntimeException ignored) {
      // 告警链路失败不改变已完成的模型检测状态。
    }
  }

  private void copy(Map<String, Object> source, Map<String, Object> target, String... keys) {
    if (source == null) return;
    for (String key : keys) if (source.get(key) != null) target.put(key, source.get(key));
  }

  private StoredResult storeAnnotatedImage(String runId, String imageUrl) {
    if (!StringUtils.hasText(imageUrl)) return null;
    URI advertised = URI.create(imageUrl);
    if (advertised.getPath() == null || !advertised.getPath().startsWith("/files/annotated/")) {
      throw new ModelServiceException("检测结果标注图地址非法");
    }
    URI source = modelBaseUri.resolve(advertised.getPath());
    try {
      HttpResponse<byte[]> response = httpClient.send(HttpRequest.newBuilder(source).timeout(timeout).GET().build(),
        HttpResponse.BodyHandlers.ofByteArray());
      if (response.statusCode() < 200 || response.statusCode() >= 300) throw new ModelServiceException("检测结果标注图下载失败");
      String contentType = response.headers().firstValue("Content-Type").orElse("").toLowerCase(Locale.ROOT);
      if (!contentType.startsWith("image/") || response.body().length > MAX_RESULT_BYTES) {
        throw new ModelServiceException("检测结果标注图响应非法");
      }
      return saveImage(runId, "_annotated" + extension(advertised.getPath()), response.body());
    } catch (InterruptedException ex) {
      Thread.currentThread().interrupt();
      throw new ModelServiceException("检测结果标注图下载被中断", ex);
    } catch (IOException ex) {
      throw new ModelServiceException("检测结果标注图下载失败", ex);
    }
  }

  private List<LocateAnythingFinding> withResultImage(List<LocateAnythingFinding> findings, String resultImageUrl) {
    if (!StringUtils.hasText(resultImageUrl)) return findings;
    return findings.stream().map(finding -> new LocateAnythingFinding(
      finding.itemId(),
      finding.type(), finding.prompt(), finding.score(), finding.bbox(), finding.label(), resultImageUrl, finding.rawResult())).toList();
  }

  private List<Map<String, Object>> normalizeDetections(List<Map<String, Object>> raw) {
    if (raw == null) return List.of();
    return DetectionItems.enabled(raw).stream().map(item -> {
      String type = text(item.get("type"));
      String prompt = text(item.get("prompt"));
      if (type == null || prompt == null) throw ApiException.badRequest("已启用检测项必须填写类型和提示词");
      Map<String, Object> normalized = new LinkedHashMap<>(item);
      normalized.put("type", type);
      normalized.put("prompt", prompt);
      String itemId = text(item.get("itemId"));
      String name = text(item.get("name"));
      normalized.put("itemId", itemId == null ? type : itemId);
      normalized.put("name", name == null ? type : name);
      String displayLabel = text(item.get("displayLabel"));
      normalized.put("displayLabel", displayLabel == null || displayLabel.isBlank()
        ? DetectionItems.displayLabel(type)
        : displayLabel.trim());
      normalized.put("enabled", true);
      normalized.putIfAbsent("threshold", 0.75);
      DetectionRiskRules.normalize(item, normalized);
      return normalized;
    }).toList();
  }

  private String json(Object value) {
    try { return objectMapper.writeValueAsString(value); }
    catch (JsonProcessingException ex) { throw new IllegalStateException(ex); }
  }

  private <T> T read(String json, TypeReference<T> type, T fallback) {
    if (!StringUtils.hasText(json)) return fallback;
    try { return objectMapper.readValue(json, type); }
    catch (JsonProcessingException ex) { return fallback; }
  }

  private String firstText(String preferred, String fallback) { return StringUtils.hasText(preferred) ? preferred : fallback; }
  private String publicImageUrl(String imageUrl, String publicModelFileBaseUrl) {
    if (!StringUtils.hasText(imageUrl) || !imageUrl.startsWith("/model-files/")) return imageUrl;
    return (publicModelFileBaseUrl.endsWith("/") ? publicModelFileBaseUrl : publicModelFileBaseUrl + "/")
      + imageUrl.substring("/model-files/".length());
  }
  private String extension(String path) {
    String lower = path.toLowerCase(Locale.ROOT);
    if (lower.endsWith(".png")) return ".png";
    if (lower.endsWith(".webp")) return ".webp";
    if (lower.endsWith(".bmp")) return ".bmp";
    return ".jpg";
  }
  private String safeMessage(Exception ex) {
    String message = ex.getMessage();
    if (!StringUtils.hasText(message)) message = "模型检测失败";
    return message.substring(0, Math.min(1000, message.length())).replaceAll("[\r\n]+", " ");
  }
  private static String text(Object value) { return value == null || value.toString().isBlank() ? null : value.toString().trim(); }
  private record StoredResult(String storageKey, String publicUrl) {}

  @PreDestroy
  void shutdown() { executor.shutdownNow(); }
}
