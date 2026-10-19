# 本地运维与验收

从仓库根执行。工具版本见 [技术栈](./technology-stack.md)，实际通过／未验证项只在
[验证基线](./LEARNING-FREEZE.md) 登记。平台迁移及开关见
[迁移指南](./platform-migration.md)。

## 启动与检查

```bash
mvn -version
mvn clean package -DskipTests
docker compose -f docs/dev-ops/docker-compose-environment.yml up -d mysql redis rabbitmq nacos xxl-job-admin
./scripts/apply-stack-migrations.sh
docker compose up --build -d
docker compose ps
curl -fsS http://127.0.0.1:8080/actuator/health
```

根 Compose 启动七后端与 nginx Web；访问 5173，API 经 gateway 8080。
MySQL TCP healthy 后再迁移；`apply-stack-migrations.sh` 不代替平台 V1–V18 runner。
需要开发构建时 `npm ci`，`npm run dev:web -- --port 5174`；`web-start.sh` 用 screen，
会复用 5173 上已有 Web，日志在 `logs/big-market-web.log`。

按需启动 `phpmyadmin redis-admin prometheus grafana jaeger`，不要把残留 Canal 示例当成
当前启动依赖。Nacos 控制台为容器 8080，当前未映射宿主机；其 readiness 可用
`docker exec nacos curl -fsS http://localhost:8080/v3/console/health/readiness` 检查。
Redis 16379、MySQL 13306、RabbitMQ 15672、XXL 9090、Prometheus 9091、
Grafana 4000、Jaeger 16686；准确端口映射以 Compose 为准。

| Profile | 用途／边界 |
| --- | --- |
| local／dev | IDE 单服务调试；并非所有启动器都有同名 YAML，依赖地址按该服务配置 |
| test | 单元／Context，禁用共享注册订阅，Dubbo cache 写 target；不写共享运行库／registry |
| docker | 根 Compose 默认学习模式；本地开发凭据、部分保护开关宽松 |
| docker,secure | secure overlay 的显式凭据／内部 RPC／当前会话 guard，不等于生产安全证明 |

Web nginx 使用共享 upstream zone 和 Docker DNS resolve 跟随 gateway IP 变化。
定向回归入口为 `tests/test-web-gateway-recreation.py`；数据库初始化／混合排序规则／
旧 outbox 恢复入口为 `tests/test-mysql-initialization.py`，二者不代替完整验收。

## 验收

```bash
mvn -B clean verify -DfailIfNoTests=false
./scripts/validate-module-boundaries.sh
./scripts/validate-mapper-ddl-gates.sh
./scripts/validate-microservices-runtime-safety.sh
./scripts/validate-prometheus-config.sh
npm ci
npm run typecheck:web
npm run build:web
npx playwright install chromium
./scripts/acceptance.sh --reuse
```

acceptance 包含 Maven、健康／DDL／执行器、真实抽奖到账、Chat 退款与浏览器双跑。
当前静态门禁／CI 已知问题见验证基线，命令列出不代表它们已全通过。
浏览器共享演示账号，固定单 worker，核对业务码和账户事实。

| 模式 | 行为 |
| --- | --- |
| `--reuse` | 保留现有卷，MySQL 可达仍执行栈迁移，业务场景写演示数据 |
| `--start-stack` | 显式启动／重建；不传则不 compose up |
| `--fresh --confirm-destroy-volumes --start-stack` | 删除目标卷后重建，验证空卷初始化；先确认目标环境 |
| `--secure --start-stack` | 使用 secure overlay，要求显式非默认凭据 |

`validate-microservices-stack.sh` 不传 start-stack 时也会迁移可达的 MySQL；
这些脚本均有写入行为。失败产物在 `target/acceptance-artifacts/`。

