package com.inspection.platform.detection;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.inspection.platform.common.ApiException;
import jakarta.annotation.PreDestroy;
import java.io.IOException;
import java.net.InetAddress;
import java.net.UnknownHostException;
import java.net.URI;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import org.apache.hc.client5.http.config.RequestConfig;
import org.apache.hc.client5.http.impl.classic.CloseableHttpClient;
import org.apache.hc.client5.http.impl.classic.HttpClients;
import org.apache.hc.client5.http.impl.routing.DefaultRoutePlanner;
import org.apache.hc.core5.http.HttpHost;
import org.apache.hc.core5.http.protocol.HttpContext;
import org.apache.hc.core5.util.Timeout;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.http.client.HttpComponentsClientHttpRequestFactory;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Service;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.multipart.MultipartFile;

@Service
public class AlgorithmModelInference {
  private static final int MAX_IMAGE = 10 * 1024 * 1024;
  private static final int MAX_RESULT = 20 * 1024 * 1024;
  private static final Set<String> IMAGE_TYPES = Set.of("image/jpeg", "image/png", "image/webp", "image/bmp");
  private final RestClient client;
  private final CloseableHttpClient transport;
  private final ObjectMapper json;
  private final Set<String> allowedOrigins;

  public AlgorithmModelInference(ObjectMapper json, @Value(
      "${app.algorithm-models.allowed-origins:${ALGORITHM_MODEL_ALLOWED_ORIGINS:http://192.168.50.186:18093}}") String origins,
      @Value("${ALGORITHM_MODEL_LOCAL_ADDRESS:}") String localAddress) throws UnknownHostException {
    this.json = json;
    this.allowedOrigins = new HashSet<>(Arrays.asList(origins.toLowerCase(Locale.ROOT).split("\\s*,\\s*")));
    InetAddress source = localAddress.isBlank() ? null : InetAddress.getByName(localAddress);
    var routes = new DefaultRoutePlanner(null) {
      @Override
      protected InetAddress determineLocalAddress(HttpHost target, HttpContext context) {
        return "192.168.50.186".equals(target.getHostName()) && target.getPort() == 18093 ? source : null;
      }
    };
    transport = HttpClients.custom().setRoutePlanner(routes)
        .disableRedirectHandling().disableAutomaticRetries().disableCookieManagement()
        .setDefaultRequestConfig(RequestConfig.custom().setResponseTimeout(Timeout.ofSeconds(60)).build())
        .build();
    var factory = new HttpComponentsClientHttpRequestFactory(transport);
    factory.setConnectTimeout(5000);
    client = RestClient.builder().requestFactory(factory).build();
  }

  @PreDestroy
  void close() throws IOException {
    transport.close();
  }

  public record Health(boolean reachable, String message, String checkedAt) {}

  private URI endpoint(String url) {
    URI endpoint = URI.create(url);
    String origin = (endpoint.getScheme() + "://" + endpoint.getRawAuthority()).toLowerCase(Locale.ROOT);
    if (!allowedOrigins.contains(origin) || endpoint.getHost() == null || endpoint.getUserInfo() != null) {
      throw ApiException.badRequest("模型服务地址未配置为允许从平台调用");
    }
    return endpoint;
  }

  // FastAPI answers HEAD with 405 and Allow: POST on inference routes. Never upload a photo on a probe.
  public Health check(String url) {
    String now = java.time.Instant.now().toString();
    try {
      var head = new org.apache.hc.client5.http.classic.methods.HttpHead(endpoint(url));
      head.setConfig(RequestConfig.custom().setConnectionRequestTimeout(Timeout.ofSeconds(2))
          .setResponseTimeout(Timeout.ofSeconds(3)).build());
      return transport.execute(head, response -> {
        int code = response.getCode();
        boolean post = Arrays.stream(response.getHeaders("Allow"))
            .flatMap(header -> Arrays.stream(header.getValue().split(",")))
            .anyMatch(method -> "POST".equalsIgnoreCase(method.trim()));
        boolean ok = code == 405 && post || code >= 200 && code < 300;
        return new Health(ok, ok ? "接口可达" : "HTTP " + code, now);
      });
    } catch (ApiException e) {
      return new Health(false, e.getMessage(), now);
    } catch (IOException | IllegalArgumentException e) {
      return new Health(false, "模型接口不可达，请检查地址及网络", now);
    }
  }

