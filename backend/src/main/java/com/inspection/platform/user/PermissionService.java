package com.inspection.platform.user;

import com.inspection.platform.common.ApiException;
import java.util.Arrays;
import java.util.List;
import java.util.Set;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

@Service
public class PermissionService {
  public record Role(String id, String code, String name, String description, boolean builtin, boolean enabled) {}
  public static final String ROLE_COLUMNS = "r.id, r.code, r.name, r.description, r.builtin, r.enabled";
  public static final org.springframework.jdbc.core.RowMapper<Role> ROLE_ROW = (rs, row) -> new Role(
      rs.getString("id"), rs.getString("code"), rs.getString("name"), rs.getString("description"),
      rs.getBoolean("builtin"), rs.getBoolean("enabled"));

  private final JdbcTemplate jdbc;

  public PermissionService(JdbcTemplate jdbc) {
    this.jdbc = jdbc;
  }

  public List<Role> rolesFor(String userId) {
    return jdbc.query("SELECT " + ROLE_COLUMNS + " FROM rbac_roles r JOIN rbac_user_roles ur ON r.id=ur.role_id "
        + "WHERE ur.user_id=? ORDER BY r.code", ROLE_ROW, userId);
  }

  public boolean isAdmin(UserEntity user) {
    return user != null && Boolean.TRUE.equals(user.getEnabled()) && Boolean.TRUE.equals(jdbc.queryForObject("""
        SELECT CASE WHEN COUNT(*) > 0 THEN TRUE ELSE FALSE END
        FROM rbac_user_roles ur JOIN app_users u ON u.id=ur.user_id
        WHERE ur.role_id='ADMIN' AND u.enabled=TRUE AND u.id=?
        """, Boolean.class, user.getId()));
  }

  public List<String> permissionValuesFor(UserEntity user) {
    if (user == null || !Boolean.TRUE.equals(user.getEnabled())) return List.of();
    if (isAdmin(user)) return Arrays.stream(Permission.values()).map(Permission::value).sorted().toList();
    return jdbc.queryForList("""
        SELECT DISTINCT rp.permission_code FROM rbac_role_permissions rp
          JOIN rbac_roles r ON r.id=rp.role_id JOIN rbac_user_roles ur ON ur.role_id=r.id
          JOIN app_users u ON u.id=ur.user_id
        WHERE u.id=? AND u.enabled=TRUE AND r.enabled=TRUE ORDER BY rp.permission_code
        """, String.class, user.getId());
  }

  public boolean has(UserEntity user, Permission permission) {
    return permissionValuesFor(user).contains(permission.value());
  }

  public void requireAdmin(UserEntity user) {
    requireEnabled(user);
    if (!isAdmin(user)) throw ApiException.forbidden("仅系统管理员可管理账号和授权");
  }

  public void require(UserEntity user, Permission permission) {
    requireAny(user, permission);
  }

  public void requireAny(UserEntity user, Permission... required) {
    requireEnabled(user);
    var grants = Set.copyOf(permissionValuesFor(user));
    if (Arrays.stream(required).noneMatch(permission -> grants.contains(permission.value()))) {
      throw ApiException.forbidden("无权限访问");
    }
  }

  private void requireEnabled(UserEntity user) {
    if (user == null) throw ApiException.unauthorized("未登录");
    if (!Boolean.TRUE.equals(user.getEnabled())) throw ApiException.unauthorized("用户已被禁用");
  }
}
