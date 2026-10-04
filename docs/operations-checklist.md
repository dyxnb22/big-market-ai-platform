# Operations Checklist

Use this checklist for the local learning stack.

## Startup Checks

- `docker compose -f docs/dev-ops/docker-compose-environment.yml ps`
- `docker compose ps`
- `curl -s http://127.0.0.1:8080/actuator/health`
- Check application service health on ports `8081` through `8086`; there are no additional provider ports.

MySQL readiness uses TCP `127.0.0.1`, because the entrypoint's temporary init
server accepts Unix-socket connections before all init SQL has finished. Wait for
the TCP readiness probe before applying migrations. The migration entry also
ensures `credit_award_task_000..003` on both user databases and checks their
`(user_id, award_order_id)` unique keys before message-job starts.

Run `python3 tests/test-mysql-initialization.py` for an isolated Docker regression:
full init SQL/readiness, the actual bill join on two MySQL collations, and reused
volume recovery with existing award receipts. It uses generated containers and
tmpfs; it does not delete the stack's volumes or prove a full fresh-stack acceptance.

## Interface Checks

- Login: `POST /api/v1/auth/login`
- Verify: `GET /api/v1/auth/verify`
- Registration availability: `GET /api/v1/auth/registration`; `POST /api/v1/auth/register` only when explicitly enabled
- Current identity: `GET /api/v1/auth/me` with the user's token
- Account access: ADMIN-only `GET /api/v1/auth/users?userId=…` and `PUT /api/v1/auth/users/{userId}/access` with `expectedVersion`
- Admin config: `GET /api/v1/admin/config/list`
- Activity query: `GET /api/v1/raffle/activity/query_stage_activity_id`
- Draw auth failure: `POST /api/v1/raffle/activity/draw_by_token` without token
- Chatbot: `POST /api/v1/chatbot/ask`
- Current chatbot quote: `GET /api/v1/chatbot/pricing` (read-only configuration, not provider health or an accepted bill)
- Usage bills: `GET /api/v1/chatbot/usage-bills` and `GET /api/v1/chatbot/usage-bills/{invocationId}` with the user's token
- First-draw progress: `GET /api/v1/rewards/first-draw` returns server progress and claim state; only explicit `POST /api/v1/rewards/first-draw/claim` creates/continues a claim

Script: `scripts/smoke-api.sh`.

用户工作台导航为概览、AI 对话、活动与奖励、钱包与流水、使用账单、账户设置。真实环境检查报价与新请求一致、账单未知金额不显示为零、暂停后仍能接续原活动单，以及退出先撤销当前 Token。账户设置查询真实登录名／业务 ID／角色／状态；注册默认关闭，开启后只创建 USER，角色或状态修改要求重新登录。离线界面测试见 `tests/e2e/console-ui.spec.js`、`identity-ui.spec.js`、`activity-pools-ui.spec.js` 和 `task-progress-ui.spec.js`；它们拦截 API，不能替代真实授权或到账验收。需要只看布局时可运行 `python3 tests/preview-console.py 15174`，使用页面上标明的模拟数据；该预览不连接业务服务，也不执行领取、兑换或模型调用。

## Task Checks

MQ 消费者与 XXL handlers 运行在 **`big-market-message-job-service`**；market 日志只覆盖 HTTP/RPC。排障时先看 message-job。

- XXL executor `appname` must be **`big-market-message-job`** (see `docs/dev-ops/mysql/sql/xxl_job.sql` and `message-job-service` `application.yml`). Handler catalog (seed id, default `trigger_status`, money-replay notes): `docs/xxl-job-handlers.md`.
- Do not stop at XXL Admin HTTP health: its executor group must contain a non-empty registered address. `acceptance.sh` enforces this.
- `SendMessageTaskJob` scans shared task rows whose retry time is due; after the
  bounded retry limit, inspect `manual_pending` rows instead of expecting an
  infinite automatic loop.
- `UpdateActivitySkuStockJob` flushes activity SKU stock.
- `UpdateAwardStockJob` flushes award stock.
- `DispatchCreditAwardTaskJob` dispatches award-credit outbox rows.
- `StrategyAwardStockConfirmJob` confirms pending `strategy_award_stock_confirm_task` rows after award save.
- `CreditPayDeliveryReconcileJob` retries stuck `wait_pay` credit-exchange deliveries (CAS `compensating` before refund/SKU restore).
- `DlqReplayJob` is disabled by default. After idempotency/terminal-state review,
  an operator moves selected `mq_dead_letter` rows to `reviewed`, enables
  `JOB_DLQ_REPLAY_ENABLED=true`, and manually enables/triggers the stopped XXL seed.
