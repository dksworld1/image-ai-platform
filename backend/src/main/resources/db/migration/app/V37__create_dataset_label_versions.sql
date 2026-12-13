CREATE TABLE dataset_label_version (
    label_version_id VARCHAR(36) PRIMARY KEY,
    version_id VARCHAR(36) NOT NULL REFERENCES dataset_version(version_id),
    version_number INTEGER NOT NULL CHECK (version_number > 0),
    name VARCHAR(200) NOT NULL,
    created_at TIMESTAMP(6) WITH TIME ZONE NOT NULL,
    updated_at TIMESTAMP(6) WITH TIME ZONE NOT NULL,
    created_by VARCHAR(100) NOT NULL,
    updated_by VARCHAR(100) NOT NULL,
    UNIQUE (version_id, version_number),
    UNIQUE (label_version_id, version_id)
);

CREATE TABLE dataset_label_definition (
    label_version_id VARCHAR(36) NOT NULL REFERENCES dataset_label_version(label_version_id),
    name VARCHAR(200) NOT NULL,
    created_at TIMESTAMP(6) WITH TIME ZONE NOT NULL,
    updated_at TIMESTAMP(6) WITH TIME ZONE NOT NULL,
    created_by VARCHAR(100) NOT NULL,
    updated_by VARCHAR(100) NOT NULL,
    PRIMARY KEY (label_version_id, name)
);

CREATE TABLE dataset_label_image (
    label_version_id VARCHAR(36) NOT NULL,
    version_id VARCHAR(36) NOT NULL,
    image_id VARCHAR(36) NOT NULL,
    attributes_json CLOB,
    created_at TIMESTAMP(6) WITH TIME ZONE NOT NULL,
    updated_at TIMESTAMP(6) WITH TIME ZONE NOT NULL,
    created_by VARCHAR(100) NOT NULL,
    updated_by VARCHAR(100) NOT NULL,
    PRIMARY KEY (label_version_id, image_id),
    FOREIGN KEY (label_version_id, version_id) REFERENCES dataset_label_version(label_version_id, version_id),
    FOREIGN KEY (version_id, image_id) REFERENCES dataset_version_image(version_id, image_id)
);

CREATE TABLE dataset_image_label (
    label_version_id VARCHAR(36) NOT NULL,
    image_id VARCHAR(36) NOT NULL,
    label_name VARCHAR(200) NOT NULL,
    attributes_json CLOB,
    created_at TIMESTAMP(6) WITH TIME ZONE NOT NULL,
    updated_at TIMESTAMP(6) WITH TIME ZONE NOT NULL,
    created_by VARCHAR(100) NOT NULL,
    updated_by VARCHAR(100) NOT NULL,
    PRIMARY KEY (label_version_id, image_id, label_name),
    FOREIGN KEY (label_version_id, image_id) REFERENCES dataset_label_image(label_version_id, image_id),
    FOREIGN KEY (label_version_id, label_name) REFERENCES dataset_label_definition(label_version_id, name)
);
