package com.inspection.platform.auth;

import com.inspection.platform.auth.AuthDtos.ChangePasswordRequest;
import com.inspection.platform.auth.AuthDtos.LoginRequest;
import com.inspection.platform.auth.AuthDtos.LoginResponse;
import com.inspection.platform.auth.AuthDtos.MeResponse;
import com.inspection.platform.auth.AuthDtos.ProfileRequest;
import com.inspection.platform.auth.AuthDtos.ReauthRequest;
import com.inspection.platform.auth.AuthDtos.RegisterRequest;
import com.inspection.platform.auth.AuthDtos.ResetPasswordRequest;
import com.inspection.platform.auth.AuthDtos.SendSmsRequest;
import com.inspection.platform.auth.AuthDtos.SendSmsResponse;
import com.inspection.platform.common.ApiResponse;
import com.inspection.platform.security.CurrentUser;
import com.inspection.platform.user.UserDto;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/auth")
public class AuthController {
  private final AuthService authService;
  private final UserAccessService userAccessService;
  private final CurrentUser currentUser;
  private final RefreshCookieSupport refreshCookieSupport;

  public AuthController(
      AuthService authService,
      UserAccessService userAccessService,
      CurrentUser currentUser,
      RefreshCookieSupport refreshCookieSupport) {
    this.authService = authService;
    this.userAccessService = userAccessService;
    this.currentUser = currentUser;
    this.refreshCookieSupport = refreshCookieSupport;
  }

  @PostMapping("/login")
  public ApiResponse<LoginResponse> login(
      @Valid @RequestBody LoginRequest request,
      HttpServletRequest httpRequest,
      HttpServletResponse httpResponse) {
    return ApiResponse.ok(authService.login(request, httpRequest, httpResponse));
  }

  @PostMapping("/sms/send")
  public ApiResponse<SendSmsResponse> sendSms(@Valid @RequestBody SendSmsRequest request) {
    return ApiResponse.ok(authService.sendSms(request));
  }

  @PostMapping("/register")
  public ApiResponse<UserDto> register(@RequestBody(required = false) RegisterRequest request) {
    throw com.inspection.platform.common.ApiException.forbidden("账号由管理员创建");
  }

  @PostMapping("/password/reset")
  public ApiResponse<Void> resetPassword(@Valid @RequestBody ResetPasswordRequest request) {
    authService.resetPassword(request);
    return ApiResponse.ok();
  }

  @PostMapping("/refresh")
  public ApiResponse<LoginResponse> refresh(
      HttpServletRequest request, HttpServletResponse response) {
    return ApiResponse.ok(authService.refresh(request, response));
  }

  @PostMapping("/reauth")
  public ApiResponse<LoginResponse> reauth(
      @Valid @RequestBody ReauthRequest request,
      HttpServletRequest httpRequest,
      HttpServletResponse httpResponse) {
    return ApiResponse.ok(
        authService.reauth(currentUser.get(), request.password(), httpRequest, httpResponse));
  }

  @PostMapping("/logout")
  public ApiResponse<Void> logout(HttpServletRequest request, HttpServletResponse response) {
    authService.logout(currentUser.get(), request, response);
    return ApiResponse.ok();
  }

  @GetMapping("/me")
  public ApiResponse<MeResponse> me() {
    return ApiResponse.ok(userAccessService.me(currentUser.get()));
  }

  @PatchMapping("/me")
  public ApiResponse<UserDto> updateMe(@RequestBody ProfileRequest request) {
    return ApiResponse.ok(authService.updateProfile(currentUser.get(), request));
  }

  @PutMapping("/password")
  public ApiResponse<Void> changePassword(
      @Valid @RequestBody ChangePasswordRequest request,
      HttpServletRequest httpRequest,
      HttpServletResponse httpResponse) {
    authService.changePassword(currentUser.get(), request);
    refreshCookieSupport.clear(httpResponse, refreshCookieSupport.secureRequest(httpRequest));
    return ApiResponse.ok();
  }
}
