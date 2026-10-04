# Data And Outbox

## Credit

Credit data is represented by `user_credit_account` and `user_credit_order`.
Credit writes are owned by the credit/account domain and repository adapters.

Code paths:

- `big-market-domain/src/main/java/com/dyx/market/domain/credit`
- `big-market-infrastructure/src/main/java/com/dyx/market/infrastructure/adapter/repository/CreditRepository.java`
- `big-market-account-service/src/main/java/com/dyx/market/account/provider/AccountCreditServiceRPC.java`

Idempotency keys include `out_business_no`, chatbot `requestId`, and
award-credit `award_order_id`.

Chat billing: Redis idempotency key is `chat:request:{userId}:{requestId}`.
`ChatCreditSession` lives on shards `big_market_01` / `big_market_02` only (see
`z-reconcile-tables.sql`). Both `ChatCreditSessionRepository` (market/job) and
`ChatCreditSessionSupport` (chatbot fallback refund bookkeeping) must call
`IDBRouterStrategy.doRouter(userId)` before DAO access. The market session is the
authoritative deduction record; chatbot does not create a second deduction row.
Duplicate keys must not reset
`refund_state`. Paid chat requires valid JWT before idempotency cache lookup.
Refunds require a deduction session; public refund HTTP is removed — chatbot uses internal token route.
Credit out_business_no: `chat_{userId}_{requestId}` / `chat_refund_{userId}_{requestId}`.
Refund compensation: `refund_state` may transition `none|pending → refunding → refunded`.
Retryable failures use `next_retry_time` with bounded exponential backoff; after the configured
limit the session enters `manual_pending` with a truncated `last_error` instead of remaining
indefinitely in an automatic retry loop.

Versioned identity policy does not replace these keys. User IDs accepted by a
paid invocation stay immutable even if the account is disabled or its role changes
before the provider fails. Chatbot records a pending refund using the captured
user ID and original request ID; it does not derive a new compensation identity
from an already-invalid token. Existing message-job reconciliation continues that
same deduction/refund session. Invalid nonblank tokens cannot become anonymous
free asks or replay a prior result; bill/result reads also require current identity.

Expansion branch (2026-10-03): logged-in chat adds a `chat_invocation` record on the
same user shard before debit or provider execution. `(user_id, request_id)` and a
request-content hash prevent replay with different input; a SQL CAS, rather than
the Redis processing TTL, grants execution ownership. The accepted provider/model
and fixed-price snapshot are persisted without provider secrets. The old debit and
refund keys and `chat_credit_session` remain authoritative. Bill reads join that
session instead of copying a second refund state. `calling` after a crash is an
unknown execution result and is not automatically sent to the provider again.
The bill join explicitly uses the invocation request's `utf8mb4_unicode_ci`
comparison policy; old session tables can inherit MySQL 8's `utf8mb4_0900_ai_ci`.
This avoids a mixed-collation query failure without rewriting stored request keys,
debit/refund receipts or their indexes. User identity comparison remains binary.
Successful response replay comes from SQL; legacy Redis responses can be imported
without pretending their original price version is known. Unresolved legacy sessions
or processing cache entries are held as `legacy_pending`, never retried as a fresh
model invocation. Anonymous free chat retains its existing Redis path.

The migration is `z-chat-invocation-bills.sql`, included in fresh initialization and
`apply-stack-migrations.sh`. Stop old ask traffic during cutover to prevent mixed
Redis-only and SQL-owned execution. Enable `CHATBOT_BILLING_ENABLED` after migration;
once new records exist, do not revert to Redis-only handling. Disabled durable
billing rejects paid asks. The first implementation has no provider-result query
or automatic cleanup/recovery of unknown invocations yet; it exposes those facts
through bills and preserves the existing credit reconciliation jobs. Response
retention cleanup and automatic owner reconciliation are subsequent work, not a
claim that the request is globally exactly-once.

