ALTER TABLE processor_attempt_output ADD CONSTRAINT uq_attempt_output_artifact UNIQUE(attempt_output_id,artifact_id);

CREATE TABLE artifact_provenance (
    artifact_id VARCHAR(36) PRIMARY KEY REFERENCES artifact(artifact_id),
    origin_type VARCHAR(24) NOT NULL,
    attempt_output_id VARCHAR(36) UNIQUE,
    dataset_id VARCHAR(36),
    dataset_version_id VARCHAR(36),
    dataset_name VARCHAR(200),
    dataset_version_no INTEGER,
    dataset_kind VARCHAR(10),
    label_version_id VARCHAR(36),
    label_name VARCHAR(200),
    label_version_no INTEGER,
    recorded_via VARCHAR(16) NOT NULL CHECK(recorded_via IN ('CAPTURED','BACKFILL')),
    created_at TIMESTAMP WITH TIME ZONE NOT NULL,
    updated_at TIMESTAMP WITH TIME ZONE NOT NULL,
    created_by VARCHAR(100) NOT NULL,
    updated_by VARCHAR(100) NOT NULL,
    FOREIGN KEY(attempt_output_id,artifact_id) REFERENCES processor_attempt_output(attempt_output_id,artifact_id),
    CHECK (
        (origin_type IN ('PROCESSOR_OUTPUT','IMPORT') AND (origin_type='IMPORT')=(attempt_output_id IS NULL)
          AND dataset_id IS NULL AND dataset_version_id IS NULL AND dataset_kind IS NULL AND label_version_id IS NULL
          AND dataset_name IS NULL AND dataset_version_no IS NULL AND label_name IS NULL AND label_version_no IS NULL)
        OR (attempt_output_id IS NULL AND dataset_id IS NOT NULL AND dataset_version_id IS NOT NULL AND
          ((origin_type='DATASET_VERSION' AND dataset_kind IS NOT NULL AND dataset_kind IN ('images','files','both')
            AND label_version_id IS NULL AND label_name IS NULL AND label_version_no IS NULL)
          OR (origin_type='LABEL_VERSION' AND label_version_id IS NOT NULL AND dataset_kind IS NULL)))
    )
);
CREATE INDEX idx_artifact_selection ON artifact(workspace_id,status,created_at,artifact_id);
CREATE INDEX idx_provenance_dataset ON artifact_provenance(dataset_version_id);
CREATE INDEX idx_provenance_label ON artifact_provenance(label_version_id);
CREATE INDEX idx_pipeline_input_usage ON pipeline_run_input(artifact_id,pipeline_run_id);
CREATE INDEX idx_pipeline_output_usage ON pipeline_run_output(artifact_id,pipeline_run_id);
