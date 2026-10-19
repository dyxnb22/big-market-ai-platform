# 数据迁移与功能启用

本文件维护两个迁移入口、开关顺序和暂停合同。执行前查看
[验证边界](./LEARNING-FREEZE.md)；业务规则见 [平台机制](./ai-credit-platform.md)。

## 迁移入口

| 范围 | 入口 | 结构来源与影响 |
| --- | --- | --- |
| 原抽奖栈、身份／账单／奖励／任务／奖池与 XXL seeds | `scripts/apply-stack-migrations.sh` | `docs/dev-ops/mysql/sql/` 的原有 z 脚本；补原 outbox、幂等表与种子，可修改已有学习库 |
| AI 平台三业务库 V1–V18 | `scripts/platform-migrate.sh` | `docs/sql/flyway/central` 与 users 的 db01/db02/common；各库独立历史 |
| 新 MySQL 卷 | Docker entrypoint 初始化 SQL | 只在空卷执行；旧卷不会重跑 init，不能代替受控复用迁移 |

迁移前停旧 ask／新奖励／平台新接受流量，备份中央库和两个用户库、配置及镜像。
MySQL 以 TCP healthy 为准，不能把临时 socket 初始化实例当成完成。
执行完 legacy 栈迁移后检查 auth 身份／角色、两用户库账单与奖励／任务表、
`credit_award_task_000..003` 及原唯一键，保留 `OutboxSchemaValidator`。

平台 runner 是一次性 CLI，需先构建 `big-market-migration-runner.jar`；
不启动 Compose、不建数据库、不允许 clean、不隐式 baseline。
既有库确认原 V1 结构后才执行 `baseline-existing`，它只跳过 V1；
新库执行 migrate，不将“新卷”与“既有库 baseline”混用。

```bash
# 从仓库根执行，凭据经私有环境提供
./scripts/platform-migrate.sh info
# 仅对已核对原始结构、尚无 Flyway 历史的既有业务库：
./scripts/platform-migrate.sh baseline-existing
./scripts/platform-migrate.sh migrate
./scripts/platform-migrate.sh validate
./scripts/platform-migrate.sh migrate
```

连接变量：`MIGRATION_MYSQL_HOST` 默认 127.0.0.1，`MIGRATION_MYSQL_PORT` 默认 3306；
`MIGRATION_MYSQL_USER`／`MIGRATION_MYSQL_PASSWORD` 必填。从宿主机访问本地 Compose 时显式设
`MIGRATION_MYSQL_PORT=13306`。`MIGRATION_SSL_MODE` 默认 VERIFY_IDENTITY，
`MIGRATION_ALLOW_PUBLIC_KEY_RETRIEVAL` 默认 false；仅隔离本地实验按实际连接调整，
保留安全环境证书与校验策略。完整变量名以 `MigrationRunner` 为准。

**已使用的 V1–V18 保持原文和校验和，后续结构追加版本；不使用 repair 或删除旧卷处理失败。**
V17 包含贡献复用／原操作 resume 审计，V18 包含请求门闩、资源限额、grant 时间、
工具 MEDIUMTEXT 与开始日计数。fresh init tail 由 `scripts/sync-platform-init.py`
按受版本管理 SQL 生成；复用业务库走 runner。XXL 是第三方库，其 seed 单独核对，
不由业务 Flyway 接管。

账单 join 显式兼容旧 `utf8mb4_0900_ai_ci` 与请求 `utf8mb4_unicode_ci`，
不转换历史请求键／原扣退流水。中央／用户数据库仍物理共享。

## 开关与前提

准确变量见 [.env.platform.example](../.env.platform.example) 和启动器配置。

