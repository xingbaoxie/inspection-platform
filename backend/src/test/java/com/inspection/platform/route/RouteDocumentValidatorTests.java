package com.inspection.platform.route;

import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import org.junit.jupiter.api.Test;

class RouteDocumentValidatorTests {
  private final ObjectMapper objectMapper = new ObjectMapper();
  private final RouteDocumentValidator validator = new RouteDocumentValidator();

  @Test
  void acceptsSharedValidV3Fixtures() throws Exception {
    for (String fixture : new String[] {"minimal-v3.json", "extensions-v3.json", "keepout-v3.json"}) {
      assertTrue(validator.validate(read("valid", fixture)).isEmpty(), fixture + " 应通过校验");
    }
  }

  @Test
  void reportsExpectedIssueForSharedInvalidFixtures() throws Exception {
    Map<String, String> expectedCodes = Map.of(
      "invalid-map-sha.json", "INVALID_MAP_SHA256",
      "invalid-location.json", "INVALID_LOCATION",
      "duplicate-target-id.json", "DUPLICATE_TARGET_ID",
      "unknown-target-reference.json", "UNKNOWN_TARGET_REFERENCE",
      "multiple-routes.json", "MULTIPLE_ROUTES",
      "non-empty-schedules.json", "NON_EMPTY_SCHEDULES",
      "self-intersecting-polygon.json", "SELF_INTERSECTING_POLYGON",
      "zero-area-polygon.json", "ZERO_AREA_POLYGON",
      "invalid-mask-padding.json", "INVALID_MASK_PADDING"
    );
    for (Map.Entry<String, String> expectation : expectedCodes.entrySet()) {
      var issues = validator.validate(read("invalid", expectation.getKey()));
      assertTrue(issues.stream().anyMatch(issue -> expectation.getValue().equals(issue.code())), expectation.getKey() + " 应报告 " + expectation.getValue());
    }
  }

  @Test
  void guidePointsMustFollowAdjacentLegsWithoutInspectionActions() throws Exception {
    var doc = read("valid", "minimal-v3.json");
    var route = (com.fasterxml.jackson.databind.node.ObjectNode) doc.at("/routes/0");
    var guides = route.putArray("guide_points");
    var guide = guides.addObject().put("id", "g1").put("name", "return")
      .put("auto_yaw", true).put("from_id", "target_001").put("to_id", "start_pose");
    guide.putObject("pose").put("x", 2).put("y", 1).put("yaw", Math.PI);
    assertTrue(validator.validate(doc).stream().anyMatch(i -> "INVALID_GUIDE_LEG".equals(i.code())));
    route.put("return_to_start", true);
    assertTrue(validator.validate(doc).isEmpty());
    assertTrue(!RouteDocumentValidator.usesFixedPath(doc));
    guide.put("travel_mode", "fixed");
    assertTrue(RouteDocumentValidator.usesFixedPath(doc) && validator.validate(doc).isEmpty());
    guide.put("travel_mode", "unknown");
    assertTrue(validator.validate(doc).stream().anyMatch(i -> "INVALID_TRAVEL_MODE".equals(i.code())));
    guide.remove("travel_mode");
    route.put("return_travel_mode", "fixed");
    assertTrue(RouteDocumentValidator.usesFixedPath(doc) && validator.validate(doc).isEmpty());
    guide.put("capture_photo", true);
    assertTrue(validator.validate(doc).stream().anyMatch(i -> "INVALID_GUIDE".equals(i.code())));
    guide.remove("capture_photo");
    guides.add(guide.deepCopy());
    assertTrue(validator.validate(doc).stream().anyMatch(i -> "INVALID_GUIDE_ID".equals(i.code())));
    guides.add(guide.deepCopy().put("id", "g2").put("from_id", "start_pose").put("to_id", "target_001"));
    assertTrue(validator.validate(doc).stream().anyMatch(i -> "INVALID_GUIDE_LEG".equals(i.code())));
  }

  private JsonNode read(String group, String fixture) throws Exception {
    Path path = Path.of("..", "scripts", "test", "fixtures", "route-v3", group, fixture);
    return objectMapper.readTree(Files.readString(path));
  }
}
