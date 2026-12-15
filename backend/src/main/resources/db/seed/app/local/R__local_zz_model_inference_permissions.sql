INSERT INTO auth_role_permission(role_code,permission_code,created_at,updated_at,created_by,updated_by)
SELECT 'admin',p.permission_code,CURRENT_TIMESTAMP,CURRENT_TIMESTAMP,'0','0' FROM auth_permission p
WHERE p.permission_code LIKE 'model:inference:%' AND EXISTS(SELECT 1 FROM auth_role WHERE role_code='admin')
AND NOT EXISTS(SELECT 1 FROM auth_role_permission x WHERE x.role_code='admin' AND x.permission_code=p.permission_code);
