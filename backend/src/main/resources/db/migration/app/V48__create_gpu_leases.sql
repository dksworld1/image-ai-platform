ALTER TABLE processor_version ADD COLUMN gpu_required BOOLEAN NOT NULL DEFAULT FALSE;

CREATE TABLE java_instance (
    instance_id VARCHAR(36) PRIMARY KEY,
    host_id VARCHAR(255) NOT NULL,
    boot_id VARCHAR(100),
    pid_namespace VARCHAR(100),
    pid BIGINT NOT NULL CHECK (pid > 0),
    process_started_at TIMESTAMP WITH TIME ZONE NOT NULL,
    created_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP,
    created_by VARCHAR(100) NOT NULL DEFAULT '0',
    updated_by VARCHAR(100) NOT NULL DEFAULT '0'
);

CREATE TABLE gpu_device (
    gpu_uuid VARCHAR(100) PRIMARY KEY,
    gpu_name VARCHAR(255) NOT NULL,
    total_mib BIGINT NOT NULL CHECK (total_mib > 0),
    status VARCHAR(20) NOT NULL CHECK (status IN ('ACTIVE','INACTIVE')),
    created_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP,
    created_by VARCHAR(100) NOT NULL DEFAULT '0',
    updated_by VARCHAR(100) NOT NULL DEFAULT '0'
);

CREATE TABLE gpu_lease (
    lease_id VARCHAR(36) PRIMARY KEY,
    host_id VARCHAR(255) NOT NULL,
    gpu_uuid VARCHAR(100) NOT NULL REFERENCES gpu_device(gpu_uuid),
    attempt_id VARCHAR(36) NOT NULL UNIQUE REFERENCES processor_attempt(attempt_id),
    owner_instance_id VARCHAR(36) NOT NULL REFERENCES java_instance(instance_id),
    reserved_mib BIGINT NOT NULL CHECK (reserved_mib > 0),
    state VARCHAR(20) NOT NULL CHECK (state IN ('RESERVED','STARTING','RUNNING','CLEANING','RELEASED')),
    row_version BIGINT NOT NULL DEFAULT 0 CHECK (row_version >= 0),
    starting_at TIMESTAMP WITH TIME ZONE,
    reservation_deadline_at TIMESTAMP WITH TIME ZONE NOT NULL,
    preparation_deadline_at TIMESTAMP WITH TIME ZONE,
    released_at TIMESTAMP WITH TIME ZONE,
    reason VARCHAR(2000),
    created_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP,
    created_by VARCHAR(100) NOT NULL DEFAULT '0',
    updated_by VARCHAR(100) NOT NULL DEFAULT '0',
    CONSTRAINT ck_gpu_lease_release CHECK ((state = 'RELEASED') = (released_at IS NOT NULL))
);

CREATE INDEX idx_gpu_lease_device_release ON gpu_lease(gpu_uuid, released_at);
CREATE INDEX idx_gpu_lease_owner_release ON gpu_lease(owner_instance_id, released_at);
