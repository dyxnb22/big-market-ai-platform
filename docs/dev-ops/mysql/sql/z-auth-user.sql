-- Idempotent migration for existing MySQL volumes.
CREATE DATABASE IF NOT EXISTS `big_market` DEFAULT CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci;
USE `big_market`;

CREATE TABLE IF NOT EXISTS `auth_user` (
  `id` bigint unsigned NOT NULL AUTO_INCREMENT COMMENT '自增ID',
  `user_id` varchar(64) NOT NULL COMMENT '登录用户标识',
  `password_hash` varchar(255) NOT NULL COMMENT 'Argon2id 密码哈希',
  `status` varchar(16) NOT NULL DEFAULT 'active' COMMENT '账号状态（active、disabled）',
  `create_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
  `update_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uq_auth_user_user_id` (`user_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='Auth 用户凭证';

CREATE TABLE IF NOT EXISTS `schema_migration` (
  `version` varchar(64) NOT NULL,
  `description` varchar(255) NOT NULL,
  `applied_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP,
  PRIMARY KEY (`version`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
INSERT INTO `schema_migration` (`version`, `description`)
VALUES ('V20261003__auth_user', 'Auth-owned persistent credentials; initialization never overwrites existing users')
ON DUPLICATE KEY UPDATE `description` = VALUES(`description`);
