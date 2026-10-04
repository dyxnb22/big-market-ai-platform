USE `big_market`;
-- Expands monetary representation only. Rates/probabilities and legacy integer contracts stay intact.
DROP PROCEDURE IF EXISTS widen_platform_money;
DELIMITER $$
CREATE PROCEDURE widen_platform_money()
BEGIN
 DECLARE finished INT DEFAULT 0;
 DECLARE tab VARCHAR(64); DECLARE col VARCHAR(64); DECLARE nullable VARCHAR(3); DECLARE def TEXT; DECLARE note TEXT;
 DECLARE money_columns CURSOR FOR SELECT table_name,column_name,is_nullable,column_default,column_comment
 FROM information_schema.columns WHERE table_schema=DATABASE() AND data_type='decimal'
 AND column_name IN ('amount','available_amount','credit_amount','daily_budget_credit','entry_credit','held_credit','holding_threshold','maximum_credit','pay_amount','product_amount','quoted_credit','reward_credit','total_amount','total_credit','trade_amount','upper_credit','used_credit') AND numeric_precision<=20 AND numeric_scale<=6
 AND (numeric_precision<>20 OR numeric_scale<>6);
 DECLARE CONTINUE HANDLER FOR NOT FOUND SET finished=1;
 OPEN money_columns;
 widen_loop: LOOP
  FETCH money_columns INTO tab,col,nullable,def,note;
  IF finished=1 THEN LEAVE widen_loop; END IF;
  SET @money_ddl=CONCAT('ALTER TABLE `',tab,'` MODIFY COLUMN `',col,'` DECIMAL(20,6)',
   IF(nullable='YES',' NULL',' NOT NULL'),
   IF(def IS NULL,IF(nullable='YES',' DEFAULT NULL',''),CONCAT(' DEFAULT ',QUOTE(def))),
   ' COMMENT ',QUOTE(note));
  PREPARE money_statement FROM @money_ddl; EXECUTE money_statement; DEALLOCATE PREPARE money_statement;
 END LOOP;
 CLOSE money_columns;
END$$
DELIMITER ;
CALL widen_platform_money();
DROP PROCEDURE IF EXISTS widen_platform_money;

USE `big_market_01`;
-- Expands monetary representation only. Rates/probabilities and legacy integer contracts stay intact.
DROP PROCEDURE IF EXISTS widen_platform_money;
DELIMITER $$
CREATE PROCEDURE widen_platform_money()
BEGIN
 DECLARE finished INT DEFAULT 0;
 DECLARE tab VARCHAR(64); DECLARE col VARCHAR(64); DECLARE nullable VARCHAR(3); DECLARE def TEXT; DECLARE note TEXT;
 DECLARE money_columns CURSOR FOR SELECT table_name,column_name,is_nullable,column_default,column_comment
 FROM information_schema.columns WHERE table_schema=DATABASE() AND data_type='decimal'
 AND column_name IN ('amount','available_amount','credit_amount','daily_budget_credit','entry_credit','held_credit','holding_threshold','maximum_credit','pay_amount','product_amount','quoted_credit','reward_credit','total_amount','total_credit','trade_amount','upper_credit','used_credit') AND numeric_precision<=20 AND numeric_scale<=6
 AND (numeric_precision<>20 OR numeric_scale<>6);
 DECLARE CONTINUE HANDLER FOR NOT FOUND SET finished=1;
 OPEN money_columns;
 widen_loop: LOOP
  FETCH money_columns INTO tab,col,nullable,def,note;
  IF finished=1 THEN LEAVE widen_loop; END IF;
  SET @money_ddl=CONCAT('ALTER TABLE `',tab,'` MODIFY COLUMN `',col,'` DECIMAL(20,6)',
   IF(nullable='YES',' NULL',' NOT NULL'),
   IF(def IS NULL,IF(nullable='YES',' DEFAULT NULL',''),CONCAT(' DEFAULT ',QUOTE(def))),
   ' COMMENT ',QUOTE(note));
  PREPARE money_statement FROM @money_ddl; EXECUTE money_statement; DEALLOCATE PREPARE money_statement;
 END LOOP;
 CLOSE money_columns;
END$$
DELIMITER ;
CALL widen_platform_money();
DROP PROCEDURE IF EXISTS widen_platform_money;

USE `big_market_02`;
-- Expands monetary representation only. Rates/probabilities and legacy integer contracts stay intact.
DROP PROCEDURE IF EXISTS widen_platform_money;
DELIMITER $$
CREATE PROCEDURE widen_platform_money()
BEGIN
 DECLARE finished INT DEFAULT 0;
 DECLARE tab VARCHAR(64); DECLARE col VARCHAR(64); DECLARE nullable VARCHAR(3); DECLARE def TEXT; DECLARE note TEXT;
 DECLARE money_columns CURSOR FOR SELECT table_name,column_name,is_nullable,column_default,column_comment
 FROM information_schema.columns WHERE table_schema=DATABASE() AND data_type='decimal'
 AND column_name IN ('amount','available_amount','credit_amount','daily_budget_credit','entry_credit','held_credit','holding_threshold','maximum_credit','pay_amount','product_amount','quoted_credit','reward_credit','total_amount','total_credit','trade_amount','upper_credit','used_credit') AND numeric_precision<=20 AND numeric_scale<=6
 AND (numeric_precision<>20 OR numeric_scale<>6);
 DECLARE CONTINUE HANDLER FOR NOT FOUND SET finished=1;
 OPEN money_columns;
 widen_loop: LOOP
  FETCH money_columns INTO tab,col,nullable,def,note;
  IF finished=1 THEN LEAVE widen_loop; END IF;
  SET @money_ddl=CONCAT('ALTER TABLE `',tab,'` MODIFY COLUMN `',col,'` DECIMAL(20,6)',
   IF(nullable='YES',' NULL',' NOT NULL'),
   IF(def IS NULL,IF(nullable='YES',' DEFAULT NULL',''),CONCAT(' DEFAULT ',QUOTE(def))),
   ' COMMENT ',QUOTE(note));
  PREPARE money_statement FROM @money_ddl; EXECUTE money_statement; DEALLOCATE PREPARE money_statement;
 END LOOP;
 CLOSE money_columns;
END$$
DELIMITER ;
CALL widen_platform_money();
DROP PROCEDURE IF EXISTS widen_platform_money;
