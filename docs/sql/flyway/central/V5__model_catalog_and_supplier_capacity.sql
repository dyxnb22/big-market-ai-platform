CREATE TABLE IF NOT EXISTS ai_model (
 model_id VARCHAR(128) NOT NULL, version VARCHAR(64) NOT NULL, state VARCHAR(16) NOT NULL,
 snapshot_json JSON NOT NULL, published_by VARCHAR(64) NOT NULL,
 create_time DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
 PRIMARY KEY(model_id), CHECK(state IN ('ACTIVE','PAUSED'))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin;
CREATE TABLE IF NOT EXISTS ai_model_version (
 model_id VARCHAR(128) NOT NULL, version VARCHAR(64) NOT NULL, snapshot_json JSON NOT NULL,
 published_by VARCHAR(64) NOT NULL, published_at BIGINT NOT NULL,
 PRIMARY KEY(model_id,version)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin;
CREATE TABLE IF NOT EXISTS supplier_capacity (
 resource_id VARCHAR(64) NOT NULL, currency VARCHAR(8) NOT NULL, state VARCHAR(16) NOT NULL,
 maximum_slots INT NOT NULL, held_slots INT NOT NULL DEFAULT 0,
 cost_budget DECIMAL(20,6) NOT NULL, held_cost DECIMAL(20,6) NOT NULL DEFAULT 0, used_cost DECIMAL(20,6) NOT NULL DEFAULT 0,
 PRIMARY KEY(resource_id), CHECK(maximum_slots>0 AND held_slots>=0 AND held_slots<=maximum_slots),
 CHECK(cost_budget>=0 AND held_cost>=0 AND used_cost>=0 AND held_cost+used_cost<=cost_budget), CHECK(state IN ('ACTIVE','PAUSED'))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin;
CREATE TABLE IF NOT EXISTS supplier_reservation (
 invocation_id VARCHAR(64) NOT NULL, resource_id VARCHAR(64) NOT NULL, currency VARCHAR(8) NOT NULL,
 upper_cost DECIMAL(20,6) NOT NULL, actual_cost DECIMAL(20,6) DEFAULT NULL, state VARCHAR(16) NOT NULL,
 create_time DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
 PRIMARY KEY(invocation_id), KEY idx_supplier_held(resource_id,state),
 CHECK(upper_cost>=0 AND (actual_cost IS NULL OR (actual_cost>=0 AND actual_cost<=upper_cost)))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin;
