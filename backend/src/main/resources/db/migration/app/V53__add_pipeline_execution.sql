CREATE TABLE pipeline_run (
    pipeline_run_id VARCHAR(36) PRIMARY KEY,
    pipeline_version_id VARCHAR(36) NOT NULL REFERENCES pipeline_version(pipeline_version_id),
    workspace_id VARCHAR(36) NOT NULL REFERENCES workspace(workspace_id),
    status VARCHAR(20) NOT NULL CHECK (status IN ('RUNNING','SUCCEEDED','FAILED')),
    error VARCHAR(2000),
    started_at TIMESTAMP WITH TIME ZONE NOT NULL,
    finished_at TIMESTAMP WITH TIME ZONE,
    created_at TIMESTAMP WITH TIME ZONE NOT NULL,
    updated_at TIMESTAMP WITH TIME ZONE NOT NULL,
    created_by VARCHAR(100) NOT NULL,
    updated_by VARCHAR(100) NOT NULL
);
CREATE INDEX idx_pipeline_run_status ON pipeline_run(status);
CREATE TABLE pipeline_run_input (
    pipeline_run_input_id VARCHAR(36) PRIMARY KEY,
    pipeline_run_id VARCHAR(36) NOT NULL REFERENCES pipeline_run(pipeline_run_id),
    pipeline_input_id VARCHAR(36) NOT NULL REFERENCES pipeline_input(pipeline_input_id),
    artifact_id VARCHAR(36) NOT NULL REFERENCES artifact(artifact_id),
    created_at TIMESTAMP WITH TIME ZONE NOT NULL,
    updated_at TIMESTAMP WITH TIME ZONE NOT NULL,
    created_by VARCHAR(100) NOT NULL,
    updated_by VARCHAR(100) NOT NULL,
    UNIQUE(pipeline_run_id,pipeline_input_id)
);
ALTER TABLE stage_run ADD COLUMN pipeline_run_id VARCHAR(36) REFERENCES pipeline_run(pipeline_run_id);
ALTER TABLE stage_run ADD COLUMN stage_node_id VARCHAR(36) REFERENCES pipeline_stage_node(stage_node_id);
ALTER TABLE stage_run ADD CONSTRAINT ck_stage_run_pipeline_pair CHECK (
    (pipeline_run_id IS NULL AND stage_node_id IS NULL) OR
    (pipeline_run_id IS NOT NULL AND stage_node_id IS NOT NULL)
);
ALTER TABLE stage_run ADD CONSTRAINT uq_stage_run_pipeline_node UNIQUE(pipeline_run_id,stage_node_id);
CREATE TABLE pipeline_run_output (
    pipeline_run_output_id VARCHAR(36) PRIMARY KEY,
    pipeline_run_id VARCHAR(36) NOT NULL REFERENCES pipeline_run(pipeline_run_id),
    pipeline_output_id VARCHAR(36) NOT NULL REFERENCES pipeline_output(pipeline_output_id),
    artifact_id VARCHAR(36) NOT NULL REFERENCES artifact(artifact_id),
    created_at TIMESTAMP WITH TIME ZONE NOT NULL,
    updated_at TIMESTAMP WITH TIME ZONE NOT NULL,
    created_by VARCHAR(100) NOT NULL,
    updated_by VARCHAR(100) NOT NULL,
    UNIQUE(pipeline_run_id,pipeline_output_id)
);
