CREATE TABLE stage_run (
    run_id VARCHAR(36) PRIMARY KEY,
    stage_version_id VARCHAR(36) NOT NULL,
    workspace_id VARCHAR(36) NOT NULL,
    status VARCHAR(20) NOT NULL,
    error VARCHAR(2000),
    started_at TIMESTAMP WITH TIME ZONE NOT NULL,
    finished_at TIMESTAMP WITH TIME ZONE,
    created_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP,
    created_by VARCHAR(100) NOT NULL DEFAULT '0',
    updated_by VARCHAR(100) NOT NULL DEFAULT '0',
    FOREIGN KEY (stage_version_id) REFERENCES stage_version(stage_version_id) ON DELETE NO ACTION ON UPDATE NO ACTION,
    FOREIGN KEY (workspace_id) REFERENCES workspace(workspace_id) ON DELETE NO ACTION ON UPDATE NO ACTION,
    CHECK(status IN ('RUNNING','SUCCEEDED','FAILED'))
);

CREATE TABLE processor_run (
    processor_run_id VARCHAR(36) PRIMARY KEY,
    run_id VARCHAR(36) NOT NULL,
    processor_node_id VARCHAR(36) NOT NULL,
    processor_version_id VARCHAR(36) NOT NULL,
    status VARCHAR(20) NOT NULL,
    parameters_json CLOB NOT NULL,
    created_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP,
    created_by VARCHAR(100) NOT NULL DEFAULT '0',
    updated_by VARCHAR(100) NOT NULL DEFAULT '0',
    FOREIGN KEY (run_id) REFERENCES stage_run(run_id) ON DELETE NO ACTION ON UPDATE NO ACTION,
    FOREIGN KEY (processor_node_id) REFERENCES stage_processor_node(processor_node_id) ON DELETE NO ACTION ON UPDATE NO ACTION,
    FOREIGN KEY (processor_version_id) REFERENCES processor_version(processor_version_id) ON DELETE NO ACTION ON UPDATE NO ACTION,
    UNIQUE(run_id,processor_node_id),
    CHECK(status IN ('WAITING','RUNNING','SUCCEEDED','FAILED','SKIPPED'))
);

CREATE TABLE processor_attempt (
    attempt_id VARCHAR(36) PRIMARY KEY,
    processor_run_id VARCHAR(36) NOT NULL,
    attempt_number INTEGER NOT NULL,
    status VARCHAR(20) NOT NULL,
    exit_code INTEGER,
    stdout_text CLOB NOT NULL,
    stderr_text CLOB NOT NULL,
    error VARCHAR(2000),
    started_at TIMESTAMP WITH TIME ZONE NOT NULL,
    finished_at TIMESTAMP WITH TIME ZONE,
    created_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP,
    created_by VARCHAR(100) NOT NULL DEFAULT '0',
    updated_by VARCHAR(100) NOT NULL DEFAULT '0',
    FOREIGN KEY (processor_run_id) REFERENCES processor_run(processor_run_id) ON DELETE NO ACTION ON UPDATE NO ACTION,
    UNIQUE(processor_run_id,attempt_number),
    CHECK(attempt_number > 0),
    CHECK(status IN ('RUNNING','SUCCEEDED','FAILED','TIMED_OUT'))
);

CREATE TABLE stage_run_input (
    run_input_id VARCHAR(36) PRIMARY KEY,
    run_id VARCHAR(36) NOT NULL,
    stage_input_id VARCHAR(36) NOT NULL,
    artifact_id VARCHAR(36) NOT NULL,
    dataset_id VARCHAR(36),
    dataset_version_id VARCHAR(36),
    created_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP,
    created_by VARCHAR(100) NOT NULL DEFAULT '0',
    updated_by VARCHAR(100) NOT NULL DEFAULT '0',
    FOREIGN KEY (run_id) REFERENCES stage_run(run_id) ON DELETE NO ACTION ON UPDATE NO ACTION,
    FOREIGN KEY (stage_input_id) REFERENCES stage_input(stage_input_id) ON DELETE NO ACTION ON UPDATE NO ACTION,
    FOREIGN KEY (artifact_id) REFERENCES artifact(artifact_id) ON DELETE NO ACTION ON UPDATE NO ACTION,
    FOREIGN KEY (dataset_id) REFERENCES dataset(dataset_id) ON DELETE NO ACTION ON UPDATE NO ACTION,
    FOREIGN KEY (dataset_version_id) REFERENCES dataset_version(version_id) ON DELETE NO ACTION ON UPDATE NO ACTION,
    UNIQUE(run_id,stage_input_id),
    CHECK ((dataset_id IS NULL AND dataset_version_id IS NULL) OR (dataset_id IS NOT NULL AND dataset_version_id IS NOT NULL))
);

