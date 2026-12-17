package com.inspection.platform.rbac;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.inspection.platform.common.ApiException;
import com.inspection.platform.common.Ids;
import com.inspection.platform.security.LiveUserSockets;
import com.inspection.platform.user.Permission;
import com.inspection.platform.user.PermissionService;
import com.inspection.platform.user.PermissionService.Role;
import com.inspection.platform.user.UserEntity;
import java.time.Instant;
import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

@Service
public class RbacService {
  public record RoleChange(String code, String name, String description, Boolean enabled, String copyFrom) {}
  public record RoleDetail(Role role, List<String> permissions, long userCount) {}
  public record Menu(String id, String parentId, String name, String icon, String routeKey, String path,
                     int sortOrder, boolean visible, boolean protectedEntry, String permission) {}
  public record MenuChange(String parentId, String name, String icon, String routeKey, Integer sortOrder, Boolean visible) {}
  public record MenuPosition(String id, String parentId, int sortOrder) {}
  public record CatalogItem(String code, String name, String module, String kind, String description,
                            List<String> roles, List<String> pages, List<String> interfaces, List<String> prerequisites) {}
  public record Access(List<Role> roles, List<String> permissions, Map<String, List<String>> sources) {}
  public record AuditEvent(String id, String actorId, String action, String targetId, Object before, Object after, String createdAt) {}

  private final JdbcTemplate db;
  private final PermissionService permissions;
  private final ObjectMapper json;
  private final LiveUserSockets sockets;

  public RbacService(JdbcTemplate db, PermissionService permissions, ObjectMapper json, LiveUserSockets sockets) {
    this.db = db;
    this.permissions = permissions;
    this.json = json;
    this.sockets = sockets;
  }

  public void lockForWrite(UserEntity actor) {
    lock();
    permissions.requireAdmin(actor);
  }

  public void lock() {
    db.queryForObject("SELECT id FROM rbac_roles WHERE id='ADMIN' FOR UPDATE", String.class);
  }

  public List<RoleDetail> roles() {
    return db.query("SELECT " + PermissionService.ROLE_COLUMNS + " FROM rbac_roles r ORDER BY r.builtin DESC, r.code",
        PermissionService.ROLE_ROW).stream().map(this::detail).toList();
  }

  private Role role(String id) {
    return db.query("SELECT " + PermissionService.ROLE_COLUMNS + " FROM rbac_roles r WHERE r.id=?",
        PermissionService.ROLE_ROW, id).stream().findFirst().orElseThrow(() -> ApiException.notFound("角色不存在"));
  }

  private RoleDetail detail(Role role) {
    return new RoleDetail(role, grants(role), count("SELECT COUNT(*) FROM rbac_user_roles WHERE role_id=?", role.id()));
  }

  private List<String> grants(Role role) {
    if ("ADMIN".equals(role.id())) return Arrays.stream(Permission.values()).map(Permission::value).sorted().toList();
    return db.queryForList("SELECT permission_code FROM rbac_role_permissions WHERE role_id=? ORDER BY permission_code",
        String.class, role.id());
  }

  @Transactional
  public RoleDetail createRole(UserEntity actor, RoleChange change) {
    lockForWrite(actor);
    String code = required(change.code(), 64, "角色编码").toUpperCase(Locale.ROOT);
    if (!code.matches("[A-Z][A-Z0-9_]*")) throw ApiException.badRequest("角色编码须由字母、数字或下划线组成，且以字母开头");
    if (count("SELECT COUNT(*) FROM rbac_roles WHERE code=?", code) != 0) throw ApiException.conflict("角色编码已存在");
    var role = new Role(Ids.next("role"), code, required(change.name(), 100, "角色名称"),
        optional(change.description(), 500, "角色说明"), false, !Boolean.FALSE.equals(change.enabled()));
    db.update("INSERT INTO rbac_roles (id,code,name,description,builtin,enabled) VALUES (?,?,?,?,?,?)",
        role.id(), role.code(), role.name(), role.description(), role.builtin(), role.enabled());
    if (nonempty(change.copyFrom()) != null) {
      Role source = role(change.copyFrom());
      if ("ADMIN".equals(source.id())) throw ApiException.badRequest("管理员角色不可复制");
      replaceGrants(role.id(), grants(source));
    }
    var after = detail(role);
    audit(actor, "ROLE_CREATE", role.id(), null, after);
    return after;
  }