- `RemoteWriteReconcileJob` retries `pending_remote_write_task` RPC writes. It caps retries at five and marks exhausted rows `failed`; after fixing the root cause, first inspect with `./scripts/replay-pending-remote-write.sh --dry-run <out-business-no> <operation>`, then replay the exact reviewed key without changing its payload. Valid operations are `credit_create`, `quota_create`, `quota_update`, and `quota_rollback`.
- `ChatRefundReconcileJob` retries due chat `refund_state=pending` sessions and
  moves exhausted rows to `manual_pending`; `ChatDeductReconcileJob` does the
  same for unresolved deductions.
- `ChatDeductReconcileJob` probes account orders for chat sessions stuck in `deduct_state=deducting`; it marks only the local session and never repeats the debit.

Check consumer/job logs primarily from `big-market-message-job-service`; use `big-market-market-service` for draw/HTTP path only.

## DDL / Init

- Outbox: `docs/sql/credit-award-task-outbox.sql` (Docker: `docs/dev-ops/mysql/sql/z-credit-award-task-outbox.sql`)
- Reconcile tables: `docs/sql/reconcile-tables.sql` (Docker: `docs/dev-ops/mysql/sql/z-reconcile-tables.sql`)
- Bounded retry migration: `docs/sql/migrations/V20260719__bounded-retry-states.sql`
  (old volumes: run `./scripts/apply-stack-migrations.sh`)
- Stock confirm outbox: `docs/sql/strategy-award-stock-confirm-task.sql`
- DLQ reference: `docs/sql/mq-dead-letter.sql`
- Persistent identity: `z-auth-user.sql`, then `z-identity-users.sql`; check the three added columns, unique login-name index, `auth_user_role`, and `auth_identity_lock.id=1`
- Task progress: `z-task-progress.sql`; both user databases must have `user_task_event`, its event/source unique keys, and `user_reward_task_progress`

## Message Checks

- `send_award` is consumed by `SendAwardConsumer`.
- `send_rebate` is consumed by `RebateMessageConsumer`.
- `credit_adjust_success` is consumed by `CreditAdjustSuccessConsumer`.
- Stock-zero events are consumed by `ActivitySkuStockZeroConsumer`.
- `reward_grant` is consumed by message-job's reward consumer through market/account owner contracts.
- `task_progress` is consumed only by message-job's `TaskProgressConsumer` through market RPC. A committed APPLIED/DUPLICATE receipt confirms progress, not credit arrival.
- DLQ topology (`RabbitMQDlqConfig`): DLX `dlx` → `activity_sku_stock_zero.dlq`, `credit_adjust_success.dlq`, `send_rebate.dlq`, `send_award.dlq`, `reward_grant.dlq`, `task_progress.dlq`.
- DLQ persistence + `DlqReplayJob` in `RabbitMQDlqConfig` / `mq_dead_letter` table (`business_message_id` reactivation on re-DLQ; replay only `reviewed`).
- Draw rate limit: Admin `system.rateLimiterSwitch` publishes to Nacos runtime switches; `RaffleDrawApplicationService.draw` uses `@RateLimiterAccessInterceptor`.

## Log Checks

- Gateway logs contain `traceId`.
- Service logs contain propagated `traceId`.
- MQ failures produce task state changes or DLQ logs.
- Job locks log skipped executions rather than duplicate writes.

## Metric Checks

- Actuator health is enabled on each service.
- Prometheus scrape config is in `docs/dev-ops/prometheus/prometheus.yml`.
- Alert rules: `docs/dev-ops/prometheus/rules/big-market-alerts.yml` (pending/failed remote write, DLQ, chat refund/deducting, credit award failed, strategy stock pending/manual).
- Additional message-job gauges expose legacy task backlog/oldest age/poison
  rows and chat `manual_pending` rows; alert on sustained growth and review
  the exact business key before replaying.
- Grafana config is under `docs/dev-ops/grafana`; the learning stack has annotated
  dev-only credentials, while secure acceptance requires explicit non-default
  `GRAFANA_ADMIN_USER` and `GRAFANA_ADMIN_PASSWORD` overrides.

## Alert runbook (business gauges)

Gauges are published by `BusinessMetricsPublisher` on **message-job** (`big_market_*`).

