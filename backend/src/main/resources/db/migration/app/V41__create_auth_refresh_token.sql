CREATE TABLE auth_refresh_token (
    session_id VARCHAR(36) PRIMARY KEY,
    user_key VARCHAR(100) NOT NULL REFERENCES auth_user(user_key) ON DELETE CASCADE,
    token_hash VARCHAR(64) NOT NULL,
    expires_at TIMESTAMP WITH TIME ZONE NOT NULL,
    created_at TIMESTAMP WITH TIME ZONE NOT NULL,
    updated_at TIMESTAMP WITH TIME ZONE NOT NULL,
    created_by VARCHAR(100) NOT NULL,
    updated_by VARCHAR(100) NOT NULL
);
CREATE INDEX idx_auth_refresh_expires ON auth_refresh_token(expires_at);
