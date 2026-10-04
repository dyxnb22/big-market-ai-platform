# 微服务架构

最后修订：2026-10-03（扩展分支补充；历史冻结记录保留）。

本仓库是 Big Market 抽奖平台的完整微服务学习与作品集项目。系统以本地学习的最终架构形态呈现：网关路由、可独立部署的 Spring Boot **3.5** 服务（Java **17**）、Dubbo/Nacos 服务契约、RabbitMQ 消息处理、XXL-Job 定时任务、MySQL 持久化、Redis 缓存，以及 Prometheus/Grafana 可观测性。当前栈版本见 `docs/adr/2026-07-18-stack-upgrade.md` 与 `docs/LEARNING-FREEZE.md`。

**历史冻结基线（2026-07-20）：** `main@03a9a30` 的 7 服务默认拓扑已通过 clean Maven、静态安全、Mapper/DDL、Compose/Prometheus 配置校验和完整 reuse acceptance（7 个应用健康、Web 200、Smoke 20/20、Nacos runtime、XXL executor、抽奖奖励/账户闭环、Chat refund E2E、共享演示账号单 worker 下 Playwright 18 个用例连续两轮）；当时 fresh 空卷和 secure overlay 尚未运行，结论为“有条件冻结”。当前证据与限制见 `docs/LEARNING-FREEZE.md`。

本文档是当前架构的 authoritative entry point（权威入口文档）。补充学习材料位于 `docs/learning/`。

