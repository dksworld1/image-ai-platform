-- Existing code never writes CLEANING. Reject unexpected legacy values before changing the constraint.
ALTER TABLE gpu_lease ADD CONSTRAINT ck_gpu_lease_state CHECK (state IN ('RESERVED','STARTING','RUNNING','RELEASED'));
EXECUTE IMMEDIATE (
 SELECT 'ALTER TABLE gpu_lease DROP CONSTRAINT ' || c.constraint_name
 FROM information_schema.table_constraints c
 JOIN information_schema.constraint_column_usage u USING (constraint_schema,constraint_name)
 WHERE c.table_schema=CURRENT_SCHEMA AND c.table_name='GPU_LEASE' AND c.constraint_type='CHECK'
 AND u.column_name='STATE' AND c.constraint_name NOT IN ('CK_GPU_LEASE_STATE','CK_GPU_LEASE_RELEASE')
);
ALTER TABLE pipeline_run ADD execution_mode VARCHAR(10) DEFAULT 'NATIVE' NOT NULL CHECK (execution_mode IN ('NATIVE','DOCKER'));
ALTER TABLE stage_run ADD execution_mode VARCHAR(10) DEFAULT 'NATIVE' NOT NULL CHECK (execution_mode IN ('NATIVE','DOCKER'));
ALTER TABLE processor_attempt DROP CONSTRAINT ck_processor_attempt_group;
ALTER TABLE processor_attempt ADD CONSTRAINT ck_processor_attempt_group CHECK (
 (execution_os IS NULL AND execution_group_type IS NULL) OR
 (execution_os IS NOT NULL AND execution_group_type IS NOT NULL AND (
 (execution_os='LINUX' AND execution_group_type='SYSTEMD') OR
 (execution_os='WINDOWS' AND execution_group_type='WINDOWS_JOB') OR
 (execution_os IN ('LINUX','WINDOWS') AND execution_group_type='DOCKER'))));
ALTER TABLE processor_attempt DROP CONSTRAINT ck_processor_attempt_status;
ALTER TABLE processor_attempt ADD CONSTRAINT ck_processor_attempt_status
 CHECK (status IN ('STARTING','RUNNING','FINALIZING','SUCCEEDED','FAILED','TIMED_OUT'));
ALTER TABLE processor_attempt ADD (
 docker_daemon_id VARCHAR(128), docker_image_id VARCHAR(128), container_id VARCHAR(64),
 execution_approved_at TIMESTAMP WITH TIME ZONE, container_deleted_at TIMESTAMP WITH TIME ZONE,
 container_cleaned_at TIMESTAMP WITH TIME ZONE, container_cleanup_reason VARCHAR(24),
 container_last_absent_confirmed_at TIMESTAMP WITH TIME ZONE, container_absent_since TIMESTAMP WITH TIME ZONE,
 container_absence_count INTEGER DEFAULT 0 NOT NULL, container_last_checked_at TIMESTAMP WITH TIME ZONE
);
CREATE UNIQUE INDEX uq_docker_container ON processor_attempt(docker_daemon_id,container_id);
CREATE INDEX idx_docker_cleanup ON processor_attempt(host_id,work_root_key,execution_group_type,container_cleaned_at);