  @Transactional
  public RoleDetail updateRole(UserEntity actor, String id, RoleChange change) {
    lockForWrite(actor);
    Role old = role(id);
    if ("ADMIN".equals(id)) throw ApiException.badRequest("管理员角色由系统维护");
    if (old.builtin() && Boolean.FALSE.equals(change.enabled())) throw ApiException.badRequest("内置角色不可停用");
    boolean enabled = change.enabled() == null ? old.enabled() : change.enabled();
    db.update("UPDATE rbac_roles SET name=?,description=?,enabled=? WHERE id=?",
        change.name() == null ? old.name() : required(change.name(), 100, "角色名称"),
        change.description() == null ? old.description() : optional(change.description(), 500, "角色说明"), enabled, id);
    var after = detail(role(id));
    audit(actor, "ROLE_UPDATE", id, old, after.role());
    if (enabled != old.enabled()) disconnect(roleUsers(id));
    return after;
  }

  @Transactional
  public void deleteRole(UserEntity actor, String id) {
    lockForWrite(actor);
    var before = detail(role(id));
    if (before.role().builtin() || before.userCount() > 0) throw ApiException.conflict("只能删除未分配的自定义角色");
    db.update("DELETE FROM rbac_role_permissions WHERE role_id=?", id);
    db.update("DELETE FROM rbac_roles WHERE id=?", id);
    audit(actor, "ROLE_DELETE", id, before, null);
  }

  @Transactional
  public RoleDetail setGrants(UserEntity actor, String id, List<String> values) {
    lockForWrite(actor);
    Role role = role(id);
    if ("ADMIN".equals(id)) throw ApiException.badRequest("管理员自动获得全部权限");
    if (values == null) throw ApiException.badRequest("请提供权限列表");
    var before = grants(role);
    var allowed = Set.copyOf(db.queryForList("SELECT code FROM rbac_permissions", String.class));
    var chosen = new TreeSet<String>();
    for (String value : values) {
      if (value == null || !allowed.contains(value)) throw ApiException.badRequest("权限码无效");
      if (value.equals("user:manage") || (value.startsWith("page:") && RbacCatalog.PROTECTED.contains(value.substring(5)))) {
        throw ApiException.badRequest("系统管理权限由内置管理员持有");
      }
      chosen.add(value);
      var page = RbacCatalog.operationPage(value);
      if (page != null) addPageDependencies(chosen, page);
      for (var entry : RbacCatalog.ROUTES) {
        if (entry.permission().value().equals(value)) addPageDependencies(chosen, entry);
      }
    }
    if (chosen.contains("workorder:view-all")) chosen.add("workorder:view");
    var after = List.copyOf(chosen);
    if (!before.equals(after)) {
      replaceGrants(id, after);
      audit(actor, "ROLE_GRANTS", id, before, after);
      if (role.enabled()) disconnect(roleUsers(id));
    }
    return detail(role);
  }

  private void addPageDependencies(Set<String> grants, RbacCatalog.RouteEntry entry) {
    grants.add(entry.permission().value());
    if (entry.required() != null) grants.add(entry.required().value());
  }

  private void replaceGrants(String role, List<String> values) {
    db.update("DELETE FROM rbac_role_permissions WHERE role_id=?", role);
    for (String value : values) {
      db.update("INSERT INTO rbac_role_permissions (role_id,permission_code) VALUES (?,?)", role, value);
    }
  }

  public List<String> roleUsers(String id) {
    return db.queryForList("SELECT user_id FROM rbac_user_roles WHERE role_id=?", String.class, id);
  }

  public long adminCount() {
    return count("SELECT COUNT(*) FROM rbac_user_roles ur JOIN app_users u ON u.id=ur.user_id WHERE ur.role_id='ADMIN' AND u.enabled=TRUE");
  }

  public void replaceUserRoles(String userId, List<String> roleIds) {
    if (roleIds == null) throw ApiException.badRequest("请提供角色列表");
    var selected = new LinkedHashSet<String>();
    var existing = permissions.rolesFor(userId).stream().map(Role::id).toList();
    for (String id : roleIds) {
      Role candidate = role(id);
      if (!candidate.enabled() && !existing.contains(id)) throw ApiException.badRequest("不能分配已停用的角色");
      selected.add(id);
    }
    db.update("DELETE FROM rbac_user_roles WHERE user_id=?", userId);
    for (String id : selected) db.update("INSERT INTO rbac_user_roles (user_id,role_id) VALUES (?,?)", userId, id);
  }

  public Access access(UserEntity user) {
    var roles = permissions.rolesFor(user.getId());
    List<String> codes = permissions.permissionValuesFor(user);
    var sources = new TreeMap<String, List<String>>();
    if (Boolean.TRUE.equals(user.getEnabled())) {
      for (Role role : roles) {
        if (!role.enabled()) continue;
        for (String code : grants(role)) sources.computeIfAbsent(code, unused -> new ArrayList<>()).add(role.name());
      }
    }
    return new Access(roles, codes, sources);
  }

