-- Append-only review repairs. V1-V17 remain unchanged.
CREATE TABLE IF NOT EXISTS resource_feedback_limit (
 scope_type VARCHAR(16) NOT NULL, scope_id VARCHAR(64) NOT NULL,
 total_credit DECIMAL(20,6) NOT NULL, daily_credit DECIMAL(20,6) NOT NULL,
 version INT NOT NULL DEFAULT 0, actor VARCHAR(32) DEFAULT NULL,
 evidence VARCHAR(2000) DEFAULT NULL, updated_at BIGINT DEFAULT NULL,
 PRIMARY KEY(scope_type,scope_id),
 CHECK(scope_type IN ('RESOURCE','CONTRIBUTOR')),
 CHECK(total_credit>=0 AND daily_credit>=0 AND daily_credit<=total_credit AND version>=0)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin;

DROP PROCEDURE IF EXISTS extend_review_central_columns;
DELIMITER $$
CREATE PROCEDURE extend_review_central_columns()
BEGIN
 IF NOT EXISTS(SELECT 1 FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='supplier_physical_identity' AND column_name='canonical_fingerprint') THEN
  ALTER TABLE supplier_physical_identity ADD COLUMN canonical_fingerprint CHAR(64) DEFAULT NULL,
   ADD UNIQUE KEY uk_physical_canonical(canonical_fingerprint);
 END IF;
 IF NOT EXISTS(SELECT 1 FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='resource_feedback_intent' AND column_name='physical_id') THEN
  ALTER TABLE resource_feedback_intent ADD COLUMN physical_id VARCHAR(64) DEFAULT NULL,
   ADD COLUMN confirmed_credit DECIMAL(20,6) DEFAULT NULL, ADD COLUMN limit_snapshot JSON DEFAULT NULL,
   ADD KEY idx_feedback_physical(physical_id,state,accepted_at),
   ADD KEY idx_feedback_contributor(contributor,state,accepted_at);
 END IF;
 IF NOT EXISTS(SELECT 1 FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='resource_exchange' AND column_name='granted_at') THEN
  ALTER TABLE resource_exchange ADD COLUMN granted_at BIGINT DEFAULT NULL,
   ADD COLUMN grant_confirmed_at BIGINT DEFAULT NULL;
 END IF;
END$$
DELIMITER ;
CALL extend_review_central_columns();
DROP PROCEDURE IF EXISTS extend_review_central_columns;

-- Legacy contributed resources accepted only the exact canonical official URL.
-- Arbitrary operator model URLs require credential-aware reconciliation through their original catalog entry.
UPDATE supplier_physical_identity p JOIN contributed_resource r ON r.physical_id=p.resource_id
 SET p.canonical_fingerprint=p.credential_fingerprint
 WHERE p.canonical_fingerprint IS NULL AND r.base_url='https://api.deepseek.com'
 AND p.resource_id=CONCAT('physical_',LEFT(p.credential_fingerprint,48));

UPDATE resource_feedback_intent f JOIN contributed_resource r ON r.resource_id=f.resource_id
 SET f.physical_id=r.physical_id WHERE f.physical_id IS NULL;
-- Missing source rows stop the migration instead of silently exempting old holds from the caps.
ALTER TABLE resource_feedback_intent MODIFY COLUMN physical_id VARCHAR(64) NOT NULL;
UPDATE resource_feedback_intent f
 LEFT JOIN (SELECT claim_id,MAX(reward_credit) AS credit FROM reward_budget_reservation GROUP BY claim_id) b
 ON b.claim_id=f.claim_id
 SET f.confirmed_credit=CASE
  WHEN f.state='CANCELLED' OR f.state='CLAIMED' AND f.claim_id IS NULL THEN 0
  WHEN f.state='CLAIMED' THEN COALESCE(b.credit,f.maximum_credit)
  ELSE NULL END
 WHERE f.confirmed_credit IS NULL;

-- Earlier grants have no account timestamp. Preserve that absence; the migration observation
-- is a conservative lower boundary for new renewals, never the intent's accepted_at.
UPDATE resource_exchange SET grant_confirmed_at=CAST(UNIX_TIMESTAMP(CURRENT_TIMESTAMP(3))*1000 AS UNSIGNED)
 WHERE state='GRANTED' AND granted_at IS NULL AND grant_confirmed_at IS NULL;
-- No limits are auto-published: new positive rebates require deliberate resource and contributor ceilings.

INSERT INTO growth_metric_contract (metric_id,version,description,site_zone,minimum_samples) VALUES
 ('cost_per_activated_user',2,'Confirmed costs of window attempts owned by users first activated within the same window, divided by those users; old users and unknown costs reported separately','Asia/Shanghai',10)
ON DUPLICATE KEY UPDATE metric_id=VALUES(metric_id);
