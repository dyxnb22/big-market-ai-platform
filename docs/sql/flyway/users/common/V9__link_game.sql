CREATE TABLE IF NOT EXISTS user_game_owner (
 user_id VARCHAR(32) NOT NULL, active_game VARCHAR(64) DEFAULT NULL, PRIMARY KEY(user_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin;
CREATE TABLE IF NOT EXISTS user_game_day (
 user_id VARCHAR(32) NOT NULL, day_key CHAR(8) NOT NULL, started_count INT NOT NULL DEFAULT 0,
 active_game VARCHAR(64) DEFAULT NULL, PRIMARY KEY(user_id,day_key), CHECK(started_count>=0 AND started_count<=2)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin;
CREATE TABLE IF NOT EXISTS user_game (
 game_id VARCHAR(64) NOT NULL, user_id VARCHAR(32) NOT NULL, request_id VARCHAR(64) NOT NULL, input_hash CHAR(64) NOT NULL,
 day_key CHAR(8) NOT NULL, state VARCHAR(24) NOT NULL, original_board JSON NOT NULL, board JSON NOT NULL,
 asset_request JSON NOT NULL, rule_snapshot JSON NOT NULL, reward_intent VARCHAR(64) NOT NULL,
 move_sequence INT NOT NULL DEFAULT 0, pairs_cleared INT NOT NULL DEFAULT 0, accepted_at BIGINT NOT NULL,
 started_at BIGINT DEFAULT NULL, deadline BIGINT DEFAULT NULL, ended_at BIGINT DEFAULT NULL,
 result VARCHAR(16) DEFAULT NULL, result_credit DECIMAL(20,6) DEFAULT NULL, claim_id VARCHAR(32) DEFAULT NULL,
 error VARCHAR(256) DEFAULT NULL,
 PRIMARY KEY(game_id), UNIQUE KEY uk_game_request(user_id,request_id), KEY idx_game_recovery(state,accepted_at), KEY idx_game_user(user_id,accepted_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin;
CREATE TABLE IF NOT EXISTS user_game_move (
 user_id VARCHAR(32) NOT NULL, game_id VARCHAR(64) NOT NULL, sequence INT NOT NULL, input_hash CHAR(64) NOT NULL,
 response JSON NOT NULL, accepted_at BIGINT NOT NULL, PRIMARY KEY(user_id,game_id,sequence)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin;
