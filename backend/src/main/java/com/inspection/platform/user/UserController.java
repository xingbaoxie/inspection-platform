package com.inspection.platform.user;

import com.inspection.platform.auth.AuthDtos.PreferencesRequest;
import com.inspection.platform.auth.AuthDtos.ProfileRequest;
import com.inspection.platform.auth.AuthService;
import com.inspection.platform.rbac.RbacService;
import com.inspection.platform.common.ApiResponse;
import com.inspection.platform.security.CurrentUser;
import jakarta.validation.Valid;
import java.util.List;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/users")
public class UserController {
  private final UserAdminService users;
  private final RbacService rbac;
  private final PermissionService permissionService;
  private final CurrentUser currentUser;
  private final AuthService authService;

  public UserController(
      UserAdminService users, RbacService rbac,
      PermissionService permissionService,
      CurrentUser currentUser,
      AuthService authService) {
    this.users = users;
    this.rbac = rbac;
    this.permissionService = permissionService;
    this.currentUser = currentUser;
    this.authService = authService;
  }

  @GetMapping
  public ApiResponse<List<UserAdminService.UserAccount>> list() {
    permissionService.requireAdmin(currentUser.get());
    return ApiResponse.ok(users.list());
  }

  @PostMapping
  public ApiResponse<UserAdminService.UserAccount> createUserAccount(@RequestBody UserAdminService.CreateUser body) {
    return ApiResponse.ok(users.create(currentUser.get(), body));
  }

  @PatchMapping("/{id}")
  public ApiResponse<UserAdminService.UserAccount> update(@PathVariable String id, @RequestBody UserAdminService.EditUser body) {
    return ApiResponse.ok(users.update(currentUser.get(), id, body));
  }

  @PutMapping("/{id}/roles")
  public ApiResponse<UserAdminService.UserAccount> roles(@PathVariable String id, @RequestBody UserAdminService.Roles body) {
    return ApiResponse.ok(users.setRoles(currentUser.get(), id, body.roleIds()));
  }

  @PatchMapping("/{id}/enabled")
  public ApiResponse<UserDto> enabled(@PathVariable String id, @RequestBody UserAdminService.Enabled body) {
    return ApiResponse.ok(users.setEnabled(currentUser.get(), id, body.enabled()));
  }

  @PostMapping("/{id}/password-reset")
  public ApiResponse<Void> resetUserPassword(@PathVariable String id, @RequestBody UserAdminService.Password body) {
    users.resetPassword(currentUser.get(), id, body.password());
    return ApiResponse.ok();
  }

  @GetMapping("/{id}/access")
  public ApiResponse<RbacService.Access> access(@PathVariable String id) {
    permissionService.requireAdmin(currentUser.get());
    return ApiResponse.ok(rbac.access(users.find(id)));
  }

  @PatchMapping("/me")
  public ApiResponse<UserDto> updateMe(@RequestBody ProfileRequest request) {
    return ApiResponse.ok(authService.updateProfile(currentUser.get(), request));
  }

  @GetMapping("/me/activities")
  public ApiResponse<List<UserActivityDto>> activities() {
    return ApiResponse.ok(authService.activities(currentUser.get().getId()));
  }

  @GetMapping("/me/preferences")
  public ApiResponse<UserPreferencesDto> preferences() {
    return ApiResponse.ok(authService.preferences(currentUser.get().getId()));
  }

  @PutMapping("/me/preferences")
  public ApiResponse<UserPreferencesDto> savePreferences(@RequestBody PreferencesRequest request) {
    return ApiResponse.ok(authService.savePreferences(currentUser.get().getId(), request.toDto()));
  }
}
