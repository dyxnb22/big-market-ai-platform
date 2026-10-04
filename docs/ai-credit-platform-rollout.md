# 扩展分支迁移与启用记录

<!-- completion-sync:current:start -->
当前核对：2026-10-04，本地范围完成。41 项保持原编号与验收合同：29 项属于可在本地完成的主线，9 项保留外部真实正向标准，T06–T08 共 3 项保持独立候选。逐项源码、局部证据和状态见 [本轮覆盖记录](./ai-credit-platform-completion-coverage.md)。真实供应商成功付费调用、真实资源回馈正向到账、付费首用及成熟 cohort 仍待验证；不使用受控模拟、合成合同账本或人工审核替代真实业务事实。

验收期间仅在接收工作树推进，未进入 main、未提交。验收完成后，用户已授权在接收分支单独提交；普通业务库升级、生产部署和候选技术采用保持独立。原环境、原业务键、七服务、Java 17 与 V1–V18 保持约定。
<!-- completion-sync:current:end -->

历史阶段记录：适用 `codex/ai-credit-platform-20261003`。2026-10-03 E0–E1 阶段的未提交工作树已完成 clean verify（19 模块、235 项）、完整隔离 fresh＋secure、六个奖励／任务／奖池开关及随机签到／注册启用后的真实运行验证；172 条奖励／身份断言和 27 条安全断言通过，47 项浏览器连续两轮通过。原默认复用环境恢复后，46 项浏览器亦连续两轮通过；原数据卷保留，扩展开关关闭、签到 legacy、恢复 seed 暂停。实际镜像哈希、修复与边界见 [实施计划第 12 节](./ai-credit-platform-implementation-plan.md#12-2026-10-03freshsecure-与新奖励启用验收)。这份记录不把本地验证当作生产发布。

## 1. 已交付与前提

- 保留七服务、旧扣费／退款／抽奖业务键、静态前端和现有 Outbox 派发。
- 新增持久调用账单、数据库账号凭证、新奖励账户操作凭据、预算、首抽与随机签到领取、事件驱动首抽进度，以及限时有限奖池与运营发布。
- E0b 已交付默认关闭的注册、独立登录名、持久角色、账号状态与活跃 Token 版本联动。当前账号沿用已有用户标识，统一以数据库中保存的规范值签发和返回；新注册生成 32 字符业务 ID。登录／新奖励限制业务 ID 至 32 字符，当前 P、G、账单、预留、权益与预算金额为六位小数。E2–E4 资产预留、Key、游戏、模型／工具、贡献／资源、支持及增长代码已合并；首次归并与本轮验证分别见实施计划第 14、15 节。

## 2. 迁移次序

切换前停止旧版本的 ask 和新奖励写流量，避免两个版本争同一个业务来源。

1. 备份中央库和两个用户库，保存当前配置及镜像版本。
2. 执行 `z-auth-user.sql`、`z-identity-users.sql`、`z-chat-invocation-bills.sql`、`z-credit-grant-operations.sql`、`z-reward-claims.sql`、`z-calendar-sign-rewards.sql`、`z-reward-prize-pools.sql`（依赖奖励预算表），最后执行 `z-task-progress.sql`。它们在 `docs/dev-ops/mysql/sql/`，既供全新 Docker 初始化，也由 `scripts/apply-stack-migrations.sh` 接入旧卷迁移。
3. 确认两用户库均有 `chat_invocation`、`credit_grant_operation`、`user_reward_claim`、`user_task_event`、`user_reward_task_progress` 和事件业务来源唯一索引 `uq_task_event_source`；中央库有 `auth_user` 及其 `login_name`／`token_version`／`roles_initialized`、唯一登录名索引、`auth_user_role`、`auth_identity_lock` 的 id=1，以及四张 `reward_*` 表和四张 `activity_pool_*`／`activity_prize_pool` 表。领取／预留的交易名称、门槛、SKU 和来源字段属于这一扩展批次，在 `z-reward-claims.sql` 一并创建。完整 stack 脚本还执行原有迁移与种子，选择其入口时检查那些操作的影响。
4. 更新 auth、admin、account、market、message-job、chatbot 及前端版本；内部 RPC token 与现有安全覆盖保持一致。Auth 必须能够连接中央 MySQL，使用 `APP_AUTH_SEED_USERS` 初始化缺失账号；首次角色初始化之前配置 `AUTH_SEED_ADMIN_USER_IDS`，详见第 7 节。已有密码哈希、禁用状态和已初始化角色不会被启动种子覆盖。此次会话切换要求所有旧的无版本 JWT 重新登录，不混用旧版校验器继续放行旧 Token。
5. chatbot 的 `CHATBOT_BILLING_ENABLED` 默认 true，须先完成 DDL；一旦新记录存在，不回退到 Redis 独占执行。暂时设 false 会拒绝付费调用，不能作为正常回滚策略。

用户控制台已替换为六个独立工作区。前端版本新增 `console.css`／`console.js`，需与提供 `GET /chatbot/pricing` 的 chatbot 版本一起更新；旧后台没有此接口时页面明确显示报价无法查询，不假设固定 1 积分。报价读取不需要新 DDL，不修改已接受调用的价格或扣费／退款来源键。活动与钱包入口迁移不改变首抽、签到、奖池和原订单接续合同。

没有自动回滚已发生的积分交易；失败时保留原操作记录与业务键，通过原版本能力和明确迁移方案恢复。

## 3. 首抽启用

| 设置 | 默认 | 含义 |
| --- | --- | --- |
| `REWARD_EXPANSION_STORAGE_ENABLED` | false | 完成迁移后设 true，开放奖励查询与已接受意图的接续 |
| `REWARD_EXPANSION_ENABLED` | false | 设 true 后接收新的奖励领取及拒绝后的新尝试 |
| `RewardClaimReconcileJob_DB1/DB2` | seed 暂停 | 核对注册后开启，每 30 秒扫描各库最多 20 条 |

XXL 种子通过 `xxl_job_group.app_name='big-market-message-job'` 选组，匹配 message-job 的 executor appname。重复迁移不会覆盖已经调整的任务状态。运行前必须查看注册的执行器地址和启动日志中的两个 handler，并各做一次受控触发；本次隔离 secure 环境已确认同组执行器地址，两个 handler 的实际手动触发与回调均为 200；正常环境的 seed 继续暂停。

新领取暂停只关闭 `REWARD_EXPANSION_ENABLED`；storage 保持 true，确认、原操作派发和接续继续执行。对有在途领取的实例不能通过关 storage 遗弃它们。

首批规则为 `first_draw@1`，奖励 30 P，预算 `first_draw_v1` 为 3000 P。发布新规则时追加版本；旧领取继续使用接受时的金额、预算和来源。规则版本变化不重置终身一次资格。已持有／已用预算不可通过下调总额抹掉，数据库 CHECK 同时限制其和不超过总预算。

## 4. 随机签到切换

- `REWARD_SIGN_IN_MODE` 默认 `legacy`，原固定签到和 SKU 返利继续由原入口处理。设置为 `random` 后，同一个原 HTTP/RPC 签到入口委托新快照合同，避免两个入口分别发 P。
- 切换时停止旧签到写流量，记录 `REWARD_SIGN_IN_CUTOVER_DAY=yyyyMMdd`。随机模式固定站点日为 Asia/Shanghai；切换日同时检查旧 JVM 日期和站点日期的返利，避免时区调整多领。既有记录只查询原账户来源的真实凭据，不重建随机奖励。
- 一旦产生新快照，保持 random 合同；暂停新的领取用 admissions 开关。不能用回切 legacy 来绕过预算或处置未知授予。
- 首批为 15–25 P、500 P 门槛、每日 5000 P。首次准备保存金额、门槛、规则版本和可选 SKU；配置变化、预算等待、拒绝后的新尝试均不重新抽样。每日预算在首次准备时确定，同日发布新规则不自动扩充已建立的预算。
- 门槛是授予前条件，领取后允许超过 500 P。账户 SQL 检查可用 P＋冻结 P；预留不降低授予门槛。独立 SKU 权益使用原 `userId_sku_yyyyMMdd` 来源，只有首次保存快照才追加其 Outbox，不随 P 重试重复发配额。P 被拒绝时，独立 SKU 的既有派发仍有自己的结果。
- 新 `GET /api/v1/rewards/sign-in` 展示状态；历史按站点日游标查询，跨日 `continue` 只接续已有原操作。过去日期已拒绝的操作不通过历史入口建立新尝试。
- 数据库时间沿用当前 MySQL `+08:00` 配置；站点日单独保存。统一 UTC 时刻的迁移尚未实施。

## 5. 限时有限奖池启用

| 设置 | 默认 | 含义 |
| --- | --- | --- |
| `REWARD_EXPANSION_STORAGE_ENABLED` | false | 奖池领取依赖的预算／操作存储须先启用 |
| `ACTIVITY_POOL_STORAGE_ENABLED` | false | 迁移后启用奖池查询、发布和原订单接续 |
| `ACTIVITY_POOL_ENABLED` | false | 开放新的本池 SKU 兑换与抽奖；关闭不停止原订单履约 |
| `ActivityPoolReconcileJob` | seed 暂停 | 核对同组 executor 注册后开启，每 30 秒扫描最多 20 单 |

- 管理页的活动发布入口使用原 `/raffle/erp/**` 鉴权。JWT 操作者须具有当前持久 ADMIN／OPERATOR 角色，保存规范用户 ID；静态运营令牌保存 `admin-token` 审计身份。用户名白名单不再授予 JWT 管理权限。草稿不可变，调整规则使用新活动／策略／SKU／奖品编号；版本范围 1–9999，编号范围 900000000–999999999。
- 先保存具体草稿，再核对窗口、个人／每日上限、奖品库存、整数金额范围、四位小数概率合计 1 及有限兜底。发布前按库存乘上界持有预算，装配 SKU／策略后才接收参与，首次发布须早于 `opensAt`。装配失败处于 ARMING，可按原编号重试；窗口已过则关闭未参与草稿，用新编号创建。
- 迁移 seed 只建立 `limited_pool_demo_v1` 的 3000 P 预算，不自动添加活动。管理页样例设定未来窗口及 900 P 奖池；保存前核对独立编号未被占用。不要修改旧活动、规则或参与单的金额。
- 单笔领取来源始终为原抽奖 `orderId`；账户确认后释放该奖品上界，成功仅记实际金额为 used。重复消息不重抽金额，不重复持有或入账。窗口结束／暂停后继续原订单不接收新的参与；有 UNKNOWN／在途票据时关闭失败，不能提前释放预算。
- 自动恢复最多 8 次后保留事实，不换号重做。CREATING 且没有可确认的原用户订单时不重新扣配额，需核对原配额 ledger／`pending_remote_write_task`；当前没有新的配额操作查询／取消合同，不能靠删除票据或直接关闭释放。
- 池关闭针对参与票据与奖池预算。旧 SKU 兑换订单、库存和未用配额仍按原账本与对账任务处理；已购次数须在参与窗口内使用，当前不提供窗口结束后的自动未用次数退款。
- 奖池暂停用 admissions／池状态，保持两个 storage 开关为 true。检查 `send_award` → market 原奖品接管 → `reward_grant` → account 凭据 → market 预算／领取终态；不得额外发旧 `credit_award_task`。三个新增恢复 handler 的迁移都按 executor appname 选组，重复迁移保留已有 trigger 状态。

## 6. 2026-10-03 阶段矩阵与当时边界（历史）

完整结果见实施计划第 12 节。此表区分真实运行证据和本地合同测试，不能从 handler 注册或 H2 PASS 推断闭环。

| 场景 | 2026-10-03 实际运行结果 |
| --- | --- |
| fresh／secure、内部 RPC 与恢复 handler | 全新专属卷初始化；七服务 secure、缺失／伪造凭证拒绝与正确凭证通过；三个新恢复和两个原派发 handler 实际受控回调 200；Prometheus 七 target 与 Grafana 随机凭证通过 |
| 同用户并发、重复消息、末份预算 | 并发随机签到／首抽只保存原快照和操作，唯一来源入账；首抽最后 30 P、每日最后 25 P 两人并发不超发 |
| 跨库进程退出 | 意图、预算 HELD、Outbox 提交、账户 SUCCESS 待确认、预算 USED 待用户终态五个位置实际退出市场进程，原号接续后唯一入账与预算一致 |
| 确定拒绝、新尝试与旧消息 | 消费前真实持有量达到 500 P 时拒绝，旧操作永久 REJECTED；真实扣 1 P 后新尝试沿用日键／金额，迟到旧 RPC 与旧 MQ 不加钱或覆盖新尝试 |
| 暂停／自动恢复上限 | 新签到 admissions 关闭后原申请继续履约；八次恢复用尽后不换号，补充受控容量后手动接续原号 |
| 身份与账单 | 真实注册、持久规范 32 字符用户；禁用／角色撤销跨服务拒绝旧 Token，恢复须新登录；重启保留存储密码／禁用／角色；MySQL 并发保护最后 ADMIN；真实扣 1／退 1／净 0 |
| 有限奖池 | HTTP 运营创建／重复发布、精确开场窗口、长号兑换、防重、并发个人／日上限、暂停后重启接续原奖品、重复 grant、真实库存 job 重启和关闭只释放剩余上界均通过 |
| 首抽事件进度与手动领取 | 实际原中奖事实／Outbox→MQ→market RPC→用户进度；重复／换信封编号同源防重，坏事实持久 DLQ 审计，原有效事实受控重放；读取／进度不自动领取，真实浏览器手动领取到账 |
| 完整浏览器／默认恢复 | 已启用 secure 栈 47 项连续两轮，恢复原默认栈 46 项连续两轮；原六个基础服务的数据挂载相同、七 JAR 匹配最终 clean 产物 |

以下保留 2026-10-03 阶段未执行／未交付边界；已补齐的本地标准逐项见当前覆盖记录，不能用历史待办推断仍缺少主线代码：

- 真实跨午夜迟到确认、统一 UTC 存储迁移，以及运行环境中既有 P／SKU 快照冲突；保留本地测试与实际运行证据的区分。
- 有限奖池原中奖保存提交后响应丢失的全部进程退出位置；现有 H2 合同测试不能代替该故障注入。CREATING 且配额结果不可确认仍保留原单，尚无新的配额操作 query/cancel 合同，继续阻止关闭；自动探查次数耗尽不证明可以释放预算。
- 首抽原中奖事务回滚、提交后响应丢失和历史补齐后迟到消息等全部 MySQL 故障位置；已有本地真实事务测试和正常 MQ／Owner 闭环，不能将其写成全部运行故障通过。
- 本次没有审核批准或重放损坏的 DLQ 行；仅从已保存 Owner／Outbox 核对并重放原有效事实。坏行仍待人工审核。
- 2026-10-03 阶段尚未单独覆盖有限奖池运营浏览器创建→发布→参与组合，只有 HTTP／模拟 UI；本轮独立真实组合覆盖已登记于逐项记录，不把一条组合用例当成最终完整浏览器通过。真实供应商付费成功与供应商结果 UNKNOWN 缺少有效外部测试凭证。
- E2–E4、生产 HA／容量／安全不属于本次完成证据。正常环境扩展开关默认关闭，不因隔离验收自动开启。

## 7. 身份与会话切换

| 设置 | 默认 | 含义 |
| --- | --- | --- |
| `AUTH_SESSION_CHECK_ENABLED` | true；secure 强制 true | JWT 必须匹配当前账号状态／版本；false 仅供旧离线测试兼容，不作为线上回滚方案 |
| `AUTH_SERVICE_URL` | local `http://127.0.0.1:8081`；Docker `http://big-market-auth-service:8081` | market／chatbot／admin 内部会话查询目标 |
| `APP_INTERNAL_RPC_TOKEN` | 原开发默认；secure 要求明确非默认值 | 四服务使用同一内部凭证，查询不携带用户密码 |
| `AUTH_SEED_ADMIN_USER_IDS` | 回退 `ADMIN_USER_IDS`，再回退 admin | 仅在角色尚未初始化时授予 USER＋ADMIN；其他旧账号初始化 USER |
| `AUTH_REGISTRATION_ENABLED` | false | 完成迁移与身份验收后显式开启注册；关注册不删除已有账号 |

- 先部署 DDL，再启动 auth 并确认配置中的管理员业务 ID 存在且启用，核对 `roles_initialized` 与实际角色，随后启动其他校验服务。角色初始化只执行一次；后续调整该环境变量不会恢复已撤销角色或产生管理员。不得清空初始化标记来绕过权限合同。
- 无版本旧 JWT、停用账号 JWT、角色／状态旧版本 JWT 均不再有效。恢复账号递增版本，用户必须重新登录。会话查询每次读取当前状态，不缓存成功结果；auth 暂时不可用时认证请求失败，仍需关注原接口的失败响应与超时。
- `GET /auth/registration` 查询注册开关；`POST /auth/register` 只接受登录名和密码并授予 USER；`GET /auth/me` 查询当前资料。`GET /auth/users?userId=…` 与 `PUT /auth/users/{userId}/access` 需要当前 ADMIN，后者携带 `status`、`roles` 和查询得到的 `expectedVersion`。409 后重新查询；不能修改最后一个启用管理员使其失去 ADMIN／active，也不能用已变化的操作者会话提交。
- 注册不自动签发 JWT、不创建余额或发奖励。旧业务用户 ID 保留；更改角色／状态不换用户分片，不重置首抽资格、签到键或账户来源。已接受付费调用的失败退款继续以原用户／请求号落待恢复意图；禁用不取消既有退款／发奖恢复。
- REVIEWER 可审核成果和复用，禁止自审；资源、支持、预算及人工调用核验需要 OPERATOR／ADMIN。平台配置和账号管理要求 ADMIN；ERP 活动运营接受 ADMIN／OPERATOR；普通用户不能凭用户名为 admin 或旧白名单取得角色。

## 8. 首抽事件进度启用

| 设置 | 默认 | 含义 |
| --- | --- | --- |
| `REWARD_TASK_STORAGE_ENABLED` | false | 两用户库完成任务 DDL 后在 market 启用，接受内部事件／读取与补齐首抽进度 |
| `REWARD_TASK_EVENTS_ENABLED` | false | storage 已启用、消费者和派发器已核验后在 market 启用，原中奖事务追加事件 Outbox |

- 先执行任务迁移并部署 market 与 message-job，保持 producer 关闭；启用 storage 后检查内部 `IMarketTaskProgressService`，以及 durable `task_progress`、DLX `dlx` 和 `task_progress.dlq`。事件入口只有内部 RPC，没有允许浏览器提交完成计数的 HTTP 接口。
- 派发复用原 `SendMessageTaskJob_DB1/DB2`，没有新增 handler 或种子。确认同组 `big-market-message-job` 的真实注册地址、这两个 handler 和各库受控派发，然后开启 producer。H2／离线 Context 不替代这些运行核对。
- 首抽查询可写入由原中奖／已用订单确认的进度投影；即使历史订单没有事件，或 MQ 尚未到达，仍可按同一来源补齐。`first_draw@1` 固定 global／lifetime、目标一次，后续事件与奖励规则更新不重置资格。查询和消费不创建领取／预算／账户操作；手动领取继续使用原首抽合同。
- 事件时间取本次事务已保存的 `award_time`，不是客户端时间或投递时间。原 DATETIME 的默认秒精度可能对小数进行舍入，具体受 SQL mode 影响，因此读回持久值避免事件与 Owner 比较相差一秒；见 [MySQL 8.4 时间精度文档](https://dev.mysql.com/doc/refman/8.4/en/fractional-seconds.html)。统一 UTC 存储仍未迁移。
- 暂停新事件只关闭 producer。已有 Outbox／队列事件继续保留 storage 与消费者；关 storage 会拒绝确认并可能进入 DLQ，不会悄悄丢弃事件。修复后按原用户／类型／订单和原内容审核重放，不换业务来源、不自动批准 DLQ。原手动领取和原发奖业务号不受 producer 暂停影响。

## 9. MySQL 初始化与旧卷恢复

- MySQL 健康探针使用 `127.0.0.1` TCP，不能用 `localhost` Unix socket 把 entrypoint 的临时初始化服务器判为就绪。全部初始化 SQL 结束后才执行栈迁移。
- `z-bounded-retry-states.sql` 只给已存在的表补列；全新初始化的 `chat_credit_session` 由稍后执行的 `z-reconcile-tables.sql` 完整创建。对应版本迁移保留相同过程定义。
- `apply-stack-migrations.sh` 额外执行原 `z-credit-award-task-outbox.sql`，补齐两个用户库各四张分片表，并检查原 `(user_id, award_order_id)` 唯一键。保留 `OutboxSchemaValidator`，已有发奖记录由 `CREATE TABLE IF NOT EXISTS` 保留；初始化中断不需要删除现有卷。
- 新账单 `request_id` 使用 `utf8mb4_unicode_ci`，旧扣费会话在 MySQL 8 默认下可能是 `utf8mb4_0900_ai_ci`。账单关联显式指定请求比较口径，避免 1267 错误；不转换旧会话表或重写扣费／退款业务号。显式比较规则的依据见 [MySQL 排序规则优先级](https://dev.mysql.com/doc/refman/8.4/en/charset-collation-coercibility.html)。
- `python3 tests/test-mysql-initialization.py` 已在真实 MySQL 8.4.5 上通过：完整 Docker SQL 初始化、实际账单关联的两种排序规则／用户隔离／请求防重，以及缺失发奖 Outbox 的旧卷恢复／重复迁移保留原记录。该定向测试使用临时 tmpfs 容器；完整 fresh／secure 另由隔离 runner 验收，见第 6 节。


## 10. Docker 网页代理与验收

- 网页镜像固定 Nginx 1.27.5。upstream 使用共享 zone、Docker DNS `127.0.0.11` 和 `resolve`，五秒刷新缓存；网关换 IP 后无需重启前端，API 与 Actuator 的原 URI／参数继续保留。该能力在当前固定版本可用，见 [Nginx upstream 文档](https://nginx.org/en/docs/http/ngx_http_upstream_module.html#server)。
- `python3 tests/test-web-gateway-recreation.py` 使用隔离网络与临时网关验证旧 IP 失效、替代网关获取新 IP、两个代理入口恢复，已先失败再通过。先构建网页镜像；测试不重建目标栈的真实网关。
- `scripts/web-start.sh` 识别 5173 上已有的工作台页面，复用 Docker 网页服务。初始化数据刷新保留已打开的移动轮盘；实际工作区导航关闭轮盘。对应延迟初始化的界面回归已通过。
- `smoke-chat-refund-e2e.sh` 保存并恢复 provider／key／报价，等待明确的远程 1 P 报价后测试失败退款。除了余额恢复，必须确认原账单扣 1、退 1、净 0；免费失败不能证明付费退款。脚本同时核验原 pending 会话经 XXL 对账退款。


## 11. 隔离 fresh／secure 复验与凭证

`scripts/isolated-acceptance.py` 用此前不存在的专属卷和网络启动 secure 栈，原正常容器／数据卷保留。顺序为 start → acceptance（扩展开关关闭）→ enable-rewards → `tests/test-rewards-runtime.py --case all` → `tests/test-secure-runtime.py` → acceptance（开关开启）→ restore。失败保留私有状态与 Compose 文件；默认位置是 `data/isolated-acceptance/`，目录 700／文件 600，被 Git 忽略，Maven clean 不删除恢复信息。`ISOLATED_ACCEPTANCE_STATE_DIR` 可指定仓库 `data/` 的严格子目录；相对路径按仓库根解析，拒绝 `data/` 本身、目录外路径及越界的符号链接。后续动作和运行用例都要使用同一变量值。同一时刻仅一套运行栈占用默认宿主端口；本次保留旧隔离卷，不执行 cleanup，也不迁移或部署普通环境。

secure Compose 显式要求 `GATEWAY_APP_TOKEN`。XXL ARM 2.5.0 管理镜像通过 `SPRING_APPLICATION_JSON` 的 `xxl.job.accessToken` 接受该环境的 `XXL_JOB_TOKEN`，不能只依赖镜像忽略的大写变量；以真实 executor 注册和手动回调判断可用。初始空卷依据见 `fresh-provenance.json`；`fresh-secure-summary.txt` 记录本次 `isolated_prefix`、`entry_mode=fresh|reuse` 及对应的 `fresh=true|false`。第一次初始化记 fresh，保留已初始化卷的 resume 记 reuse；底层 acceptance 始终使用 `--reuse`，不销毁测试数据，也不把重入写成再次空卷初始化。每个阶段先归档 `target/fresh-secure-artifacts/` 和 acceptance 证据，再开始另一套隔离环境，避免共用输出目录覆盖上一批证据。

`acceptance`、`enable-rewards`、`enable-platform` 与平台／奖励／安全运行用例共用 `require_active_isolated` 门禁：`restored`、`cleaned`、不属于 `bm-verify-` 或尚未初始化的状态均拒绝运行。resume、acceptance 和 restore 在执行前使旧 `acceptance_passed` 失效；只有完整 acceptance 成功后重新置为 true，失败不能沿用旧 PASS。启用动作失败时也不保留对应的启用成功标记。

## 12. E2–E4 切换

2026-10-04 已完成首次归并验收；7／14 组属于更早暂停记录，首次归并的 316 项及完整 14 组另列第 14 节。本轮新增源码／补测结果见 [逐项覆盖](./ai-credit-platform-completion-coverage.md)；不将任一较早 PASS 继承给新修改。

一次性迁移 runner 在 `big-market-migration-runner`，属于构建模块，不增加常驻服务。中央库与两个用户库使用独立 Flyway 历史；现有旧库先备份并明确 `baseline-existing`，只跳过 V1 原始结构，再执行 migrate → validate → migrate。V1–V18 保持原文，后续 DDL 只追加版本；第三方 XXL 库 seed 仍由栈迁移接入。

完整开关、API、角色、原操作接续及资源 AES-GCM 密钥合同见 [代码交接](./ai-credit-platform-code-handoff.md)。启用顺序为：暂停新接受及相关游戏恢复 → 完成三库迁移 → storage／只读 → 沿原模型带审计归一旧供应商身份 → 奖励预算、物理成本与槽位、RESOURCE 和 CONTRIBUTOR 累计／日回馈限额 → 模型和价格 → 实际执行器地址与受控 callback → admissions。密钥及供应商凭证仅保存在私有环境中。关闭新请求不关闭仍需履约的 storage。

隔离验收顺序扩为：start → acceptance → enable-rewards → enable-platform → platform runtime all → reward runtime all → secure runtime → acceptance → restore。受控 Adapter 的模拟回答、零实际成本和真实供应商调用明确区分；供应商余额不足时保留拒绝释放证据，不填写成功结算、首用资格或真实资源回馈。

恢复后继续保留隔离卷时，使用已支持重新记录并暂停普通运行集合的 `resume`；失败会恢复该集合，旧 acceptance_passed 不沿用。旧身份归一可在隔离栈使用 `tests/test-platform-runtime.py --group resources --reconcile-identities`，沿原模型调用 Owner 审计入口，不创建新物理 ID；无法核对的绑定保持拒绝。该命令不证明真实付费成功。

默认关闭态另建空卷验收，不通过关闭旧启用环境的 storage 遗弃在途业务。先归档启用态证据并对旧状态执行 restore；保留旧状态和六个隔离卷，再从仓库根使用另一状态目录：

```bash
ISOLATED_ACCEPTANCE_STATE_DIR=data/isolated-acceptance-defaults-20261004 python3 scripts/isolated-acceptance.py start
ISOLATED_ACCEPTANCE_STATE_DIR=data/isolated-acceptance-defaults-20261004 python3 scripts/isolated-acceptance.py acceptance
ISOLATED_ACCEPTANCE_STATE_DIR=data/isolated-acceptance-defaults-20261004 python3 scripts/isolated-acceptance.py restore
```

start 创建另一套六个专属空卷，扩展开关默认关闭；该环境不执行 enable-rewards／enable-platform。acceptance 和 restore 必须保持上述变量，不能误用默认目录指向旧环境；需要运行安全用例时也使用同一变量。此流程只恢复原普通容器，不升级普通业务库，不删除任一批隔离卷；实际结果仍以整合记录为准。

页面入口为 `/platform.html` 与 `/platform-admin.html`；Vite 构建保留旧 CSS 的声明顺序与缓存版本。社区控件在身份确认并安装事件处理后启用，模型目录的读取不阻塞社区。默认环境继续保持所有扩展开关关闭、legacy 签到、注册关闭和新任务 seed 暂停；首次归并与本轮实际运行及恢复结果见实施计划第 14、15 节和整合记录。
