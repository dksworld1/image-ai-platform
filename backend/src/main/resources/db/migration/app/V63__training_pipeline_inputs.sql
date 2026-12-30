ALTER TABLE model_training_run ADD COLUMN pipeline_version_id VARCHAR(36) REFERENCES pipeline_version(pipeline_version_id);
ALTER TABLE model_training_run ALTER COLUMN dataset_id DROP NOT NULL;
ALTER TABLE model_training_run ALTER COLUMN dataset_version_id DROP NOT NULL;
ALTER TABLE model_training_run ALTER COLUMN label_version_id DROP NOT NULL;
ALTER TABLE model_training_run ALTER COLUMN label_artifact_id DROP NOT NULL;

CREATE TABLE model_training_run_input (
    run_id VARCHAR(36) NOT NULL REFERENCES model_training_run(run_id),
    pipeline_input_id VARCHAR(36) NOT NULL REFERENCES pipeline_input(pipeline_input_id),
    source_type VARCHAR(16) NOT NULL CHECK (source_type IN ('artifact','dataset','labels')),
    dataset_id VARCHAR(36) REFERENCES dataset(dataset_id),
    version_id VARCHAR(36) REFERENCES dataset_version(version_id),
    dataset_kind VARCHAR(10) CHECK (dataset_kind IN ('images','files','both')),
    label_version_id VARCHAR(36),
    artifact_id VARCHAR(36) REFERENCES artifact(artifact_id),
    created_at TIMESTAMP WITH TIME ZONE NOT NULL,
    updated_at TIMESTAMP WITH TIME ZONE NOT NULL,
    created_by VARCHAR(100) NOT NULL,
    updated_by VARCHAR(100) NOT NULL,
    PRIMARY KEY(run_id,pipeline_input_id)
);
