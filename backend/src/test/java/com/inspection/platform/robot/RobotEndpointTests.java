package com.inspection.platform.robot;

import com.inspection.platform.common.ApiException;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class RobotEndpointTests {
  @Test
  @SuppressWarnings("unchecked")
  void followsAuthenticatedPeerAndNeverFallsBackToStaleAddress() {
    ObjectProvider<RobotBridgeHeartbeatClient> clients = mock(ObjectProvider.class);
    var bridge = mock(RobotBridgeHeartbeatClient.class);
    var ids = mock(RobotBridgeIdMapper.class);
    when(clients.getIfAvailable()).thenReturn(bridge);
    when(ids.toBridgeId("unit")).thenReturn("device");
    var endpoint = new RobotEndpoint(clients, ids, "192.168.50.", "http://stale");
    when(bridge.onlineAddress("device")).thenReturn("192.168.50.71", "192.168.50.72");
    assertEquals("http://192.168.50.71:18086/preview.jpg", endpoint.url("unit"));
    assertEquals("http://192.168.50.72:18086/preview.jpg", endpoint.url("unit"));
    for (String ip : new String[]{"", "127.0.0.1", "192.168.51.71", "192.168.50.255",
        "192.168.50.0", "192.168.50.3:80", "192.168.50.02", "192.168.50.1@other"}) {
      when(bridge.onlineAddress("device")).thenReturn(ip);
      assertThrows(ApiException.class, () -> endpoint.url("unit"));
    }
  }
}
