package com.inspection.platform.security;

import java.io.IOException;
import java.util.Collection;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.stereotype.Component;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.WebSocketHandler;
import org.springframework.web.socket.WebSocketSession;
import org.springframework.web.socket.handler.WebSocketHandlerDecorator;

@Component
public class LiveUserSockets {
  private final Map<String, WebSocketSession> sessions = new ConcurrentHashMap<>();
  private final Map<String, String> users = new ConcurrentHashMap<>();

  public WebSocketHandler decorate(WebSocketHandler delegate) {
    return new WebSocketHandlerDecorator(delegate) {
      @Override public void afterConnectionEstablished(WebSocketSession session) throws Exception {
        sessions.put(session.getId(), session);
        super.afterConnectionEstablished(session);
      }
      @Override public void afterConnectionClosed(WebSocketSession session, CloseStatus status) throws Exception {
        sessions.remove(session.getId());
        users.remove(session.getId());
        super.afterConnectionClosed(session, status);
      }
    };
  }

  void attach(String session, String user) {
    if (session != null && sessions.containsKey(session)) users.put(session, user);
  }

  public void disconnect(Collection<String> userIds) {
    users.forEach((id, user) -> {
      if (!userIds.contains(user)) return;
      WebSocketSession session = sessions.get(id);
      try {
        if (session != null && session.isOpen()) session.close(CloseStatus.POLICY_VIOLATION);
      } catch (IOException ex) {
        org.slf4j.LoggerFactory.getLogger(LiveUserSockets.class).warn("Unable to close revoked WebSocket {}", id, ex);
      }
    });
  }
}
