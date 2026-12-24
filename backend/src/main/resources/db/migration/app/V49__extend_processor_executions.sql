-- V35의 이름 없는 상태 제약만 교체하고 시도 번호 등 다른 제약은 보존한다.
EXECUTE IMMEDIATE (
    SELECT 'ALTER TABLE processor_run DROP CONSTRAINT ' || c.constraint_name
    FROM information_schema.table_constraints c
    JOIN information_schema.constraint_column_usage u USING (constraint_schema, constraint_name)
    WHERE c.table_schema = CURRENT_SCHEMA AND c.table_name = 'PROCESSOR_RUN'
      AND c.constraint_type = 'CHECK' AND u.column_name = 'STATUS'
);
ALTER TABLE processor_run ADD CONSTRAINT ck_processor_run_status
    CHECK (status IN ('WAITING','RUNNING','FINALIZING','SUCCEEDED','FAILED','SKIPPED'));

EXECUTE IMMEDIATE (
    SELECT 'ALTER TABLE processor_attempt DROP CONSTRAINT ' || c.constraint_name
    FROM information_schema.table_constraints c
    JOIN information_schema.constraint_column_usage u USING (constraint_schema, constraint_name)
    WHERE c.table_schema = CURRENT_SCHEMA AND c.table_name = 'PROCESSOR_ATTEMPT'
      AND c.constraint_type = 'CHECK' AND u.column_name = 'STATUS'
);
ALTER TABLE processor_attempt ADD CONSTRAINT ck_processor_attempt_status
    CHECK (status IN ('RUNNING','FINALIZING','SUCCEEDED','FAILED','TIMED_OUT'));

ALTER TABLE processor_run ADD (
    waiting_instance_id VARCHAR(36) REFERENCES java_instance(instance_id),
    waiting_deadline_at TIMESTAMP WITH TIME ZONE
);
CREATE INDEX idx_processor_run_waiting ON processor_run(status, waiting_deadline_at);

ALTER TABLE processor_attempt ADD (
    host_id VARCHAR(255),
    owner_instance_id VARCHAR(36) REFERENCES java_instance(instance_id),
    work_root_key VARCHAR(100),
    work_relative_path VARCHAR(1024),
    prepared_at TIMESTAMP WITH TIME ZONE,
    execution_os VARCHAR(20),
    execution_group_type VARCHAR(20),
    execution_group_id VARCHAR(36) UNIQUE,
    process_id BIGINT,
    process_started_at TIMESTAMP WITH TIME ZONE,
    execution_deadline_at TIMESTAMP WITH TIME ZONE,
    termination_requested_at TIMESTAMP WITH TIME ZONE,
    execution_finished_at TIMESTAMP WITH TIME ZONE
);
ALTER TABLE processor_attempt ADD CONSTRAINT ck_processor_attempt_group CHECK (
    (execution_os IS NULL AND execution_group_type IS NULL)
    OR (execution_os IS NOT NULL AND execution_group_type IS NOT NULL AND (
        (execution_os = 'LINUX' AND execution_group_type = 'SYSTEMD')
        OR (execution_os = 'WINDOWS' AND execution_group_type = 'WINDOWS_JOB')
    ))
);
CREATE INDEX idx_processor_attempt_deadline ON processor_attempt(status, execution_deadline_at);

ALTER TABLE artifact_file ALTER COLUMN relative_path SET DATA TYPE VARCHAR(2048);
