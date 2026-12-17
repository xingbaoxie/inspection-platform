package com.inspection.platform.security;

import com.inspection.platform.user.UserRepository;
import java.security.Principal;
import java.util.Map;
import org.springframework.messaging.Message;
import org.springframework.messaging.MessageChannel;
import org.springframework.messaging.simp.stomp.StompCommand;
import org.springframework.messaging.simp.stomp.StompHeaderAccessor;
import org.springframework.messaging.support.ChannelInterceptor;
import org.springframework.messaging.support.MessageHeaderAccessor;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.stereotype.Component;

@Component
public class WebSocketAuthorizationInterceptor implements ChannelInterceptor {
  private static final String USER_NOTIFICATION_PREFIX = "/topic/notifications/";

  private final TokenService tokenService;
  private final LiveUserSockets sockets;
  private final com.inspection.platform.user.PermissionService permissions;
  private final UserRepository userRepository;

  public WebSocketAuthorizationInterceptor(TokenService tokenService, UserRepository userRepository,
      LiveUserSockets sockets, com.inspection.platform.user.PermissionService permissions) {
    this.sockets = sockets;
    this.permissions = permissions;
    this.tokenService = tokenService;
    this.userRepository = userRepository;
  }

  @Override
  public Message<?> preSend(Message<?> message, MessageChannel channel) {
    StompHeaderAccessor accessor = MessageHeaderAccessor.getAccessor(message, StompHeaderAccessor.class);
    if (accessor == null) {
      return message;
    }
    if (StompCommand.CONNECT.equals(accessor.getCommand())) {
      authenticate(accessor);
    } else if (StompCommand.SUBSCRIBE.equals(accessor.getCommand())) {
      authorizeSubscription(accessor);
    } else if (StompCommand.SEND.equals(accessor.getCommand())) {
      throw new AccessDeniedException("此连接仅用于订阅服务端消息");
    }
    return message;
  }

  private void authenticate(StompHeaderAccessor accessor) {
    String authorization = accessor.getFirstNativeHeader("Authorization");
    if (authorization == null || !authorization.startsWith("Bearer ")) {
      throw new AccessDeniedException("WebSocket 连接缺少认证凭证");
    }
    String token = authorization.substring("Bearer ".length());
    Map<String, Object> claims = tokenService.claims(token);
    String userId = String.valueOf(claims.get("sub"));
    var user = userRepository.findById(userId)
      .orElseThrow(() -> new AccessDeniedException("WebSocket 用户不存在或已禁用"));
    try {
      tokenService.validateUserToken(user, claims);
    } catch (RuntimeException ex) {
      throw new AccessDeniedException(ex.getMessage() == null ? "WebSocket 认证失败" : ex.getMessage());
    }
    AuthenticatedUser principal = new AuthenticatedUser(user, tokenService.authTime(token));
    sockets.attach(accessor.getSessionId(), userId);
    accessor.setUser(new UsernamePasswordAuthenticationToken(
      principal,
      token,
      principal.getAuthorities()
    ));
  }

  private void authorizeSubscription(StompHeaderAccessor accessor) {
    Principal user = accessor.getUser();
    if (!(user instanceof UsernamePasswordAuthenticationToken authentication)
        || !(authentication.getPrincipal() instanceof AuthenticatedUser principal)) {
      throw new AccessDeniedException("WebSocket 订阅未认证");
    }
    var fresh = userRepository.findById(principal.user().getId())
        .orElseThrow(() -> new AccessDeniedException("WebSocket 用户不存在"));
    String token = String.valueOf(authentication.getCredentials());
    try {
      tokenService.validateUserToken(fresh, tokenService.claims(token));
    } catch (RuntimeException ex) {
      throw new AccessDeniedException("WebSocket 会话失效");
    }
    String destination = accessor.getDestination();
    if (destination != null && destination.startsWith(USER_NOTIFICATION_PREFIX)) {
      String requestedUserId = destination.substring(USER_NOTIFICATION_PREFIX.length());
      if (!principal.user().getId().equals(requestedUserId)) {
        throw new AccessDeniedException("不能订阅其他用户的通知");
      }
      return;
    }
    if ("/topic/notifications".equals(destination)) return;
    if (destination == null) throw new AccessDeniedException("缺少订阅主题");
    var required = switch (destination.split("/", -1).length > 2 ? destination.split("/", -1)[2] : "") {
      case "agent-cases", "agents" -> com.inspection.platform.user.Permission.AGENT_VIEW;
      case "map-assets", "scene-assets", "robots", "tasks", "task-events", "alarms" -> com.inspection.platform.user.Permission.TASK_VIEW;
      default -> null;
    };
    if (!destination.startsWith("/topic/") || required == null || !permissions.has(fresh, required)) {
      throw new AccessDeniedException("无权订阅该主题");
    }
  }
}
