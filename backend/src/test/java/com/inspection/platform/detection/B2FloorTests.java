package com.inspection.platform.detection;

import static org.junit.jupiter.api.Assertions.*;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;

class B2FloorTests {
  @Test void onlyWetCandidatesMatchFound() {
    var item = Map.of("pointCondition", Map.of("mode", "FOUND"));
    assertTrue(PointAlarmRules.matches(item, Map.of("state", "wet_candidate", "detected", true)));
    assertFalse(PointAlarmRules.matches(item, Map.of("state", "unknown", "detected", true)));
    assertFalse(PointAlarmRules.matches(item, Map.of("state", "dry", "detected", false)));
  }

  @Test @EnabledIfEnvironmentVariable(named="B2_SAMPLES", matches=".+")
  void verifyImagesThroughPlatformClient() throws Exception {
    var json = new ObjectMapper();
    boolean remote = Boolean.parseBoolean(System.getenv("B2_REMOTE_TEST"));
    var origin = remote ? "http://192.168.50.186:18093" : "http://127.0.0.1:18094";
    var client = new AlgorithmModelInference(json, origin,
        remote ? System.getenv("ALGORITHM_MODEL_LOCAL_ADDRESS") : "");
    var item = json.createObjectNode().put("type", "CUSTOM").put("itemId", "floor");
    assertTrue(PointAlarmRules.bind(item, json.createObjectNode().put("mode","FOUND"), "algorithm_floor"));
    Map<String,Object> config = Map.of("fastApiUrl", origin + "/v1/floor/read", "items", List.of(item));
    try {
      for (var entry : Map.of("dry","dry", "shifted","dry", "wet","wet_candidate", "glare","unknown").entrySet()) {
        byte[] photo = Files.readAllBytes(Path.of(System.getenv("B2_SAMPLES"), entry.getKey() + ".jpg"));
        var result = client.detect(config, List.of("floor"), photo, "image/jpeg").data();
        assertEquals(entry.getValue(), result.path("state").asText());
        assertTrue(result.path("simulation").asBoolean());
        assertTrue(result.path("annotated_jpeg_base64").asText().length() > 100);
        assertEquals(entry.getKey().equals("wet"), PointAlarmRules.matches(
            json.convertValue(item, Map.class), json.convertValue(result, Map.class)));
      }
    } finally { client.close(); }
  }
}
