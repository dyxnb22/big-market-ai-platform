# XXL-Job Handlers

Seed source: `docs/dev-ops/mysql/sql/xxl_job.sql` (executor group `big-market-message-job`).
Older volumes may need `docs/dev-ops/mysql/sql/z-xxl-job-extra-handlers.sql` for jobs 7–14.

`trigger_status`: `0` = stopped, `1` = running.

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

Alignment gate: `XxlJobHandlerAlignmentTest` / `scripts/validate-microservices-runtime-safety.sh` section 8.
Expansion migrations resolve the existing group by `app_name='big-market-message-job'`
and preserve operator-selected trigger state on repeat. Static alignment and offline
Context pass. Real executor address and all three new handlers were confirmed
in the 2026-10-03 default stack; their controlled recovery triggering remains
unverified. See implementation plan section 11.
Task progress reuses handlers 2/3 and the existing bounded retry policy; it adds
no handler or seed. Its consumer calls market to persist qualification only.
