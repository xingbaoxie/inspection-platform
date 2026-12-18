package com.inspection.platform.robot;

import com.inspection.platform.security.CurrentUser;
import com.inspection.platform.user.Permission;
import com.inspection.platform.user.PermissionService;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.inspection.platform.common.ApiResponse;
import org.springframework.web.bind.annotation.RequestParam;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.concurrent.atomic.AtomicInteger;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.CacheControl;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;

@RestController
public class RobotPreviewController {
  private static final Logger log = LoggerFactory.getLogger(RobotPreviewController.class);
  private final AtomicInteger liveFailures = new AtomicInteger();
  private final ObjectMapper mapper;
  private final HttpClient client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(2)).build();
  private final PermissionService permissions;
  private final CurrentUser user;
  private final String robotId;
  private final RobotEndpoint endpoint;

  public RobotPreviewController(@Value("${app.robot.preview-robot-id:}") String robotId,
                                RobotEndpoint endpoint, PermissionService permissions, CurrentUser user, ObjectMapper mapper) {
    this.mapper = mapper;
    this.permissions = permissions;
    this.user = user;
    this.robotId = robotId;
    this.endpoint = endpoint;
  }

  @GetMapping("/api/v1/robots/{id}/live")
  public ResponseEntity<ApiResponse<JsonNode>> live(@PathVariable String id,
      @RequestParam(defaultValue = "") String known) {
    permissions.require(user.get(), Permission.ROBOT_MANAGE);
    if (!id.equals(robotId)) return ResponseEntity.notFound().build();
    String snapshotUrl = endpoint.url(id);
    if (snapshotUrl.isBlank()) return ResponseEntity.notFound().build();
    if (!known.isEmpty() && !known.matches("[a-f0-9]{64}")) return ResponseEntity.badRequest().build();
    URI url = URI.create(snapshotUrl).resolve("live?known=" + known);
    var request = HttpRequest.newBuilder(url).timeout(Duration.ofSeconds(3)).GET().build();
    long started = System.nanoTime();
    try {
      var response = RobotHttpRead.get(client, request, HttpResponse.BodyHandlers.ofByteArray());
      if (response.statusCode() == 200) {
        JsonNode data = mapper.readTree(response.body());
        long elapsed = (System.nanoTime() - started) / 1_000_000;
        int failures = liveFailures.getAndSet(0);
        if (failures > 0 || elapsed >= 1000)
          log.info("robot_live_ok robot={} elapsed_ms={} previous_failures={}", id, elapsed, failures);
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(ApiResponse.ok(data));
      }
      logLiveFailure(started, "HTTP " + response.statusCode());
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
      logLiveFailure(started, "interrupted");
    } catch (java.io.IOException e) {
      logLiveFailure(started, e.getClass().getSimpleName());
    }
    return ResponseEntity.status(503).build();
  }

  private void logLiveFailure(long started, String reason) {
    int count = liveFailures.incrementAndGet();
    if (count == 1 || count % 10 == 0)
      log.warn("robot_live_failed robot={} elapsed_ms={} failures={} reason={}", robotId,
          (System.nanoTime() - started) / 1_000_000, count, reason);
  }

  @GetMapping("/api/v1/robots/{id}/preview")
  public ResponseEntity<byte[]> preview(@PathVariable String id) {
    permissions.require(user.get(), Permission.ROBOT_MANAGE);
    if (!id.equals(robotId)) return ResponseEntity.notFound().build();
    String snapshotUrl = endpoint.url(id);
    if (snapshotUrl.isBlank()) return ResponseEntity.notFound().build();
    var request = HttpRequest.newBuilder(URI.create(snapshotUrl)).timeout(Duration.ofSeconds(3)).GET().build();
    try {
      var response = RobotHttpRead.get(client, request, HttpResponse.BodyHandlers.ofByteArray());
      if (response.statusCode() == 200 && response.headers().firstValue("Content-Type").orElse("").equals("image/jpeg")) {
        return ResponseEntity.ok().contentType(MediaType.IMAGE_JPEG).cacheControl(CacheControl.noStore())
            .header("X-Source-Stamp-Ns", response.headers().firstValue("X-Source-Stamp-Ns").orElse(""))
            .body(response.body());
      }
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
    } catch (java.io.IOException e) {
      // The observer can be offline while the management platform is available.
    }
    return ResponseEntity.status(503).cacheControl(CacheControl.noStore()).build();
  }
}
