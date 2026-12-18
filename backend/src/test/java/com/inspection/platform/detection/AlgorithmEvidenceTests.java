package com.inspection.platform.detection;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.inspection.platform.config.ModelFileWebConfig;
import com.inspection.platform.model.LocateAnythingGateway;
import com.inspection.platform.model.ModelProperties;
import com.sun.net.httpserver.HttpServer;
import java.net.InetSocketAddress;
import java.nio.file.Files;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.mock.web.MockMultipartFile;

class AlgorithmEvidenceTests {
  @Test
  void checksPostOnlyEndpointWithoutInferenceAndRefusesRedirects() throws Exception {
    var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
    server.createContext("/read", exchange -> {
      exchange.getResponseHeaders().set("Allow", "POST");
      exchange.sendResponseHeaders(exchange.getRequestMethod().equals("HEAD") ? 405 : 500, -1);
      exchange.close();
    });
    server.createContext("/redirect", exchange -> {
      exchange.getResponseHeaders().set("Location", "/read");
      exchange.sendResponseHeaders(302, -1);
      exchange.close();
    });
    server.start();
    String origin = "http://127.0.0.1:" + server.getAddress().getPort();
    var service = new AlgorithmModelInference(new ObjectMapper(), origin, "");
    try {
      assertThat(service.check(origin + "/read").reachable()).isTrue();
      assertThat(service.check(origin + "/redirect").reachable()).isFalse();
      assertThat(service.check(origin + "/missing").reachable()).isFalse();
      assertThat(service.check(origin.replace("127.0.0.1", "localhost") + "/read").reachable()).isFalse();
    } finally {
      service.close();
      server.stop(0);
    }
  }

  @Test
  void archivesBothImagesAndUnmodifiedFieldsWithoutRaisingTaskAlarms() throws Exception {
    var repo = mock(DetectionRunRepository.class);
    var alarms = mock(DetectionAlarmService.class);
    var json = new ObjectMapper();
    var service = new DetectionRunService(repo, mock(RobotInspectionImageService.class),
        mock(LocateAnythingGateway.class), json, new ModelProperties(), alarms);
    var model = Map.<String, Object>of("id", "algorithm_lamp", "items", List.of(
        Map.of("itemId", "lamp", "type", "SWITCH_STATE", "name", "指示灯")));
    byte[] original = {-1, -40, 1, -1, -39};
    byte[] annotated = {-1, -40, 2, -1, -39};
    var data = json.createObjectNode().put("state", "off").put("trace", "test")
        .put("annotated_jpeg_base64", java.util.Base64.getEncoder().encodeToString(annotated));
    service.archiveTest(model, List.of("lamp"), new MockMultipartFile("image", "sample.jpg", "image/jpeg", original),
        data, "tester");
    verifyNoInteractions(alarms);
    var saved = ArgumentCaptor.forClass(DetectionRunEntity.class);
    verify(repo).saveAndFlush(saved.capture());
    var run = saved.getValue();
    var input = ModelFileWebConfig.MODEL_FILE_ROOT.resolve(run.getInputStorageKey());
    var output = ModelFileWebConfig.MODEL_FILE_ROOT.resolve(run.getResultStorageKey());
    try {
      assertThat(Files.readAllBytes(input)).isEqualTo(original);
      assertThat(Files.readAllBytes(output)).isEqualTo(annotated);
      assertThat(run.getRawResultJson()).contains("off", "trace").doesNotContain("base64");
      String base = "http://localhost:18083/model-files/";
      var view = service.view(run, base);
      assertThat(view).containsEntry("inputImageUrl", base + run.getInputStorageKey())
          .containsEntry("resultImageUrl", base + run.getResultStorageKey());
    } finally {
      Files.deleteIfExists(input);
      Files.deleteIfExists(output);
    }
  }
}
