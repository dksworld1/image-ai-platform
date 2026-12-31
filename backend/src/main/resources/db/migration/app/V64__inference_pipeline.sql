ALTER TABLE model_inference_run ADD (
    pipeline_version_id VARCHAR(36) REFERENCES pipeline_version(pipeline_version_id),
    pipeline_run_id VARCHAR(36) UNIQUE REFERENCES pipeline_run(pipeline_run_id),
    use_gpu BOOLEAN
);

EXECUTE IMMEDIATE (
    SELECT 'ALTER TABLE model_inference_input DROP CONSTRAINT ' || c.constraint_name
    FROM information_schema.table_constraints c
    JOIN information_schema.constraint_column_usage u USING (constraint_schema, constraint_name)
    WHERE c.table_schema = CURRENT_SCHEMA AND c.table_name = 'MODEL_INFERENCE_INPUT'
      AND c.constraint_type = 'CHECK' AND u.column_name = 'KIND'
);
ALTER TABLE model_inference_input ADD CONSTRAINT ck_inference_input_source
    CHECK ((artifact_id IS NOT NULL AND dataset_id IS NULL AND version_id IS NULL AND kind IS NULL)
        OR (artifact_id IS NULL AND dataset_id IS NOT NULL AND version_id IS NOT NULL AND kind IS NOT NULL AND kind IN ('images','files','both')));
