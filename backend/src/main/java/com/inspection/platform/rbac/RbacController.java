package com.inspection.platform.rbac;

import com.inspection.platform.common.ApiResponse;
import com.inspection.platform.security.CurrentUser;
import com.inspection.platform.user.PermissionService;
import java.util.List;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1")
public class RbacController {
  public record Grants(List<String> permissions) {}
  public record Positions(List<RbacService.MenuPosition> items) {}
  private final RbacService service;
  private final CurrentUser current;
  private final PermissionService permissions;

  public RbacController(RbacService service, CurrentUser current, PermissionService permissions) {
    this.service = service;
    this.current = current;
    this.permissions = permissions;
  }

  @GetMapping("/roles")
  public ApiResponse<List<RbacService.RoleDetail>> roles() {
    permissions.requireAdmin(current.get());
    return ApiResponse.ok(service.roles());
  }

  @PostMapping("/roles")
  public ApiResponse<RbacService.RoleDetail> createRole(@RequestBody RbacService.RoleChange body) {
    return ApiResponse.ok(service.createRole(current.get(), body));
  }

  @PatchMapping("/roles/{id}")
  public ApiResponse<RbacService.RoleDetail> updateRole(@PathVariable String id, @RequestBody RbacService.RoleChange body) {
    return ApiResponse.ok(service.updateRole(current.get(), id, body));
  }

  @DeleteMapping("/roles/{id}")
  public ApiResponse<Void> deleteRole(@PathVariable String id) {
    service.deleteRole(current.get(), id);
    return ApiResponse.ok();
  }

  @PutMapping("/roles/{id}/permissions")
  public ApiResponse<RbacService.RoleDetail> grants(@PathVariable String id, @RequestBody Grants body) {
    return ApiResponse.ok(service.setGrants(current.get(), id, body.permissions()));
  }

  @GetMapping("/menus")
  public ApiResponse<List<RbacService.Menu>> menus() {
    permissions.requireAdmin(current.get());
    return ApiResponse.ok(service.menus());
  }

  @GetMapping("/menus/routes")
  public ApiResponse<List<RbacCatalog.RouteEntry>> routes() {
    permissions.requireAdmin(current.get());
    return ApiResponse.ok(RbacCatalog.ROUTES);
  }

  @PostMapping("/menus")
  public ApiResponse<RbacService.Menu> createMenu(@RequestBody RbacService.MenuChange body) {
    return ApiResponse.ok(service.saveMenu(current.get(), null, body));
  }

  @PatchMapping("/menus/{id}")
  public ApiResponse<RbacService.Menu> updateMenu(@PathVariable String id, @RequestBody RbacService.MenuChange body) {
    return ApiResponse.ok(service.saveMenu(current.get(), id, body));
  }

  @PutMapping("/menus/order")
  public ApiResponse<List<RbacService.Menu>> sortMenus(@RequestBody Positions body) {
    return ApiResponse.ok(service.sortMenus(current.get(), body.items()));
  }

  @DeleteMapping("/menus/{id}")
  public ApiResponse<Void> deleteMenu(@PathVariable String id) {
    service.deleteMenu(current.get(), id);
    return ApiResponse.ok();
  }

  @GetMapping("/permissions")
  public ApiResponse<List<RbacService.CatalogItem>> permissions() {
    permissions.requireAdmin(current.get());
    return ApiResponse.ok(service.catalog());
  }

  @GetMapping("/rbac/audit-events")
  public ApiResponse<List<RbacService.AuditEvent>> audit(@RequestParam(defaultValue = "0") int page,
                                                         @RequestParam(defaultValue = "30") int size) {
    permissions.requireAdmin(current.get());
    return ApiResponse.ok(service.auditEvents(page, size));
  }
}