| Alert | Metric | First checks | Mitigations |
| --- | --- | --- | --- |
| `ChatRefundPending` | `big_market_chat_refund_pending` | Confirm `ChatRefundReconcileJob` enabled/firing; inspect `chat_credit_session` rows with `refund_state=pending` | Fix account RPC / token; let reconcile retry; do not manually clear without matching credit ledger |
| `StrategyStockConfirmPending` | `big_market_strategy_stock_confirm_pending` | Confirm `StrategyAwardStockConfirmJob`; inspect `strategy_award_stock_confirm_task` pending rows vs award save failures | Restore DB/Redis connectivity; replay job after root cause; avoid double-confirming stock |
| `PendingRemoteWriteBacklog` / `MqDeadLetterPending` | existing rules | Remote-write reconcile / DLQ review flow above | Review the exact business key; replay failed remote writes with `replay-pending-remote-write.sh` only after root-cause repair, and use `DlqReplayJob` only for reviewed MQ dead letters |
| Legacy task backlog / chat manual pending | `big_market_legacy_task_backlog`, `big_market_legacy_task_oldest_age_seconds`, `big_market_legacy_task_manual_pending`, `big_market_chat_manual_pending` | Query due/poison rows and inspect `last_error` | Repair dependency, then replay one reviewed idempotency key; do not reset retry metadata blindly |

## Secure profile

- Learning/default compose: `SPRING_PROFILES_ACTIVE=docker` (or local equivalents) — permissive RPC/gateway defaults.
- Production-like demo:
  - `docker compose -f docker-compose.yml -f docker-compose.secure.yml up --build -d`
  - Requires explicit non-dev `JWT_SECRET`, `APP_INTERNAL_RPC_TOKEN`, `ADMIN_TOKEN`, `CHAT_INTERNAL_SERVICE_TOKEN`, `XXL_JOB_TOKEN`, `GATEWAY_APP_TOKEN`, `MYSQL_USER`, `MYSQL_ROOT_PASSWORD`, `RABBITMQ_USER`, `RABBITMQ_PASS`, `XXL_JOB_ADMIN_USER`, `XXL_JOB_ADMIN_PASSWORD`, and `APP_AUTH_SEED_USERS`; `apply-stack-migrations.sh` rotates the XXL admin row from the supplied values. Secure acceptance also requires `DEMO_USER_ID` / `DEMO_USER_PASSWORD` and `DEMO_ADMIN_USER_ID` / `DEMO_ADMIN_PASSWORD` entries matching initial `APP_AUTH_SEED_USERS`. Auth seed initialization preserves existing password hashes and disabled status; a later seed change does not rotate an existing password.

## Expansion branch activation

