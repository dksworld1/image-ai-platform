ALTER TABLE model_training_run ADD COLUMN pipeline_run_id VARCHAR(36) REFERENCES pipeline_run(pipeline_run_id);
ALTER TABLE model_training_run ADD CONSTRAINT uq_training_pipeline_run UNIQUE (pipeline_run_id);
