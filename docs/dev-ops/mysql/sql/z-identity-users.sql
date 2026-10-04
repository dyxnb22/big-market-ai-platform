-- E0b: preserve every existing business user_id; separate login names and access policy.
-- Runs after z-auth-user.sql for new volumes, and through apply-stack-migrations.sh for reuse.
USE `big_market`;

DROP PROCEDURE IF EXISTS `ensure_auth_identity_column`;
DELIMITER $$
CREATE PROCEDURE `ensure_auth_identity_column`(IN p_column VARCHAR(64), IN p_definition TEXT)
BEGIN
    IF NOT EXISTS (
        SELECT 1 FROM information_schema.columns
        WHERE table_schema='big_market' AND table_name='auth_user' AND column_name=p_column
    ) THEN
        SET @auth_identity_ddl = CONCAT('ALTER TABLE `auth_user` ADD COLUMN `', p_column, '` ', p_definition);
        PREPARE auth_identity_stmt FROM @auth_identity_ddl;
        EXECUTE auth_identity_stmt;
        DEALLOCATE PREPARE auth_identity_stmt;
    END IF;
END$$
DELIMITER ;

CALL `ensure_auth_identity_column`('login_name', 'VARCHAR(64) NULL COMMENT ''Login alias; never a business ledger key''');
CALL `ensure_auth_identity_column`('token_version', 'BIGINT NOT NULL DEFAULT 1 COMMENT ''Access changes invalidate older sessions''');
CALL `ensure_auth_identity_column`('roles_initialized', 'BOOLEAN NOT NULL DEFAULT FALSE COMMENT ''One-time bootstrap; revoked roles are never re-seeded''');
DROP PROCEDURE IF EXISTS `ensure_auth_identity_column`;

-- Only missing aliases are filled. Do not rename an account or rewrite its business user_id.
UPDATE `auth_user` SET `login_name`=`user_id` WHERE `login_name` IS NULL;
ALTER TABLE `auth_user` MODIFY COLUMN `login_name` VARCHAR(64) NOT NULL COMMENT 'Login alias; never a business ledger key';

DROP PROCEDURE IF EXISTS `ensure_auth_login_index`;
DELIMITER $$
CREATE PROCEDURE `ensure_auth_login_index`()
BEGIN
    IF NOT EXISTS (
        SELECT 1 FROM information_schema.statistics
        WHERE table_schema='big_market' AND table_name='auth_user' AND index_name='uq_auth_user_login_name'
    ) THEN
        ALTER TABLE `auth_user` ADD UNIQUE KEY `uq_auth_user_login_name` (`login_name`);
    END IF;
END$$
DELIMITER ;
CALL `ensure_auth_login_index`();
DROP PROCEDURE IF EXISTS `ensure_auth_login_index`;

CREATE TABLE IF NOT EXISTS `auth_user_role` (
    `user_id` VARCHAR(64) NOT NULL,
    `role` VARCHAR(16) NOT NULL,
    PRIMARY KEY (`user_id`, `role`),
    CONSTRAINT `fk_auth_user_role_user` FOREIGN KEY (`user_id`) REFERENCES `auth_user` (`user_id`),
    CONSTRAINT `ck_auth_user_role_name` CHECK (`role` IN ('USER','REVIEWER','OPERATOR','ADMIN'))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='Auth-owned persistent access roles';

CREATE TABLE IF NOT EXISTS `auth_identity_lock` (
    `id` INT NOT NULL,
    PRIMARY KEY (`id`)
) ENGINE=InnoDB COMMENT='Serializes access changes and last-active-admin protection';
INSERT INTO `auth_identity_lock` (`id`) VALUES (1) ON DUPLICATE KEY UPDATE `id`=`id`;

-- Roles are initialized once by Auth using configured seed-admin-user-ids.
-- Migration reruns do not enable accounts, reset passwords/versions, or regrant roles.
INSERT INTO `schema_migration` (`version`, `description`)
VALUES ('V20261003__auth_identity', 'Immutable business user IDs, unique login aliases and versioned persistent access')
ON DUPLICATE KEY UPDATE `description`=VALUES(`description`);
