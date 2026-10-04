# AI 积分平台代码合并交接

<!-- completion-sync:current:start -->
当前核对：2026-10-04，本地范围完成。41 项保持原编号与验收合同：29 项属于可在本地完成的主线，9 项保留外部真实正向标准，T06–T08 共 3 项保持独立候选。逐项源码、局部证据和状态见 [本轮覆盖记录](./ai-credit-platform-completion-coverage.md)。真实供应商成功付费调用、真实资源回馈正向到账、付费首用及成熟 cohort 仍待验证；不使用受控模拟、合成合同账本或人工审核替代真实业务事实。

验收期间仅在接收工作树推进，未进入 main、未提交。验收完成后，用户已授权在接收分支单独提交；普通业务库升级、生产部署和候选技术采用保持独立。原环境、原业务键、七服务、Java 17 与 V1–V18 保持约定。
<!-- completion-sync:current:end -->

> 接收工作树说明：本交接保留协作树当时的源码来源及未运行验证记录。代码及 V18 Review 修复已逐文件归并；2026-10-04 首次归并产物的 clean verify 316 项、完整平台 14 组 306 条、奖励范围 178 条、安全 27 条，以及启用态 68 项／默认 fresh 态 64 项 Playwright 各两轮均通过。首次归并版本与恢复状态以 [整合记录](./ai-credit-platform-integration-status.md) 与 [实施计划第 14 节](./ai-credit-platform-implementation-plan.md#14-2026-10-04三树归并与验收接续) 为准；源 manifest 只证明交付来源，最终哈希见 [整合清单](./ai-credit-platform-integration-manifest.json)。

2026-10-04 首次归并接续（历史）：三树已建立可恢复快照，本交接按 V18 合同归并到接收树；当前执行状态见 [整合记录](./ai-credit-platform-integration-status.md)。以下“未运行”描述属于 2026-10-03 协作树交付时的记录。

历史交付日期：2026-10-03。协作工作树 `big-market-ai-credit-platform-plan`，分支 `codex/ai-credit-platform-plan-20261003`，继承提交 `e983d47c130179ad75cd9c75a5ffe8d7180fcd0d` 及快照中的未提交文件。**2026-10-03 交付时编码结束，供另一工作树合并后验收；未提交、未启动服务、未执行构建、测试或数据库迁移。** 原基线、另一工作树或较早版本的验证结果不覆盖本文件对应的新增代码。

完整范围仍为 [41 项综合计划](./ai-credit-platform-consolidated-plan.md) 和同字段 [CSV](./ai-credit-platform-consolidated-plan.csv)。T01–T05、E2A–E4、G01–G10 的主线实现已落源文件；原协作树交付时 V02–V06 留待验收；当前接收树状态由综合计划与逐项覆盖更新，T06–T08 保持技术候选。Java 17、Boot 3.5.16、Cloud 2025.0.3 和原七服务继续使用，迁移 runner 是一次性命令模块。

上一轮 Review 的 10 项已完成源码修复，映射、迁移切换和合并后专项用例见 [Review 修复交接](./ai-credit-platform-review-fixes.md)。2026-10-03 源码交付阶段仍不执行构建、测试或 SQL；当时修复状态不代表验收通过，当前实际结果见逐项覆盖。

## 1. 模块与入口

所有业务路径前缀为 `/api/v1`。新 HTTP 查询仍核对当前身份、角色和 Key 归属。

| 负责模块 | 源码与实际入口 |
| --- | --- |
| account | `account/asset/AccountAssetApplicationService`：同用户 P/G/Key 窗口及权益联合预留、原操作激活／结算／取消；同目录 `EntitlementLedger`：批次授予、FEFO 预留、原批次释放与到期。RPC 契约在 `big-market-api` 的 `IAccountAssetService`、`IAccountEntitlementService`。 |
| auth | `auth/key/ApiKeyApplicationService`、Key controller：`/auth/keys` 创建／查询／撤销。`bmk_` 原文仅创建成功时返回一次，存摘要；创建响应丢失沿原 requestId 重试只返回 metadata。注册同时保存可信注册与渠道事实。 |
| chatbot | `provider/DeepSeekProviderAdapter`、`RoutingAiProviderAdapter`；`invocation/` 下目录、固定价格、物理供给预算、共享调用、流式和工具任务。`/ai/models`、`/ai/quote`、`/ai/web/invocations`、`/ai/invocations`、`/ai/requests/{requestId}`、`/ai/invocations/{id}/events`、`/ai/keys/{id}/usage`。 |
| gateway | `GATEWAY_RATE_LIMITER_SHARED` 选择共享 Redis 入口保护；chatbot 的身份／Key 共享频率约束与中央物理供给并发上限分别生效。 |
| market | `market/platform/`：`/platform/game`、`/platform/contributions`、`/platform/resources`、`/platform/growth`、`/platform/support`、`/platform/reports`。复用采纳证据通过 `/{id}/reuse` 提交、`/reuse/review` 独立审核；复制次数不计为复用效果。 |
| message-job | `message/job/asset/` 下两个恢复 job，通过 maintenance RPC 接续业务 Owner。奖励仍走原 reward claim／Outbox／账户凭据，不增服务或 market job 扫描。 |
| web | `platform.html`、`src/platform.ts`、`src/platform-community.ts` 为模型／API／游戏／贡献／支持／报告入口。`platform-admin.html` 与 `src/platform-admin.ts` 为审核、预算、供给、模型活动、指标与人工核验入口。平台头部按当前角色显示链接，原 `admin.html` 也有入口。Vite 多页面构建输出静态产物，旧 JS 保留兼容输出。 |

运营发布路径为 `/platform/operations/{budgets,rules,channels,campaigns,codes,themes,products}`，模型与容量发布为 `/ai/operations/{models,capacities}`，模型活动为 `/ai/offers/operations`。发布记录与审计分别使用 `/platform/operations`、`/platform/operations/audit`、`/ai/operations`。资源／贡献者累计与单日回馈限额使用 `GET/POST /platform/resources/limits`；原运营 Controller 的 SQL 与事务已拆到奖励、营销活动、资源商品和运营接续应用服务。

旧供应商身份核对使用 `POST /ai/operations/models/{id}/identity` 和核对 evidence；可沿已暂停原模型执行并写审计，不改模型快照、原物理编号或成本凭据。后台有对应操作表单。规范身份存在冲突时保持关闭新接受，先核对旧账务。

成果和复用审核允许 REVIEWER／OPERATOR／ADMIN，资源、项目支持、发布、指标与人工核验需要 OPERATOR／ADMIN。后台按照当前 `/auth/me` 角色禁用不允许的控件，服务端每次操作仍独立鉴权。审核者不能自审；复用记录也不能由原成果作者审核。

## 2. 配置和部署接线

普通 `docker-compose.yml` 已注入下表变量，不必依赖临时 overlay 才能启用。可参考根目录 `.env.platform.example`，默认仍关闭新业务能力。私有 provider key 与资源主密钥不写入此文档、示例或 Git。

| 服务 | 环境变量及默认 |
| --- | --- |
| auth | `AUTH_KEYS_STORAGE_ENABLED=false`、`AUTH_KEYS_ENABLED=false`、`AUTH_REGISTRATION_ENABLED=false`、`PLATFORM_GROWTH_STORAGE_ENABLED=false` |
| account | `ACCOUNT_ASSETS_STORAGE_ENABLED=false` |
| market | `PLATFORM_GROWTH_STORAGE_ENABLED=false`、`PLATFORM_GAME_ENABLED=false`、`PLATFORM_RESOURCE_MASTER_KEY`；奖励、任务和奖池沿用原 rollout 开关 |
| chatbot | `AI_INVOCATIONS_STORAGE_ENABLED=false`、`AI_INVOCATIONS_ENABLED=false`、`AI_TOOLS_ENABLED=false`、`AI_CONTROLLED_PROVIDER_ENABLED=false`、`PLATFORM_RESOURCE_MASTER_KEY`；目录的 secretRef 对应环境变量。普通 Compose 的 `AI_PROVIDER_KEY` 回退到已有 `DEEPSEEK_API_KEY`。 |
| gateway | `GATEWAY_RATE_LIMITER_ENABLED=false`、`GATEWAY_RATE_LIMITER_SHARED=false`；普通 Compose 两者设 true 才启用共享入口桶，secure profile 已启用入口限流。共享模式依赖 Redis，可信身份由业务鉴权确定 |
| message-job | `PLATFORM_ASSETS_RECOVERY_ENABLED=false`、`PLATFORM_WORKFLOWS_RECOVERY_ENABLED=false` |
| auth/admin/market/chatbot | `HTTP_SECURITY_ENABLED=true`；保留现有 JWT 密钥、当前身份 RPC 与内部凭据 |

启用顺序：先暂停新接受及游戏恢复，迁移三库并配置当前内部凭据；启用 storage 与只读查询；沿原目录归一旧物理身份，发布有限奖励预算／规则、物理成本预算、模型和价格版本；开放正额资源回馈前分别发布 RESOURCE physical_id 与 CONTRIBUTOR user_id 的累计／单日限额；核对执行器注册；在合并验收中分别启用 admissions。资源贡献使用的 AES-GCM 主密钥须是 Base64 编码的随机 32 字节值，market 与 chatbot 使用同一密钥。暂停新请求时保留 storage 和原操作恢复能力。

新规则 `first_model_use`、`first_game`、`game_prize`、`contribution`、`campaign_code`、`invite_contributor`、`invite_inviter`、`resource_feedback` 的迁移种子暂停，须有批准的预算再发布。`game_prize@1` 的金额为 12 P，固定对应首版成绩上限；不通过改配置重解释原局成绩。

## 3. 迁移与初始化

Flyway runner：`big-market-migration-runner`，调用入口 `scripts/platform-migrate.sh info|validate|baseline-existing|migrate`。连接使用 `MIGRATION_MYSQL_HOST`（默认127.0.0.1）、`MIGRATION_MYSQL_PORT`（默认3306）、必填 `MIGRATION_MYSQL_USER`／`MIGRATION_MYSQL_PASSWORD`，以及 `MIGRATION_SSL_MODE`（默认 VERIFY_IDENTITY）和 `MIGRATION_ALLOW_PUBLIC_KEY_RETRIEVAL`（默认false）。它不启动 Compose、不创建数据库、不允许 clean，不隐式 baseline。中央库与两个用户库分别记录历史，旧库明确 baseline 仅跳过 V1。

**V1–V17 已被其他验收树使用，保持这些迁移原文。本轮 Review 修复只追加 V18，后续修复继续追加版本，不通过 repair 改写旧校验和。**

| 版本 | 中央库 | 两个用户库共同结构 |
| --- | --- | --- |
| V1–V4 | 原结构、身份／奖励、Key、六位金额 | 各库原结构、原账单／奖励、资产预留、六位金额 |
| V5–V8 | 模型／物理预算、暂停任务规则、归因与邀请、贡献／预算意图／审计 | 共享调用、扩展任务 matcher（V6） |
| V9–V12 | 授权资源、资源回馈（V11） | 游戏（V9）、调用核实审计（V10）、权益批次（V12） |
| V13–V16 | 商品与项目支持、模型活动、恢复队列 | 工具任务（V14）、恢复队列与用户在途工具占位（V16） |
| V17 | `central/V17__contribution_reuse.sql`：独立复用效果、续期成果防重、审计对象编号扩至 128 字符 | `users/common/V17__workflow_resume_audit.sql`：原调用／工具人工接续命令的追加审计 |
| V18 | `central/V18__review_resource_limits_and_grant_time.sql`：物理身份规范摘要、回馈限额／旧意图归属、实际发放时间投影、激活成本口径 | `users/common/V18__review_request_gate_tool_result_and_grant_time.sql`：请求门闩、工具结果 MEDIUMTEXT、账户发放时间、历史游戏开始日计数 |

完整源码在 `docs/sql/flyway`。全新 Docker 初始化保留原 z／zz／zzz 文件，新增 `docs/dev-ops/mysql/sql/zzzz-platform-growth-and-support.sql`，由 `scripts/sync-platform-init.py` 按版本顺序复制 V6+ 的三库结构。2026-10-03 交付时此脚本只生成文件，当时未运行 SQL；接收树实际迁移证据见当前覆盖记录。复用数据库走 runner，避免手工重复执行 init tail。第三方 `xxl_job` 库的种子不交给业务 Flyway。

暂停 job seed 为 `docs/dev-ops/mysql/sql/zz-platform-recovery-handlers.sql`，同组 `big-market-message-job`、30 秒、串行、无 executor 自动失败重试，保留已有 trigger 状态：

- `AssetAndInvocationRecoveryJob_DB1`、`AssetAndInvocationRecoveryJob_DB2`：每库有界接续资产与共享调用。
- `PlatformWorkflowRecoveryJob_DB1`、`PlatformWorkflowRecoveryJob_DB2`：market Owner 恢复及每库有界工具接续。

## 4. 保持的业务合同

P/G/模型权益不相互复制。金额统一六位，预留不记消费、释放不记奖励。接受时保存原金额、原窗口、原批次、价格／模型／预算／资源快照；ACTIVE 不自动退款。Key 单次／每日／累计窗口与钱包同用户事务联合持有，迟到结算回原窗口。

单次 AI 与工具每个步骤最多一次上游尝试，CAS／持久尝试先于网络调用。共享物理容量先持有成本上界与并发，重复逻辑来源不放大容量；同 Key 的等价 HTTPS 根地址共用规范身份。旧身份未归一时阻止新接受，不覆盖原供应商账务。提供商连接不自动重试。供应商明确拒绝可原操作释放；超时、断开、缺失 usage 保持待确认，不能凭客户端断线判退款或重发请求补答案。

原请求查询未找到返回 AI_REQUEST_NOT_FOUND，前端仅沿原编号／原内容重提 POST。AI_NOT_ACCEPTED 和 chatbot AI_RATE_LIMIT 返回前已持久关闭该请求编号，迟到提交不能另行接受；网络未知仍保存原请求。Key 的明确创建前校验失败返回 KEY_NOT_ACCEPTED，允许修正后新提交；创建结果未知保留原创建意图。

DeepSeek 请求明确关闭 thinking，处理非流式与 SSE 每个 chunk 中的 usage；HTTP 402 按明确余额不足拒绝释放原预留。协议依据 [官方请求定义](https://api-docs.deepseek.com/api/create-chat-completion/) 和 [官方错误码](https://api-docs.deepseek.com/quick_start/error_codes/)。提供商仍需在合并验收时完成真实付费成功；其他工作树反馈的有效凭证但供应商余额不足不能计为成功证据。

受控模型需要独立开关，地址 `https://controlled.invalid` 不发网络请求，回答和账单显式 simulated。它覆盖成功／拒绝／缺失用量／未知／流式分支，实际供应商成本为零，不新增真实激活、首用奖励或资源回馈。

游戏服务端保存棋盘、顺序、动作摘要和不可变成绩。一用户一局在途，实际开始的站点日两局，入场 20 G、G 不足时用户明确同意补 P。日名额占用与 ARMED／started_at 保存同事务；实际开始日已满则释放未开局的原预留。开局仅激活原预留；结束／退出／超时由 message-job 确认入场消费，再走原奖励凭据。入场、成绩奖励和首次游戏任务分别展示。

贡献、活动码和邀请先持有有限预算再保存奖励资格；邀请沿首次独立贡献采纳门槛。资源回馈在同一中央事务检查物理资源和贡献者各自的累计／单日限额，并持有奖励预算；旧在途与确认回馈纳入限额，迟到结算归原接受日。确认真实用量、原资产终态及上游成本后发放，排除自用和邀请关系互刷。权益 FEFO，原批次释放不延长有效期，P/G 不到期。支持续期要求原批次账户实际发放后提交并采纳的新成果；缺失历史发放时间采用保守到账确认边界，不沿兑换意图时间判断。同一完成成果不能支持多次续期。

工具合同是三步梳理／检查／整理，没有外部检索。问题有界，前一步只传有界摘要，一份价格快照与一个总资产预留；活动价同时取得三个步骤名额。当前工具试点使用自有供给或受控模型，暂不接受贡献资源作为工具供给。失败／取消按已确认步骤费用结算，未知步骤先核实。

工具每步回答上界为 262144 UTF-8 字节，三步聚合上界为 `3*262144+256` 字节，父结果使用 MEDIUMTEXT，并先保存不可变结果再结算账户。步骤摘要只传最多 3000 UTF-8 字节；交付时大结果、重启与响应丢失留待合并后验收；当前实际覆盖见本轮记录。

## 5. 人工接续与待验证边界

恢复最多八次，30 秒起指数退避、最大 30 分钟，之后保留人工队列。恢复仅接续原 Owner 财务和已记录步骤，不清除 provider attempt 后重新调用。

| 查询／动作 | 实际 API |
| --- | --- |
| 调用待核实／八次耗尽 | `/ai/operations/invocations/pending`，包含原用户编号；`/resolve` 写证据及已确认结果，`/waive` 沿接受时政策处理争议；`/resume` 只接续已确定的原结算／释放，并写 V17 审计。 |
| 工具待核实 | `/ai/tools/operations/pending`、`/resolve`、`/waive-step`、`/resume`。核实缺失用量不能替换已交付回答；接续命令不能绕过未知步骤。 |
| 其他 Owner 接续 | `/platform/operations/recovery`、`/recovery/resume`；记录当前操作者与依据，保留 GAME/CODE/INVITE/CONTRIBUTION/FEEDBACK/EXCHANGE 的原对象。 |

真实未知调用须先核实满 24 小时，平台承担争议差额后才能沿原资产结算为零。上游成本仍未知，保留原 held_cost 上界，仅释放并发槽；不把估价或争议处理记成确认零成本。提示文案、目录合同和操作审计一致。业务账单／chunk 内容大小有界，目前没有自动 24 小时正文清理任务；未承诺保留期。

指标按 Asia/Shanghai 的完整 cohort 统计，真实成功与已确定结算才计激活，首用任务额外要求实际 P 支付。契约版本 2 的激活平均成本仅用同一新激活 cohort 的窗口内确认成本，全窗口总成本包含老用户并单列；cohort 未知次数／上界也单列。新共享 AI／工具尝试的确认成本与未知成本分列、币种不相加，原旧聊天供应商实际成本未采集。样本不足或超过汇总上限不补零，资源商品供给预算为发放估算，实际请求仍受物理成本／并发约束，不能承诺未确认容量。

## 6. 与验收树合并

逐文件合并源代码、API 契约、迁移、Compose 和前端，保留另一工作树期间形成的修复。特别保留其 AccountAsset／EntitlementLedger 的 Clock seam 与构造器注入、AWARD_CREDIT 与长 SKU 业务号处理、库存原子初始化、MQ CorrelationData 修复、JWT HS256/384/512 签发兼容、GatewayDnsConfig 的 DNS TTL 限制、已有运营角色／窄屏／版本冲突测试。把本树新增权益逻辑、V17/V18、工具活动名额与接续审计叠加进去，不能整文件覆盖这些修复；新 granted_at 使用接收树已注入的 Clock 取得时间。

2026-10-03 协作树交付阶段未运行任何构建／类型检查／测试／迁移／验收，也没有提交或修改另一工作树。文件交接清单 `ai-credit-platform-code-manifest.json` 只记录路径、状态、权限及内容 SHA-256，包含继承的未提交内容与新增实现，不能把它当验收结果。合并后按主表原验收标准登记实际版本、开关、业务凭据与未通过项，保留验证边界。
