package com.inspection.platform.auth;

import com.inspection.platform.user.UserDto;
import com.inspection.platform.user.UserPreferencesDto;
import com.inspection.platform.user.PermissionService.Role;
import com.inspection.platform.rbac.RbacService.Menu;
import jakarta.validation.constraints.NotBlank;
import java.util.List;
import java.util.Map;

public final class AuthDtos {
  private AuthDtos() {}

  public record LoginRequest(
      @NotBlank(message = "请输入用户名") String username,
      @NotBlank(message = "请输入密码") String password,
      boolean remember) {}

  public record RegisterRequest(
      @NotBlank(message = "请输入用户名") String username,
      @NotBlank(message = "请输入密码") String password,
      @NotBlank(message = "请再次输入密码") String confirmPassword,
      @NotBlank(message = "请填写姓名") String displayName,
      String phone,
      String smsCode,
      boolean agreed) {}

  public record SendSmsRequest(@NotBlank(message = "请输入手机号") String phone, String purpose) {}

  public record SendSmsResponse(
      String phone,
      long resendIntervalSeconds,
      long expiresInSeconds,
      String debugCode,
      String message) {}

  public record MeResponse(
      UserDto user,
      List<Role> roles,
      List<String> permissions,
      List<Menu> menus,
      Map<String, Object> scopes,
      Map<String, Object> features) {}

  public record LoginResponse(
      String token,
      UserDto user,
      List<Role> roles,
      List<String> permissions,
      List<Menu> menus,
      Map<String, Object> scopes,
      Map<String, Object> features,
      Long expiresAt) {}

  public record ReauthRequest(@NotBlank(message = "请输入密码") String password) {}

  public record ProfileRequest(String displayName, String phone, String bio, String avatarUrl) {}

  public record ChangePasswordRequest(
      @NotBlank(message = "请输入原密码") String oldPassword,
      @NotBlank(message = "请输入新密码") String newPassword,
      @NotBlank(message = "请再次输入新密码") String confirmPassword) {}

  public record ResetPasswordRequest(
      @NotBlank(message = "请输入手机号") String phone,
      @NotBlank(message = "请输入短信验证码") String smsCode,
      @NotBlank(message = "请输入新密码") String newPassword,
      @NotBlank(message = "请再次输入新密码") String confirmPassword) {}

  public record PreferencesRequest(
      boolean notifyAlarm,
      boolean notifyTask,
      boolean notifySystem,
      boolean sidebarCollapsed) {
    public UserPreferencesDto toDto() {
      return new UserPreferencesDto(
          notifyAlarm, notifyTask, notifySystem, sidebarCollapsed);
    }
  }
}
