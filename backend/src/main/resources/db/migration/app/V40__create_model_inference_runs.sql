CREATE TABLE model_inference_run (
    run_id VARCHAR(36) PRIMARY KEY,
    workspace_id VARCHAR(36) NOT NULL REFERENCES workspace(workspace_id),
    name VARCHAR(200) NOT NULL,
    stage_version_id VARCHAR(36) NOT NULL REFERENCES stage_version(stage_version_id),
    stage_run_id VARCHAR(36) REFERENCES stage_run(run_id),
    status VARCHAR(20) NOT NULL CHECK (status IN ('QUEUED','RUNNING','SUCCEEDED','FAILED')),
    error VARCHAR(2000),
    started_at TIMESTAMP WITH TIME ZONE,
    finished_at TIMESTAMP WITH TIME ZONE,
    created_at TIMESTAMP WITH TIME ZONE NOT NULL,
    updated_at TIMESTAMP WITH TIME ZONE NOT NULL,
    created_by VARCHAR(100) NOT NULL,
    updated_by VARCHAR(100) NOT NULL
);
CREATE INDEX idx_model_inference_workspace ON model_inference_run(workspace_id,created_at);
CREATE INDEX idx_model_inference_stage_run ON model_inference_run(stage_run_id);
CREATE TABLE model_inference_input (
    run_id VARCHAR(36) NOT NULL REFERENCES model_inference_run(run_id),
    port_name VARCHAR(100) NOT NULL,
    artifact_id VARCHAR(36) REFERENCES artifact(artifact_id),
    dataset_id VARCHAR(36) REFERENCES dataset(dataset_id),
    version_id VARCHAR(36) REFERENCES dataset_version(version_id),
    kind VARCHAR(10),
    display_name VARCHAR(1000) NOT NULL,
    created_at TIMESTAMP WITH TIME ZONE NOT NULL,
    updated_at TIMESTAMP WITH TIME ZONE NOT NULL,
    created_by VARCHAR(100) NOT NULL,
    updated_by VARCHAR(100) NOT NULL,
    PRIMARY KEY (run_id,port_name),
    CHECK ((artifact_id IS NOT NULL AND dataset_id IS NULL AND version_id IS NULL AND kind IS NULL)
        OR (artifact_id IS NULL AND dataset_id IS NOT NULL AND version_id IS NOT NULL AND kind IS NOT NULL AND kind IN ('images','files')))
);
CREATE INDEX idx_model_inference_input_artifact ON model_inference_input(artifact_id);
CREATE INDEX idx_model_inference_input_version ON model_inference_input(version_id);