CREATE TABLE processor_attempt_input (
    attempt_input_id VARCHAR(36) PRIMARY KEY,
    attempt_id VARCHAR(36) NOT NULL,
    processor_input_id VARCHAR(36) NOT NULL,
    artifact_id VARCHAR(36) NOT NULL,
    created_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP,
    created_by VARCHAR(100) NOT NULL DEFAULT '0',
    updated_by VARCHAR(100) NOT NULL DEFAULT '0',
    FOREIGN KEY (attempt_id) REFERENCES processor_attempt(attempt_id) ON DELETE NO ACTION ON UPDATE NO ACTION,
    FOREIGN KEY (processor_input_id) REFERENCES processor_input(processor_input_id) ON DELETE NO ACTION ON UPDATE NO ACTION,
    FOREIGN KEY (artifact_id) REFERENCES artifact(artifact_id) ON DELETE NO ACTION ON UPDATE NO ACTION,
    UNIQUE(attempt_id,processor_input_id)
);

CREATE TABLE processor_attempt_output (
    attempt_output_id VARCHAR(36) PRIMARY KEY,
    attempt_id VARCHAR(36) NOT NULL,
    processor_output_id VARCHAR(36) NOT NULL,
    artifact_id VARCHAR(36) NOT NULL,
    created_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP,
    created_by VARCHAR(100) NOT NULL DEFAULT '0',
    updated_by VARCHAR(100) NOT NULL DEFAULT '0',
    FOREIGN KEY (attempt_id) REFERENCES processor_attempt(attempt_id) ON DELETE NO ACTION ON UPDATE NO ACTION,
    FOREIGN KEY (processor_output_id) REFERENCES processor_output(processor_output_id) ON DELETE NO ACTION ON UPDATE NO ACTION,
    FOREIGN KEY (artifact_id) REFERENCES artifact(artifact_id) ON DELETE NO ACTION ON UPDATE NO ACTION,
    UNIQUE(attempt_id,processor_output_id)
);

CREATE TABLE stage_run_output (
    run_output_id VARCHAR(36) PRIMARY KEY,
    run_id VARCHAR(36) NOT NULL,
    stage_output_id VARCHAR(36) NOT NULL,
    artifact_id VARCHAR(36) NOT NULL,
    created_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP,
    created_by VARCHAR(100) NOT NULL DEFAULT '0',
    updated_by VARCHAR(100) NOT NULL DEFAULT '0',
    FOREIGN KEY (run_id) REFERENCES stage_run(run_id) ON DELETE NO ACTION ON UPDATE NO ACTION,
    FOREIGN KEY (stage_output_id) REFERENCES stage_output(stage_output_id) ON DELETE NO ACTION ON UPDATE NO ACTION,
    FOREIGN KEY (artifact_id) REFERENCES artifact(artifact_id) ON DELETE NO ACTION ON UPDATE NO ACTION,
    UNIQUE(run_id,stage_output_id)
);

CREATE INDEX idx_stage_run_version ON stage_run(stage_version_id);

CREATE INDEX idx_stage_run_workspace ON stage_run(workspace_id);

CREATE INDEX idx_processor_run_version ON processor_run(processor_version_id);

CREATE INDEX idx_stage_run_input_artifact ON stage_run_input(artifact_id);

CREATE INDEX idx_processor_attempt_input_artifact ON processor_attempt_input(artifact_id);

CREATE INDEX idx_processor_attempt_output_artifact ON processor_attempt_output(artifact_id);

CREATE INDEX idx_stage_run_output_artifact ON stage_run_output(artifact_id);
