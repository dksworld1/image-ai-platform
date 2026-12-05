ALTER TABLE processor ADD COLUMN family_id VARCHAR(150);
ALTER TABLE processor ADD CONSTRAINT uq_processor_family UNIQUE(workspace_id,family_id);
ALTER TABLE processor_version ADD COLUMN module_id VARCHAR(200);
ALTER TABLE processor_version ADD COLUMN module_version VARCHAR(100);
ALTER TABLE processor_version ADD CONSTRAINT uq_processor_module UNIQUE(processor_id,module_id);
ALTER TABLE processor_version ADD CONSTRAINT uq_processor_module_version UNIQUE(processor_id,module_version);
ALTER TABLE processor_version ADD CONSTRAINT ck_processor_module_identity CHECK (
    (module_id IS NULL AND module_version IS NULL) OR
    (module_id IS NOT NULL AND module_version IS NOT NULL)
);