  public List<CatalogItem> catalog() {
    var roles = roles();
    return db.query("SELECT * FROM rbac_permissions ORDER BY module,kind,code", (rs, i) -> {
      String code = rs.getString("code");
      var pages = RbacCatalog.ROUTES.stream().filter(p -> p.permission().value().equals(code)
          || (p.required() != null && p.required().value().equals(code))).map(RbacCatalog.RouteEntry::name).toList();
      var page = RbacCatalog.operationPage(code);
      var entry = RbacCatalog.ROUTES.stream().filter(route -> route.permission().value().equals(code)).findFirst().orElse(null);
      var prerequisites = new TreeSet<String>();
      if (page != null) addPageDependencies(prerequisites, page);
      if (entry != null && entry.required() != null) prerequisites.add(entry.required().value());
      prerequisites.remove(code);
      return new CatalogItem(code, rs.getString("name"), rs.getString("module"), rs.getString("kind"),
          rs.getString("description"), roles.stream().filter(r -> r.permissions().contains(code)).map(r -> r.role().name()).toList(),
          pages.isEmpty() && page != null ? List.of(page.name()) : pages, RbacCatalog.interfaces(code), List.copyOf(prerequisites));
    });
  }

  public List<Menu> menus() {
    return db.query("SELECT * FROM rbac_menus ORDER BY sort_order,id", (rs, i) -> {
      String id = rs.getString("id");
      String key = rs.getString("route_key");
      var route = RbacCatalog.route(key);
      return new Menu(id, rs.getString("parent_id"), rs.getString("name"), rs.getString("icon"), key,
          route == null ? null : route.path(), rs.getInt("sort_order"), rs.getBoolean("visible"),
          RbacCatalog.PROTECTED.contains(id), rs.getString("access_permission_code"));
    });
  }

  public List<Menu> visibleMenus(List<String> codes) {
    var grants = Set.copyOf(codes);
    var all = menus();
    var groups = new HashSet<String>();
    for (Menu menu : all) if (menu.visible() && menu.routeKey() == null) groups.add(menu.id());
    var pages = all.stream().filter(menu -> menu.visible() && menu.routeKey() != null && groups.contains(menu.parentId()))
        .filter(menu -> RbacCatalog.route(menu.routeKey()) != null && RbacCatalog.route(menu.routeKey()).accessible(grants)).toList();
    var usedGroups = pages.stream().map(Menu::parentId).collect(java.util.stream.Collectors.toSet());
    return all.stream().filter(menu -> usedGroups.contains(menu.id()) || pages.contains(menu)).toList();
  }

  @Transactional
  public Menu saveMenu(UserEntity actor, String id, MenuChange change) {
    lockForWrite(actor);
    var all = menus();
    Menu before = id == null ? null : findMenu(all, id);
    String key = nonempty(change.routeKey());
    var route = key == null ? null : RbacCatalog.route(key);
    String parent = nonempty(change.parentId());
    boolean visible = !Boolean.FALSE.equals(change.visible());
    if (before != null && before.protectedEntry() &&
        (!visible || !Objects.equals(parent, before.parentId()) || !Objects.equals(key, before.routeKey()))) {
      throw ApiException.badRequest("系统管理核心入口不可隐藏、移出或更换页面");
    }
    if (before != null && (before.routeKey() == null) != (key == null)) throw ApiException.badRequest("菜单分组与页面类型不可互换");
    if (key == null && parent != null) throw ApiException.badRequest("菜单分组位于根级");
    if (key != null) {
      if (route == null) throw ApiException.badRequest("请选择已登记页面");
      requireGroup(all, parent);
      if (all.stream().anyMatch(item -> key.equals(item.routeKey()) && !item.id().equals(id))) {
        throw ApiException.conflict("该页面已加入菜单");
      }
    }
    String name = required(change.name(), 100, "菜单名称");
    String icon = key == null ? null : nonempty(change.icon());
    if (icon != null && !RbacCatalog.ICONS.contains(icon)) throw ApiException.badRequest("菜单图标无效");
    int order = change.sortOrder() == null ? 0 : change.sortOrder();
    String code = route == null ? null : route.permission().value();
    String menuId = id == null ? Ids.next("menu") : id;
    if (before == null) {
      db.update("INSERT INTO rbac_menus (parent_id,name,icon,route_key,sort_order,visible,access_permission_code,id) VALUES (?,?,?,?,?,?,?,?)",
          parent, name, icon, key, order, visible, code, menuId);
    } else {
      db.update("UPDATE rbac_menus SET parent_id=?,name=?,icon=?,route_key=?,sort_order=?,visible=?,access_permission_code=? WHERE id=?",
          parent, name, icon, key, order, visible, code, menuId);
    }
    Menu after = findMenu(menus(), menuId);
    audit(actor, before == null ? "MENU_CREATE" : "MENU_UPDATE", menuId, before, after);
    return after;
  }