聚焦检查用 `smoke-api.sh`、`smoke-test-microservices.sh`、
`smoke-raffle-award-e2e.sh` 和 `smoke-chat-refund-e2e.sh`。
抽奖核对兑换扣款／额度、中奖／MQ、outbox 与原 credit 流水；
Chat 脚本临时调整再恢复 AI 配置，等待明确远程 1 P 报价，检查原账单扣 1／退 1／净 0，
以及 pending 通过 XXL 退款；免费失败不能充当付费补偿证据。

## Secure 凭据

先提供 `JWT_SECRET`、`APP_INTERNAL_RPC_TOKEN`、`ADMIN_TOKEN`、
`CHAT_INTERNAL_SERVICE_TOKEN`、`XXL_JOB_TOKEN`、`GATEWAY_APP_TOKEN`、
`MYSQL_USER`／`MYSQL_ROOT_PASSWORD`、`RABBITMQ_USER`／`RABBITMQ_PASS`、
`XXL_JOB_ADMIN_USER`／`XXL_JOB_ADMIN_PASSWORD`、
`GRAFANA_ADMIN_USER`／`GRAFANA_ADMIN_PASSWORD` 与 `APP_AUTH_SEED_USERS`。
secure acceptance 另要求 `DEMO_USER_ID`／`DEMO_USER_PASSWORD`、
`DEMO_ADMIN_USER_ID`／`DEMO_ADMIN_PASSWORD` 与种子对应。

`apply-stack-migrations.sh` 用明确凭据更新 XXL 管理行；改 auth seed 不轮换已保存密码。
ARM XXL 镜像通过 `SPRING_APPLICATION_JSON` 的 `xxl.job.accessToken` 接受 token，
不能仅依赖它忽略的大写变量。以在线地址、受控触发和 callback 200 判断执行器可用。
secure 优先于 docker，内部 Dubbo enforce 开启；负向入口为 `smoke-security.sh`。

## 隔离验收

先构建当前应用／Web 镜像，使用 `scripts/isolated-acceptance.py` 创建专属网络／卷。
默认私有状态在 Git 忽略的 `data/isolated-acceptance/`，目录 700／文件 600；
`ISOLATED_ACCEPTANCE_STATE_DIR` 可指向仓库 data 的严格子目录，拒绝目录外路径／符号链接。
所有 runner 动作与运行用例使用同一变量，同一时刻一套栈占用默认端口。

```bash
export ISOLATED_ACCEPTANCE_STATE_DIR=data/isolated-acceptance-doc-check
python3 scripts/isolated-acceptance.py start
python3 scripts/isolated-acceptance.py acceptance
python3 scripts/isolated-acceptance.py enable-rewards
python3 scripts/isolated-acceptance.py enable-platform
python3 tests/test-platform-runtime.py --group all
python3 tests/test-rewards-runtime.py --case all
python3 tests/test-secure-runtime.py
python3 scripts/isolated-acceptance.py acceptance
python3 scripts/isolated-acceptance.py restore
```

start 建新卷；恢复已初始化的隔离环境用 resume，先记录／暂停普通容器，失败恢复原集合。
初次空卷记 fresh，resume 记 reuse；内部 acceptance 使用 reuse 保留测试数据。
状态为 restored／cleaned／未初始化／非 bm-verify 时拒绝运行用例；resume、acceptance、
restore 先清除旧通过标记，仅完整成功才重设。失败保留私有状态与卷，不盲目 cleanup。

每阶段先归档 `target/fresh-secure-artifacts/`／acceptance 结果，再启动下一环境。
默认关闭态另建独立状态目录和空卷，省略两个 enable 动作；
不通过关旧环境 storage 遗弃在途操作。恢复普通容器不自动迁移普通业务库。
资源身份核对可用 `test-platform-runtime.py --group resources --reconcile-identities`，
只沿原 Owner 审计；受控模拟与真实供应商正向证据始终分列。

## 任务与XXL