**E0–E1 阶段记录（2026-10-03）：** `codex/ai-credit-platform-20261003` 已加入持久身份／角色／默认关闭的注册、版本化会话政策、持久 AI 调用账单、账户奖励操作凭据、中央奖励预算、事件驱动首抽进度与手动领取、随机签到快照和限时有限奖池／运营发布。19 模块 clean verify 成功（235 项，零失败／错误／跳过）；隔离 fresh＋secure 和六个新开关启用后的真实 MySQL／Redis／RPC／MQ／XXL、奖励并发、五个进程退出边界、预算争用和身份持久化通过。47 项浏览器用例连续两轮通过（27 模拟 API＋20 真实环境），实际扣 1／退 1 的聊天退款亦通过。七服务 JAR 与最终 clean 产物 SHA-256 一致；原默认环境保持扩展开关关闭、签到 legacy、恢复任务暂停，原数据卷保留。证据与未核验边界见 [实施计划第 12 节](./ai-credit-platform-implementation-plan.md#12-2026-10-03freshsecure-与新奖励启用验收)，切换步骤见 [迁移与启用](./ai-credit-platform-rollout.md)。这些证据独立于历史冻结基线。Auth 启动依赖中央 MySQL 和原 Redis 吊销服务，`APP_AUTH_SEED_USERS` 仅初始化缺失账号。

**2026-10-04 整合现状：** 接收树已包含 P/G/Key 联合预留、共享 AI／SSE、游戏、贡献／资源、权益／支持、工具与增长，以及 V18 十项 Review 修复；当前验收结果按 [整合记录](./ai-credit-platform-integration-status.md) 接续。上段 E0–E1 的 235 项、47 项浏览器结果属于较早版本；V18 归并前 316 项 Maven 与 7／14 组平台结果不能代替本次完整验收。main 及原普通环境保持原样。

## 服务列表

| 服务 | 端口 | 部署定位 / 证据 | 职责 |
| --- | ---: | --- | --- |
| `big-market-gateway` | 8080 | 默认栈；当前配置验证 | API 网关、路由断言、Trace ID 透传、Resilience4j 降级响应 |
| `big-market-auth-service` | 8081 | 默认栈；当前配置验证 | auth_user／Argon2id、持久身份与角色、注册、账号状态、JWT 签发／版本校验、登出吊销 |
| `big-market-admin-service` | 8082 | 默认栈；当前配置验证 | 管理端配置 API 与 Nacos 配置同步 |
| `big-market-market-service` | 8083 | 默认栈；当前配置验证 | 核心抽奖 HTTP API、活动操作、ERP 端点、Nacos runtime switches、本地领域编排 |
| `big-market-chatbot-service` | 8084 | 默认栈；当前配置验证 | 聊天机器人 API、平台配置消费、积分扣费/退款集成 |
| `big-market-message-job-service` | 8085 | 默认栈；当前配置验证 | RabbitMQ 消费者、XXL-Job 处理器、任务重试、Outbox 派发 |
| `big-market-account-service` | 8086 | 默认栈；当前配置验证 | 积分账户、积分交易、活动配额、配额账本 RPC 契约 |

> **部署默认：** `docker-compose.yml` 是最终且唯一的应用部署入口，共 7 个服务（8080-8086）。返利与策略固定由 `big-market-market-service` 内部实现，积分奖固定由 `big-market-message-job-service` 的本地 outbox 派发到 account。

`big-market-domain`、`big-market-infrastructure`、`big-market-api`、`big-market-types` 以及各 starter 模块等共享模块，是各服务启动器所依赖的库。

## 核心流程

### 数据库登录与奖励扩展

Auth 的 `LoginApplicationService` 经 `AuthUserRepository` 按登录名读取账号、Argon2id 哈希与状态；令牌和登录响应使用数据库中保存的同一不可变用户 ID。已有 seed 密码、disabled 状态或已初始化角色不会在重启时覆盖。注册默认关闭，开启后生成 32 字符业务 ID 并只授予 USER。ADMIN 可按用户 ID 查询／更新权限，使用当前操作者与目标版本，事务内保护最后一个启用管理员。状态／角色变化递增 `token_version`，禁用后恢复不复活旧 Token；已有用户、钱包及奖励资格不换号。

market、chatbot 和 admin 校验签名／吊销后，通过带内部凭证的 auth 会话查询核实当前状态和版本，不缓存成功会话；auth 不可用时认证失败。ERP 接受当前 ADMIN／OPERATOR，平台配置和账号管理要求 ADMIN；旧用户名白名单不再赋予 JWT 权限，原静态运营令牌保留独立身份。共享 MySQL 仍是物理故障域；逐请求校验增加了 auth 的运行依赖，尚未进行性能／容量验证。API Key 由 auth 校验持久摘要、当前用户权限和撤销状态；成果与复用审核由 market 校验当前 REVIEWER／OPERATOR／ADMIN，禁止自审。

`/api/v1/rewards/**` 通过原 gateway market 路由进入 market。首抽领取由服务端中奖记录证明参与；签到在默认 legacy 模式沿用原合同，random 模式由原签到入口委托新快照 Port。market 先保存用户意图，条件预留中央奖励预算，再同用户事务写入领取状态与 Outbox。message-job 消费 `reward_grant`，通过 account 的新奖励 RPC 授予，market 重新查询其凭据确认预算与领取终态。

首抽类型匹配器 `first_draw@1` 在开关启用后，从中奖事务追加 `RAFFLE_DRAW_COMPLETED` 的 `task_progress` Outbox，复用既有 SendMessageTaskJob。message-job 专用消费者调用 market RPC；market 显式路由并核实原中奖／已用订单，将同源防重收据与终身一次进度同事务提交。历史／延迟事件可在查询时按同一事实补齐。事件只更新资格，不创建领取或发钱；用户点击后才进入上述预算／授予链路。任务 storage／producer 默认关闭，`task_progress.dlq` 沿用审核重放；新增模型首用、游戏首用与贡献采纳使用各自的类型明确 Owner 事实；真实付费模型首用的正向验收仍受外部余额限制。

限时活动沿用原 SKU 兑换／抽奖 HTTP。market 的不可变奖池版本在发布时持有库存乘奖励上界；原请求先落参与票据再扣次数，金额首次中奖后冻结。`send_award` 由 message-job 通过 market 原快照接管，再经 `reward_grant` 派发；该奖品不追加旧积分奖任务。运营发布仍在原 ERP 鉴权范围，新池／奖励 storage 与 admissions 默认关闭，新增巡检 seed 暂停。有未知参与或发奖结果时不能关闭并释放剩余池预算。

chatbot 在付费／登录调用之前保存调用与价格快照，SQL CAS 分配执行权。调用、扣费和退款分别展示；已知回答可重放，未知上游结果不自动重复调用。消费明细来自与旧会话事实关联的账单查询，固定价格和旧业务键继续使用。无效 Token 不降级为匿名免费调用；已接受付费调用期间被停用时，退款待恢复意图仍使用接受时的原用户 ID／请求号。

用户端工作台使用原生 HTML／JS，分为 `#overview`、`#chat`、`#activities`、`#wallet`、`#usage`、`#settings` 六个可回退／重载的工作区。奖励与签到状态在活动页，最近 50 条账户流水在钱包页，调用账单按游标读取并提供原调用详情及已保存回答。概览只展示当前余额与当前活动配额，不将一页记录推算为全量统计。`GET /api/v1/chatbot/pricing` 只读当前新请求的回复模式、模型、固定价格与可用开关，不读取账户或返回提供商凭证／地址；远程配置须符合原 HTTPS 主机白名单。该报价不保证上游健康，已接受请求仍按原账单价格结算。

### E2–E4 业务 Owner

account 负责 P／G、Key 日窗口和模型权益批次的同用户联合预留，操作凭据区分 READY、ACTIVE 和终态；旧扣费只能花可用 P。auth 负责 Key 摘要与即时撤销。chatbot 的 `/ai/**` 保存模型／价格／内容、上游尝试、用量、SSE 和工具步骤；UNKNOWN 保留原意图，不自动重发。market 的 `/platform/**` 负责游戏棋盘／成绩、贡献和独立审核、加密授权资源、项目支持、活动码／邀请及有界 SQL 报告。message-job 通过 maintenance RPC 接续 Owner，奖励沿用 Outbox 与 account 防重。

`platform.html` 与 `platform-admin.html` 使用 TypeScript／Vite 输出静态文件，保留现有 HTML／JS 入口、CSS 声明顺序与 Naoya 风格导航。一次性 `big-market-migration-runner` 管理三业务库 Flyway 历史至 V18，不增加常驻服务；新能力默认关闭，七个新增恢复 seed 暂停。配置及接受原单后的暂停政策见 [rollout](./ai-credit-platform-rollout.md#12-e2e4-切换)。

### 抽奖（Raffle）

`big-market-gateway` 将 `/api/v1/raffle/**` 路由至 `big-market-market-service`。`RaffleActivityController.draw_by_token` 校验 JWT 用户上下文，`RaffleApplicationService.executeDraw` 创建或复用参与订单，活动领域消费配额，策略领域选出奖品，奖品领域写入 `user_award_record` 并创建消息任务。

代码路径：

- `big-market-trigger/src/main/java/com/dyx/market/trigger/http/RaffleActivityController.java`
- `big-market-domain/src/main/java/com/dyx/market/domain/activity/application/RaffleApplicationService.java`
- `big-market-domain/src/main/java/com/dyx/market/domain/activity/service/partake`
- `big-market-domain/src/main/java/com/dyx/market/domain/strategy/service`
- `big-market-infrastructure/src/main/java/com/dyx/market/infrastructure/adapter/repository/AwardRepository.java`

### 账户配额（Account Quota）

活动配额由账户相关的 Port 与 Repository 持有。本地学习环境的默认做法是将配额扣减与订单创建在事务上尽量贴近抽奖路径；`big-market-account-service` 则对外暴露配额扣减、回滚与账户查询的服务契约。

代码路径：

- `big-market-api/src/main/java/com/dyx/market/trigger/api/IAccountQuotaService.java`
- `big-market-account-service/src/main/java/com/dyx/market/account/provider/AccountQuotaServiceRPC.java`
- `big-market-domain/src/main/java/com/dyx/market/domain/activity/adapter/port/IActivityAccountPort.java`
- `big-market-infrastructure/src/main/java/com/dyx/market/infrastructure/adapter/repository/ActivityRepository.java`

### 积分（Credit）

积分余额与积分交易订单支撑签到奖励、SKU 兑换、聊天机器人扣费/退款，以及奖品积分发放。幂等性通过 `out_business_no`、`award_order_id` 及任务消息 ID 等业务编号保证。

用户端积分账本查询：`POST /raffle/activity/query_user_credit_order_by_token` 返回服务端 `user_credit_order` 流水（读模型 `CreditOrderLogEntity`，最多 50 条）；credit 归 account 领域，market 经 `IAccountReadAdapter` 路由（本地 Profile 进程内查询，Docker Profile 走 `IAccountCreditService.queryUserCreditOrders` RPC）。

代码路径：

- `big-market-api/src/main/java/com/dyx/market/trigger/api/IAccountCreditService.java`
- `big-market-account-service/src/main/java/com/dyx/market/account/provider/AccountCreditServiceRPC.java`
- `big-market-domain/src/main/java/com/dyx/market/domain/credit`
- `big-market-infrastructure/src/main/java/com/dyx/market/infrastructure/adapter/repository/CreditRepository.java`

### 奖品履约（Award Fulfillment）

抽奖路径写入中奖记录并发布 `send_award` 事件。message-job 的 `SendAwardConsumer` 消费事件后调用本地奖品领域；积分奖写入 `credit_award_task`，由 `DispatchCreditAwardTaskJob`（handlers `_DB1`/`_DB2`）派发到 account RPC。

`user_award_record.award_state=completed` 表示发奖动作已被持久化接管；对积分奖，最终闭环必须继续核对 `credit_award_task=dispatched` 和账户积分流水，不能只看中奖记录。

用户端抽奖历史查询：`POST /raffle/activity/query_user_award_record_by_token` 返回服务端 `user_award_record`（读模型 `UserAwardRecordLogEntity`，`awardState` 透传库内字符串 create/completed/fail，活动页据此展示“发放中／发放已接管／发放失败”）。旧 completed 状态不展示为账户已到账；积分入账需要核对钱包流水，新奖励的“已到账”来自账户操作凭据。

代码路径：

- `big-market-trigger/src/main/java/com/dyx/market/trigger/listener/SendAwardConsumer.java`
- `big-market-domain/src/main/java/com/dyx/market/domain/award/service/AwardService.java`
- `big-market-message-job-service/src/main/java/com/dyx/market/message/job/config/WriteAdapterLocalConfig.java`

### 返利（Rebate）

签到会创建行为返利订单与任务，发布 `send_rebate` 事件，消费者据此发放积分或活动配额。返利创建与读取固定在 market 内部完成，消息消费仍由 message-job 负责。

代码路径：

- `big-market-domain/src/main/java/com/dyx/market/domain/rebate/service/BehaviorRebateService.java`
- `big-market-trigger/src/main/java/com/dyx/market/trigger/adapter/LocalRebateOrderAdapter.java`
- `big-market-trigger/src/main/java/com/dyx/market/trigger/adapter/LocalRebateReadAdapter.java`
- `big-market-trigger/src/main/java/com/dyx/market/trigger/listener/RebateMessageConsumer.java`

### 策略读取（Strategy Reads）

策略读取对外提供奖品列表、规则权重与账户参与信号。Market HTTP 控制器通过 `IStrategyReadAdapter` 调用，最终由 market 内部策略实现响应。

代码路径：

- `big-market-trigger/src/main/java/com/dyx/market/trigger/http/RaffleStrategyController.java`
- `big-market-trigger/src/main/java/com/dyx/market/trigger/adapter/IStrategyReadAdapter.java`
- `big-market-trigger/src/main/java/com/dyx/market/trigger/adapter/LocalStrategyReadAdapter.java`
- `big-market-trigger/src/main/java/com/dyx/market/trigger/rpc/RaffleStrategyServiceRPC.java`

### 消息与任务（Messages And Jobs）

RabbitMQ Topic 承载奖品、返利、积分调整与库存归零等事件。XXL-Job 处理器重试任务行，并异步刷新库存计数器。

代码路径：

- `big-market-message-job-service/src/main/java/com/dyx/market/message/job/config/DispatchCreditAwardTaskJob.java`
- `big-market-trigger/src/main/java/com/dyx/market/trigger/job/SendMessageTaskJob.java`
- `big-market-trigger/src/main/java/com/dyx/market/trigger/job/UpdateActivitySkuStockJob.java`
- `big-market-trigger/src/main/java/com/dyx/market/trigger/job/UpdateAwardStockJob.java`
- `big-market-message-job-service/src/main/java/com/dyx/market/message/job/config/RabbitMQDlqConfig.java`

## 数据与归属

服务边界矩阵见 `docs/microservices-dao-ownership.md`（**逻辑约定**，非编译器强制；边界靠 ports/adapters + ArchUnit 门禁）。DDL 与 Outbox 学习说明见 `docs/data-and-outbox.md` 与 `docs/sql/`。`docs/sql/` 下的 SQL 是需手动执行的学习参考；`docs/dev-ops/mysql/sql/` 会在 fresh MySQL 卷初始化时由 Docker 自动执行。旧卷不会重跑 init SQL，需执行 `./scripts/apply-stack-migrations.sh`。

- Admin 平台配置：Nacos 是唯一权威来源；保存只有在 Nacos publish 成功后才返回成功，并支持全量 content hash 乐观并发控制。服务以完整 DataId 快照刷新，删除、空值和非法运行时开关都回到安全默认值；Redis 通知失败不会回滚已提交的 Nacos 配置。
- Auth 用户凭证：`big_market.auth_user` 由 Auth 逻辑拥有；账号种子仅用于本地和验收环境，Auth 启动时将种子密码 Argon2id 哈希后写入，登录始终从数据库读取哈希验证。Account 服务的积分/额度账户与身份凭证分开。

## 本地完成标准

在本学习环境中，只有明确记录验证模式后才能声称完成：

- `mvn -B verify -DfailIfNoTests=false` 成功。
- 验收：`./scripts/acceptance.sh`（默认 `--reuse`，**不**自动 `compose up`；包含真实抽奖发奖入账、Chat 补偿和 Playwright 双跑）。
- `--reuse` 只证明旧卷兼容；`--fresh` 才证明初始化完整。失败产物在 `target/acceptance-artifacts/`。
- `./scripts/validate-microservices-stack.sh`（默认不自启 Docker，加 `--start-stack` 才起栈）与强化后的 `validate-microservices-runtime-safety.sh`（后者 alone 仍不足以替代 Context/smoke）。
- 核心流程可从 Controller 到领域服务、Repository、MQ/XXL-Job，以及回滚/幂等处理完整说明。
- `docs/learning/*`、本架构文档与代码/配置注释讲述同一套最终态故事。

## 生产环境声明

本项目为学习环境，不包含真实的生产灰度或观察期。

## 文档索引

- `docs/learning/README.md` — 最终态学习指南
- `docs/production-readiness-learning.md` — 学习版就绪性说明
- `docs/operations-checklist.md` — 本地运维检查清单
- `docs/data-and-outbox.md` — 数据、Outbox、幂等与重复处理
- `docs/microservices-dao-ownership.md` — 表与 DAO 归属矩阵
- `docs/old-path-cleanup-inventory.md` — 旧路径清理说明