  @Transactional
  public List<Menu> sortMenus(UserEntity actor, List<MenuPosition> positions) {
    lockForWrite(actor);
    var before = menus();
    var seen = new HashSet<String>();
    if (positions == null) throw ApiException.badRequest("请提供菜单顺序");
    for (MenuPosition pos : positions) {
      var menu = findMenu(before, pos.id());
      if (!seen.add(pos.id())) throw ApiException.badRequest("菜单位置重复");
      if (menu.protectedEntry() && !Objects.equals(menu.parentId(), pos.parentId())) throw ApiException.badRequest("核心入口不可移出");
      if (menu.routeKey() != null) requireGroup(before, pos.parentId());
      else if (pos.parentId() != null) throw ApiException.badRequest("菜单分组位于根级");
      db.update("UPDATE rbac_menus SET parent_id=?,sort_order=? WHERE id=?", pos.parentId(), pos.sortOrder(), pos.id());
    }
    var after = menus();
    audit(actor, "MENU_ORDER", "menus", before, after);
    return after;
  }

  @Transactional
  public void deleteMenu(UserEntity actor, String id) {
    lockForWrite(actor);
    var all = menus();
    var before = findMenu(all, id);
    if (before.protectedEntry() || all.stream().anyMatch(menu -> id.equals(menu.parentId()))) {
      throw ApiException.conflict("只能删除非核心且没有子项的菜单");
    }
    db.update("DELETE FROM rbac_menus WHERE id=?", id);
    audit(actor, "MENU_DELETE", id, before, null);
  }

  private Menu findMenu(List<Menu> menus, String id) {
    return menus.stream().filter(m -> m.id().equals(id)).findFirst().orElseThrow(() -> ApiException.notFound("菜单不存在"));
  }

  private void requireGroup(List<Menu> menus, String id) {
    if (id == null || findMenu(menus, id).routeKey() != null) throw ApiException.badRequest("请选择有效菜单分组");
  }

  public List<AuditEvent> auditEvents(int page, int size) {
    int limit = Math.max(1, Math.min(100, size));
    long offset = (long) Math.max(0, page) * limit;
    return db.query("SELECT * FROM rbac_audit_events ORDER BY created_at DESC,id DESC LIMIT ? OFFSET ?", (rs, i) ->
        new AuditEvent(rs.getString("id"), rs.getString("actor_id"), rs.getString("action"), rs.getString("target_id"),
            readJson(rs.getString("before_json")), readJson(rs.getString("after_json")), rs.getString("created_at")), limit, offset);
  }

  public void audit(UserEntity actor, String action, String target, Object before, Object after) {
    db.update("INSERT INTO rbac_audit_events (id,actor_id,action,target_id,before_json,after_json,created_at) VALUES (?,?,?,?,?,?,?)",
        Ids.next("audit"), actor.getId(), action, target, writeJson(before), writeJson(after), Instant.now().toString());
  }

  public void disconnect(List<String> ids) {
    TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
      @Override public void afterCommit() { sockets.disconnect(ids); }
    });
  }

  private String writeJson(Object value) {
    try { return value == null ? null : json.writeValueAsString(value); }
    catch (JsonProcessingException ex) { throw new IllegalStateException("无法序列化授权审计", ex); }
  }

  private Object readJson(String value) {
    try { return value == null ? null : json.readTree(value); }
    catch (JsonProcessingException ex) { throw new IllegalStateException("无法读取授权审计", ex); }
  }

  private long count(String sql, Object... args) {
    return db.queryForObject(sql, Long.class, args);
  }

  private static String nonempty(String value) { return value == null || value.isBlank() ? null : value.trim(); }

  public static String required(String value, int max, String label) {
    if (nonempty(value) == null) throw ApiException.badRequest("请填写" + label);
    return optional(value, max, label);
  }

  public static String optional(String value, int max, String label) {
    String text = nonempty(value) == null ? "" : value.trim();
    if (text.length() > max) throw ApiException.badRequest(label + "不能超过 " + max + " 字");
    return text;
  }
}
