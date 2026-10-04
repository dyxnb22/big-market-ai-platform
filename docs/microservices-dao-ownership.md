# DAO Ownership Matrix

Compact source for DAO ownership and service-boundary learning. Current status:
domain-level DAO coupling is resolved through ports/adapters for the local
microservices architecture. That does **not** mean that every service launcher
is technically prevented from loading every shared Mapper or from performing
every cross-context write.

**Enforcement level:** this matrix is a **logical convention with partial
compile-time/resource checks**, not a complete database-per-service boundary.
Runtime boundaries rely on ports/adapters and Docker profiles. CI adds domain
and launcher ArchUnit rules plus Mapper/DDL gates in
`scripts/validate-mapper-ddl-gates.sh`; shared Mapper XML remains duplicated per
launcher and service-level SQL ownership is not yet fully enforced.

## Contexts

activity / draw; account / quota; credit; fulfillment / award; rebate;
strategy; task / outbox; chat billing / compensation; MQ / DLQ; query / ES;
auth; admin / config; chatbot.

## Owner rules

An Owner is the service responsible for a table's meaning, DDL, state machine,
write contract, and compatibility. The default rule is that other services use
typed RPC/ports for commands and may only use explicitly documented shared
queries. The following are deliberate learning-project exceptions rather than
proof of strict single-writer isolation:

| Owner | Controlled exceptions |
|---|---|
| auth | `auth_user` stores login identifiers, password hashes, and account status. Auth alone reads and writes credentials; local/acceptance seed properties are bootstrap fixtures that are hashed before persistence. |
| account | `message-job` temporarily claims and transitions `raffle_activity_order` during payment-delivery reconciliation; account remains the Owner of the order and all credit/quota invariants. `user_credit_order` list reads for the user-facing credit ledger go through `IAccountCreditService.queryUserCreditOrders` RPC in Docker; dev/local/test profiles read in-process via `ICreditAdjustService` (documented shared query). |
| market | `message-job` completes `user_award_record`, advances stock projections/ledgers, and reconciles chat session states; these writes are explicit compensating/projector operations protected by idempotency keys. `account` may read stable SKU/strategy configuration. `user_award_record` list reads for the user-facing draw history are market-local (`IAwardRepository.queryUserAwardRecords`). |
| message-job | Producers may append to `task`, `pending_remote_write_task`, and stock-confirm tasks through typed Ports. `message-job` alone advances retry/failed/manual/done states and owns DLQ persistence. |
| chatbot | `chat_invocation` on user shards is owned and written by chatbot. `ChatInvocationRepository` uses the injected routing datasource and explicit `DBRouterTemplate` routing, with single-statement CAS for execution ownership. It joins `chat_credit_session` as a registered read exception to show authoritative deduction/refund facts; it does not advance that session or write credit balances. Existing chatbot refund bookkeeping remains the earlier controlled exception. |

Expansion reward receipts: account owns `credit_grant_operation` on both user
shards. `IAccountRewardGrantService` exposes grant/query/cancel with an immutable
input fingerprint. The optional grant metadata is carried through the existing
credit aggregate; receipt, conditional account update, original credit order and
transaction Outbox commit together. A rejected/cancelled operation blocks late
replay of that operation ID. The JDBC port uses the same injected routing
datasource as MyBatis and does not publish events or own market reward budgets.
Legacy commands without grant metadata follow the existing path. New reward
consumers must use this typed contract and explicitly check the receipt state.

Expansion task rewards: market owns central `reward_rule`, `reward_budget`,
`reward_budget_reservation` and user-shard `user_reward_claim`. Its launcher-local
JDBC repository shares the routing datasource with MyBatis. Local transactions
start only after selecting the intended database. The accepted claim transition
and `IRewardGrantOutboxPort` append to `task` share the user transaction; central
budget operations are separate, repeatable steps, not a distributed transaction.
Reading `IUserAwardRecordDao.queryUserAwardRecordListByUserId` to prove first-draw
participation is a registered market-local query exception. This read explicitly
selects the user's shard with `DBRouterTemplate` and restores the outer route;
a DAO annotation alone does not perform that routing. It does not complete award
dispatch or infer arrival of credit awards.

message-job owns `reward_grant` and its DLQ, and the two reward recovery handlers.
It reads accepted grant snapshots and confirms/reconciles claims only through
`IMarketRewardFulfillmentService`, never direct reward-table writes. market
confirmation queries authoritative account receipts; no caller-supplied amount
or success claim can settle the budget. Existing raffle consumers stay unchanged.
The new market RPC implementation is physically in the market launcher but in
the existing `trigger.rpc` package for Dubbo scanning; it is not compiled into
the shared trigger module or message-job launcher.

