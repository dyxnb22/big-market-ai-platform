-- 规范迁移入口；与 Docker 初始化使用同一份 SQL。
-- 在仓库根目录运行 mysql 客户端时可使用 SOURCE，或直接执行下面引用的文件。
SOURCE docs/dev-ops/mysql/sql/z-chat-invocation-bills.sql;