  public record ItemResult(String name, boolean thresholdMatched, String message) {}
  public record Result(JsonNode data, List<ItemResult> checks) {}

  public Result detect(Map<String, Object> model, List<String> itemIds, MultipartFile image) throws IOException {
    if (image.isEmpty() || image.getContentType() == null || !IMAGE_TYPES.contains(image.getContentType())) {
      throw ApiException.badRequest("请选择 JPG、PNG、WEBP 或 BMP 图片");
    }
    if (image.getSize() > MAX_IMAGE) {
      throw new ApiException(HttpStatus.PAYLOAD_TOO_LARGE, 413, "图片不能超过 10 MiB");
    }
    return detect(model, itemIds, image.getBytes(), image.getContentType());
  }

  Result detect(Map<String, Object> model, List<String> itemIds, byte[] bytes, String contentType) throws IOException {
    if (bytes.length == 0 || bytes.length > MAX_IMAGE || !IMAGE_TYPES.contains(contentType)) {
      throw ApiException.badRequest("巡检照片大小或格式不支持");
    }
    JsonNode configuration = json.valueToTree(model);
    configuration.path("items").forEach(item -> ((com.fasterxml.jackson.databind.node.ObjectNode) item).remove(PointAlarmRules.FIELDS));
    Set<String> selected = new HashSet<>(itemIds);
    List<JsonNode> items = java.util.stream.StreamSupport.stream(configuration.path("items").spliterator(), false)
        .filter(item -> item.path("enabled").asBoolean(true) && selected.contains(item.path("itemId").asText()))
        .toList();
    if (items.isEmpty() || items.size() != selected.size()) {
      throw ApiException.badRequest("请选择该模型已启用的检测项");
    }
    URI endpoint = endpoint(configuration.path("fastApiUrl").asText());
    boolean gauge = "/v1/gauge/read".equals(endpoint.getPath());
    if (gauge && items.stream().anyMatch(item -> !Set.of("METER", "METER_READING").contains(item.path("type").asText()))) {
      throw ApiException.badRequest("仪表识别接口仅支持表计检测项");
    }
    var form = new LinkedMultiValueMap<String, Object>();
    String suffix = contentType.substring("image/".length());
    HttpHeaders imageHeaders = new HttpHeaders();
    imageHeaders.setContentDispositionFormData("image", "inspection." + suffix);
    imageHeaders.setContentType(MediaType.parseMediaType(contentType));
    form.add("image", new HttpEntity<>(new ByteArrayResource(bytes), imageHeaders));
    if (gauge) {
      // Gauge API requires this field. Ignore its alarm flag and compare raw readings locally.
      form.add("threshold", "120.0");
      form.add("annotate", "true");
    } else {
      HttpHeaders jsonHeaders = new HttpHeaders();
      jsonHeaders.setContentType(MediaType.APPLICATION_JSON);
      form.add("detections", new HttpEntity<>(json.writeValueAsString(items), jsonHeaders));
    }
    JsonNode data;
    try {
      data = client.post().uri(endpoint).contentType(MediaType.MULTIPART_FORM_DATA)
          .body(form).exchange((request, response) -> {
            byte[] body = response.getBody().readNBytes(MAX_RESULT + 1);
            if (body.length > MAX_RESULT) throw upstreamError("模型返回结果超过大小限制");
            JsonNode result = json.readTree(body);
            if (!response.getStatusCode().is2xxSuccessful()) {
              String detail = result == null ? "" : result.path("detail").asText("");
              int status = response.getStatusCode().value();
              if (status == 400 || status == 413 || status == 422) {
                throw ApiException.badRequest(detail.isBlank() ? "模型未能处理图片，请检查图片和检测配置" : detail);
              }
              throw upstreamError("模型服务返回 HTTP " + status);
            }
            if (result == null || (!result.isObject() && !result.isArray())) {
              throw upstreamError("模型接口未返回有效 JSON");
            }
            return result;
          });
    } catch (RestClientException ex) {
      throw upstreamError("连接模型服务失败或返回数据无法解析");
    }
    if (gauge && !data.path("reading").isNumber()) throw upstreamError("仪表接口未返回有效读数");
    return new Result(data, List.of());
  }

  private static ApiException upstreamError(String message) {
    return new ApiException(HttpStatus.BAD_GATEWAY, 502, message);
  }
}