Task progress: market owns user-shard `user_task_event` and
`user_reward_task_progress`. The first typed matcher is `first_draw@1`, globally
once per lifetime and admitting verified historical participation. Its repository
explicitly routes by user before starting the local transaction, verifies matching
used raffle orders and award facts (including canonical user, activity, strategy
and original time), and commits the immutable receipt and capped qualification
together. Event and source unique keys plus a fingerprint reject altered replay.
Querying first-draw progress may backfill it from those same owner facts when an
old draw has no event or delivery is delayed; it never creates a claim or grant.

`ITaskProgressOutboxPort` is an append-only producer exception to message-job's
`task` ownership. AwardDispatchSupport appends `task_progress` alongside the award
and used-order transition in the user transaction when explicitly enabled. The
existing SendMessageTaskJob dispatches it. Only message-job owns its consumer and
DLQ; it calls `IMarketTaskProgressService`, not task-progress tables. Receipt ACK
means qualification persisted, not reward delivered. Manual claim/budget/account
contracts and original award dispatch retain their ownership and business keys.

market also owns central `reward_sign_rule`. `ICalendarSignSnapshotPort` is a
registered local rebate write adapter: it persists the accepted P/SKU snapshot
into the original user rebate tables in the claim transaction; P fulfillment uses
the new claim Outbox, while SKU appends its existing `send_rebate` Outbox once.
It does not publish before commit or write credit balances.

market owns central `activity_prize_pool`, `activity_pool_prize`,
`activity_pool_ticket` and `activity_pool_audit`. Its pool repository uses the same
routing datasource and selects central/user databases before local transactions.
It writes new immutable strategy/activity/SKU definitions in the draft transaction;
publication holds the parent reward budget once. User raffle/award records are
market-local authoritative reads for recovery, with quota effects still through
the account Port/RPC. Final pool-prize claim confirmation updates its own award
history projection alongside the claim in one user transaction.

message-job owns `ActivityPoolReconcileJob` and the `budget_credit` award adapter.
It calls `IMarketActivityPoolService` to prepare/recover original pool snapshots;
it does not write pool tables or credit accounts. `reward_grant` remains the only
new account grant consumer. The old finite stock ledger is a controlled shared
projection: market can reset only never-acquired released reservations for a
finite fallback; message-job keeps flush/confirmation ownership.

Auth owns central `auth_user`, `auth_user_role` and `auth_identity_lock` through
its launcher-local `JdbcAuthUserRepository` and single datasource. Credentials
remain internal; login aliases are separate from immutable business user IDs.
Registration generates that ID and grants USER only. Access updates serialize
through the policy lock, recheck the actor's current ADMIN/version, use the target
version as a CAS, and protect the last active administrator. Status/role changes
advance the token version. Seed credentials and roles initialize only missing or
uninitialized records, preserving updated hashes, disabled status and revoked
roles. Other services read current session policy through the credential-protected
Auth HTTP contract; they do not write these tables or receive password hashes.

The shared physical MySQL container means these are logical boundaries, not
independent database permission or failure domains.

## Transaction and failure-domain notes

- Account decrement/rollback and its quota ledger are one account-local
  transaction. Market's Docker path calls that contract over RPC; it does not
  make the market request and account transaction atomic.
- An UNKNOWN account response is handed off with the original business key to
  central `big_market.pending_remote_write_task`; reconciliation calls the
  account rollback contract and then advances the task state. The central table
  is independent of a user shard and account JVM, but it still runs on the same
  MySQL host as `big_market_01`/`big_market_02`.
- `task` intentionally uses producer append plus message-job state transition;
  this is a controlled shared Outbox exception, not a strict single-writer
  table.
- Chatbot's direct session fallback and message-job's order/stock/award
  projection writes are transitional, registered exceptions. This learning
  freeze does not attempt to replace them with new internal RPCs.

## Table Coverage

`auth_user`, `raffle_activity`, `raffle_activity_account`, `raffle_activity_account_day`,
`raffle_activity_account_month`, `raffle_activity_count`,
`raffle_activity_order`, `raffle_activity_sku`, `raffle_activity_stage`,
`raffle_quota_decrement_ledger`, `user_raffle_order`,
`user_credit_account`, `user_credit_order`, `credit_award_task`, `award`,
`user_award_record`, `daily_behavior_rebate`, `user_behavior_rebate_order`,
`strategy`, `strategy_award`, `strategy_rule`, `rule_tree`, `rule_tree_node`,
`rule_tree_node_line`, `task`, `chat_credit_session`, `mq_dead_letter`,
`auth_user`, `auth_user_role`, `auth_identity_lock`, `chat_invocation`, `credit_grant_operation`, `reward_rule`,
`reward_sign_rule`, `reward_budget`, `reward_budget_reservation`, `user_reward_claim`,
`user_task_event`, `user_reward_task_progress`,
`activity_prize_pool`, `activity_pool_prize`, `activity_pool_ticket`, `activity_pool_audit`.

## AL Couplings