New reward grants use `IAccountRewardGrantService` and
`credit_grant_operation`, keyed by `(user_id, operation_id)`. Operation identity
is separate from the original successful credit `out_business_no`. A server
fingerprint covers user/source/amount/trade name/eligibility threshold. The grant
receipt and credit effect commit in the same account transaction; eligibility
rejection commits only a REJECTED receipt, without a trade or MQ event. Cancel
inserts the same operation's REJECTED tombstone when no effect committed. A late
grant hits that unique operation and returns its terminal facts, while a grant
already committing causes cancellation to wait and return SUCCESS. Cancellation
only fences the new typed operation; mixed old/new callers must be drained at
cutover and cannot bypass it by sending a legacy createOrder for the same source.
An existing source order is adopted only after checking owner, direction, amount
and trade name. NOT_FOUND still is not proof of permanent rejection.

Reward eligibility now checks available plus reserved P; holding P does not
let the user bypass the original threshold. G has a separate account and cannot
be spent on model calls. The shared `RewardGrantCommands` fingerprint uses the versioned v1 field
sequence, UTF-8 length prefixes, explicit null and normalized decimal strings;
market independently matches that fingerprint and every source/amount/owner field.

## Expansion task rewards

The first typed task matcher is `first_draw@1`: global, lifetime, target one,
including verified historical draws. When `REWARD_TASK_EVENTS_ENABLED` is enabled,
`AwardDispatchSupport` appends `RAFFLE_DRAW_COMPLETED` to the existing user-shard
`task` Outbox in the transaction that inserts the award and marks its original
raffle order used. The event uses the saved award time, read back within that
transaction, and contains no reward amount. Existing SendMessageTaskJob dispatches
`task_progress`; only message-job consumes it, through `IMarketTaskProgressService`.

market explicitly selects the user's shard before its transaction and verifies
the original award/used-order join, including canonical user/order, activity,
strategy and saved time. `user_task_event` is unique by event ID and by
`(user_id,event_type,order_id)`; an immutable content hash prevents altered replay
even when an envelope ID is repaired. Its receipt and
`user_reward_task_progress` commit together. Repeated or later draws cannot
increment the capped lifetime qualification. Progress reads can backfill old or
delayed events from the same owner facts. Task storage and event production both
default off; enable storage before production and retain it for pending deliveries.

The consumer ACKs only a matching committed APPLIED/DUPLICATE owner receipt.
Lost replies, invalid facts and unavailable storage throw; `task_progress.dlq`
uses the existing reviewed replay flow with a stable user/type/order business key.
No new XXL handler or automatic DLQ replay is added. Progress is separate from
manual reward claims: consuming an event or reading task status never creates a
claim, holds budget or grants credit. Frontend progress is read-only; arbitrary
multi-task rules and scripts remain outside this first matcher. Qualification
proves a draw was accepted, not that its prize credit has arrived.
User-controlled task progress or amounts are never accepted. Eligibility is unique on
`(user_id, task_id, scope_key, window_key)`; rule version is a stored snapshot and
is intentionally absent from this unique key.

market owns central `reward_rule`, `reward_budget`, `reward_budget_reservation`,
and user-shard `user_reward_claim`. A prepared user intent precedes a conditional
central budget hold. Transition to `dispatching` and append to the existing
`task` Outbox commit in one user-shard transaction. The new message contains only
owner/claim/operation IDs. `reward_grant` runs only in message-job; it queries the
original account operation first, reads market's accepted command if needed,
then grants through account RPC. It never treats a bare duplicate error as proof.

market confirmation re-queries account itself. SUCCESS moves held budget to used;
REJECTED releases it. NOT_FOUND, ACCEPTED, network errors and timeouts leave it
held. Budget settlement precedes the claim terminal write and is repeatable after
a crash. Old-attempt confirmations may settle only their own budget reservation;
they cannot overwrite a later claim attempt. New attempts require confirmed old
rejection; all attempts retain the same final success business source
`reward_{claimId}`. No public cancellation endpoint has been added.

Existing `SendMessageTaskJob_DB1/DB2` sends the new Outbox. New
`RewardClaimReconcileJob_DB1/DB2` asks market to resume at most 20 due intents per
call, with at most eight automatic attempts and exponential delays. Afterward the
user can explicitly continue the original operation. Original-operation requeue
is throttled to one Outbox append per 30 seconds. This is business-state recovery;
it does not approve or rewrite DLQ audit records. `reward_grant.dlq` is persisted
by the existing DLQ mechanism with a stable operation business ID.

