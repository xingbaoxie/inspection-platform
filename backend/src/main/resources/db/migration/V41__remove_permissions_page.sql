-- Remove only the standalone page. Keep operational grants and audit history.
DELETE FROM rbac_menus WHERE route_key = 'permissions' OR access_permission_code = 'page:permissions';
DELETE FROM rbac_role_permissions WHERE permission_code = 'page:permissions';
DELETE FROM rbac_permissions WHERE code = 'page:permissions';
