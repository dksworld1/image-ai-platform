CREATE TABLE processor (
    processor_id VARCHAR(36) PRIMARY KEY,
    workspace_id VARCHAR(36) NOT NULL,
    name VARCHAR(200) NOT NULL,
    description VARCHAR(2000),
    created_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP,
    created_by VARCHAR(100) NOT NULL DEFAULT '0',
    updated_by VARCHAR(100) NOT NULL DEFAULT '0',
    CONSTRAINT fk_processor_workspace_id FOREIGN KEY (workspace_id) REFERENCES workspace(workspace_id) ON DELETE NO ACTION ON UPDATE NO ACTION
);

CREATE TABLE processor_version (
    processor_version_id VARCHAR(36) PRIMARY KEY,
    processor_id VARCHAR(36) NOT NULL,
    version_no INTEGER NOT NULL CHECK (version_no > 0),
    status VARCHAR(20) NOT NULL CHECK (status IN ('DRAFT','PUBLISHED')),
    execution_type VARCHAR(30) NOT NULL CHECK (execution_type = 'PYTHON_SCRIPT'),
    code_ref VARCHAR(500) NOT NULL,
    entry_point VARCHAR(500) NOT NULL,
    runtime_ref VARCHAR(200) NOT NULL,
    contract_version VARCHAR(30) NOT NULL,
    parameter_defaults_json CLOB NOT NULL,
    created_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP,
    created_by VARCHAR(100) NOT NULL DEFAULT '0',
    updated_by VARCHAR(100) NOT NULL DEFAULT '0',
    UNIQUE(processor_id,version_no),
    CONSTRAINT fk_processor_version_processor_id FOREIGN KEY (processor_id) REFERENCES processor(processor_id) ON DELETE NO ACTION ON UPDATE NO ACTION
);

CREATE TABLE processor_input (
    processor_input_id VARCHAR(36) PRIMARY KEY,
    processor_version_id VARCHAR(36) NOT NULL,
    port_name VARCHAR(100) NOT NULL,
    description VARCHAR(2000),
    required BOOLEAN NOT NULL,
    constraints_json CLOB,
    created_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP,
    created_by VARCHAR(100) NOT NULL DEFAULT '0',
    updated_by VARCHAR(100) NOT NULL DEFAULT '0',
    UNIQUE(processor_version_id,port_name),
    CONSTRAINT fk_processor_input_processor_version_id FOREIGN KEY (processor_version_id) REFERENCES processor_version(processor_version_id) ON DELETE NO ACTION ON UPDATE NO ACTION
);

CREATE TABLE processor_output (
    processor_output_id VARCHAR(36) PRIMARY KEY,
    processor_version_id VARCHAR(36) NOT NULL,
    port_name VARCHAR(100) NOT NULL,
    description VARCHAR(2000),
    constraints_json CLOB,
    created_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP,
    created_by VARCHAR(100) NOT NULL DEFAULT '0',
    updated_by VARCHAR(100) NOT NULL DEFAULT '0',
    UNIQUE(processor_version_id,port_name),
    CONSTRAINT fk_processor_output_processor_version_id FOREIGN KEY (processor_version_id) REFERENCES processor_version(processor_version_id) ON DELETE NO ACTION ON UPDATE NO ACTION
);

CREATE TABLE stage (
    stage_id VARCHAR(36) PRIMARY KEY,
    workspace_id VARCHAR(36) NOT NULL,
    name VARCHAR(200) NOT NULL,
    description VARCHAR(2000),
    created_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP,
    created_by VARCHAR(100) NOT NULL DEFAULT '0',
    updated_by VARCHAR(100) NOT NULL DEFAULT '0',
    CONSTRAINT fk_stage_workspace_id FOREIGN KEY (workspace_id) REFERENCES workspace(workspace_id) ON DELETE NO ACTION ON UPDATE NO ACTION
);

CREATE TABLE stage_version (
    stage_version_id VARCHAR(36) PRIMARY KEY,
    stage_id VARCHAR(36) NOT NULL,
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
    CONSTRAINT fk_stage_version_stage_id FOREIGN KEY (stage_id) REFERENCES stage(stage_id) ON DELETE NO ACTION ON UPDATE NO ACTION,
    UNIQUE(stage_id,version_no),
    CHECK (status IN ('DRAFT','PUBLISHED')),
    CHECK (version_no > 0 AND revision >= 0 AND viewport_zoom > 0)
);

CREATE TABLE stage_processor_node (
    processor_node_id VARCHAR(36) PRIMARY KEY,
    stage_version_id VARCHAR(36) NOT NULL,
    client_key VARCHAR(100) NOT NULL,
    processor_version_id VARCHAR(36) NOT NULL,
    label VARCHAR(200) NOT NULL,
    position_x DECIMAL(18,4) NOT NULL,
    position_y DECIMAL(18,4) NOT NULL,
    parameters_json CLOB NOT NULL,
    created_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP,
    created_by VARCHAR(100) NOT NULL DEFAULT '0',
    updated_by VARCHAR(100) NOT NULL DEFAULT '0',
    CONSTRAINT fk_stage_processor_node_stage_version_id FOREIGN KEY (stage_version_id) REFERENCES stage_version(stage_version_id) ON DELETE NO ACTION ON UPDATE NO ACTION,
    CONSTRAINT fk_stage_processor_node_processor_version_id FOREIGN KEY (processor_version_id) REFERENCES processor_version(processor_version_id) ON DELETE NO ACTION ON UPDATE NO ACTION,
    UNIQUE(stage_version_id,client_key)
);

