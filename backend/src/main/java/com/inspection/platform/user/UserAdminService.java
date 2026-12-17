package com.inspection.platform.user;

import com.inspection.platform.auth.AuthService;
import com.inspection.platform.auth.RefreshTokenService;
import com.inspection.platform.common.ApiException;
import com.inspection.platform.common.Ids;
import com.inspection.platform.rbac.RbacService;
import com.inspection.platform.user.PermissionService.Role;
import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class UserAdminService {
  public record UserAccount(UserDto user, List<Role> roles) {}
  public record CreateUser(String username, String displayName, String phone, String password, List<String> roleIds) {}
  public record EditUser(String displayName, String phone) {}
  public record Roles(List<String> roleIds) {}
  public record Password(String password) {}
  public record Enabled(Boolean enabled) {}

  private final UserRepository users;
  private final UserPreferenceRepository preferences;
  private final PermissionService permissions;
  private final RbacService rbac;
  private final PasswordEncoder encoder;
  private final RefreshTokenService refresh;

  public UserAdminService(UserRepository users, UserPreferenceRepository preferences, PermissionService permissions,
                          RbacService rbac, PasswordEncoder encoder, RefreshTokenService refresh) {
    this.users = users;
    this.preferences = preferences;
    this.permissions = permissions;
    this.rbac = rbac;
    this.encoder = encoder;
    this.refresh = refresh;
  }

  public List<UserAccount> list() {
    return users.findAll().stream().sorted(Comparator.comparing(UserEntity::getCreatedAt)).map(this::view).toList();
  }

  public UserEntity find(String id) {
    return users.findById(id).orElseThrow(() -> ApiException.notFound("用户不存在"));
  }

  @Transactional
  public UserAccount create(UserEntity actor, CreateUser body) {
    rbac.lockForWrite(actor);
    UserAccount account = createAccount(body);
    rbac.audit(actor, "USER_CREATE", account.user().id(), null, account);
    return account;
  }

  @Transactional
  public void bootstrap(CreateUser body) {
    rbac.lock();
    if (users.count() == 0) createAccount(body);
  }

  private UserAccount createAccount(CreateUser body) {
    String username = RbacService.required(body.username(), 20, "用户名");
    AuthService.validateUsername(username);
    AuthService.validatePassword(body.password());
    if (users.existsByUsername(username)) throw ApiException.conflict("用户名已存在");
    UserEntity user = new UserEntity();
    user.setId(Ids.next("user"));
    user.setUsername(username);
    user.setDisplayName(RbacService.required(body.displayName(), 100, "姓名"));
    user.setPhone(RbacService.optional(body.phone(), 32, "手机号"));
    user.setPasswordHash(encoder.encode(body.password()));
    user.setRole(UserRole.VIEWER);
    user.setCreatedAt(Instant.now().toString());
    user.setEnabled(true);
    users.saveAndFlush(user);
    UserPreferenceEntity pref = new UserPreferenceEntity();
    pref.setUserId(user.getId());
    preferences.save(pref);
    rbac.replaceUserRoles(user.getId(), body.roleIds());
    syncLegacyRole(user);
    return view(user);
  }

  @Transactional
  public UserAccount update(UserEntity actor, String id, EditUser body) {
    rbac.lockForWrite(actor);
    UserEntity user = find(id);
    var before = UserDto.from(user);
    if (body.displayName() != null) user.setDisplayName(RbacService.required(body.displayName(), 100, "姓名"));
    if (body.phone() != null) user.setPhone(RbacService.optional(body.phone(), 32, "手机号"));
    touch(user);
    var after = view(user);
    rbac.audit(actor, "USER_UPDATE", id, before, after.user());
    return after;
  }

  @Transactional
  public UserAccount setRoles(UserEntity actor, String id, List<String> roles) {
    rbac.lockForWrite(actor);
    UserEntity user = find(id);
    var before = permissions.rolesFor(id);
    if (roles == null) throw ApiException.badRequest("请提供角色列表");
    if (before.stream().anyMatch(role -> "ADMIN".equals(role.id())) && !roles.contains("ADMIN")) guardAdmin(actor, user);
    var ids = before.stream().map(Role::id).collect(java.util.stream.Collectors.toSet());
    if (!ids.equals(new java.util.HashSet<>(roles))) {
      rbac.replaceUserRoles(id, roles);
      syncLegacyRole(user);
      rbac.audit(actor, "USER_ROLES", id, before, permissions.rolesFor(id));
      rbac.disconnect(List.of(id));
    }
    return view(user);
  }

  @Transactional
  public UserDto setEnabled(UserEntity actor, String id, Boolean enabled) {
    rbac.lockForWrite(actor);
    UserEntity user = find(id);
    if (enabled == null) throw ApiException.badRequest("请选择账号状态");
    if (enabled.equals(user.getEnabled())) return UserDto.from(user);
    if (!enabled) guardAdmin(actor, user);
    boolean before = Boolean.TRUE.equals(user.getEnabled());
    user.setEnabled(enabled);
    if (!enabled) revoke(user); else touch(user);
    rbac.audit(actor, "USER_ENABLED", id, Map.of("enabled", before), Map.of("enabled", enabled));
    return UserDto.from(user);
  }

  @Transactional
  public void resetPassword(UserEntity actor, String id, String password) {
    rbac.lockForWrite(actor);
    AuthService.validatePassword(password);
    UserEntity user = find(id);
    user.setPasswordHash(encoder.encode(password));
    revoke(user);
    rbac.audit(actor, "USER_PASSWORD_RESET", id, null, null);
  }

  private void guardAdmin(UserEntity actor, UserEntity target) {
    if (actor.getId().equals(target.getId())) throw ApiException.conflict("不能停用自己或移除自己的管理员角色");
    if (permissions.isAdmin(target) && rbac.adminCount() <= 1) throw ApiException.conflict("至少保留一个启用的管理员");
  }

  private void syncLegacyRole(UserEntity user) {
    var roles = permissions.rolesFor(user.getId()).stream().filter(Role::enabled).map(Role::code).toList();
    user.setRole(roles.contains("ADMIN") ? UserRole.ADMIN : roles.contains("DISPATCHER") ? UserRole.DISPATCHER : UserRole.VIEWER);
    touch(user);
  }

  private UserAccount view(UserEntity user) {
    return new UserAccount(UserDto.from(user), permissions.rolesFor(user.getId()));
  }

  private void touch(UserEntity user) {
    user.setUpdatedAt(Instant.now().toString());
    users.saveAndFlush(user);
  }

  private void revoke(UserEntity user) {
    user.incrementTokenVersion();
    touch(user);
    refresh.revokeAllForUser(user.getId());
    rbac.disconnect(List.of(user.getId()));
  }
}