`z-reward-claims.sql` provides fresh/reuse DDL, initial 30 P task / 3000 P budget,
and two paused recovery-handler seeds resolved by executor app name
`big-market-message-job`. Activation and runtime registration checks are described
in [expansion rollout](./ai-credit-platform-rollout.md). Both storage enablement
and new admissions default off. Once storage is enabled, pausing admissions keeps
reads, confirmations and accepted-intent recovery available. At initial delivery only clean verification and offline Context tests had run.
The later E0–E1 isolated MySQL/RPC/MQ and process-exit evidence is recorded in
implementation-plan section 12; the final V18 batch is tracked separately in
the integration status. Those results do not prove every untested failure boundary.

Random calendar sign uses the same claim/operation/budget mechanism behind the
original calendar-sign API, selected by a launcher-owned optional extension Port.
Default mode is legacy. `reward_sign_rule` publishes a 15–25 P range, holding
threshold and daily budget; first prepare persists the exact draw and optional
SKU. Source remains `{userId}_integral_{yyyyMMdd}`. Accepted daily budget
`daily_sign_{yyyyMMdd}` is created once and is not resized by later rule changes.

`ICalendarSignSnapshotPort` participates in the claim user transaction. It records
the old integral rebate fact without appending a second legacy integral message,
and appends the original SKU rebate Outbox only on first insertion. A repeat
validates the frozen contents rather than overwriting configuration or duplicating
quota. P grant refusal does not undo independently dispatched SKU rights. User
history can resume the same pending operation across days; the history endpoint
cannot create a new operation for a rejected past day. On the configured cutover
day, historical checks include both old JVM and Shanghai site dates. UTC timestamp
migration remains future work; current database times use the existing +08:00 setup.

## Expansion finite activity pools

market owns immutable `activity_prize_pool`, `activity_pool_prize`, durable
`activity_pool_ticket` and operator `activity_pool_audit` in the central database.
Publication holds `sum(stock * maximumCredit)` once in the parent reward budget,
then arms a new SKU and strategy before opening a future participation window.
The exact pool window retains millisecond precision. Its legacy activity dates
have second precision: publication rounds the start down and the end up so that
MySQL rounding cannot reject a request within the pool's accepted window. Pool
admission still enforces the exact start/end and pause state before quota creation.
The only fallback is another finite prize in that same pool. Admission locks the
pool, uses current locking reads for per-user/day limits and saves a unique
`(user_id, activity_id, request_id)` intent with the original 12-character order ID
before quota effects. Operator audit is in the same transaction as each mutation.

PREPARED transitions once to CREATING. A verified original user order with no
quota-rollback intent permits ADMITTED. CREATING with an unknown quota result or
missing user order never issues another debit; it remains pending for probing or
manual review. There is no new quota query/cancel receipt contract yet. SNAPSHOT
stores the prize, original stock reservation, random integer amount and upper
bound once. Lost award-save replies require reading the original award fact;
unavailable reads do not refund quota or release stock.

`send_award` in message-job hands `budget_credit` back to market through
`IMarketActivityPoolService`; market accepts only its persisted award snapshot.
The resulting `pool_prize` claim uses the existing reward Outbox with the draw's
original `orderId` as its successful credit source. It does not add the legacy
`credit_award_task` or a second parent-budget hold. The persisted grant command
uses `AWARD`; account maps this to the existing `AWARD_CREDIT` ledger trade name,
while preserving `AWARD` in the operation fingerprint and original source.
Authoritative account SUCCESS
or REJECTED releases the prize's upper bound; only actual successful credit is
added to used. UNKNOWN keeps the whole unresolved portion held. Reservation and
pool settlement commit together centrally, then claim and award-history terminal
projections commit in one user transaction; retries repair the gap.

Central locking order is pool → ticket → operation reservation → parent budget.
Finite exhaustion fences the user raffle order failed and confirms quota rollback
before releasing stock/allocated slots. Fallback may reset only a released ledger
entry with NULL `lock_surplus`, meaning it never acquired stock; acquired/applied
reservations cannot be revived. Crash replay adopts the ledger's original award,
rather than a newly randomized candidate.

