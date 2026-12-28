-- V26 외래 키에 따라 버전과 구성원이 있으면 반드시 부모 셋도 존재한다.
-- 셋이 하나라도 있으면 전체 관계를 보존한다. 부모 테이블은 마지막에 처리한다.
EXECUTE IMMEDIATE CASE WHEN EXISTS (SELECT 1 FROM artifact_set)
    THEN 'ALTER TABLE artifact_set_member RENAME TO legacy_artifact_set_member'
    ELSE 'DROP TABLE artifact_set_member' END;
EXECUTE IMMEDIATE CASE WHEN EXISTS (SELECT 1 FROM artifact_set)
    THEN 'ALTER TABLE artifact_set_version RENAME TO legacy_artifact_set_version'
    ELSE 'DROP TABLE artifact_set_version' END;
EXECUTE IMMEDIATE CASE WHEN EXISTS (SELECT 1 FROM artifact_set)
    THEN 'ALTER TABLE artifact_set RENAME TO legacy_artifact_set'
    ELSE 'DROP TABLE artifact_set' END;
