INSERT INTO auth_permission(permission_code,display_name,description,created_at,updated_at,created_by,updated_by)
SELECT 'processor:catalog:register','프로세서 모듈 등록','배포된 manifest.yaml을 읽어 고정 프로세서 버전을 등록합니다.',CURRENT_TIMESTAMP,CURRENT_TIMESTAMP,'0','0'
WHERE NOT EXISTS(SELECT 1 FROM auth_permission WHERE permission_code='processor:catalog:register');