Pause/expiry prevents new admissions while accepted tickets continue under their
original IDs. Any PREPARED/CREATING/ADMITTED/SNAPSHOT/STORED/FAILING ticket blocks
closure. Close releases only the pool's remaining held budget once; old SKU
exchange orders and unused quota retain their existing reconciliation lifecycle.
`ActivityPoolReconcileJob` runs in message-job, at most 20 due tickets and eight
automatic attempts, and defaults paused. Feature storage/admissions default off.
The 2026-10-03 isolated MySQL/Redis/RPC/MQ checks passed actual publication,
concurrent limits, paused-order recovery, duplicate delivery, stock projection
after executor restart, and terminal closure. Exact evidence and remaining
unverified crash boundaries are recorded in the implementation plan; the H2
lost-award-save-response test alone does not prove that runtime boundary.

New auto-generated chat request IDs are 19-character URL-safe encodings of 14
secure random bytes, so the old refund business key fits VARCHAR(64) with a
32-character user ID. Caller-provided and historical IDs are never rewritten.

Exchange (NR-007): `SkuProductShopCartRequestDTO.requestId` is required; `out_business_no`
retains `{userId}_{sku}_{requestId}` for every source that fits VARCHAR(64).
Long inputs use `sku_` plus the first 60 hex characters of SHA-256 over
length-framed user/SKU/request fields. Retries derive the same source; existing
valid sources and accepted pending records are not rewritten.

Exchange SKU stock uses the same `out_business_no` as the durable reservation key.
Cold SKU reads distinguish absent Redis keys from a real zero counter;
initialization uses atomic SET NX, so repeated warming cannot replenish stock.
The decrement ledger carries that key through the delayed flush queue; explicit
credit rejection uses the restore ledger to remove an unapplied queue item or
increment MySQL once when the decrement was already applied. Unknown credit
results keep the `wait_pay` reservation for delivery reconciliation and do not
restore stock early.

## Award

Award data is represented by `award`, `user_award_record`, and award dispatch
task rows. Draw writes the award record and message task; consumers complete
distribution.

The legacy credit award path uses the local transactional Outbox. `SendAwardConsumer`
runs only in **message-job-service** (market must not scan `trigger.listener`). It
writes a `credit_award_task`; XXL handlers `DispatchCreditAwardTaskJob_DB1/DB2`
(jobs 5/6) must move it to `dispatched` and call account RPC. Their seeds are
enabled by both fresh init SQL and `z-learning-freeze-demo.sql` for reused volumes.

The account write implementation is selected by Spring Profile: local profiles use
the in-process adapter, while Docker uses account-service RPC. This selection does
not change the award Outbox transaction or its idempotency key.

`user_award_record.award_state=completed` means that the award action has been
durably accepted by the local award flow. For a credit award it does **not** by
itself prove final account delivery. Operational verification must correlate
`award_order_id` across the award record, `credit_award_task`, and
`user_credit_order`/balance. `smoke-raffle-award-e2e.sh` enforces that closure.

Code paths:

- `big-market-domain/src/main/java/com/dyx/market/domain/award`
- `big-market-infrastructure/src/main/java/com/dyx/market/infrastructure/adapter/repository/AwardRepository.java`
- `big-market-trigger/src/main/java/com/dyx/market/trigger/listener/SendAwardConsumer.java` (runtime: message-job)
- `big-market-message-job-service/.../config/DispatchCreditAwardTaskJob.java`
- `big-market-message-job-service/.../WriteAdapterLocalConfig.java` (local award dispatch)

## Rebate

Rebate data is represented by `daily_behavior_rebate` and
`user_behavior_rebate_order`. Sign-in creates one rebate order per user/day and
publishes a rebate message.

Code paths:

- `big-market-domain/src/main/java/com/dyx/market/domain/rebate`
- `big-market-infrastructure/src/main/java/com/dyx/market/infrastructure/adapter/repository/BehaviorRebateRepository.java`
- `big-market-trigger/src/main/java/com/dyx/market/trigger/adapter/LocalRebateOrderAdapter.java`
- `big-market-trigger/src/main/java/com/dyx/market/trigger/listener/RebateMessageConsumer.java`

## Task Outbox

Publication preserves the persisted business `message_id` in RabbitMQ message
properties. Each transport attempt gets a separate `CorrelationData` ID, including
raw-payload publications without a business ID. Broker ACK is required before
dispatch succeeds; duplicate business messages must not share transport futures.

The shared `task` table supports message retry for award, rebate, credit trade,
and related events. Learning DDL references describe per-domain outbox tables:

