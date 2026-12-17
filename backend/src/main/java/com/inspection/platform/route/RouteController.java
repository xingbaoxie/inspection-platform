package com.inspection.platform.route;

import com.inspection.platform.business.CrudSupport;
import com.inspection.platform.common.ApiException;
import com.inspection.platform.common.ApiResponse;
import com.inspection.platform.common.Ids;
import com.inspection.platform.common.ListQuery;
import com.inspection.platform.common.PageResult;
import com.inspection.platform.data.DataCategory;
import com.inspection.platform.data.DataStoreService;
import com.inspection.platform.domain.EntityPayloadCodec;
import com.inspection.platform.mapasset.MapAssetService;
import com.inspection.platform.security.CurrentUser;
import com.inspection.platform.task.TaskExecutionRepository;
import com.inspection.platform.task.TaskExecutionStatus;
import com.inspection.platform.user.Permission;
import com.inspection.platform.user.PermissionService;
import jakarta.transaction.Transactional;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/routes")
public class RouteController extends CrudSupport {
  private final PermissionService permissionService;
  private final CurrentUser currentUser;
  private final MapAssetService mapAssetService;
  private final RouteRevisionService routeRevisionService;
  private final RouteRepository routeRepository;
  private final RouteRevisionRepository routeRevisionRepository;
  private final TaskExecutionRepository taskExecutionRepository;

  public RouteController(DataStoreService dataStore, PermissionService permissionService, CurrentUser currentUser,
      MapAssetService mapAssetService, RouteRevisionService routeRevisionService,
      RouteRepository routeRepository, RouteRevisionRepository routeRevisionRepository,
      TaskExecutionRepository taskExecutionRepository) {
    super(dataStore);
    this.permissionService = permissionService;
    this.currentUser = currentUser;
    this.mapAssetService = mapAssetService;
    this.routeRevisionService = routeRevisionService;
    this.routeRepository = routeRepository;
    this.routeRevisionRepository = routeRevisionRepository;
    this.taskExecutionRepository = taskExecutionRepository;
  }

  @GetMapping
  public ApiResponse<PageResult<Map<String, Object>>> routes(ListQuery query) {
    permissionService.require(currentUser.get(), Permission.TASK_VIEW);
    Map<String, String> filters = query.filters("status");
    if (query.getStatus() == null || query.getStatus().isBlank()) filters.put("status", "ACTIVE");
    PageResult<Map<String, Object>> result = dataStore.page(
      DataCategory.ROUTE, query.getPage(), query.getSize(), query.getSort(), query.getDirection(),
      query.getUpdatedAfter(), query.getQ(), filters);
    return ApiResponse.ok(new PageResult<>(
      result.items().stream().map(RouteExecutorSupport::attachRosAlias).toList(),
      result.total(), result.page(), result.size(), result.hasMore(), result.nextCursor()
    ));
  }

  @GetMapping("/summary")
  public ApiResponse<PageResult<Map<String, Object>>> routeSummaries(ListQuery query,
      @RequestParam(required = false) String mapId, @RequestParam(required = false) Boolean published) {
    permissionService.require(currentUser.get(), Permission.TASK_VIEW);
    String status = text(query.getStatus());
    if (status == null) status = "ACTIVE";
    int page = Math.max(0, query.getPage());
    int size = Math.min(Math.max(query.getSize(), 1), 200);
    Page<RouteSummaryRow> result = routeRepository.findSummaries(
      status, text(query.getUpdatedAfter()), text(query.getQ()), text(mapId), published,
      PageRequest.of(page, size, routeSummarySort(query))
    );
    Set<String> publishedRouteIds = result.isEmpty()
      ? Set.of()
      : routeRevisionRepository.findDistinctRouteIdByRouteIdIn(result.stream().map(RouteSummaryRow::id).toList());
    return ApiResponse.ok(new PageResult<>(
      result.stream().map(row -> routeSummary(row, publishedRouteIds.contains(row.id()))).toList(),
      result.getTotalElements(), page, size, result.hasNext(),
      result.hasNext() && !result.isEmpty() ? result.getContent().get(result.getNumberOfElements() - 1).updatedAt() : null
    ));
  }

  @GetMapping("/{id}")
  public ApiResponse<Map<String, Object>> route(@PathVariable String id) {
    permissionService.require(currentUser.get(), Permission.TASK_VIEW);
    return ApiResponse.ok(RouteExecutorSupport.attachRosAlias(dataStore.get(DataCategory.ROUTE, id)));
  }

