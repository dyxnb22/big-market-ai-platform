# Big Market 与 Naoya / Nonbiri 的实现程度对比

日期：2026-10-03。工作树：`codex/ai-credit-platform-20261003`。

**状态：本地代码审计与本次 Chrome 现场对比已完成。** 本文区分当前代码、已有验证记录、外站可见页面和设计建议。外站历史源码背景见 [relay-sites-primary-research.md](./relay-sites-primary-research.md)，不从框架宣传或固定上游 commit 推定本次线上部署能力。现场观察使用用户已有登录会话，只读导航及展开密钥配置表单，随后关闭；未创建密钥、保存设置、调用模型、签到、兑换、参加游戏或捐赠。记录不含个人身份、余额、密钥标识、调用内容或个人配置。

**后续开发更新（同日）：** 已完成 Naoya 风格的六个工作区、钱包／账单表格、单笔账单详情与当前报价接口；原长用户中心抽屉和固定 1 积分提示已移除。E0b 的注册、稳定业务身份、持久角色与状态／Token 版本联动，以及 E1B-04b 的事件驱动首抽进度也已实现。本地 clean verify 为 19 模块／224 项测试，默认 reuse acceptance 和 46 项 Chromium 连续两轮已通过，其中模拟 API 27 项、真实默认环境 19 项。最新代码与切换边界见 [实施计划第 11 节](./ai-credit-platform-implementation-plan.md#11-2026-10-03全局代理恢复与真实环境验收)。下文能力表已更新身份、任务与导航条目，第 4／6 节仍保留改版前的现场审计／设计建议。E2–E4 仍待实施；全局代理已解除 Docker Hub EOF，真实 DDL／默认跨服务／原抽奖到账与实际付费退款已验收；新奖励开关启用后的流程仍待验证。

## 1. 当前程度的直接判断

Big Market 已有“单一积分钱包 → 签到 / 抽奖 → 网页 AI 消费”的学习样本。当前分支进一步实现了持久身份／角色／注册、持久调用与按次账单、奖励领取 / 预算、随机签到、首抽任务、限时有限奖池和运营发布。它尚未形成完整的外部 AI API 平台，也尚未形成多资产、游戏与资源贡献的社区循环。

这里需要分开三种证据：

| 标记 | 含义 | 能说明什么 |
| --- | --- | --- |
| B：已有基线 | 冻结基线已有能力，当前代码仍保留 | 功能入口和核心实现已存在；历史基线验收不能替代本分支重验 |
| L：扩展已实现，本地验证 | 当前分支有业务代码、迁移和页面；真实环境仍待验收 | 具备开发交付内容；不能称为已上线或全栈闭环 |
| P：仍在计划 | 实施计划列为未来阶段，当前生产源码 / DDL 未找到对应闭环 | 需要继续开发；设计稿、接口名相近或上游功能不计为已完成 |

冻结基线是 `main@03a9a30` 的 2026-07-20 本地复用卷验收。当前分支最新证据是 2026-10-03 `clean verify` 19 模块／224 项测试与默认 reuse acceptance／46 项浏览器两轮（27 项模拟 API＋19 项真实默认环境）；真实 DDL、原 RPC／MQ 闭环和 XXL 注册通过，fresh／secure 与新奖励启用场景仍未通过。站点对比本身只读；上述构建／测试是后续开发记录。[基线验证边界](./LEARNING-FREEZE.md#当前证据)、[当前工作树验证记录](./ai-credit-platform-implementation-plan.md)。

若需要一个可复查的粗略进度，只能按实施计划已列出的交付行等权计算：

| 计划范围 | 条目数 | 已有开发交付 | 仍待实施 |
| --- | ---: | ---: | ---: |
| E1A | 6 | 6 | 0 |
| E1B | 8 | 8 | 0 |
| E2（E2A 4 + E2B 3） | 7 | 0 | 7 |
| E3 / E4（E3A 4 + E3B 1 + E3C 2 + E4 3） | 10 | 0 | 10 |
| 合计 | 31 | 14 | 17 |

由此得到 **14 / 31 ≈ 45% 的计划条目开发覆盖**；第一阶段 E1A / E1B 是 14 / 14。任务进度只交付首个类型明确的匹配器，不能当成任意多任务平台。这个分母包含账单合同、DDL、前端、编译 / 文档交接等不同大小的条目，**不是工作量、真实验收、上线或外站全部能力的完成率**；E0a / E0b 在计划中用文字单列，不计入这 31 行。E0a／E0b 均已实现并完成本地验证，真实身份迁移仍待验收。[实施计划条目](./ai-credit-platform-implementation-plan.md#2-第一批e1a)、[E1B 条目](./ai-credit-platform-implementation-plan.md#3-e1b活动奖励)、[E2 条目](./ai-credit-platform-implementation-plan.md#4-e0-与-e2)、[E3 / E4 条目](./ai-credit-platform-implementation-plan.md#5-e3-与-e4)。

## 2. 本地功能矩阵

下面将本次要比较的需求拆成 **16 个能力块**。能力块的大小、难度并不相等，因此不把行数比例表述为项目完成百分比，更不把它当成 Naoya 或 Nonbiri 全部功能的覆盖率。

源码链接为仓库相对路径，链接文字附本次审计时的行号。

| 能力块 | Big Market 当前实现 | 状态与不足 | 主要证据 |
| --- | --- | --- | --- |
| 1. 登录、退出、持久凭证 | JWT 登录／验证／吊销；JDBC `auth_user`、Argon2id、默认关闭的注册 API／页面、旧密码／禁用状态保留 | B + L；真实 JWT＋MockMvc＋H2 与模拟界面测试通过，真实 MySQL／默认登录流程通过；开放注册、生命周期／重启场景待验收 | [登录服务](../big-market-auth-service/src/main/java/com/dyx/market/auth/login/LoginApplicationService.java)、[身份 API](../big-market-auth-service/src/main/java/com/dyx/market/auth/AuthIdentityController.java)、[注册页面](../big-market-web/register.html) |
| 2. 稳定身份、角色、社区账号生命周期 | 登录名与不可变业务 ID 分离；旧 ID 保留，新账号生成 32 字符 ID；持久四角色、状态／Token 版本联动、ADMIN 乐观更新／最后管理员保护；跨服务读取当前会话 | L：E0b；旧 Token 失效、恢复需重登录、角色撤销不重授已本地验证；真实切换待验收，API Key／贡献审核／同一人多账号识别尚未实施 | [身份仓储](../big-market-auth-service/src/main/java/com/dyx/market/auth/user/JdbcAuthUserRepository.java)、[会话验证](../big-market-domain/src/main/java/com/dyx/market/domain/auth/service/AuthService.java)、[身份 DDL](./dev-ops/mysql/sql/z-identity-users.sql)、[E0b 边界](./ai-credit-platform-implementation-plan.md#4-e0-与-e2) |
| 3. P 钱包、积分流水、抽奖次数兑换 | 一个 `user_credit_account`：累计积分与可用积分；积分流水、原来源防重；用户端查询余额、流水和积分兑换次数 | B；当前旧积分即设计中的 P，金额仍为 `DECIMAL(10,2)`，不是六位精度多资产账本 | [积分 DDL:687](./dev-ops/mysql/sql/big_market_01.sql#L687)、[AccountCreditApplicationService:59](../big-market-account-service/src/main/java/com/dyx/market/account/application/AccountCreditApplicationService.java#L59)、[app.js:159](../big-market-web/app.js#L159) |
| 4. 用户 P 预留、激活、终态结算 / 释放 | 当前 AI 路径仍先按整数价格直接扣费，失败走原退款；积分账户没有调用冻结字段或统一预留合同 | P：E2A-01；已实现的市场 `reward_budget.held_credit` 是发行奖励的预算持有额，不能当成用户调用 P 预留 | [账户字段:687](./dev-ops/mysql/sql/big_market_01.sql#L687)、[当前扣费:242](../big-market-chatbot-service/src/main/java/com/dyx/market/chatbot/application/ChatbotApplicationService.java#L242)、[奖励预算:5](./dev-ops/mysql/sql/z-reward-claims.sql#L5)、[E2A](./ai-credit-platform-implementation-plan.md#4-e0-与-e2) |
| 5. 随机签到、门槛、到账与历史 | 服务端 `SecureRandom` 首次确定奖励并保存；站点日 / 原日键、持有门槛、版本快照、预算、到账状态、30 日分页与原领取接续 | L：E1B-03；保留旧签到；配置默认 `legacy`，随机签到必须显式切换；没有独立 G 签到、月历或连续签到统计 | [CalendarSignRewardApplicationService:67](../big-market-market-service/src/main/java/com/dyx/market/market/reward/CalendarSignRewardApplicationService.java#L67)、[同文件:89](../big-market-market-service/src/main/java/com/dyx/market/market/reward/CalendarSignRewardApplicationService.java#L89)、[历史:121](../big-market-market-service/src/main/java/com/dyx/market/market/reward/CalendarSignRewardApplicationService.java#L121)、[默认配置:159](../big-market-market-service/src/main/resources/application.yml#L159) |
| 6. 一项新人 / 首抽任务 | 根据当前用户分片的持久中奖记录核实首抽事实；手动申请；一项终身一次资格；领取、预算预留、message-job 授予、账户完整凭据确认 | L：E1B-04a / 06a；可演示一项任务，不能称为任务平台；资格按不可变业务用户 ID 防重，不承诺同一人的多账号识别 | [任务应用](../big-market-market-service/src/main/java/com/dyx/market/market/reward/RewardApplicationService.java)、[资格唯一键:85](./dev-ops/mysql/sql/z-reward-claims.sql#L85)、[reward-tasks.js:58](../big-market-web/reward-tasks.js#L58) |
| 7. 事件驱动任务进度 | 首个 first_draw@1 匹配器；原中奖事务追加 Outbox，message-job 经 market RPC 核实事实，事件收据与终身 1／1 进度同事务保存，历史／迟到同源防重；前端只读进度、手动领取 | L：E1B-04b；19 项新增本地后端测试／3 项模拟界面通过，真实 DDL／队列声明／消费者注册已核对，启用后的事件 MQ／RPC 仍未验收；没有可配置多任务引擎或其他任务类型 | [进度仓储](../big-market-market-service/src/main/java/com/dyx/market/market/reward/TaskProgressRepository.java)、[专用消费者](../big-market-message-job-service/src/main/java/com/dyx/market/message/job/reward/TaskProgressConsumer.java)、[任务 DDL](./dev-ops/mysql/sql/z-task-progress.sql)、[E1B-04b](./ai-credit-platform-implementation-plan.md#10-e1b-04b事件驱动首抽进度) |
| 8. 限时活动、有限奖池、运营发布 | 不可变草稿 / 版本、展示 / 参与窗口、个人 / 每日上限、有限奖品 / 有限兜底、整池上界预算、原单恢复、审计；发布 / 暂停 / 恢复 / 关闭的 HTTP 与页面 | L：E1B-05 / 06b；已实现一个抽奖型活动，不是任意游戏 / 绘本活动框架；窗口结束的未用兑换次数沿用旧账本，关闭预算不代表统一退款 | [ActivityPoolRules:17](../big-market-market-service/src/main/java/com/dyx/market/market/pool/ActivityPoolRules.java#L17)、[发布接口:31](../big-market-market-service/src/main/java/com/dyx/market/market/pool/ActivityPoolController.java#L31)、[原单恢复:68](../big-market-market-service/src/main/java/com/dyx/market/market/pool/ActivityPoolDrawAdapter.java#L68)、[预算与关闭:159](../big-market-market-service/src/main/java/com/dyx/market/market/pool/ActivityPoolRepository.java#L159)、[页面:31](../big-market-web/activity-pools.js#L31) |
| 9. 网页 AI 对话 | 一个 `/api/v1/chatbot/ask` 入口；免费本地固定回复，或配置一个 DeepSeek 兼容提供商；单条消息、非流式调用 | B；配置的 model 字符串不等于模型目录；浏览器会话保存在 localStorage，上游每次只收到一条 user 消息，尚无多轮上下文合同 | [ChatbotController:24](../big-market-chatbot-service/src/main/java/com/dyx/market/chatbot/ChatbotController.java#L24)、[提供商常量:40](../big-market-chatbot-service/src/main/java/com/dyx/market/chatbot/application/ChatbotApplicationService.java#L40)、[上游请求:484](../big-market-chatbot-service/src/main/java/com/dyx/market/chatbot/application/ChatbotApplicationService.java#L484)、[浏览器会话:339](../big-market-web/app.js#L339) |
| 10. 持久 AI 调用、消费关联、账单 | `chat_invocation` 保存请求摘要、模型 / 价格快照、SQL 状态与回答；已知结果重放，同号不同内容拒绝；账单关联原扣费 / 退款，UNKNOWN 不盲目再调用 | L：E1A；是整数固定按次账单，不含 Token usage / 平台真实上游成本；未知上游结果仍保留待核验，并不保证自动修复所有崩溃点 | [持久执行:184](../big-market-chatbot-service/src/main/java/com/dyx/market/chatbot/application/ChatbotApplicationService.java#L184)、[仓储 CAS:68](../big-market-chatbot-service/src/main/java/com/dyx/market/chatbot/billing/ChatInvocationRepository.java#L68)、[账单 API:21](../big-market-chatbot-service/src/main/java/com/dyx/market/chatbot/ChatUsageBillController.java#L21)、[固定账单:87](../big-market-chatbot-service/src/main/java/com/dyx/market/chatbot/billing/ChatUsageBillService.java#L87) |
| 11. 用户 API Key 与对外兼容 API | 目前鉴权是站内 JWT，未发现用户 Key 创建 / 摘要存储 / 撤销 / 权限 / 窗口额度闭环；对外没有 `/v1/chat/completions` / `/v1/models` 控制器 | P：E2A-02 至 04；后端**调用上游** `/v1/chat/completions` 不等于平台已向外提供这个协议 | [站内 ask DTO:13](../big-market-api/src/main/java/com/dyx/market/trigger/api/dto/ChatbotAskRequestDTO.java#L13)、[网关路由:35](../big-market-gateway/src/main/resources/application-docker.yml#L35)、[上游 URL:484](../big-market-chatbot-service/src/main/java/com/dyx/market/chatbot/application/ChatbotApplicationService.java#L484)、[E2A](./ai-credit-platform-implementation-plan.md#4-e0-与-e2) |
| 12. 模型目录、多模型、Token 成本、流式 | 当前快照可记录一个 provider / model；只读取回答 choices，`stream=false`；账单 DTO 不含输入 / 输出 / 缓存 Token 或上游成本 | P：E3A；单一配置模型名称、固定按次报价与真实多模型计费仍有明显差距 | [非流式上游:496](../big-market-chatbot-service/src/main/java/com/dyx/market/chatbot/application/ChatbotApplicationService.java#L496)、[账单字段:17](../big-market-api/src/main/java/com/dyx/market/trigger/api/dto/ChatUsageBillResponseDTO.java#L17)、[E3A](./ai-credit-platform-implementation-plan.md#5-e3-与-e4) |
| 13. G 钱包、游戏签到、服务端游戏 | 没有 G 账户、分资产入场支付 / 原资产退款、游戏签到、连连看服务端棋盘 / 动作 / 结果 | P：E2B；现有轮盘抽奖是活动 / 配额 / 奖品路径，不能等同双钱包游戏循环 | [单一积分账户:687](./dev-ops/mysql/sql/big_market_01.sql#L687)、[E2B](./ai-credit-platform-implementation-plan.md#4-e0-与-e2) |
| 14. 成果贡献、审核、信誉、奖励 | 没有用户成果提交、审批状态、禁止自审、信誉或采纳奖励闭环 | P：E3B；已有运营发布审计不能当成成果贡献审核 | [E3B](./ai-credit-platform-implementation-plan.md#5-e3-与-e4)、[当前审计用途:226](../big-market-market-service/src/main/java/com/dyx/market/market/pool/ActivityPoolRepository.java#L226) |
| 15. 授权资源贡献、公益资源、回馈与支持 | 没有用户端点 / 捐赠密钥存储、捐赠审核、资源目录、容量共享、选钥 / 路由、确认用量回馈、公益支持申请；奖池奖励预算已提供可复用基础 | P：E3C / E4；已有奖励预算不是供应商资源 / Token 预算 | [奖励预算字段:5](./dev-ops/mysql/sql/z-reward-claims.sql#L5)、[E3C / E4](./ai-credit-platform-implementation-plan.md#5-e3-与-e4) |
| 16. 前端信息架构 | 原生 HTML／JS；Naoya 风格平台壳，概览／聊天／活动／钱包／账单／设置六个工作区，注册／登录及角色管理页面 | B + L；桌面／窄屏与原单状态有模拟 API 验证；模型／Key／游戏／公益随后续阶段交付，全量统计仍缺服务端合同 | [用户端结构](../big-market-web/index.html)、[工作台样式](../big-market-web/console.css)、[身份设置](../big-market-web/account-settings.js)、[运营页面](../big-market-web/admin.html) |

矩阵显示：当前投入主要完成了持久身份、积分活动和可追溯调用的基础开发；接近两个参考站产品形态的主要缺口集中在用户调用预留／API Key、模型与真实用量、游戏和资源贡献。七个微服务、幂等／Outbox／恢复实现可以说明工程实践，但不能自动折算为这些用户功能已经交付。

“尚未实现”除引用实施计划外，还检查了全部 `big-market-*` 的 `src/main`、Docker 初始化 SQL 和静态前端，搜索注册 / Key / 兼容 API / Token usage / 独立身份 / 游戏 / 贡献相关类名、路由及字段。结论限定于当前工作树，不涵盖未合并分支或仓库外系统。

## 3. 开发交付与实际可用之间的差距

1. **扩展奖励默认没有开放。** `rewards.storage-enabled=false`、`rewards.enabled=false`、`rewards.pools.storage-enabled=false`、`rewards.pools.enabled=false`，签到默认 `legacy`；Compose 同样保留这些默认值。不能凭页面新增区块就断言当前能领取随机奖励或发布奖池。[配置:159](../big-market-market-service/src/main/resources/application.yml#L159)、[Compose:158](../docker-compose.yml#L158)。
2. **持久账单需要真实迁移。** chatbot 的 `billing.enabled` 默认 true，而调用表迁移尚未在运行数据库执行；须按迁移 / 验收记录检查环境，不能直接把新代码当作已运行服务。[账单配置:15](../big-market-chatbot-service/src/main/resources/application.yml#L15)、[调用表 DDL:5](./dev-ops/mysql/sql/z-chat-invocation-bills.sql#L5)、[启用次序](./ai-credit-platform-rollout.md#2-迁移次序)。
3. **奖励结果需要跨服务确认。** 新领取通过 message-job 查询 / 发起 account 原操作，再由 market 核实结果、结算预算。H2 仓储与离线 Context 不等于真实 MySQL 锁、Dubbo、RabbitMQ、DLQ 和 XXL 注册都通过。[RewardGrantConsumer:27](../big-market-message-job-service/src/main/java/com/dyx/market/message/job/reward/RewardGrantConsumer.java#L27)、[账户凭据校验:79](../big-market-market-service/src/main/java/com/dyx/market/market/reward/RewardApplicationService.java#L79)、[实际未验场景](./ai-credit-platform-rollout.md#6-尚未执行的运行场景)。
4. **有限奖池恢复有明确上界。** 配额写结果未知且缺少原本地订单时，保留 CREATING，不再次扣次数；自动探查最多 8 次，之后仍需核验。它会阻止关闭和提前释放预算，当前没有新增配额操作查询 / 取消合同。[ActivityPoolDrawAdapter:87](../big-market-market-service/src/main/java/com/dyx/market/market/pool/ActivityPoolDrawAdapter.java#L87)、[异常边界记录](./ai-credit-platform-implementation-plan.md#2026-10-03e1b-0506b-开发与本地验证完成)。

## 4. UI 现状与可供改版使用的事实

本节分析本地 HTML / JS。Chrome 实际打开了本地静态落地页；后台当前不可用，没有用模拟登录或本地页面展示证明真实新业务可用。用户中心与运营页面的结构依据代码及上批模拟接口页面测试，Naoya 的现场视觉参照见第 6 节。

- 当前用户中心在同一个右侧抽屉串列余额、次数、签到、规则、限时活动、任务、签到记录、抽奖历史、积分流水、AI 账单；内容随扩展继续增加，将需要独立工作区。[index.html:168](../big-market-web/index.html#L168)。
- 当前运营奖池入口可以保存 / 发布具体草稿，但使用 JSON 编辑器，属于可审查的开发交付，尚非普通运营人员易用的表单。[admin.html:95](../big-market-web/admin.html#L95)。
- 当前聊天页仍硬编码“每次提问消耗 1 积分”，后端免费本地回复为 0、远程按配置整数价格计费；改版应根据服务端报价 / 已接受账单展示金额。[index.html:125](../big-market-web/index.html#L125)、[ChatbotApplicationService:49](../big-market-chatbot-service/src/main/java/com/dyx/market/chatbot/application/ChatbotApplicationService.java#L49)、[同文件:242](../big-market-chatbot-service/src/main/java/com/dyx/market/chatbot/application/ChatbotApplicationService.java#L242)。
- 当前单次模型请求与浏览器保存的会话是两件事；“会话历史”界面不能暗示已经有服务端跨设备多轮对话。[app.js:339](../big-market-web/app.js#L339)、[ChatbotApplicationService:492](../big-market-chatbot-service/src/main/java/com/dyx/market/chatbot/application/ChatbotApplicationService.java#L492)。
- 现有账单和奖励页面区分已到账、已拒绝、处理中 / 待核验；后续视觉改版应保留这些真实状态，不把预算预留、中奖显示或余额读取错误渲染成最终到账。[usage-bills.js:3](../big-market-web/usage-bills.js#L3)、[RewardApplicationService:131](../big-market-market-service/src/main/java/com/dyx/market/market/reward/RewardApplicationService.java#L131)、[activity-pools.js:64](../big-market-web/activity-pools.js#L64)。

## 5. 本次外站现场观察与差距

观察日期：2026-10-03，约 11:00–11:20 Asia/Shanghai。Naoya 打开首页、概览、API 密钥及创建面板、个人资料、使用日志、模型广场、钱包；Nonbiri 打开首页、公益、活动、游戏、API 接入、资源、模型。以下“有”表示页面与配置字段可见，未通过实际消费或配置保存验证后端行为。

| 能力 | Naoya 本次现场 | Nonbiri 本次现场 | Big Market 对照结论 |
| --- | --- | --- | --- |
| 产品入口 / 概览 | 分组侧栏，概览与数据看板，额度、消耗、请求数及趋势 | 用户首页，双钱包、等级、累计请求 / Token / 用量未知，以及公告与快捷入口 | 独立六工作区导航已交付，有单钱包、账单与活动数据；服务端全量汇总／趋势合同仍缺 |
| API 接入 | 多密钥表格；创建面板含名称、分组、到期、配额、模型限制、IP 白名单；页面另提示站点统一失效规则 | 账户 CallerKey，仅首次展示完整值；脚本管理自用资源入口 | E2A 尚未交付；当前站内 JWT / 上游请求不能等同用户 API Key 与对外 API |
| 钱包 / 签到 | 额度钱包、随机签到、门槛禁用状态、签到月历与累计统计 | P / G 两钱包，各签到范围 / 门槛，页面明确每天二选一 | 已有 P 与随机签到 / 门槛 / 历史代码；G、二选一、月历 / 累计统计未实现 |
| 使用与计费 | 日志筛选与表格：时间、令牌、模型、流式标记、Tokens、费用、耗时、详情 | 首页显示输入 / 输出 Token 与用量未知计数；公益目录分按次、普通输入 / 缓存写入 / 缓存读取 / 输出计价 | 当前持久按次账单已开发；Token usage、上游成本、流式与统一预留还缺合同及实现 |
| 模型 / 自有资源 | 模型广场具供应商 / 分组 / 类型筛选与卡片 / 表格切换；本次页面加载后显示 0 条 | 当前等级 / 当前可用筛选下公益目录共 35 项；另有自用资源、平台模型与连接策略管理入口 | 当前只有一个配置模型 / provider；目录、容量、资源健康、选路及价格版本在 E3A / E3C |
| 活动 / 游戏 | 本次确认随机签到；未确认用户限时活动或游戏。任务日志不等同奖励任务 | 六项游戏均标开放；竞标 / 对战部分模式开放。垂钓手记、喵帕斯的绘本均显示进行中 | 已开发一个有限奖池活动、首抽事件进度与手动领取；可配置多任务、G 游戏、绘本 / 任意活动框架仍待开发 |
| 公益 / 贡献 | 本次没有确认用户资源贡献入口 | 公益模型、我的捐赠、提交捐赠，模型等级 / 当前可用筛选与公开回馈榜 | 奖励预算是可复用底层；授权资源、用量回馈、信誉 / 支持申请仍在 E3 / E4 |

来源：[Naoya 概览](https://gw.naoya.kdns.fr/dashboard/overview)、[密钥](https://gw.naoya.kdns.fr/keys)、[使用日志](https://gw.naoya.kdns.fr/usage-logs/common)、[签到 / 个人资料](https://gw.naoya.kdns.fr/profile)、[模型广场](https://gw.naoya.kdns.fr/pricing)；[Nonbiri 首页](https://nonbiri.sweet-home.io/)、[CallerKey](https://nonbiri.sweet-home.io/keys)、[公益目录](https://nonbiri.sweet-home.io/charity)、[活动](https://nonbiri.sweet-home.io/activities)、[游戏](https://nonbiri.sweet-home.io/games)、[资源](https://nonbiri.sweet-home.io/endpoints)、[模型](https://nonbiri.sweet-home.io/models)。Big Market 的每项代码来源见第 2 节。

两处需要保留具体边界：Naoya 钱包现场仍提示在线充值未启用，兑换码和邀请奖励转移当前不可用；展示入口不计作当前可操作功能。Naoya 模型广场的 0 条与早前公开 pricing 两条记录原因未确认，既不能由首页“海量模型”推定当前可用数量，也不能据此断言后台无渠道。Nonbiri 的 35 条受本次筛选 / 权限影响，模型名称与“当前可用”仍不证明真实上游型号或调用成功。[Naoya 钱包](https://gw.naoya.kdns.fr/wallet)、[模型广场](https://gw.naoya.kdns.fr/pricing)、[Nonbiri 公益目录](https://nonbiri.sweet-home.io/charity)。

因此产品能力的判断是：Big Market 第一阶段的活动发行与可追溯按次消费已经具备代码，但 Naoya 的外部 API 控制台和 Nonbiri 的双钱包 / 游戏 / 资源贡献循环还分别需要 E2 / E3 / E4。服务数、页面数或本地测试数量都不能替代这些业务交付。外站服务器、数据库、供应商、部署 commit、并发和故障处理深度本次仍未验证。

## 6. Naoya UI 借鉴方向

用户偏好采用 Naoya 的 UI 效果。以下是现场页面得到的设计建议，未表示已修改当前前端。

| 现场设计 | 对 Big Market 的具体落点 |
| --- | --- |
| 顶部工具栏与固定分组侧栏 | 形成共用平台壳。首批导航使用已有功能：概览、AI 对话、活动与奖励、钱包与流水、使用账单、账户设置；对话列表放在 AI 页面内部 |
| 白色 / 很浅的蓝灰背景、细分隔线、柔和蓝色选中态 | 统一 CSS tokens、按钮、边框、状态色和圆角。现在已有白色 / 靛蓝基础，主要调整层次与一致性，无需整体换技术栈 |
| 指标卡，大数字 + 标签 + 辅助说明 | 概览先展示账户真实 P、待确认奖励、可参与活动 / 已知调用结果。全量消费、趋势与汇总通过服务端统计合同提供，明确日期范围与样本边界 |
| 钱包 / 日志 / 个人资料分别成页 | 把长用户抽屉拆成独立工作区；钱包看余额 / 来源 / 流水，活动看规则 / 奖励 / 原订单，账单看报价 / 消费 / 退款 / UNKNOWN |
| 统一筛选、紧凑表格、分页、轻量详情面板 | 使用账单和交易流水共享列表视觉；保留服务端有界查询。行操作用于查看原凭据 / 原单接续；宽屏表格与窄屏布局分别验证 |
| 主要按钮突出，表单按基本 / 高级分组 | 运营奖池逐步用结构化字段代替纯 JSON 输入，保存草稿与发布保持两个明确动作；详情里仍能审查不可变快照与上界预算 |
| 状态标签、空态、按钮禁用原因 | 统一已到账 / 已拒绝 / 待确认 / 暂停 / 未开放等表达；保留原业务状态，未知结果可继续查原号，余额读取失败有明确文案 |
| 月历与统计作为个人签到视图 | 基于已有站点日快照增加日历 / 有界聚合查询；不能由浏览器会话计数充当全量签到统计 |

视觉规格可在下一批落到统一组件和 CSS 变量；本次是截图与页面观察，没有提取完整设计系统或复制站点源码。建议侧栏与内容网格保持统一留白、黑色标题 / 数字、浅灰说明和少量蓝色强调；避免每个新功能再追加一层抽屉 / 独立样式。移动端保留可收起导航与单列内容，输入、详情、表格和状态反馈要一并验收。[Naoya 概览](https://gw.naoya.kdns.fr/dashboard/overview)、[个人资料](https://gw.naoya.kdns.fr/profile)、[密钥页](https://gw.naoya.kdns.fr/keys)。

首批改版应迁移已有能力，API Key、模型管理、游戏与贡献菜单随对应合同交付。Naoya 的 USD 额度展示、统一密钥失效、充值或邀请规则属于该站运营政策；Big Market 的 P、奖励预算和业务来源仍按自己的领域规则显示。

## 7. 本地后续次序建议

1. 先完成当前分支迁移和真实环境验收，使已有账单 / 活动 / 奖励可演示。
2. Naoya 风格平台壳、已有业务页和当前报价已交付；后续概览汇总／趋势仍需服务端合同，API Key／多模型等新增业务页按阶段接入。
3. E0b 与首个 E1B-04b 匹配器已本地验证；继续 E2A 用户 P 预留／API Key，这决定项目能否由网页应用进入外部 API 平台。
4. 按原依赖继续 E2B、E3、E4；游戏、贡献与公益只在对应账务和供给能力实现后开放。

建议不增加服务，不改为 React；保持用户指定的七服务、原生前端和原幂等键。当前阶段应以能解释并验收的具体闭环衡量进度，而非照搬外站菜单数量。

## 8. 本次工作与验证

- Chrome 只读查看上述现场页面及本地静态落地页；没有操作外站账户或业务交易。临时本地前端服务已关闭。
- 只新增 / 更新本报告、历史研究复查与实施计划第 7 节，记录用户 UI 偏好及待开发拆分；未修改业务代码或页面，未提交。
- 本次不重复运行 Maven / 浏览器测试。172 项 Java 与 3 项模拟 API 浏览器测试是上批证据，真实环境边界继续有效。
