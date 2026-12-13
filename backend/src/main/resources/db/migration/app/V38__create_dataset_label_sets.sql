CREATE TABLE dataset_label_set (
    label_set_id VARCHAR(36) PRIMARY KEY,
    dataset_id VARCHAR(36) NOT NULL REFERENCES dataset(dataset_id) ON DELETE CASCADE,
    name VARCHAR(200) NOT NULL,
    labels_json CLOB NOT NULL,
    created_at TIMESTAMP(6) WITH TIME ZONE NOT NULL,
    updated_at TIMESTAMP(6) WITH TIME ZONE NOT NULL,
    created_by VARCHAR(100) NOT NULL,
    updated_by VARCHAR(100) NOT NULL,
    UNIQUE (dataset_id, name)
);