- `credit_award_task`
- `rebate_task_outbox`
- `credit_trade_task_outbox`
- `award_dispatch_task_outbox`
- `raffle_quota_decrement_ledger`

These SQL files show table shape, shard key, unique key, state machine, and
retry indexes for local study.

The shared `task` table has the same bounded-retry contract: `fail` rows are
eligible only when `next_retry_time <= NOW()`, retry delay is capped, and the
hard limit moves poison rows to `manual_pending`. `retry_count`,
`next_retry_time`, and `last_error` make backlog, age, and manual-review gauges
queryable without logging business payloads. The reusable migration is
`docs/sql/migrations/V20260719__bounded-retry-states.sql`; old Docker volumes
must run `./scripts/apply-stack-migrations.sh` because MySQL init scripts are
not replayed.

## Stock flush

Strategy award stock uses `reservationId` per queue event. Activity SKU stock uses
**`lockSurplus`** (Redis decr snapshot) per queue event. Durable idempotency is a
MySQL ledger (`strategy_award_stock_decrement_ledger` /
`activity_sku_stock_decrement_ledger`) in the same transaction as the surplus
`-1`. Redis `SETNX` is an optional fast-path only — a crash between SETNX and DB
must still apply the ledger on retry. Pending queue keys are tracked in Redis
sets so flush jobs can drain work after an activity goes offline; the flush scan
also merges durable `reserved` ledger rows, so recovery does not depend on the
Redis pending set surviving a process failure.

## Chat billing intent

`ChatCreditApplicationService.deduct` inserts `chat_credit_session` with
`deduct_state=deducting` **before** remote debit (`chat_{userId}_{requestId}`).
On SUCCESS / INDEX_DUP the session CAS/marks `deducted`. Explicit REJECTED may
mark `failed`; UNKNOWN keeps `deducting` for reconcile. Refund keys remain
`chat_refund_{userId}_{requestId}`.

## Pending remote write

`PendingRemoteWriteSupport.enqueue(..., userId)` writes to the central
`big_market.pending_remote_write_task` store (the userId remains in the payload)
so a market-shard outage cannot erase the only compensation hand-off. Older
per-shard copies are scanned for backward compatibility.
Task states: `pending` → `continuation_pending` → `done`. Remote adapters
classify `SUCCESS` / `REJECTED` / `UNKNOWN`; only UNKNOWN enqueues pending.
Continuation failures must not mark `done`.

## Idempotency key catalog

| Domain | Key / shape | Where enforced |
| --- | --- | --- |
| Credit trade | `out_business_no` | `user_credit_order` unique; account createOrder |
| Chat debit | Redis `chat:request:{userId}:{requestId}`; credit `chat_{userId}_{requestId}` | Chatbot cache + `user_credit_order` |
| Chat refund | `chat_refund_{userId}_{requestId}` | Credit refund order / reconcile |
| SKU exchange | Existing `{userId}_{sku}_{requestId}` when ≤64 characters; otherwise `sku_` plus 60 SHA-256 hex characters from length-framed user/SKU/request fields | Activity order unique; the same source is used for stock reservation, debit and delivery |
| Award dispatch | `award_order_id` (also credit `out_business_no` when awarding points) | `user_award_record` / credit award task |
| Award MQ / task | `message_id` on outbox `task` rows | Task unique + consumer INDEX_DUP |
| Rebate order | `biz_id` = `{userId}_{rebateType}_{outBusinessNo}` (sign-in `outBusinessNo` = `yyyyMMdd`) | `user_behavior_rebate_order` unique |
| Rebate consume | same `bizId` as credit/quota `out_business_no` | `RebateMessageApplicationService` treats INDEX_DUP as benign |
| Strategy award stock | `reservationId` (raffle `orderId`) | Redis reserve + `strategy_award_stock_decrement_ledger` |
| Activity SKU stock | `(sku, lockSurplus)` | `activity_sku_stock_decrement_ledger` |
| Quota decrement | ledger key per draw/order | `raffle_quota_decrement_ledger` |
| DLQ | `business_message_id` (stable); `message_id` per DLQ event | `mq_dead_letter` |

## MQ DLQ topology

`RabbitMQDlqConfig` declares DLX `dlx` and four durable DLQ queues (routing key = original queue name):