Follow [AI credit expansion rollout](./ai-credit-platform-rollout.md) for new tables,
Auth MySQL connection, random-sign cutover, finite-pool publication and recovery-handler registration.
Storage/admissions default off and sign mode defaults to legacy. The expansion
branch passes clean verification (19 modules, 235 tests), Context, and actual
isolated fresh/secure activation checks. Random sign, task events, manual claims,
finite pools, five real process-exit boundaries and identity persistence passed
172 assertions, with another 27 live secure assertions. Enabled-stack Playwright
passed 47 tests twice; restored-default Playwright passed 46 twice. See
[implementation plan section 12](./ai-credit-platform-implementation-plan.md#12-2026-10-03freshsecure-与新奖励启用验收)
for hashes, artifacts and remaining runtime boundaries.
Check the four central pool tables and paused `ActivityPoolReconcileJob` seed after
migration, then verify its real executor address and a controlled trigger before
enabling it. Unknown pool tickets must retain their original IDs and budget;
do not close/release a pool merely because eight automatic attempts ran out.

Task events default off. Follow rollout section 8: migrate, enable task storage,
verify the consumer/DLQ and existing SendMessageTaskJob registration, then enable
the market producer. Pause production while retaining storage for pending events.
Historical status reads may repair progress from original owner facts; neither
those reads nor MQ consumption may create a claim, reserve budget or grant credit.
Review the stable user/type/order source before replaying task-progress DLQ rows.

E0b runtime checks: configure `AUTH_SEED_ADMIN_USER_IDS` before the first role
initialization, and keep the Auth URL/internal credential consistent in market,
chatbot and admin. All four services default to current-session checks; secure
forces them on. A user named admin or an old username allowlist does not grant
JWT privileges. Confirm old/unversioned tokens fail, disabled tokens fail across
all three callers, re-enabled accounts require new login, revoked roles stay
revoked after restart, stale access edits return a conflict, and concurrent edits
cannot remove the last active ADMIN. Preserve the original user/request for a
pending paid-chat refund when the account changes mid-call. The H2/MockMvc tests
cover the local contracts; Docker now also verifies registration, cross-service
disabled-token rejection, re-login after activation, persisted password/status/roles
and concurrent last-administrator protection. Password rotation used an isolated
stored-hash fixture, not a new rotation HTTP API; see implementation plan section 12.

E0–E1 historical runtime checks (2026-10-03): isolated fresh/secure and activated rewards
passed complete acceptance, real raffle/account closure and paid charge/refund
receipts. Original storage mounts were retained; all seven restored launchers
match the final clean JAR hashes. Normal rewards remain off, sign mode legacy,
registration off, and three new recovery seeds paused. See implementation plan
section 12; the historical July freeze evidence remains separate.

For repeatable isolation, build current images, then use
`scripts/isolated-acceptance.py start`, `acceptance`, `enable-rewards`, the runtime
probes, another `acceptance`, and `restore`. Private generated
credentials/configuration are stored under ignored `data/isolated-acceptance/`
(directory 700/files 600) by default. `ISOLATED_ACCEPTANCE_STATE_DIR` selects a
strict child of this repository's `data/`; relative paths resolve from the repository
root, and paths or symlinks escaping that directory are rejected. Use the same value
for every runner action and runtime probe. Retain the old isolated state and volumes
for this integration; do not run cleanup or upgrade the normal environment.
The runner uses exclusive default host ports and new dedicated volumes; it does
not remove the normal stack's volumes. Public provenance, validation results and
restoration evidence are under `target/fresh-secure-artifacts/`.

`fresh-provenance.json` records the initial empty-volume origin. Startup logs and
`fresh-secure-summary.txt` distinguish `entry_mode=fresh` from `entry_mode=reuse`,
with matching `fresh=true|false` and the isolated prefix. A resumed initialized
environment is reuse; acceptance internally uses `--reuse` in both cases to preserve
data. Archive each phase's public artifacts before another environment writes to
these shared output directories.

Acceptance, feature activation and the platform/reward/security runtime probes share
the runner's `require_active_isolated` guard. They reject restored, cleaned,
uninitialized or non-`bm-verify-` state. Resume, acceptance and restore invalidate the
old `acceptance_passed` before execution; only a completed acceptance sets it true.
Failed feature activation leaves its corresponding enabled marker false.

The ARM XXL 2.5.0 admin image requires `SPRING_APPLICATION_JSON` with
`xxl.job.accessToken`; its ignored uppercase variable alone is insufficient.
Confirm real executor registration and manual handle callback 200.
Secure gateway requires an explicit `GATEWAY_APP_TOKEN`.

Use `python3 tests/test-web-gateway-recreation.py` after the web image is built to
verify its API/health proxy follows a changed gateway IP without restarting.
The refund script waits for a remote 1-credit quote and verifies the original
bill has charge=1/refund=1/net=0 before declaring immediate refund PASS.
`secure` takes precedence over `docker` in `DefaultCredentialGuard`; public defaults
are rejected. All Dubbo launchers set `app.internal-rpc.enforce=true` in secure.
- Negative checks: `./scripts/smoke-security.sh`
- Acceptance: `./scripts/acceptance.sh` (default `--reuse`, **does not** auto-start Docker). Use `--start-stack` only when you want the script to `compose up` (CI bootstrap).
- `scripts/validate-microservices-runtime-safety.sh` is not sufficient alone; run Maven boot-related tests and stack smoke after changes.

## Acceptance entry (preferred)

Gates (Maven + health + DDL/XXL + real raffle-award/account closure + Chat compensation + Playwright twice; the shared demo account is run with one worker; optional secure). **No implicit `docker compose up`.**

| Mode | Proves | Notes |
| --- | --- | --- |
| `--reuse` (default) | Old volumes still work | Stack must already be healthy, or pass `--start-stack` |
| `--fresh --confirm-destroy-volumes` | Full init from empty volumes | Destructive; still needs `--start-stack` to rebuild |
| `--secure` | Non-default credentials + `smoke-security.sh` | Requires `DEMO_*` / `ADMIN_TOKEN` / `GRAFANA_*` env |

```bash
# Manual start (recommended locally — avoids surprise containers)
docker compose -f docs/dev-ops/docker-compose-environment.yml up -d mysql redis rabbitmq nacos xxl-job-admin elasticsearch
./scripts/apply-stack-migrations.sh
docker compose up --build -d

./scripts/acceptance.sh --reuse
./scripts/acceptance.sh --secure --start-stack   # CI / bootstrap with secure overlay
./scripts/acceptance.sh --fresh --confirm-destroy-volumes --start-stack
```

Failure dumps go to `target/acceptance-artifacts/` (`compose ps`, service logs, health snapshot, summary).

Do not treat `validate-microservices-runtime-safety.sh` alone as closed-loop proof.

## Completion Standard

For this learning project, local build and smoke validation replace real
production observation windows. Record any unavailable dependency honestly and
rerun once the dependency is available. Prefer `./scripts/acceptance.sh`;
confirm Maven module tests green, Docker stack up, real raffle-award/account
closure, Chat compensation, and Playwright. Current verified/unverified
boundaries are recorded in `docs/LEARNING-FREEZE.md`.

## E2–E4 验收入口

- 新页面为 `/platform.html` 和 `/platform-admin.html`；Vite 构建输出静态页面，先运行 `npm run typecheck:web` 与 `npm run build:web`。
- 在隔离 fresh／secure 基线通过后，运行 `python3 scripts/isolated-acceptance.py enable-platform`，再运行 `python3 tests/test-platform-runtime.py --group all`。此脚本拒绝使用已恢复的默认栈；受控模型明确标注模拟，不能证明真实付费成功。
- `AssetAndInvocationRecoveryJob_DB1/DB2`、`PlatformWorkflowRecoveryJob_DB1/DB2` 属于 `big-market-message-job`；V17 及 `zz-platform-recovery-handlers.sql` 按原 appname 保留暂停 seed。须核对实际地址与受控触发回调，不能只看健康端点。
- 先迁移三业务库，启用 storage，再发布有限预算、容量与模型版本，最后启用 admissions；暂停新请求时继续保留 storage 和原操作恢复。全部变量见 `.env.platform.example` 与代码交接。
- MySQL 运行验收覆盖同用户并发预留与 Key 上限。原操作无法确认时查询同一凭据；不重新发送供应商请求，不通过改业务号绕过 UNKNOWN。
- 本机若启用 SOCKS 全局代理，验收 Java 探针使用进程级 `-DsocksProxyHost=` 直连隔离 Docker 私网；系统和外部 HTTPS 代理保持原设置。
- Flyway 使用单一 `scripts/platform-migrate.sh` runner。已执行 V1–V18 不改校验和；不用 repair 或重新初始化旧卷处置升级问题。供应商成功调用、资源真实用量回馈与成熟 cohort 的证据边界见实施计划。

2026-10-04 整合后从恢复状态接续：先保全源码及私有状态，`resume` 会记录并暂停当前普通运行集合，启动保留的隔离环境，并使旧通过标记失效；失败恢复原集合。资源新接受前使用原目录的 identity 审计接口归一历史绑定，同时核对预算和在途占用不变，并发布 RESOURCE／CONTRIBUTOR 两类累计与日限额。接续资源用例入口为 `python3 tests/test-platform-runtime.py --group resources --reconcile-identities`；完整 `--group all` 包含 request_gate 和 large_tools，两组也支持独立运行。当前结果见 [整合记录](./ai-credit-platform-integration-status.md)。

默认关闭态在另一套空卷中验证。先归档启用态证据并 restore 旧环境，保留旧六卷及私有状态，然后从仓库根执行：

```bash
ISOLATED_ACCEPTANCE_STATE_DIR=data/isolated-acceptance-defaults-20261004 python3 scripts/isolated-acceptance.py start
ISOLATED_ACCEPTANCE_STATE_DIR=data/isolated-acceptance-defaults-20261004 python3 scripts/isolated-acceptance.py acceptance
ISOLATED_ACCEPTANCE_STATE_DIR=data/isolated-acceptance-defaults-20261004 python3 scripts/isolated-acceptance.py restore
```

这会另建六个专属空卷，扩展开关保持默认关闭，不运行 enable-rewards／enable-platform；安全用例也必须带同一状态目录变量。不要通过关闭旧启用环境的 storage 遗弃原在途操作。两套环境都保留证据和卷，退出后恢复原普通容器；不迁移普通库或部署新镜像，不执行 cleanup。命令安排本身不表示阶段验收已通过。
