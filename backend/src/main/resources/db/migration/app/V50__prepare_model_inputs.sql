-- V39·V40에서 자동 생성된 상태 제약의 이름은 H2 메타데이터에서 확인한다.
EXECUTE IMMEDIATE (
    SELECT 'ALTER TABLE model_training_run DROP CONSTRAINT ' || c.constraint_name
    FROM information_schema.table_constraints c
    JOIN information_schema.constraint_column_usage u USING (constraint_schema, constraint_name)
    WHERE c.table_schema = CURRENT_SCHEMA AND c.table_name = 'MODEL_TRAINING_RUN'
      AND c.constraint_type = 'CHECK' AND u.column_name = 'STATUS'
);
ALTER TABLE model_training_run ADD CONSTRAINT ck_model_training_run_status
    CHECK (status IN ('QUEUED','PREPARING','RUNNING','SUCCEEDED','FAILED'));
ALTER TABLE model_training_run ADD (
    preparing_instance_id VARCHAR(36) REFERENCES java_instance(instance_id),
    preparation_id VARCHAR(36),
    image_artifact_id VARCHAR(36) REFERENCES artifact(artifact_id),
    preparation_deadline_at TIMESTAMP WITH TIME ZONE
);

EXECUTE IMMEDIATE (
    SELECT 'ALTER TABLE model_inference_run DROP CONSTRAINT ' || c.constraint_name
    FROM information_schema.table_constraints c
    JOIN information_schema.constraint_column_usage u USING (constraint_schema, constraint_name)
    WHERE c.table_schema = CURRENT_SCHEMA AND c.table_name = 'MODEL_INFERENCE_RUN'
      AND c.constraint_type = 'CHECK' AND u.column_name = 'STATUS'
);
ALTER TABLE model_inference_run ADD CONSTRAINT ck_model_inference_run_status
    CHECK (status IN ('QUEUED','PREPARING','RUNNING','SUCCEEDED','FAILED'));
ALTER TABLE model_inference_run ADD (
    preparing_instance_id VARCHAR(36) REFERENCES java_instance(instance_id),
    preparation_id VARCHAR(36),
    preparation_deadline_at TIMESTAMP WITH TIME ZONE
);

ALTER TABLE model_inference_input ADD COLUMN resolved_artifact_id VARCHAR(36) REFERENCES artifact(artifact_id);