| Original queue | DLQ queue |
| --- | --- |
| `activity_sku_stock_zero` | `activity_sku_stock_zero.dlq` |
| `credit_adjust_success` | `credit_adjust_success.dlq` |
| `send_rebate` | `send_rebate.dlq` |
| `send_award` | `send_award.dlq` |

Persistence table: `mq_dead_letter` (`docs/sql/mq-dead-letter.sql`). Auto-replay selects `state='reviewed'` only.
If persistence fails, the consumer applies bounded delay before requeueing to
avoid a tight retry loop. Listener logs record message identifiers and payload
length, never the full money-effect payload.

## Duplicate Handling

The project prevents duplicate effects through:

- MySQL unique keys on business ids and message ids.
- Duplicate-key handling in repositories and consumers.
- Redisson locks around account and task operations.
- State fields such as `create`, `completed`, `fail`, `pending`, `dispatched`,
  `failed`, and `manual_pending`; retry timing and error metadata are bounded.
- Explicit refund/rollback operations for chatbot credit and raffle quota.

Chat debit `CREDIT_CREATE` tasks use a continuation after remote reconciliation:
only after the account order is confirmed does the job mark the matching
`chat_credit_session` from `deducting` to `deducted`, preserving refundability
after a timeout with an unknown remote outcome.

DLQ replay is manual-by-default for money-effect messages. The job bean and XXL
seed are disabled unless explicitly enabled, and its query only selects rows in
`reviewed` state. After checking the queue, business idempotency key, and remote
terminal state, an operator may authorize one row with:

```sql
UPDATE mq_dead_letter
SET state = 'reviewed', retry_count = 0, update_time = NOW()
WHERE id = ? AND state IN ('pending', 'manual_pending');
```

## Verification

For local learning, explain each write path from controller/listener to
repository and then run `./scripts/acceptance.sh --reuse`. A health endpoint or
static validator alone is not outbox proof.

## AI platform accepted intents (2026-10-03)

New account reservations preserve the original user/operation/business hash, P/G source, Key window and entitlement batch. A durable cancel tombstone blocks a delayed reserve/activation; ACTIVE is never released merely by a timer. Chatbot stores request and immutable price/supply snapshots before holding assets and physical cost/slots. Its single provider-attempt CAS precedes the only network call, and result/usage precede the settlement outbox. Stream readers do not own charging, cancellation or supplier retries.

V18 `ai_request_gate` serializes accepting and rejecting an original user/request/content hash. A definite admission rejection persists REJECTED before the UI can clear that intent; a late concurrent POST cannot accept it. A missing request query alone is not a rejection: the browser may resubmit the same content and request ID, while an already accepted invocation remains behind the same single-attempt gate. The canonical supplier identity prevents equivalent HTTPS URL spellings from creating independent physical budgets; unreconciled legacy identities block new admission while original accepted settlements remain recoverable.

Market game/contribution/code/invitation/feedback owners preserve original reward eligibility and budget intents before using the existing reward claim/outbox. Game opening activates its hold; message-job confirms the immutable end result and entry receipt before a reward. Resource exchange stores the original account grant command, and message-job continues that command until a confirmed terminal receipt. Tool tasks have one parent asset hold and three persisted single-attempt steps; recovery continues confirmed work and never redoes an UNKNOWN step.

Feedback holds also snapshot physical-resource and contributor cumulative/daily ceilings. Both policy rows are locked before an intent; existing HELD ceilings and CLAIMED amounts count toward the caps, including old intents. Day exposure uses the original accepted_at, so a late confirmation or cancellation cannot free a newer day. Tool aggregation is persisted in MEDIUMTEXT before final account settlement; final recovery only advances the original parent receipt and owner state. Account grant time is recorded with the entitlement operation and replayed unchanged through RPC, independent of the earlier exchange intent time.

Known finance continuations use `workflow_recovery` for eight attempts with backoff and manual audit. Real unknown usage/results require evidence or the snapshotted 24-hour platform dispute policy. A waiver returns the original user hold but retains unknown supplier cost exposure; it does not create a zero-cost confirmed attempt. The current working-tree verification and external-provider limits are recorded in [implementation plan](./ai-credit-platform-implementation-plan.md); the earlier code handoff is provenance, not a test result.
