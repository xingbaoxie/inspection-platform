UPDATE rbac_menus SET name = '算法检测' WHERE route_key = 'detection';
UPDATE rbac_menus SET name = '算法配置' WHERE route_key = 'algorithm-models';
UPDATE rbac_permissions SET name = '算法检测', description = '打开算法检测' WHERE code = 'page:detection';
UPDATE rbac_permissions SET module = '算法检测' WHERE code = 'detection:manage';