MQ／XXL 仅在 message-job 激活；market 负责 HTTP／Owner RPC。
appname 与 `xxl_job_group.app_name` 固定 `big-market-message-job`。
14 个原 seed 在 `xxl_job.sql`／`z-xxl-job-extra-handlers.sql`；
奖励／奖池在 `z-reward-claims.sql`／`z-reward-prize-pools.sql`；
平台恢复 seed 在 `zz-platform-recovery-handlers.sql`；所需业务表按 Flyway 迁移。
重复迁移保留已选择的 trigger 状态。

| Handler | Seed id | Default `trigger_status` | Money-replay note |
| --- | ---: | ---: | --- |
| `updateAwardStockJob` | 1 | 1 | Flushes strategy award Redis stock queue → MySQL ledger; safe to leave on (idempotent by `reservationId`). |
| `SendMessageTaskJob_DB1` | 2 | 1 | Outbox MQ republish for shard db01, including reward_grant and task_progress; not a money debit itself. |
| `SendMessageTaskJob_DB2` | 3 | 1 | Same for shard db02. |
| `UpdateActivitySkuStockJob` | 4 | 1 | Flushes activity SKU stock queue; idempotent by `(sku, lockSurplus)` ledger. |
| `DispatchCreditAwardTaskJob_DB1` | 5 | 1 | Award-credit outbox → account credit. **Money path**; the handler is always registered and account-side `out_business_no=award_order_id` provides idempotency. |
| `DispatchCreditAwardTaskJob_DB2` | 6 | 1 | Same for db02. |
| `StrategyAwardStockConfirmJob_DB1` | 7 | 1 | Confirms pending stock reservations after award save; compensation, not a new debit. |
| `StrategyAwardStockConfirmJob_DB2` | 8 | 1 | Same for db02. |
| `CreditPayDeliveryReconcileJob_DB1` | 9 | 1 | Retries stuck credit-exchange deliveries / refunds; **money-adjacent** — review before forcing. |
| `CreditPayDeliveryReconcileJob_DB2` | 10 | 1 | Same for db02. |
| `RemoteWriteReconcileJob` | 11 | 1 | Retries `pending_remote_write_task` UNKNOWN outcomes; **money-adjacent**. |
| `DlqReplayJob` | 12 | 0 | Replays `mq_dead_letter` rows in `reviewed` only. **Money-replay**; keep stopped until operator review + `JOB_DLQ_REPLAY_ENABLED=true`. |
| `ChatRefundReconcileJob` | 13 | 1 | Retries chat `refund_state=pending`; **money path** but idempotent by `chat_refund_{userId}_{requestId}`. |
| `ChatDeductReconcileJob` | 14 | 1 | Resolves `deduct_state=deducting` by probing account order `chat_{userId}_{requestId}`; never debits again. |
| `RewardClaimReconcileJob_DB1` | allocated by migration | 0 | `z-reward-claims.sql`; at most 20 due claims / eight automatic attempts. Probes original account operation and retains UNKNOWN holds. |
| `RewardClaimReconcileJob_DB2` | allocated by migration | 0 | Same for db02. |
| `ActivityPoolReconcileJob` | allocated by migration | 0 | `z-reward-prize-pools.sql`; at most 20 original pool tickets / eight attempts. Unknown quota/award results prevent closure; no fresh request IDs. |
| `AssetAndInvocationRecoveryJob_DB1` | allocated by migration | 0 | `zz-platform-recovery-handlers.sql`; resumes accepted asset/AI intents through Owner RPC. Storage must remain enabled for pending work; never repeats an UNKNOWN provider call. |
| `AssetAndInvocationRecoveryJob_DB2` | allocated by migration | 0 | Same for db02. |
| `PlatformWorkflowRecoveryJob_DB1` | allocated by migration | 0 | Same seed sources; resumes original game/resource/tool/feedback operations with bounded retry and Owner receipts. |
| `PlatformWorkflowRecoveryJob_DB2` | allocated by migration | 0 | Same for db02. |

启动后核对真实在线地址、handler、feature gate 和受控回调；新任务恢复／DLQ replay
默认暂停。静态 alignment test 与脚本检查的覆盖范围不等于完整种子目录或运行成功。

