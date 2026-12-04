CREATE TABLE pipeline (
    pipeline_id VARCHAR(36) PRIMARY KEY,
    workspace_id VARCHAR(36) NOT NULL,
    name VARCHAR(200) NOT NULL,
    description VARCHAR(2000),
    created_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP,
    created_by VARCHAR(100) NOT NULL DEFAULT '0',
    updated_by VARCHAR(100) NOT NULL DEFAULT '0',
    CONSTRAINT fk_pipeline_workspace_id FOREIGN KEY (workspace_id) REFERENCES workspace(workspace_id) ON DELETE NO ACTION ON UPDATE NO ACTION
);

CREATE TABLE pipeline_version (
    pipeline_version_id VARCHAR(36) PRIMARY KEY,
    pipeline_id VARCHAR(36) NOT NULL,
    version_no INTEGER NOT NULL,
    status VARCHAR(20) NOT NULL,
    revision BIGINT NOT NULL,
    viewport_x DECIMAL(18,4) NOT NULL,
    viewport_y DECIMAL(18,4) NOT NULL,
    viewport_zoom DECIMAL(18,4) NOT NULL,
    created_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP,
    created_by VARCHAR(100) NOT NULL DEFAULT '0',
    updated_by VARCHAR(100) NOT NULL DEFAULT '0',
    CONSTRAINT fk_pipeline_version_pipeline_id FOREIGN KEY (pipeline_id) REFERENCES pipeline(pipeline_id) ON DELETE NO ACTION ON UPDATE NO ACTION,
    UNIQUE(pipeline_id,version_no),
    CHECK (status IN ('DRAFT','PUBLISHED')),
    CHECK (version_no > 0 AND revision >= 0 AND viewport_zoom > 0)
);

CREATE TABLE pipeline_stage_node (
    stage_node_id VARCHAR(36) PRIMARY KEY,
    pipeline_version_id VARCHAR(36) NOT NULL,
    client_key VARCHAR(100) NOT NULL,
    stage_version_id VARCHAR(36) NOT NULL,
    label VARCHAR(200) NOT NULL,
    position_x DECIMAL(18,4) NOT NULL,
    position_y DECIMAL(18,4) NOT NULL,
    created_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP,
    created_by VARCHAR(100) NOT NULL DEFAULT '0',
    updated_by VARCHAR(100) NOT NULL DEFAULT '0',
    CONSTRAINT fk_pipeline_stage_node_pipeline_version_id FOREIGN KEY (pipeline_version_id) REFERENCES pipeline_version(pipeline_version_id) ON DELETE NO ACTION ON UPDATE NO ACTION,
    CONSTRAINT fk_pipeline_stage_node_stage_version_id FOREIGN KEY (stage_version_id) REFERENCES stage_version(stage_version_id) ON DELETE NO ACTION ON UPDATE NO ACTION,
    UNIQUE(pipeline_version_id,client_key)
);

CREATE TABLE pipeline_input (
    pipeline_input_id VARCHAR(36) PRIMARY KEY,
    pipeline_version_id VARCHAR(36) NOT NULL,
    input_name VARCHAR(100) NOT NULL,
    description VARCHAR(2000),
    position_x DECIMAL(18,4) NOT NULL,
    position_y DECIMAL(18,4) NOT NULL,
    created_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP,
    created_by VARCHAR(100) NOT NULL DEFAULT '0',
    updated_by VARCHAR(100) NOT NULL DEFAULT '0',
    CONSTRAINT fk_pipeline_input_pipeline_version_id FOREIGN KEY (pipeline_version_id) REFERENCES pipeline_version(pipeline_version_id) ON DELETE NO ACTION ON UPDATE NO ACTION,
    UNIQUE(pipeline_version_id,input_name)
);

