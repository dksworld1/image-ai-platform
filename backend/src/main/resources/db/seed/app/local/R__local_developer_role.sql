MERGE INTO auth_role target
USING (VALUES ('developer', '개발자', '개발자 샘플 입력 화면 사용')) source(role_code, display_name, description)
ON target.role_code = source.role_code
WHEN NOT MATCHED THEN INSERT (role_code, display_name, description, system_role, created_at, updated_at, created_by, updated_by)
VALUES (source.role_code, source.display_name, source.description, TRUE, CURRENT_TIMESTAMP, CURRENT_TIMESTAMP, '0', '0');

INSERT INTO auth_user_role (user_key, role_code, created_at, updated_at, created_by, updated_by)
SELECT account.user_key, 'developer', CURRENT_TIMESTAMP, CURRENT_TIMESTAMP, '0', '0'
FROM auth_user account
WHERE account.user_id = 'admin'
  AND NOT EXISTS (SELECT 1 FROM auth_user_role WHERE user_key = account.user_key AND role_code = 'developer');
