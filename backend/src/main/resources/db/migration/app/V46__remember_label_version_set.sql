ALTER TABLE dataset_label_version ADD COLUMN label_set_id VARCHAR(36)
    REFERENCES dataset_label_set(label_set_id) ON DELETE SET NULL;