  @PostMapping
  public ApiResponse<Map<String, Object>> createRoute(@RequestBody Map<String, Object> body) {
    permissionService.require(currentUser.get(), Permission.ROUTE_EDIT);
    validateMapAsset(body.get("mapId"));
    body.putIfAbsent("id", Ids.next("route"));
    body.putIfAbsent("path", List.of());
    body.putIfAbsent("checkpoints", List.of());
    body.putIfAbsent("mapMode", "2d");
    body.put("status", "ACTIVE");
    RouteExecutorSupport.normalizeRoute(body);
    return ApiResponse.ok(RouteExecutorSupport.attachRosAlias(create(DataCategory.ROUTE, "route", body)));
  }

  @GetMapping("/{id}/checkpoints")
  public ApiResponse<List<Map<String, Object>>> routeCheckpoints(@PathVariable String id) {
    return ApiResponse.ok(RouteExecutorSupport.compatibleCheckpoints(dataStore.get(DataCategory.ROUTE, id)));
  }

  @PatchMapping("/{id}")
  public ApiResponse<Map<String, Object>> updateRoute(@PathVariable String id, @RequestBody Map<String, Object> body) {
    return ApiResponse.ok(updateRoutePayload(id, body));
  }

  @PutMapping("/{id}")
  public ApiResponse<Map<String, Object>> replaceRoute(@PathVariable String id, @RequestBody Map<String, Object> body) {
    return ApiResponse.ok(updateRoutePayload(id, body));
  }

  private Map<String, Object> updateRoutePayload(String id, Map<String, Object> body) {
    permissionService.require(currentUser.get(), Permission.ROUTE_EDIT);
    ensureNoActiveTaskForRoute(id);
    Map<String, Object> current = dataStore.get(DataCategory.ROUTE, id);
    ensureRouteEditable(current);
    body.remove("status");
    Object mapId = body.containsKey("mapId") ? body.get("mapId") : current.get("mapId");
    validateMapAsset(mapId);
    body.put("id", id);
    RouteExecutorSupport.normalizeRoute(body);
    current.putAll(body);
    Map<String, Object> updated = RouteExecutorSupport.attachRosAlias(dataStore.upsert(DataCategory.ROUTE, current));
    return updated;
  }

  @DeleteMapping("/{id}")
  @Transactional
  public ApiResponse<RouteDeletionResult> deleteRoute(@PathVariable String id) {
    permissionService.require(currentUser.get(), Permission.ROUTE_EDIT);
    ensureNoActiveTaskForRoute(id);
    Map<String, Object> route = dataStore.get(DataCategory.ROUTE, id);
    List<Map<String, Object>> tasks = dataStore.list(DataCategory.TASK).stream()
      .filter(task -> id.equals(text(task.get("routeId"))))
      .toList();
    List<RouteRevisionEntity> revisions = routeRevisionRepository.findByRouteIdOrderByRevisionNoDesc(id);
    if (!tasks.isEmpty() || !revisions.isEmpty()) {
      route.put("status", "ARCHIVED");
      dataStore.upsert(DataCategory.ROUTE, route);
      return ApiResponse.ok(new RouteDeletionResult(id, true));
    }
    routeRevisionService.deleteDraft(id);
    delete(DataCategory.ROUTE, id);
    return ApiResponse.ok(new RouteDeletionResult(id, false));
  }

  @PostMapping("/{id}/checkpoints")
  public ApiResponse<Map<String, Object>> addCheckpoint(@PathVariable String id, @RequestBody Map<String, Object> body) {
    permissionService.require(currentUser.get(), Permission.ROUTE_EDIT);
    ensureNoActiveTaskForRoute(id);
    Map<String, Object> route = dataStore.get(DataCategory.ROUTE, id);
    ensureRouteEditable(route);
    List<Map<String, Object>> checkpoints = checkpoints(route);
    body.putIfAbsent("id", Ids.next("cp"));
    body.put("routeId", id);
    body.put("seq", checkpoints.size() + 1);
    checkpoints.add(body);
    route.put("checkpoints", checkpoints);
    dataStore.upsert(DataCategory.ROUTE, route);
    return ApiResponse.ok(body);
  }

  @PatchMapping("/{routeId}/checkpoints/{checkpointId}")
  public ApiResponse<Map<String, Object>> updateCheckpoint(@PathVariable String routeId, @PathVariable String checkpointId, @RequestBody Map<String, Object> patch) {
    permissionService.require(currentUser.get(), Permission.ROUTE_EDIT);
    ensureNoActiveTaskForRoute(routeId);
    Map<String, Object> route = dataStore.get(DataCategory.ROUTE, routeId);
    ensureRouteEditable(route);
    List<Map<String, Object>> checkpoints = checkpoints(route);
    Map<String, Object> checkpoint = checkpoints.stream()
      .filter(item -> checkpointId.equals(String.valueOf(item.get("id"))))
      .findFirst()
      .orElseThrow(() -> ApiException.notFound("检查点不存在"));
    checkpoint.putAll(patch);
    checkpoint.put("id", checkpointId);
    route.put("checkpoints", checkpoints);
    dataStore.upsert(DataCategory.ROUTE, route);
    return ApiResponse.ok(checkpoint);
  }

