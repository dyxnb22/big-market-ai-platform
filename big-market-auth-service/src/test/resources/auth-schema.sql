CREATE TABLE IF NOT EXISTS auth_user (
    user_id VARCHAR(64) PRIMARY KEY,
    login_name VARCHAR(64) NOT NULL UNIQUE,
    password_hash VARCHAR(255) NOT NULL,
    status VARCHAR(16) NOT NULL DEFAULT 'active',
    token_version BIGINT NOT NULL DEFAULT 1,
    roles_initialized BOOLEAN NOT NULL DEFAULT FALSE
);
CREATE TABLE IF NOT EXISTS auth_user_role (
    user_id VARCHAR(64) NOT NULL REFERENCES auth_user(user_id),
    role VARCHAR(16) NOT NULL CHECK (role IN ('USER','REVIEWER','OPERATOR','ADMIN')),
    PRIMARY KEY (user_id, role)
);
CREATE TABLE IF NOT EXISTS auth_identity_lock (id INT PRIMARY KEY);
MERGE INTO auth_identity_lock KEY(id) VALUES (1);