| AL | Historical coupling | Status |
|----|---------------------|--------|
| AL-1 | StrategyRepository -> IRaffleActivityDao | resolved through `IStrategyActivityMappingPort` |
| AL-2 | StrategyRepository -> IRaffleActivityAccountDao | resolved via IStrategyActivityAccountPort; AL-2/AL-3 |
| AL-3 | StrategyRepository -> IRaffleActivityAccountDayDao | resolved via IStrategyActivityAccountPort; AL-2/AL-3 |
| AL-4 | ActivityRepository -> IUserCreditAccountDao | resolved through account/credit ports |
| AL-5 | AwardRepository -> IUserRaffleOrderDao | resolved through award activity-order port |
| AL-6 | AwardRepository -> IUserCreditAccountDao | AL-6 resolved via IAwardCreditWritePort |
| AL-7 | DispatchCreditAwardTaskJob -> ICreditAwardTaskDao | resolved through credit award dispatch port |
| AL-8 | BehaviorRebateRepository -> ITaskDao | decision complete; resolved via IRebateTaskOutboxPort |
| AL-9 | CreditRepository -> ITaskDao | decision complete; resolved via ICreditTradeTaskOutboxPort |
| AL-10 | AwardRepository -> ITaskDao | decision complete; resolved via IAwardDispatchTaskOutboxPort |
| AL-11 | AwardRepository -> ICreditAwardTaskDao | AL-11 resolved via IAwardCreditWritePort |

## Enforcement

Before new DAO, repository, Mapper, or service-boundary changes, update this
file with the Owner and the exact exception. At minimum, check:

1. account-owned credit/quota commands still use account RPC in Docker;
2. market Docker does not install local account write adapters;
3. new `message-job` direct writes to account/market tables are added to the
   exception list with an idempotency key and state transition;
4. every duplicated Mapper statement is compared across launchers, while
   service-specific statements are explicitly documented;
5. fresh DDL and old-volume migrations agree on state widths, especially
   `pending_remote_write_task.state VARCHAR(24)`, task retry metadata, and
   chat `manual_pending`/`last_error` fields.

This checklist is **not** a claim that the shared infrastructure scan is
strictly owner-scoped. Physical single-source Mapper XML remains deferred
(BM-017 subset).
Decision notes are consolidated in `docs/MICROSERVICES.md` and
`docs/LEARNING-FREEZE.md`.

## Cross-References

- Current index: `docs/MICROSERVICES.md`
- Readiness boundary: `docs/LEARNING-FREEZE.md`

## AI platform extension ownership (2026-10-03)

Account owns `user_credit_account` (available/reserved P), `asset_reservation`, `account_key_window`, `user_game_account`, `game_credit_order`, `user_entitlement_batch`, `entitlement_asset_source` and `entitlement_grant_operation` (including the V18 grant timestamp) on user shards. Auth owns the central `auth_api_key` and registration facts. Chatbot owns user-shard `ai_invocation`, V18 `ai_request_gate`, provider attempts, stream chunks, settlement outbox, tool tasks/steps/outbox/owner and invocation resolution audit; central `ai_model`, immutable model versions/offers/acceptances and supplier capacity/reservations/physical identity are the chatbot supply owner. Canonical physical identity is unique; old identity reconciliation preserves its financial resource ID.

Market owns central attribution/campaign/code/invitation, contributions/themes/month limits/reputation/reuse, authorized resource registration and feedback intent, V18 `resource_feedback_limit`, resource products/exchanges/support/completion-use, budget intents and platform audit. The feedback application service locks physical-resource and contributor policies before storing the intent and budget hold in one central transaction; old holds remain part of the ceiling. Resource exchange projects the account grant timestamp from its RPC receipt and preserves a conservative confirmation boundary when the legacy fact is absent. Game state/day/owner/move tables stay on the user's shard and are market-owned; the day counter binds to actual started_at. `workflow_recovery` is written by the relevant Owner in that Owner's database. V17 `workflow_resume_audit` records chatbot's original AI/tool continuation commands on the same user shard.

Registered read exceptions: `ResourceFeedbackService` (market) reads the immutable chatbot invocation price/usage facts, account asset terminal state and central supplier confirmed cost to qualify the original feedback intent. `PlatformMetrics` (market) reads chatbot AI/tool terminal facts, account asset terminal states, auth registration facts and supplier reservations for SQL business reports. These readers cannot change balances, provider attempts or cost receipts. `ResourceProductPublicationService` (market) reads the current model binding and physical capacity under a central transaction; authorized resource approval can establish the shared physical identity/capacity without raising an existing physical ceiling. Reward and growth publication services stay within their existing central owner tables; the HTTP controller contains no SQL or transactions. Chatbot publishes its model/capacity/offer action to the shared central `platform_audit` as an explicit audit-write exception.

Docker credit/asset/entitlement writes remain account RPC. New jobs execute only in message-job and invoke Owner maintenance RPC; reward consumers reuse the existing idempotent account grant contract. This is logical ownership, not new hard-enforced DAO scan isolation. See [code handoff](./ai-credit-platform-code-handoff.md) for exact migrations and feature gates.
