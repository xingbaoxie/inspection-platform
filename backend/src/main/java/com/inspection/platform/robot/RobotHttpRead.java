package com.inspection.platform.robot;

import java.io.IOException;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

final class RobotHttpRead {
  private RobotHttpRead() {}

  // On JDK 17 request.timeout() alone does not bound a stalled response body.
  static <T> HttpResponse<T> get(HttpClient client, HttpRequest request, HttpResponse.BodyHandler<T> handler)
      throws IOException, InterruptedException {
    if (!"GET".equals(request.method())) throw new IllegalArgumentException("Expected GET");
    long timeout = request.timeout().orElseThrow().toMillis();
    var pending = client.sendAsync(request, handler);
    try {
      return pending.get(timeout, TimeUnit.MILLISECONDS);
    } catch (TimeoutException e) {
      pending.cancel(true);
      throw new HttpTimeoutException("Robot response timed out");
    } catch (InterruptedException e) {
      pending.cancel(true);
      throw e;
    } catch (ExecutionException e) {
      if (e.getCause() instanceof IOException io) throw io;
      throw new IOException("Robot read failed", e.getCause());
    }
  }
}