| 分组 | 开关／默认 | 启用前提 |
| --- | --- | --- |
| 身份／Key | `AUTH_REGISTRATION_ENABLED=false`；`AUTH_KEYS_STORAGE_ENABLED=false`、`AUTH_KEYS_ENABLED=false` | auth 中央 MySQL、角色与当前会话凭证就绪；Key storage 先于新创建 |
| 奖励／任务 | `REWARD_EXPANSION_STORAGE_ENABLED=false`、`REWARD_EXPANSION_ENABLED=false`；`REWARD_TASK_STORAGE_ENABLED=false`、`REWARD_TASK_EVENTS_ENABLED=false` | 规则／有限预算、进度消费者、同源唯一键和 account grant 凭据 |
| 签到 | `REWARD_SIGN_IN_MODE=legacy`；切换日 `REWARD_SIGN_IN_CUTOVER_DAY` | 停旧签到写流量，记录 yyyyMMdd，核对旧 JVM／Shanghai 两种历史日期 |
| 奖池 | `ACTIVITY_POOL_STORAGE_ENABLED=false`、`ACTIVITY_POOL_ENABLED=false` | 奖励 storage、有限预算／库存、当前运营身份及原 handler 注册 |
| 账户／AI | `ACCOUNT_ASSETS_STORAGE_ENABLED=false`；`AI_INVOCATIONS_STORAGE_ENABLED=false`、`AI_INVOCATIONS_ENABLED=false`、`AI_TOOLS_ENABLED=false` | 三库迁移、资产／Key 窗口、模型／价格和物理成本／并发预算 |
| 游戏／社区／资源 | `PLATFORM_GROWTH_STORAGE_ENABLED=false`、`PLATFORM_GAME_ENABLED=false`；`PLATFORM_RESOURCE_MASTER_KEY` | 当前审核权限、有限奖励预算、RESOURCE／CONTRIBUTOR 回馈限额 |
| 恢复任务 | `PLATFORM_ASSETS_RECOVERY_ENABLED=false`、`PLATFORM_WORKFLOWS_RECOVERY_ENABLED=false`；新 seed 停止 | Owner storage、原操作恢复与实际 executor 地址／callback |
| HTTP／共享限流 | `HTTP_SECURITY_ENABLED=true`；`GATEWAY_RATE_LIMITER_SHARED=false`、`GATEWAY_RATE_LIMITER_ENABLED=false` | 当前身份／Key 可信；限流不代替资产事务 |
| 受控模型 | `AI_CONTROLLED_PROVIDER_ENABLED=false` | 仅隔离实验，模拟事实不计真实付费／回馈／激活 |

`AUTH_SESSION_CHECK_ENABLED` 默认 true，secure 强制开启；market／chatbot／admin
使用一致的 AUTH_SERVICE_URL／APP_INTERNAL_RPC_TOKEN。
`APP_AUTH_SEED_USERS` 只初始化缺失账号，首次角色初始化前设置
`AUTH_SEED_ADMIN_USER_IDS`。改 seed 不轮换既有密码／状态／角色，旧无版本 JWT
须重新登录。原 Chat 的 `CHATBOT_BILLING_ENABLED` 默认 true，DDL 先就绪；
关闭只拒绝付费，不恢复 Redis 独占执行。

资源 AES-GCM 主密钥为 Base64 编码的随机 32 字节值，market／chatbot 一致；
供应商凭据经私有环境引用，`AI_PROVIDER_KEY` 可沿现有 DeepSeek key 配置。
不将凭据写进发布版本、账单或审计。

## 启用顺序

1. 停新接受与相关恢复，保全旧版本、库、配置、在途对象和稳定业务编号。
2. 完成两个入口对应的迁移与 validate，核对数据库／原唯一键／XXL 同组 seeds。
3. 启用所需 storage 与只读查询，核对旧身份、余额、原 P/G／权益来源和未完成操作。
4. 沿原模型审计归一供应商物理身份，发布有限奖励预算／规则、物理成本／槽位、
   RESOURCE 与 CONTRIBUTOR 累计／日限额，再发布模型、价格、商品和活动版本。
5. 检查 `big-market-message-job` 实际在线地址、每个需要的 handler 与受控回调，
   再有意开启暂停 seed 和恢复开关；名单见 [任务目录](./operations-checklist.md#任务与xxl)。
6. 启用 admissions／producer，执行真实账户／Owner／MQ／XXL／浏览器核对并登记产物。

random 签到接受快照后保留原合同，暂停新领取用 admissions；不回切 legacy
处置未知奖励。P 拒绝不重发独立 SKU。日预算首次建立后不随新规则扩充，
原历史接口只接续已有操作，不为拒绝的过去日期造新尝试。

奖池发布用原 ERP 权限，新 ID／版本／窗口／概率／有限兜底通过校验后才装配。
首次发布须早于 opensAt；ARMING 可沿原号接续，过期草稿改用新编号。
池关闭须没有未知票据；旧 SKU 订单／未用额度保留原生命周期。
`budget_credit` 沿 market 快照与 reward grant 履约，不追加 legacy 积分 outbox。

## 暂停与回滚

暂停新请求关闭 admissions／producer，**保留已有操作需要的 storage、消费者与恢复**。
任务事件 storage 先于 producer，暂停 producer 不丢已提交事件；审核原业务事实后重放
DLQ。恢复沿原 Owner／编号／快照，UNKNOWN 不换号、不新发供应商调用。

回滚须确认旧程序能继续读取并处理已接受事实；不能关闭 storage、回切 Redis-only
账单或切换支付来源。业务交易没有“回滚部署即自动撤销”保证，不能手工清空意图、
预算 hold 或历史账号。隔离验证及环境恢复见
[运维验收](./operations-checklist.md#隔离验收)。
