package com.inspection.platform.robot;

import com.inspection.platform.common.ApiException;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/** Resolve once per request. In discovery mode never reuse an offline or static address. */
@Component
public class RobotEndpoint {
  private final ObjectProvider<RobotBridgeHeartbeatClient> clients;
  private final RobotBridgeIdMapper ids;
  private final String prefix;
  private final String staticUrl;

  public RobotEndpoint(ObjectProvider<RobotBridgeHeartbeatClient> clients, RobotBridgeIdMapper ids,
      @Value("${app.robot.discovery-prefix:}") String prefix,
      @Value("${app.robot.preview-url:}") String staticUrl) {
    this.clients = clients;
    this.ids = ids;
    this.prefix = prefix;
    this.staticUrl = staticUrl;
    if (!prefix.isBlank() && !prefix.matches("192[.]168[.](?:0|[1-9][0-9]?|1[0-9]{2}|2[0-4][0-9]|25[0-5])[.]"))
      throw new IllegalArgumentException("Invalid robot LAN prefix (expected 192.168.x.)");
  }

  public String url(String robotId) {
    if (prefix.isBlank()) return staticUrl;
    var client = clients.getIfAvailable();
    if (client == null) throw ApiException.serviceUnavailable("设备心跳服务未配置");
    String ip;
    try {
      ip = client.onlineAddress(ids.toBridgeId(robotId));
    } catch (BridgeRobotClientException e) {
      throw ApiException.serviceUnavailable("无法查询设备心跳");
    }
    if (!ip.startsWith(prefix) || !ip.substring(prefix.length()).matches("[1-9][0-9]?|1[0-9]{2}|2[0-4][0-9]|25[0-4]"))
      throw ApiException.serviceUnavailable("设备离线或心跳来源不在设备网段");
    return "http://" + ip + ":18086/preview.jpg";
  }
}