CREATE TABLE stage_input (
    stage_input_id VARCHAR(36) PRIMARY KEY,
    stage_version_id VARCHAR(36) NOT NULL,
    input_name VARCHAR(100) NOT NULL,
    description VARCHAR(2000),
    position_x DECIMAL(18,4) NOT NULL,
    position_y DECIMAL(18,4) NOT NULL,
    created_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP,
    created_by VARCHAR(100) NOT NULL DEFAULT '0',
    updated_by VARCHAR(100) NOT NULL DEFAULT '0',
    CONSTRAINT fk_stage_input_stage_version_id FOREIGN KEY (stage_version_id) REFERENCES stage_version(stage_version_id) ON DELETE NO ACTION ON UPDATE NO ACTION,
    UNIQUE(stage_version_id,input_name)
);

CREATE TABLE stage_processor_edge (
    edge_id VARCHAR(36) PRIMARY KEY,
    stage_version_id VARCHAR(36) NOT NULL,
    source_processor_node_id VARCHAR(36) NOT NULL,
    source_processor_output_id VARCHAR(36) NOT NULL,
    target_processor_node_id VARCHAR(36) NOT NULL,
    target_processor_input_id VARCHAR(36) NOT NULL,
    created_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP,
    created_by VARCHAR(100) NOT NULL DEFAULT '0',
    updated_by VARCHAR(100) NOT NULL DEFAULT '0',
    CONSTRAINT fk_stage_processor_edge_stage_version_id FOREIGN KEY (stage_version_id) REFERENCES stage_version(stage_version_id) ON DELETE NO ACTION ON UPDATE NO ACTION,
    CONSTRAINT fk_stage_processor_edge_source_processor_node_id FOREIGN KEY (source_processor_node_id) REFERENCES stage_processor_node(processor_node_id) ON DELETE NO ACTION ON UPDATE NO ACTION,
    CONSTRAINT fk_stage_processor_edge_source_processor_output_id FOREIGN KEY (source_processor_output_id) REFERENCES processor_output(processor_output_id) ON DELETE NO ACTION ON UPDATE NO ACTION,
    CONSTRAINT fk_stage_processor_edge_target_processor_node_id FOREIGN KEY (target_processor_node_id) REFERENCES stage_processor_node(processor_node_id) ON DELETE NO ACTION ON UPDATE NO ACTION,
    CONSTRAINT fk_stage_processor_edge_target_processor_input_id FOREIGN KEY (target_processor_input_id) REFERENCES processor_input(processor_input_id) ON DELETE NO ACTION ON UPDATE NO ACTION,
    UNIQUE(target_processor_node_id,target_processor_input_id)
);

CREATE TABLE stage_input_binding (
    binding_id VARCHAR(36) PRIMARY KEY,
    stage_input_id VARCHAR(36) NOT NULL,
    target_processor_node_id VARCHAR(36) NOT NULL,
    target_processor_input_id VARCHAR(36) NOT NULL,
    created_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP,
    created_by VARCHAR(100) NOT NULL DEFAULT '0',
    updated_by VARCHAR(100) NOT NULL DEFAULT '0',
    CONSTRAINT fk_stage_input_binding_stage_input_id FOREIGN KEY (stage_input_id) REFERENCES stage_input(stage_input_id) ON DELETE NO ACTION ON UPDATE NO ACTION,
    CONSTRAINT fk_stage_input_binding_target_processor_node_id FOREIGN KEY (target_processor_node_id) REFERENCES stage_processor_node(processor_node_id) ON DELETE NO ACTION ON UPDATE NO ACTION,
    CONSTRAINT fk_stage_input_binding_target_processor_input_id FOREIGN KEY (target_processor_input_id) REFERENCES processor_input(processor_input_id) ON DELETE NO ACTION ON UPDATE NO ACTION,
    UNIQUE(target_processor_node_id,target_processor_input_id)
);

CREATE TABLE stage_output (
    stage_output_id VARCHAR(36) PRIMARY KEY,
    stage_version_id VARCHAR(36) NOT NULL,
    output_name VARCHAR(100) NOT NULL,
    source_processor_node_id VARCHAR(36) NOT NULL,
    source_processor_output_id VARCHAR(36) NOT NULL,
    position_x DECIMAL(18,4) NOT NULL,
    position_y DECIMAL(18,4) NOT NULL,
    created_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP,
    created_by VARCHAR(100) NOT NULL DEFAULT '0',
    updated_by VARCHAR(100) NOT NULL DEFAULT '0',
    CONSTRAINT fk_stage_output_stage_version_id FOREIGN KEY (stage_version_id) REFERENCES stage_version(stage_version_id) ON DELETE NO ACTION ON UPDATE NO ACTION,
    CONSTRAINT fk_stage_output_source_processor_node_id FOREIGN KEY (source_processor_node_id) REFERENCES stage_processor_node(processor_node_id) ON DELETE NO ACTION ON UPDATE NO ACTION,
    CONSTRAINT fk_stage_output_source_processor_output_id FOREIGN KEY (source_processor_output_id) REFERENCES processor_output(processor_output_id) ON DELETE NO ACTION ON UPDATE NO ACTION,
    UNIQUE(stage_version_id,output_name)
);

CREATE INDEX idx_processor_workspace_id ON processor(workspace_id);

CREATE INDEX idx_stage_workspace_id ON stage(workspace_id);

CREATE INDEX idx_stage_processor_node_processor_version_id ON stage_processor_node(processor_version_id);

CREATE INDEX idx_stage_processor_edge_source_processor_node_id ON stage_processor_edge(source_processor_node_id);

CREATE INDEX idx_stage_input_binding_stage_input_id ON stage_input_binding(stage_input_id);

CREATE INDEX idx_stage_output_source_processor_node_id ON stage_output(source_processor_node_id);