  @DeleteMapping("/{routeId}/checkpoints/{checkpointId}")
  public ApiResponse<Void> deleteCheckpoint(@PathVariable String routeId, @PathVariable String checkpointId) {
    permissionService.require(currentUser.get(), Permission.ROUTE_EDIT);
    ensureNoActiveTaskForRoute(routeId);
    Map<String, Object> route = dataStore.get(DataCategory.ROUTE, routeId);
    ensureRouteEditable(route);
    List<Map<String, Object>> checkpoints = checkpoints(route).stream()
      .filter(item -> !checkpointId.equals(String.valueOf(item.get("id"))))
      .sorted(Comparator.comparing(item -> Integer.parseInt(String.valueOf(item.getOrDefault("seq", "0")))))
      .toList();
    for (int i = 0; i < checkpoints.size(); i++) {
      checkpoints.get(i).put("seq", i + 1);
    }
    route.put("checkpoints", checkpoints);
    route.put("updatedAt", Instant.now().toString());
    dataStore.upsert(DataCategory.ROUTE, route);
    return ApiResponse.ok();
  }

  @SuppressWarnings("unchecked")
  private List<Map<String, Object>> checkpoints(Map<String, Object> route) {
    Object raw = route.get("checkpoints");
    if (raw instanceof List<?> list) {
      return new ArrayList<>((List<Map<String, Object>>) list);
    }
    return new ArrayList<>();
  }

  private Sort routeSummarySort(ListQuery query) {
    String property = switch (query.getSort() == null ? "" : query.getSort()) {
      case "id" -> "id";
      case "createdAt" -> "createdAt";
      case "name" -> "name";
      default -> "updatedAt";
    };
    Sort.Direction direction = "asc".equalsIgnoreCase(query.getDirection()) ? Sort.Direction.ASC : Sort.Direction.DESC;
    return Sort.by(direction, property).and(Sort.by(direction, "id"));
  }

  private Map<String, Object> routeSummary(RouteSummaryRow row, boolean published) {
    int targetCount = EntityPayloadCodec.readValue(row.checkpointsJson()) instanceof List<?> checkpoints
      ? checkpoints.size()
      : 0;
    Map<String, Object> summary = new LinkedHashMap<>();
    summary.put("id", row.id());
    summary.put("name", row.name());
    summary.put("status", row.status());
    summary.put("targetCount", targetCount);
    summary.put("configured", row.configured());
    summary.put("published", published);
    summary.put("createdAt", row.createdAt());
    summary.put("updatedAt", row.updatedAt());
    if (row.mapId() != null) summary.put("mapId", row.mapId());
    return summary;
  }

  private void validateMapAsset(Object rawMapId) {
    String mapId = text(rawMapId);
    if (mapId != null) mapAssetService.get(mapId);
  }

  private String text(Object value) {
    if (value == null || value.toString().isBlank() || "null".equals(value.toString())) return null;
    return value.toString();
  }

  private void ensureNoActiveTaskForRoute(String routeId) {
    boolean active = dataStore.list(DataCategory.TASK).stream()
      .anyMatch(task -> routeId.equals(text(task.get("routeId"))) && isActiveStatus(text(task.get("status"))));
    if (active) throw ApiException.conflict("路线正在执行，不能修改或归档");

    Set<String> revisionIds = new HashSet<>(routeRevisionRepository.findByRouteIdOrderByRevisionNoDesc(routeId).stream()
      .map(RouteRevisionEntity::getId).toList());
    if (!revisionIds.isEmpty() && taskExecutionRepository.findByRouteRevisionIdIn(revisionIds).stream()
        .anyMatch(execution -> TaskExecutionStatus.ACTIVE.contains(execution.getStatus()))) {
      throw ApiException.conflict("路线正在执行或等待机器人确认，不能修改或归档");
    }
  }

  private boolean isActiveStatus(String status) {
    return TaskExecutionStatus.ACTIVE.contains(status) || "DISPATCHED".equals(status);
  }

  private void ensureRouteEditable(Map<String, Object> route) {
    if ("ARCHIVED".equals(text(route.get("status")))) {
      throw ApiException.conflict("路线已归档，不能继续编辑");
    }
  }
}
