package com.inspection.platform.robot;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.sun.net.httpserver.HttpServer;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.time.Duration;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

class RobotHttpReadTests {
  @Test
  @Timeout(6)
  void boundsStalledBodyAndAllowsNextRead() throws Exception {
    var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
    var release = new CountDownLatch(1);
    var headersSent = new CountDownLatch(1);
    server.createContext("/live", exchange -> {
      try (exchange) {
        exchange.sendResponseHeaders(200, 2);
        exchange.getResponseBody().write('{');
        exchange.getResponseBody().flush();
        headersSent.countDown();
        try {
          release.await(4, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
          Thread.currentThread().interrupt();
        }
        exchange.getResponseBody().write('}');
      }
    });
    server.start();
    try {
      var request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + server.getAddress().getPort() + "/live"))
          .timeout(Duration.ofMillis(800)).GET().build();
      var client = HttpClient.newHttpClient();
      assertThrows(HttpTimeoutException.class, () -> RobotHttpRead.get(client, request, HttpResponse.BodyHandlers.ofString()));
      assertTrue(headersSent.await(0, TimeUnit.SECONDS));
      release.countDown();
      assertEquals("{}", RobotHttpRead.get(client, request, HttpResponse.BodyHandlers.ofString()).body());
    } finally {
      release.countDown();
      server.stop(0);
    }
  }
}