MQ 主队列为 send_award、send_rebate、credit_adjust_success、activity_sku_stock_zero、
reward_grant、task_progress，均有 durable .dlq，经 dlx 路由。
DLQ 持久化到 `mq_dead_letter` 后 ACK；重放只选择 reviewed，
task_progress 的 APPLIED/DUPLICATE 只证明进度持久化，不证明奖励入账。

## 人工核实与重放

| 原操作 | 查询／动作 | 约束 |
| --- | --- | --- |
| 远程写失败 | `replay-pending-remote-write.sh --dry-run <out-business-no> <operation>` 后审核同键重放 | credit_create、quota_create、quota_update、quota_rollback；最多五次自动尝试，不能改 payload |
| Chat pending／manual_pending | 原 chat_credit_session、account debit/refund 业务号与对账 job | 扣费 UNKNOWN 只查询；修复依赖后沿原号退款，不再次扣费 |
| MQ DLQ | reviewed 行＋`JOB_DLQ_REPLAY_ENABLED=true`＋启用暂停 seed | 先核对 Owner 终态／摘要／幂等，禁止换信封业务号伪造新资格 |
| AI 调用 | `/ai/operations/invocations/pending`，原对象 resolve／waive／resume | 保存证据；只推进已确定的原结算／释放，resume 写追加审计 |
| 工具步骤 | `/ai/tools/operations/pending`、resolve／waive-step／resume | 不替换已交付回答、不越过未知步骤、不清除 attempt 再调用 |
| 游戏／贡献／资源等 Owner | `/platform/operations/recovery`、`/recovery/resume` | 当前操作者与依据，保留原对象／来源／预算 |

AI／workflow 自动接续最多八次，30 秒起指数退避、最长 30 分钟，耗尽保留人工态。
已知财务继续沿 Owner 凭据恢复；真正未知调用须先核实，按接受时 24 小时争议政策 waiver：
用户原资产可按政策释放，但未知供应商 held_cost 保留，仅释放并发槽，
不能记成确认零成本，也不产生资源回馈。

## 日志与指标

按业务号依次查 gateway／Owner、MQ task、message-job、账户凭据／流水；
记录 traceId、task／operation ID、状态和截断错误，不输出完整钱路径 payload 或密钥。
Prometheus 抓取配置／规则在 `docs/dev-ops/prometheus/`，Grafana 在其 provisioning 目录。
OTLP 环境用 `OTLP_ENDPOINT`，默认 Compose 指向 Jaeger 的 4318/v1/traces；
日志关联 ID 与真实跨进程 span 要分别核对。

Gauges are published by `BusinessMetricsPublisher` on **message-job** (`big_market_*`).

| Alert | Metric | First checks | Mitigations |
| --- | --- | --- | --- |
| `ChatRefundPending` | `big_market_chat_refund_pending` | Confirm `ChatRefundReconcileJob` enabled/firing; inspect `chat_credit_session` rows with `refund_state=pending` | Fix account RPC / token; let reconcile retry; do not manually clear without matching credit ledger |
| `StrategyStockConfirmPending` | `big_market_strategy_stock_confirm_pending` | Confirm `StrategyAwardStockConfirmJob`; inspect `strategy_award_stock_confirm_task` pending rows vs award save failures | Restore DB/Redis connectivity; replay job after root cause; avoid double-confirming stock |
| `PendingRemoteWriteBacklog` / `MqDeadLetterPending` | existing rules | Remote-write reconcile / DLQ review flow above | Review the exact business key; replay failed remote writes with `replay-pending-remote-write.sh` only after root-cause repair, and use `DlqReplayJob` only for reviewed MQ dead letters |
| Legacy task backlog / chat manual pending | `big_market_legacy_task_backlog`, `big_market_legacy_task_oldest_age_seconds`, `big_market_legacy_task_manual_pending`, `big_market_chat_manual_pending` | Query due/poison rows and inspect `last_error` | Repair dependency, then replay one reviewed idempotency key; do not reset retry metadata blindly |
