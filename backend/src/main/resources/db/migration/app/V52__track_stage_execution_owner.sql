ALTER TABLE stage_run ADD COLUMN execution_owner_instance_id VARCHAR(36) REFERENCES java_instance(instance_id);
CREATE INDEX idx_stage_run_execution_owner ON stage_run(status, execution_owner_instance_id);
