CREATE TABLE IF NOT EXISTS auth_registration_fact (
 user_id VARCHAR(32) NOT NULL, registered_at BIGINT NOT NULL, requested_source JSON DEFAULT NULL,
 PRIMARY KEY(user_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin;
CREATE TABLE IF NOT EXISTS growth_channel (
 channel_id VARCHAR(64) NOT NULL, campaign_id VARCHAR(64) NOT NULL, version INT NOT NULL,
 starts_at BIGINT NOT NULL, ends_at BIGINT NOT NULL, state VARCHAR(16) NOT NULL,
 PRIMARY KEY(channel_id,campaign_id,version), CHECK(state IN ('ACTIVE','PAUSED'))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin;
CREATE TABLE IF NOT EXISTS user_attribution (
 user_id VARCHAR(32) NOT NULL, channel_id VARCHAR(64) NOT NULL, campaign_id VARCHAR(64) NOT NULL,
 rule_version INT NOT NULL, bound_at BIGINT NOT NULL, registered_at BIGINT DEFAULT NULL,
 PRIMARY KEY(user_id), KEY idx_attribution_channel(channel_id,campaign_id,registered_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin;
CREATE TABLE IF NOT EXISTS growth_campaign (
 campaign_id VARCHAR(64) NOT NULL, rule_id VARCHAR(64) NOT NULL, state VARCHAR(16) NOT NULL,
 starts_at BIGINT NOT NULL, ends_at BIGINT NOT NULL, maximum_redemptions INT NOT NULL,
 accepted_count INT NOT NULL DEFAULT 0, channel_id VARCHAR(64) DEFAULT NULL,
 PRIMARY KEY(campaign_id), CHECK(accepted_count>=0 AND accepted_count<=maximum_redemptions), CHECK(state IN ('ACTIVE','PAUSED'))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin;
CREATE TABLE IF NOT EXISTS growth_campaign_code (
 code_digest CHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL, campaign_id VARCHAR(64) NOT NULL,
 mode VARCHAR(8) NOT NULL, bound_user VARCHAR(32) DEFAULT NULL, state VARCHAR(16) NOT NULL,
 PRIMARY KEY(code_digest), KEY idx_campaign_codes(campaign_id), CHECK(mode IN ('PUBLIC','ONCE')), CHECK(state IN ('ACTIVE','REVOKED'))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin;
CREATE TABLE IF NOT EXISTS campaign_redemption (
 user_id VARCHAR(32) NOT NULL, campaign_id VARCHAR(64) NOT NULL, code_digest CHAR(64) NOT NULL,
 rule_snapshot JSON NOT NULL, accepted_at BIGINT NOT NULL, claim_id VARCHAR(32) DEFAULT NULL,
 PRIMARY KEY(user_id,campaign_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin;
CREATE TABLE IF NOT EXISTS user_invitation (
 invitee VARCHAR(32) NOT NULL, inviter VARCHAR(32) NOT NULL, bound_at BIGINT NOT NULL,
 qualifying_until BIGINT NOT NULL, accepted_contribution VARCHAR(64) DEFAULT NULL,
 state VARCHAR(16) NOT NULL, contributor_rule JSON NOT NULL, inviter_rule JSON NOT NULL,
 PRIMARY KEY(invitee), KEY idx_invite_owner(inviter,bound_at), CHECK(invitee<>inviter)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin;
CREATE TABLE IF NOT EXISTS growth_metric_contract (
 metric_id VARCHAR(64) NOT NULL, version INT NOT NULL, description VARCHAR(2000) NOT NULL,
 site_zone VARCHAR(64) NOT NULL, minimum_samples INT NOT NULL, PRIMARY KEY(metric_id,version)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin;
INSERT INTO growth_metric_contract VALUES
 ('ai_activation',1,'First real supplier success with confirmed settlement; free real calls count, replay/local replies do not','Asia/Shanghai',10),
 ('registration_7d_activation',1,'Only registrations whose full 7-day observation window has ended','Asia/Shanghai',10),
 ('d7_use_retention',1,'Real successful model use on site day 7 after first activation, with complete observation','Asia/Shanghai',10),
 ('supplier_cost',1,'All confirmed attempt costs by currency; unknown attempts and held estimates reported separately','Asia/Shanghai',10)
ON DUPLICATE KEY UPDATE metric_id=VALUES(metric_id);
