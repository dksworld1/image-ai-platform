CREATE TABLE model_training_run (
    run_id VARCHAR(36) PRIMARY KEY,
    workspace_id VARCHAR(36) NOT NULL REFERENCES workspace(workspace_id),
    name VARCHAR(200) NOT NULL,
    dataset_id VARCHAR(36) NOT NULL REFERENCES dataset(dataset_id),
    dataset_version_id VARCHAR(36) NOT NULL REFERENCES dataset_version(version_id),
    label_version_id VARCHAR(36) NOT NULL,
    label_artifact_id VARCHAR(36) NOT NULL REFERENCES artifact(artifact_id),
    stage_version_id VARCHAR(36) NOT NULL REFERENCES stage_version(stage_version_id),
    stage_run_id VARCHAR(36) REFERENCES stage_run(run_id),
    status VARCHAR(20) NOT NULL CHECK (status IN ('QUEUED','RUNNING','SUCCEEDED','FAILED')),
    error VARCHAR(2000),
    started_at TIMESTAMP WITH TIME ZONE,
    finished_at TIMESTAMP WITH TIME ZONE,
    created_at TIMESTAMP WITH TIME ZONE NOT NULL,
    updated_at TIMESTAMP WITH TIME ZONE NOT NULL,
    created_by VARCHAR(100) NOT NULL,
    updated_by VARCHAR(100) NOT NULL,
    FOREIGN KEY (label_version_id,dataset_version_id) REFERENCES dataset_label_version(label_version_id,version_id)
);
CREATE INDEX idx_model_training_workspace ON model_training_run(workspace_id,created_at);
CREATE INDEX idx_model_training_stage_run ON model_training_run(stage_run_id);
CREATE INDEX idx_model_training_dataset_version ON model_training_run(dataset_version_id);