CREATE TABLE pipeline_stage_edge (
    edge_id VARCHAR(36) PRIMARY KEY,
    pipeline_version_id VARCHAR(36) NOT NULL,
    source_stage_node_id VARCHAR(36) NOT NULL,
    source_stage_output_id VARCHAR(36) NOT NULL,
    target_stage_node_id VARCHAR(36) NOT NULL,
    target_stage_input_id VARCHAR(36) NOT NULL,
    created_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP,
    created_by VARCHAR(100) NOT NULL DEFAULT '0',
    updated_by VARCHAR(100) NOT NULL DEFAULT '0',
    CONSTRAINT fk_pipeline_stage_edge_pipeline_version_id FOREIGN KEY (pipeline_version_id) REFERENCES pipeline_version(pipeline_version_id) ON DELETE NO ACTION ON UPDATE NO ACTION,
    CONSTRAINT fk_pipeline_stage_edge_source_stage_node_id FOREIGN KEY (source_stage_node_id) REFERENCES pipeline_stage_node(stage_node_id) ON DELETE NO ACTION ON UPDATE NO ACTION,
    CONSTRAINT fk_pipeline_stage_edge_source_stage_output_id FOREIGN KEY (source_stage_output_id) REFERENCES stage_output(stage_output_id) ON DELETE NO ACTION ON UPDATE NO ACTION,
    CONSTRAINT fk_pipeline_stage_edge_target_stage_node_id FOREIGN KEY (target_stage_node_id) REFERENCES pipeline_stage_node(stage_node_id) ON DELETE NO ACTION ON UPDATE NO ACTION,
    CONSTRAINT fk_pipeline_stage_edge_target_stage_input_id FOREIGN KEY (target_stage_input_id) REFERENCES stage_input(stage_input_id) ON DELETE NO ACTION ON UPDATE NO ACTION,
    UNIQUE(target_stage_node_id,target_stage_input_id)
);

CREATE TABLE pipeline_input_binding (
    binding_id VARCHAR(36) PRIMARY KEY,
    pipeline_input_id VARCHAR(36) NOT NULL,
    target_stage_node_id VARCHAR(36) NOT NULL,
    target_stage_input_id VARCHAR(36) NOT NULL,
    created_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP,
    created_by VARCHAR(100) NOT NULL DEFAULT '0',
    updated_by VARCHAR(100) NOT NULL DEFAULT '0',
    CONSTRAINT fk_pipeline_input_binding_pipeline_input_id FOREIGN KEY (pipeline_input_id) REFERENCES pipeline_input(pipeline_input_id) ON DELETE NO ACTION ON UPDATE NO ACTION,
    CONSTRAINT fk_pipeline_input_binding_target_stage_node_id FOREIGN KEY (target_stage_node_id) REFERENCES pipeline_stage_node(stage_node_id) ON DELETE NO ACTION ON UPDATE NO ACTION,
    CONSTRAINT fk_pipeline_input_binding_target_stage_input_id FOREIGN KEY (target_stage_input_id) REFERENCES stage_input(stage_input_id) ON DELETE NO ACTION ON UPDATE NO ACTION,
    UNIQUE(target_stage_node_id,target_stage_input_id)
);

CREATE TABLE pipeline_output (
    pipeline_output_id VARCHAR(36) PRIMARY KEY,
    pipeline_version_id VARCHAR(36) NOT NULL,
    output_name VARCHAR(100) NOT NULL,
    source_stage_node_id VARCHAR(36) NOT NULL,
    source_stage_output_id VARCHAR(36) NOT NULL,
    position_x DECIMAL(18,4) NOT NULL,
    position_y DECIMAL(18,4) NOT NULL,
    created_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP,
    created_by VARCHAR(100) NOT NULL DEFAULT '0',
    updated_by VARCHAR(100) NOT NULL DEFAULT '0',
    CONSTRAINT fk_pipeline_output_pipeline_version_id FOREIGN KEY (pipeline_version_id) REFERENCES pipeline_version(pipeline_version_id) ON DELETE NO ACTION ON UPDATE NO ACTION,
    CONSTRAINT fk_pipeline_output_source_stage_node_id FOREIGN KEY (source_stage_node_id) REFERENCES pipeline_stage_node(stage_node_id) ON DELETE NO ACTION ON UPDATE NO ACTION,
    CONSTRAINT fk_pipeline_output_source_stage_output_id FOREIGN KEY (source_stage_output_id) REFERENCES stage_output(stage_output_id) ON DELETE NO ACTION ON UPDATE NO ACTION,
    UNIQUE(pipeline_version_id,output_name)
);

CREATE INDEX idx_pipeline_workspace ON pipeline(workspace_id);
CREATE INDEX idx_pipeline_stage_version ON pipeline_stage_node(stage_version_id);
CREATE INDEX idx_pipeline_edge_version ON pipeline_stage_edge(pipeline_version_id);
CREATE INDEX idx_pipeline_edge_source ON pipeline_stage_edge(source_stage_node_id);
CREATE INDEX idx_pipeline_binding_input ON pipeline_input_binding(pipeline_input_id);
CREATE INDEX idx_pipeline_output_source ON pipeline_output(source_stage_node_id);
