# Big Market 扩展路线图与实施计划

<!-- completion-sync:current:start -->
当前核对：2026-10-04，本地范围完成。41 项保持原编号与验收合同：29 项属于可在本地完成的主线，9 项保留外部真实正向标准，T06–T08 共 3 项保持独立候选。逐项源码、局部证据和状态见 [本轮覆盖记录](./ai-credit-platform-completion-coverage.md)。真实供应商成功付费调用、真实资源回馈正向到账、付费首用及成熟 cohort 仍待验证；不使用受控模拟、合成合同账本或人工审核替代真实业务事实。

验收期间仅在接收工作树推进，未进入 main、未提交。验收完成后，用户已授权在接收分支单独提交；普通业务库升级、生产部署和候选技术采用保持独立。原环境、原业务键、七服务、Java 17 与 V1–V18 保持约定。
<!-- completion-sync:current:end -->

日期：2026-10-03。分支：`codex/ai-credit-platform-20261003`。

用户已授权持续开发并归并 E0–E4、T01–T05 和 G01–G10；V18 十项 Review 修复已在接收分支。2026-10-03 暂停与第 6–13 节保持历史，第 14 节登记首次三树归并验收。本轮按 41 项核对并补齐非供应商阻塞的缺口，当前结果见下列覆盖入口；既有未提交改动保留，提交由用户另行要求。

## 1. 路线图

```mermaid
flowchart TD
    E0[基线记录与持久身份集成] --> E2A
    E1A[持久 AI 调用、消费关联、账单] --> E1B[奖励领取、预算、签到、首抽任务]
    E1A --> E2A[积分预留与 API Key]
    E1B --> E2B[游戏钱包与连连看]
    E2A --> E2B
    E2A --> E3A[精度迁移、多模型、用量与成本]
    E1B --> E3B[成果贡献与审核]
    E3A --> E3C[资源贡献、回馈与支持预算]
    E3B --> E3C
    E3C --> E4[资源包、公益支持、工具任务]
```

阶段按真实依赖推进，不复用历史 BM 编号。第 2–13 节保留 2026-10-03 阶段实现、当时状态与未验记录，第 14 节保留首次归并历史；当前逐项结论使用顶部覆盖入口与第 15 节，历史 PASS／待办均不能代替当前实际结果。

## 2. 第一批：E1A

目标：当前网页调用有持久订单、价格与请求快照、原扣费／退款关联、可查询账单；重复提交能够跨进程重启恢复已知结果，未知请求不盲目再次调用。

| 编号 | 交付 | 主要落点 | 依赖／完成依据 | 当前状态 |
| --- | --- | --- | --- | --- |
| E1A-01 | 调用记录和账单领域合同，状态、去重摘要、价格快照 | chatbot application／新调用记录包，API DTO | 明确免费、成功、扣费未知、失败退款中的语义 | 已实现，默认调用／付费失败退款已核验；未知执行与重启场景仍待核验 |
| E1A-02 | 分片调用表、DAO／仓储、初始化与旧卷迁移 | chatbot／infrastructure，SQL migrations／Docker init | 用户路由、唯一索引、首次写入先于扣费／上游调用 | 已实现，真实 MySQL DDL／旧卷迁移已通过；运行边界见第 11 节 |
| E1A-03 | 当前 ask 接入持久请求，保存结果与错误 | `ChatbotApplicationService` | 保留旧业务键和整数计费；同号不同内容拒绝；查询 UNKNOWN 不重复执行 | 默认真实调用与付费失败退款通过；UNKNOWN 故障注入待核验 |
| E1A-04 | 我的账单列表／详情和旧会话状态关联 | chatbot HTTP／应用查询、账户查询合同 | 能区分回答状态、扣费、退款、余额读取失败 | 真实网页代理下列表／详情／原请求查询及扣 1／退 1／净 0 已核验 |
| E1A-05 | 前端账单与调用状态显示 | `big-market-web` 原生 JS／HTML | 用户看见模型、价格、消费／退款和待处理事实 | 已实现，模拟界面及真实默认环境浏览器验收通过 |
| E1A-06 | 编译记录、兼容边界和下一批交接 | 路线图／ownership／data-and-outbox | 实际证据写入进展；未运行测试不能写 PASS | clean verify／Context 与默认 reuse acceptance 已通过；边界见第 11 节 |

实施次序为 01 → 02 → 03 → 04 → 05 → 06；先检查实际配置和存储条件再决定 DAO 形式，不提前创建通用计费框架。

## 3. E1B：活动奖励

| 编号 | 交付 | 依赖与验收结果 |
| --- | --- | --- |
| E1B-01 | 账户完整操作凭据／查询，新增操作号与成功来源防重 | 已实现；真实 grant/query 凭据、拒绝终态与迟到授予防重通过，原来源与输入摘要保留；见第 12 节 |
| E1B-02 | 不可变奖励定义、领取单、预算条件预留 | 已实现；真实 DDL、末份预算并发、五个持久边界退出与原号恢复通过；UNKNOWN 不释放，八次耗尽后手动接续通过 |
| E1B-03 | 签到日、随机快照、余额门槛与真实到账展示 | 已实现；并发随机快照、500 P 门槛拒绝、新尝试／旧消息、每日预算争用及切换日旧记录通过；跨日时钟与快照冲突边界见第 12 节 |
| E1B-04a | 基于持久参与事实的一项首抽任务 | 已实现；真实原抽奖事实、手动并发领取及唯一 30 P 入账通过；查询／进度不自动领取 |
| E1B-04b | 事件驱动任务进度 | 已实现首个 typed 首抽匹配器；同事务 Outbox、Owner 核实、同源防重、历史补齐与独立手动领取；真实 Outbox→MQ→market RPC→进度及手动领取通过，重复／换信封编号和坏事实 DLQ 审计防重通过；可配置多任务引擎未交付 |
| E1B-05 | 一个限时抽奖入口和有限奖池预算 | 已实现；原单恢复、预算结算、有限兜底、迁移与巡检已接入；真实发布、个人／每日并发上限、暂停后原单接续、重复入账防重、库存投影重启与关闭预算通过；CREATING UNKNOWN 等边界见第 12 节 |
| E1B-06a | 首抽任务前端与领取状态 | 已实现；真实浏览器注册／签到／首抽手动领取／原操作重载及手机布局通过 |
| E1B-06b | 活动页与运营发布入口 | 已实现；HTTP／RPC、发布审计和静态前端已接入；模拟接口界面测试与真实 HTTP 发布／到账通过；浏览器运营发布全流程尚未单独覆盖 |

## 4. E0 与 E2

E0 先记录基线与主目录认证改动，再集成持久账号、不可变身份和角色。开发环境可以继续演示账号；API Key 和公开贡献申请以前完成持久身份接入。

E0a 数据库凭证实现已从主目录逐项核对并集成。E0b 已加入默认关闭的注册、独立登录名、保留旧业务用户 ID、持久 USER／REVIEWER／OPERATOR／ADMIN、账号状态与 Token 版本联动、角色查询和管理员权限修改。角色／状态变化使原 Token 失效，恢复账号不复活旧 Token；种子初始化不重新授予已撤销的角色。真实 JWT＋MockMvc＋H2 事务测试及前端模拟接口测试通过，真实 MySQL 迁移、开放注册、跨服务旧会话拒绝、权限撤销、重启保留存储密码／禁用状态／角色及并发最后管理员保护已通过，见第 12 节。API Key、成果与复用独立审核已实现；当前验证见第 13 节。

| 编号 | 交付 | 依赖与验收结果 |
| --- | --- | --- |
| E2A-01 | P 预留字段、操作凭据、支付来源、激活／结束合同 | 同用户分片事务；冻结／释放不生成假消费；旧扣费只能花可用余额 |
| E2A-02 | Key 创建／摘要存储／范围／撤销 | E0；不把 JWT 当成外部调用 Key |
| E2A-03 | Key 积分窗口与用户资产联合预留 | 已用加在途不超限，结算归原窗口 |
| E2A-04 | 新网页／API 共享调用合同和状态查询 | 持久去重；READY 租期和已激活 UNKNOWN 正确分开 |
| E2B-01 | G 账户、游戏签到、双资产预留／退款 | E2A；不复制 P 余额；保存原支付数量 |
| E2B-02 | 一局连连看服务端棋盘／动作／结果 | E1B 预算；动作和结果可恢复，前端不能直接提交分数 |
| E2B-03 | 结束扣费与奖励履约、用户游戏页 | 消费先确认，奖励派发仍在 message-job；退出／超时规则明确 |

## 5. E3 与 E4

| 编号 | 交付 | 依赖与验收结果 |
| --- | --- | --- |
| E3A-01 | 六位积分精度和兼容迁移 | 两用户库及分表／Mapper 一致；旧余额价值不变 |
| E3A-02 | 模型目录、价格版本、真实供应商与受控模拟 Adapter | 协议路径／usage／查询能力明确，估价有上界 |
| E3A-03 | 用量规范化、真实成本、缺失 usage／部分失败政策 | 一次逻辑账单，全部上游尝试成本可见 |
| E3A-04 | 流式调用 | E3A-03；断开后可恢复结算，单独交付 |
| E3B-01 | 成果提交、采纳、信誉与奖励 | 稳定身份＋角色＋E1B 预算，不自审，不重复批准 |
| E3C-01 | 授权资源贡献、审核、容量与路由 | 密钥加密、物理来源共用容量、暂停不遗弃在途 |
| E3C-02 | 确认用量回馈和公益资源预算 | 回馈预留、封顶、防重；用户消费与捐赠奖励分开 |
| E4-01 | 资源商品、权益批次、到期与消费顺序 | account 同库兑换合同；到期释放不延长批次 |
| E4-02 | 一个申请支持计划 | 资格＋资源范围＋预算＋完整账单 |
| E4-03 | 一个有上界的异步工具任务 | 分步结果和尝试持久化，恢复不重做已完成步骤 |

## 6. 每批工作记录（2026-10-03 阶段历史）

每批完成后写：涉及的编号、代码与迁移、旧合同保留情况、实际执行命令和结果、尚未运行的核验场景、下一批依赖。只在工作完成后改状态；提交由用户另行要求。

### 2026-10-03：规划

- 完整机制与路线图已落盘；领域词汇已更新。
- 固定七服务、静态前端、旧幂等键；新能力在隔离工作树开发。
- 当前开始 E1A 的实际代码核对和实现；没有执行构建或测试。

### 2026-10-03：E1A 与 E1B-01

- E1A 已写入持久调用、内容摘要、价格快照、SQL 执行权、结果重放、账单列表／详情／回答查询和用户中心账单。匿名免费调用沿用原 Redis 合同。
- 旧缓存可导入已有结果；旧处理占位／扣费会话转为历史待确认，不重新执行。已发送但未保存结果的调用保持未知，不承诺自动恢复供应商结果。
- 原 `chat_…`／`chat_refund_…` 键保持；错误响应不再将通用异常一律说成已退款，余额读取失败为 null。chatbot 加入共享 JWT 吊销验证。
- E1B-01 已写入成功交易详情查询，以及新奖励 `grant/query/cancel` RPC。操作凭据与账户／订单／Outbox 同事务；同号不同输入拒绝，已取消操作阻止迟到授予。旧无操作元数据路径不查新凭据表。
- DDL 已同时提供 Docker 初始化和旧卷迁移入口，尚未应用到任何运行数据库；没有注册新 XXL handler。
- 实际执行：`mvn -pl big-market-chatbot-service -am -Dmaven.test.skip=true package` 通过；account/chatbot 联合打包通过；`mvn -Dmaven.test.skip=true package` 全部 19 模块通过。前端三个修改脚本 `node --check` 通过。全量编译记录：`/private/tmp/big-market-ai-credit-platform-build-20261003.log`。
- 没有新增或运行测试，没有启动／切换容器，没有宣称 Context、真实扣费退款或新 DDL 运行通过。新奖励门槛目前按可用 P；E2 加入预留后必须计入冻结 P。
- 下一批：E1B-02 奖励预算与领取意图 → E1B-04 一项首抽任务 → 奖励前端。随机签到需要新增快照合同，在该基础上接入；不提前改旧签到业务键。

### 2026-10-03：E1B-02、04a、06a

- 首抽任务采用手动申请＋服务端持久参与事实核实，包含历史抽奖；没有更改旧 draw 消费者或给既有演示流程自动加钱。
- 领取唯一键不含规则版本。用户意图、中央预算预留、用户领取＋派发 Outbox、账户授予、中央预算结算依次接续；所有重试沿用原操作。只有明确账户拒绝才允许新尝试。
- `reward_grant` 消费者与 DLQ 在 message-job；market 自行查询账户凭据确认，不接收客户端声称的成功。新 recovery handler 使用现有执行器组，种子默认暂停，不覆盖重复迁移时的管理员状态。
- 首批学习种子：首抽 30 P、总预算 3000 P；storage／admissions 两开关默认关闭。迁移、注册与开启次序写入 rollout 文档，尚未操作任何运行实例。
- 用户中心新增任务卡，区分未达成、可领、预算等待、派发待确认、到账、拒绝；允许继续确认原操作，短时轮询有次数上限。
- 全部 19 模块再次 `mvn -Dmaven.test.skip=true package` 成功（2026-10-03 03:58:40 +08:00）；新任务脚本和主应用 `node --check` 通过，`git diff --check` 通过。随后补充了并发末份预算的重复预留读与错误提示 CAS，下一次编译会覆盖它。
- 没有新增／执行测试、应用 DDL 或核对运行中的执行器注册；不宣称运行闭环。下一批为 E1B-03 签到快照与真实到账展示。

### 2026-10-03：E1B-03 与 E0a

- 随机模式固定 Asia/Shanghai 日期；首次接受保存 15–25 P 快照、500 P 门槛、规则版本和可选原 SKU，日预算 5000 P。旧 `yyyyMMdd`、`userId_integral_yyyyMMdd`、`userId_sku_yyyyMMdd` 沿用；旧固定模式是默认配置。
- 新 `ICalendarSignSnapshotPort` 在领取用户事务内保存原返利快照和 SKU Outbox。P 只经预算领取消息授予；没有额外旧 P 消息。重复快照会核对原内容，冲突保留意图供核验，不覆盖已有返利。
- 原签到应用通过可选扩展 Port 进入随机合同；旧 HTTP/RPC 没有形成另一条随机发钱路径。旧签到应答改为建单事实，余额读失败为 null；新状态查询以完整交易凭据核实旧积分到账。
- 用户中心显示当日规则、确定金额和到账状态；新增按站点日游标的签到历史。跨日继续只接续已有 UNKNOWN，不补造过去日期的新尝试。
- E0a 只集成核对过的主目录认证源码／配置与独立 DDL。规范用户来自数据库和 JWT，初始化只插缺失账号，不覆盖密码轮换或禁用状态。主目录的其他文档／测试／运行脚本改动没有整包复制。
- 新生成聊天请求号为 14 随机字节的 19 字符 URL-safe 编码，适配 32 字符用户的旧退款号上限；显式传入和历史请求号不改写。
- 签到与历史完成后全部 19 模块打包通过（2026-10-03 04:21:01 +08:00）；E0a 集成后全部 19 模块再次通过（2026-10-03 04:25:55 +08:00）。前端账单／任务／签到历史／主脚本／API 客户端语法通过，迁移脚本 `bash -n` 通过。没有新增或执行测试；账户、DDL、RPC、消息与浏览器实际流程均待核验。
- 后续继续 E1B-05 有限活动奖池预算、E1B-06b 发布管理、E0b 身份与角色，再进入 E2 资产预留／API Key／游戏。

### 2026-10-03：本批构建收尾

- 执行 `mvn clean -Dmaven.test.skip=true package`，全部 19 模块成功（2026-10-03 04:33:37 +08:00）。这是清理编译产物后的完整打包，没有运行／编译测试。
- JavaScript 五个涉及脚本的 `node --check`、两个修改 shell 脚本的 `bash -n` 和 `git diff --check` 均通过；shell 仅做语法解析，没有执行 acceptance 或迁移逻辑。
- 新代码、迁移与文档均未提交。运行状态仍为未核验；新奖励 storage／admissions 关闭，签到模式 legacy，recovery seeds 暂停。

### 2026-10-03：E1B-05／06b 会话中断记录（历史，已接续）

- 开发仍在 `/Users/diaoyuxuan/big-market-ai-credit-platform`、`codex/ai-credit-platform-20261003`；当前聊天的应用工作目录为 AssetMesh，代码操作均显式指定上述工作树。用户希望在应用内该项目下继续会话。
- 本次已新增 `IActivityPrizePoolPort`、`IBudgetAwardFulfillmentPort`、`BudgetCreditAward`、有限兜底节点 `RuleFiniteFallbackLogicTreeNode`、`IMarketActivityPoolService`、活动草稿 DTO，以及 market 的 `pool/ActivityPool`、`ActivityPoolRules`、`ActivityPoolRepository`。抽奖请求增加可选 `requestId`，应答增加 `orderId`／`rewardCredit`，trigger 已透传字段。
- 设计方向：发布时按库存乘奖励上界预留整池预算；使用新活动／策略／奖品编号和有限兜底；第一次中奖冻结整数金额；同请求重试读取原快照；最终授予沿用原抽奖 `orderId` 来源，通过现有奖励领取和账户操作凭据确认。暂停拦截新参与，已接受单继续履约；未确认订单阻止关闭和释放整池余量。
- **当前只是部分代码，尚未编译或运行。此前 19 模块打包通过是上一批的证据，不能证明这些新修改通过。** 尚未新增／应用本批 DDL，尚未接入抽奖编排、新奖品履约、奖励预算结算、HTTP／RPC、巡检任务或前端。
- 继续时先核对新增仓储与现有预算合同的事务和锁顺序，再完成 market 的池编排与原抽奖入口接线；`RewardRepository` 需要接入整池已预留预算的领取与结算，防止再次预留同一金额。`BudgetCreditAward` 的履约 Port 在 market/message-job 尚无实现。
- 还需提供中央奖池／奖品／参与票据 DDL、迁移入口和暂停的巡检种子，补充重复提交、有限兜底耗尽、账户响应丢失与关闭在途池等针对性测试，再做编译与必要验证。资金路径遵循 `.cursor/skills/money-path-change/SKILL.md`。本轮没有操作运行容器、数据库或提交代码。

### 2026-10-03：E1B-05／06b 开发与本地验证完成

- 限时奖池已接入原兑换／抽奖入口。新的独立活动、策略、SKU、奖品编号为 900000000–999999999；不可变草稿独立发布，首次发布必须早于参与窗口。整池按 `库存 × 奖励上界` 一次预留，随机金额首次中奖后保存，单笔领取不再次增加父预算持有额。
- 扣次数前先保存 `(userId, activityId, requestId)` 对应的原 12 字符 `orderId`。重复请求、暂停后接续和恢复均使用原号；中奖记录保存响应丢失时先查原记录。账户授予沿用原抽奖 `orderId` 来源，通过已有操作凭据核验 SUCCESS／REJECTED 后结算上界、实际金额及用户终态；UNKNOWN 保留持有额。
- 有限兜底使用同一库存预留号。仅没有取得库存的 `released + lock_surplus IS NULL` 记录允许切换兜底；已获得或已应用的库存不能复活。修正了原库存释放 Lua 的第二个 key 传参，补充了原奖品库存重放测试；market／message-job Mapper 副本保持一致。
- 仅确定的库存耗尽进入 `FAILING`，先封闭原用户订单并确认配额返还，再释放库存／名额。未确认参与或奖励阻止关闭奖池；关闭只释放剩余池预算。中央锁顺序为奖池 → 参与票据 → 操作预留 → 父预算，用户分片事务与中央事务分别恢复。
- 新增中央 `activity_prize_pool`、`activity_pool_prize`、`activity_pool_ticket`、`activity_pool_audit`，DDL 为 `z-reward-prize-pools.sql` 及对应版本迁移，接入 `apply-stack-migrations.sh`。文件名保证全新初始化在 `z-reward-claims.sql` 之后执行。种子只提供 3000 P 演示预算，不自动发布带日期的活动。
- `send_award` 在 message-job 经 market 原快照接管 `budget_credit` 奖品，再由 `reward_grant` 调 account；不重复追加旧积分奖任务。新增同执行器的 `ActivityPoolReconcileJob`，每批最多 20 单、自动最多 8 次，迁移 seed 默认暂停且保留已有任务状态。HTTP 运营鉴权沿用现有令牌／白名单，审计保存经验证的操作者，不保存凭证；E0b 角色体系仍待实施。
- 用户中心显示窗口、概率、范围、有限名额与到账事实，响应未知／重载保留请求编号。管理页支持保存具体草稿、发布、暂停、恢复及关闭。已接受订单在暂停／窗口结束后仍能按原号确认。SKU 兑换与未用配额沿用旧账本及恢复机制；关闭奖池预算不等同于退款所有未用兑换次数，页面已明确参与期限。
- 真实异常边界：若 `CREATING` 时退出或远程扣次数结果未知，且无法确认原本地订单，当前不再次扣次数、不盲目生成中奖结果。最多 8 次自动探查后保留原记录供人工核验；尚未新增配额查询／取消凭据合同。这类记录继续阻止关闭，不宣称可以自动恢复所有崩溃位置。
- **实际验证：** `mvn -B clean verify -DfailIfNoTests=false` 全部 19 模块成功（2026-10-03 08:12:28 +08:00），Surefire 共 172 项，0 失败／错误／跳过。新增覆盖包括原单重放、中奖保存响应丢失、配额 UNKNOWN、并发个人上限、整池预算不重复持有、账户响应未知后确认、Outbox 事务回滚、拒绝结算、在途阻止关闭、有限兜底和运营鉴权。仓储测试使用三库 H2 MySQL 模式，不能证明真实 MySQL 锁与 DDL 行为。
- 新增 `tests/e2e/activity-pools-ui.spec.js` 3 项 Chromium 测试通过（模拟 API：断网重载复用原号、暂停后确认、草稿后发布），并检查页面截图。静态 Mapper/DDL 门禁 23 项通过，运行安全静态门禁 102 项通过，模块扫描边界通过。修正静态安全脚本的迁移 seed 识别后，另运行 XXL 对齐测试 2 项通过（08:18:29 +08:00）。这些检查不能替代真实执行器注册。
- 收尾检查：9 个改动 JavaScript 的 `node --check`、3 个 shell 脚本的 `bash -n`、`docker compose config --quiet` 与 `git diff --check` 通过；奖池初始化／迁移 DDL 及两份库存 Mapper 逐字节一致。临时前端测试服务已关闭，Compose 只解析配置，没有启动容器。
- **未执行：** Docker 当前无法连接 OrbStack socket；未迁移真实数据库、启动服务或核验 RPC／MQ／DLQ、XXL 注册、全新／复用卷，以及 `acceptance.sh --reuse`、真实 raffle-award/account、chat-refund 与既有完整浏览器验收。新 storage／admissions 仍默认关闭、签到 legacy、恢复任务暂停。没有提交代码。
- 下一批：先完成当前工作树的真实环境验收；开发接续 E0b 身份／角色与 E1B-04b 事件任务，随后进入 E2 资产预留／API Key／游戏。不能把本批本地 PASS 当成 E2–E4 已完成或全栈闭环就绪。

## 7. 2026-10-03：站点对比与 UI 接续方向

用户指定再次对照 Naoya 与 Nonbiri，UI 借鉴 Naoya。Chrome 现场页面、当前代码覆盖与差距记在 [对比记录](./ai-credit-platform-site-comparison.md)。这是方向与待开发拆分，本次对比未修改业务或页面代码。

- **视觉与布局参考 Naoya：** 顶部工具栏、分组侧栏、浅色背景／细边框、统一卡片与表格、明确主操作、状态与空态。延续原生 HTML／JS 与七服务；界面风格不要求更换前端框架。
- **信息架构先迁移已有能力：** 概览、AI 对话、活动与奖励、钱包与流水、使用账单、账户设置。将签到／任务／限时奖池、流水、账单拆成独立可导航页面；抽屉用于单笔详情与轻量编辑。API Key／模型目录随 E2／E3 合同交付，游戏／贡献随各阶段交付。
- **概览与计费展示使用真实数据：** 当前积分、待确认奖励、可参与活动及调用结果分别来自各 Owner。趋势图、全量统计需要明确的服务端汇总合同；不拿最近一页历史推算全部消费。修正当前“每次提问消耗 1 积分”的固定提示，使免费本地回复、实际远程报价与账单保持一致。
- **保留已有失败语义：** 暂停后原单接续、UNKNOWN 待确认、余额读取失败与终态到账在新布局中仍须可见；迁移页面不改变旧请求号、领取操作号或 Outbox 合同。
- **建议 UI 批次：** 先应用壳与导航，再迁移钱包／账单及活动页，随后概览／报价。桌面和窄屏检查导航、表格、详情、空态、待确认与重载接续；真实到账与 Docker 验收仍按前节范围执行。UI 开发可独立推进，不能替代 E0b 或 E2–E4 业务合同。

## 8. 2026-10-03：Naoya 风格工作台与当前报价交付

- 用户工作台采用浅灰背景、白色细边框卡片、蓝色主操作、分组侧栏与顶部工具栏，保持系统字体和原生 HTML／JS。桌面侧栏宽 228 px；窄屏收起为可用键盘操作的导航，320／390 px 页面和圆形抽奖盘已检查。新样式在用户页面内生效，管理页继续使用原业务入口。
- 六个独立工作区已交付：概览、AI 对话、活动与奖励、钱包与流水、使用账单、账户设置。hash 深链接、刷新与后退可恢复当前页；签到、任务、奖池、流水、账单均迁移到对应工作区。当前余额、次数、当日状态和报价来自各自查询；没有以最近一页记录生成全量消费统计或趋势图。
- 新增只读 `GET /api/v1/chatbot/pricing`，使用 ask 的当前配置快照，返回启用状态、local／remote 模式、模型及固定报价。免费本地回复展示 0；缺失远程凭证时沿用实际本地回复模式；付费持久计费关闭或远程地址配置无效时不可用。接口不返回凭证或上游地址，不创建账单、不扣费；可用状态不是上游健康承诺。已接受调用仍使用原账单报价快照。
- 钱包保留积分兑换、最近流水和原请求号；账单改为分页表格、原调用详情与结果查询。余额、报价或账单金额未知时显示明确的待确认状态，不显示假零。历史中奖 `completed` 展示“发放已接管”；到账继续以原账户凭据／领取终态为准，移除了依靠余额差值推断奖品到账的轮询。
- 页面切换、报价更新和余额刷新不会解除正在提交的聊天、签到或兑换按钮保护；在途回答保留在原会话。较旧异步查询不能覆盖较新的账单／流水／活动数据。手机会话选择关闭导航，重命名与账单详情使用原生 dialog；导航、弹窗和抽奖抽屉覆盖 Tab、Escape、焦点返回及窗口尺寸变化。
- 本批仅增加报价读取合同和前端布局／状态呈现，固定七服务、旧 `requestId`／`orderId`／领取操作号／扣费退款来源、DDL、Outbox 与恢复配置保持原合同。代码主要为 `big-market-web/console.css`、`console.js`、`index.html`、`app.js`、`usage-bills.js`，以及 chatbot 报价 DTO／应用／控制器。
- **实际验证：** `mvn -B clean verify -DfailIfNoTests=false` 全部 19 模块成功（2026-10-03 12:01:13 +08:00），Surefire 共 177 项，0 失败／错误／跳过，包含新增 5 项报价合同测试。日志为 `/tmp/big-market-console-maven.log`。改动 JavaScript 的 `node --check` 与 `git diff --check` 通过。
- **浏览器验证：** `E2E_BASE_URL=http://127.0.0.1:15173 npx playwright test tests/e2e/console-ui.spec.js tests/e2e/activity-pools-ui.spec.js --reporter=line` 共 14 项 Chromium 测试通过（工作台 11 项＋奖池 3 项）。覆盖深链接与后退、配置报价／本地免费、未知余额、原账单查询、奖励接管状态、窄屏无横向溢出、焦点／弹窗、在途聊天、过期流水应答、兑换重复提交防护、注销和会话重命名；所有 API 使用模拟响应。日志为 `/tmp/big-market-console-playwright.log`，截图为 `target/console-{overview,wallet,usage,activities,mobile}.png`。Chrome 亦检查桌面概览、账单和手机钱包；账单表格截图复查后修正了旧 flex 样式对 tbody 的干扰。临时静态／模拟预览服务已关闭，浏览器尺寸覆盖已恢复。
- 新增 `tests/preview-console.py` 可提供本地模拟数据预览，页面始终标注“界面预览 · 模拟数据”。它不接真实后台，不提交聊天／奖励／兑换业务，用于视觉复查；不能将其余额、状态或模拟接口 PASS 当作真实到账证据。
- **未执行：** OrbStack Docker socket 仍无法连接，真实数据库迁移、RPC／MQ／DLQ／XXL、全新／复用卷、`acceptance.sh --reuse`、真实抽奖到账／聊天退款，以及已有完整浏览器业务验收仍待执行。本批更新了原真实流程测试的导航和报价断言，但没有运行这些需后台的测试。新 storage／admissions 仍默认关闭、签到 legacy、恢复任务暂停；没有提交代码。
- 后续优先完成真实环境验收，再接续 E0b 注册／角色／账号状态与活跃 Token 政策、E1B-04b 事件任务；E2 资产预留／API Key／游戏和 E3–E4 仍按路线图依赖实施。此处交付的是现有能力的工作台迁移，不提高这些未实现业务的完成状态。

## 9. 2026-10-03：E0b 身份、角色与会话政策交付

- **身份与注册：** `auth_user` 新增唯一 `login_name`、`token_version`、`roles_initialized`；已有登录名由原 `user_id` 回填，原用户 ID、余额归属、签到日键、首抽资格和业务来源不重建。注册生成 32 字符不可变用户 ID，只授予 USER，不接受客户端指定身份／角色，不发注册奖励。注册默认关闭；登录名为 3–32 字符，密码为 8–128 字符，哈希沿用 Argon2id。原演示账号登录兼容保留。
- **权限与生命周期：** auth 拥有 `auth_user_role`、`auth_identity_lock`。ADMIN 可按规范用户 ID 查询／修改状态和角色；修改带 `expectedVersion`，冲突要求重新查询。状态／角色有变化才递增版本，旧 Token 立即不再通过后续校验；禁用后恢复仍需重新登录。操作事务内重新核实操作者版本／ADMIN，中央锁防止并发操作移除最后一个启用管理员。角色初始化只处理未初始化账号，重启及重复迁移不恢复已撤销权限、密码或状态。
- **跨服务校验：** market、chatbot 和 admin 使用共享 JWT／吊销校验与 auth 内部会话查询，角色以持久当前值为准；不缓存成功会话，auth 查询失败时拒绝认证。内部端点使用既有内部服务凭证，不返回密码哈希。ERP JWT 要求 ADMIN／OPERATOR，平台配置及账号权限管理要求 ADMIN；原静态运营令牌仍有独立的 `admin-token` 身份，用户名白名单不再赋予 JWT 权限。secure 配置强制会话校验。
- **页面：** 注册／登录页延续 Naoya 风格；账户设置显示登录名、不可变用户 ID、当前角色与状态，管理员可查询单个账户、修改角色和停用／恢复。权限提交期间禁止重复提交／刷新覆盖，版本冲突必须重新查询；修改自己的权限或收到业务接口 401／0009 时，清除本地会话并明确要求重新登录。桌面与 320 px 窄屏已复查。
- **补偿与资格边界：** 付费调用过程中账号被停用后，失败退款仍保存接受时的原用户 ID／请求号，由原退款恢复流程接续；不会因重新解析失效 Token 丢弃退款意图。首抽资格读取已显式按用户分片路由并恢复外层路由，DAO 注解不代替实际路由。原扣费／退款／领取／Outbox 业务键保留。
- **迁移与启用：** 新增 `z-identity-users.sql` 与同内容 `V20261003__auth_identity.sql`，接入 `apply-stack-migrations.sh`，执行顺序紧随 `z-auth-user.sql`。auth 首次启动前配置 `AUTH_SEED_ADMIN_USER_IDS`（兼容 `ADMIN_USER_IDS` 默认 admin）；未初始化的旧账号只初始化一次。新增会话政策后，旧的无版本 Token 需要重新登录。具体配置与切换步骤见 [迁移与启用](./ai-credit-platform-rollout.md)。尚未应用到真实数据库。
- **后端验证：** `mvn -B clean verify -DfailIfNoTests=false` 全部 19 模块成功（2026-10-03 12:37:28 +08:00），Surefire 共 **205 项，0 失败／错误／跳过**。新增覆盖注册越权输入、默认关闭／校验、真实 JWT 失效与重登录、角色撤销、乐观版本、重启保留权限、操作者过期、并发最后管理员保护、内部端点凭证、远程查询失败拒绝、chat／账单认证、停用后的退款意图和首抽路由。日志 `/tmp/big-market-e0b-clean-verify.log`；Auth 使用真实 JWT／密码编码器、MockMvc 和 H2，不能证明真实 MySQL 锁与跨服务网络行为。
- **浏览器验证：** `E2E_BASE_URL=http://127.0.0.1:15173 npx playwright test tests/e2e/identity-ui.spec.js tests/e2e/console-ui.spec.js tests/e2e/activity-pools-ui.spec.js --reporter=line` 共 **23 项 Chromium 测试通过**（身份 9＋工作台 11＋奖池 3），全部 API 为模拟响应。覆盖注册提交合同、服务端拒绝、规范身份、版本冲突、原会话失效、自身权限修改、在途保存跨页面不重复提交及窄屏。截图为 `target/identity-{registration,settings,admin,mobile,admin-mobile}.png`，日志 `/tmp/big-market-e0b-playwright-final.log`。截图只证明界面。
- **收尾检查：** 前端全部 15 个 JavaScript 的 `node --check`、3 个 shell 脚本的 `bash -n`、`git diff --check` 和 Compose 配置解析通过；secure 覆盖层用本次配置核验的占位凭证解析，确认外部输入 false 时四个身份服务仍强制会话校验。身份初始化／迁移 SQL 逐字节一致，旧 auth_user 迁移继续 SOURCE 原初始化 SQL。Mapper／DDL 静态门禁 23 项、运行安全静态门禁 102 项通过；这些静态检查不是运行验收。管理员表单截图改为直接捕获完整卡片后，另跑对应 2 项界面测试通过并检查桌面／手机表单。
- **真实环境尝试与限制：** OrbStack Docker 已恢复连接。执行 `./scripts/acceptance.sh --reuse --start-stack`，在基础镜像拉取阶段收到 `https://registry-1.docker.io/v2/` EOF；随后独立基础环境启动重试仍失败。记录 `/tmp/big-market-e0b-baseline-acceptance.log`、`/tmp/big-market-e0b-infra-retry.log`。因此未执行真实 DDL、应用启动、RPC／MQ／DLQ、XXL 注册、真实 raffle-award/account／chat-refund 与完整浏览器业务验收；fresh／secure 运行同样未通过。新奖励／奖池开关仍默认关闭、签到 legacy、恢复 seeds 暂停；没有提交代码。
- **接续批次：** E1B-04b 已在第 10 节完成本地开发验证；之后进入 E2A 资产预留／API Key，真实环境验收在镜像源恢复后继续。

## 10. E1B-04b：事件驱动首抽进度

- **实现范围：** 首个类型明确的 `first_draw@1` 匹配器，承认可验证的历史抽奖，global／lifetime，目标为一次。没有任意脚本、可配置多任务或尚未存在的模型／游戏事件；后续类型需要对应 Owner 完成证据与规则合同。首抽奖励版本与资格版本分开，奖励规则更新不重置终身资格。
- **事务生产：** 原 `AwardDispatchSupport` 保存中奖记录、`send_award` Outbox 和已用订单时，经 `ITaskProgressOutboxPort` 同用户事务追加 `RAFFLE_DRAW_COMPLETED` 的 `task_progress` Outbox。事件没有金额／客户端计数。时间直接读回该事务已保存的 `award_time`，避免 DATETIME 秒精度及 SQL mode 导致事件与持久事实相差一秒。原发奖／扣费／退款键与提交后发奖路径保留，任务事件由原 SendMessageTaskJob 有界派发。
- **接收与防重：** 只有 message-job 声明专用 durable 队列与消费者，经 `IMarketTaskProgressService` 调 market。market 在开始事务前显式用户路由，核实中奖／已用订单的规范用户、原订单、活动、策略与时间；事件编号、用户／类型／订单唯一键和内容摘要同时保护重投／换信封号。事件收据与 1／1 达成进度同事务提交，后续抽奖不会累加或重置。消费者只确认匹配的 APPLIED／DUPLICATE 凭据，RPC 响应丢失或错误不视为成功。
- **历史与领取边界：** 首抽查询可从原事实补齐无事件／MQ 延迟的进度，迟到消息仍按同一来源去重；这不创建领取单、预留预算或授予积分。用户必须手动申请，继续使用既有预算／账户操作合同和原领取／尝试编号。前端展示服务端 0／1、1／1 与独立领取状态，未知进度不伪造为零，“已达成”与“派发待确认／已到账”分开。
- **故障恢复：** 新增 `task_progress.dlq`，用稳定用户／事件类型／订单摘要生成有界业务标识，接入原 DLQ 持久化与审核重放；没有自动批准或自动重放。没有新增 XXL handler／seed，既有 `SendMessageTaskJob_DB1/DB2` 的真实注册仍需运行核验。消费失败仅保留待确认事件，不自动申请奖励。
- **DDL 与启用：** 两用户库新增 `user_task_event`／`user_reward_task_progress`；`z-task-progress.sql` 与 `V20261003__task_progress.sql` 内容一致，已接入旧卷迁移及表／来源索引校验，尚未应用到真实 MySQL。`REWARD_TASK_STORAGE_ENABLED`／`REWARD_TASK_EVENTS_ENABLED` 均默认 false，配置校验要求先启 storage。部署、声明／派发核验后才开 producer；暂停生产保留在途事件所需 storage。详见 [启用第 8 节](./ai-credit-platform-rollout.md#8-首抽事件进度启用)。
- **后端验证：** `mvn -B clean verify -DfailIfNoTests=false` 在 2026-10-03 13:27:38 +08:00 全部 **19 模块成功**，Surefire **224 项，0 失败／错误／跳过**。本批新增 19 项，覆盖真实本地事务的两个 Outbox 与已用订单一起提交／回滚、时间舍入后从生产到接收、重复／并发换号、来源／活动／时间／版本篡改、历史与迟到消息、响应丢失、storage 拒绝确认、稳定 DLQ 来源，以及进度不自动建单／持有预算和已领取资格不重置。任务仓储使用三物理 H2 库、实际 hash 路由和适配后的 Docker DDL；消费／领取依赖使用模拟 RPC／Owner，不能证明真实 MySQL 锁或跨服务故障。日志 `/tmp/big-market-task-progress-clean-verify.log`；定向 22 项亦通过，日志 `/tmp/big-market-task-progress-tests-final.log`。
- **浏览器验证：** `E2E_BASE_URL=http://127.0.0.1:15173 npx playwright test tests/e2e/identity-ui.spec.js tests/e2e/console-ui.spec.js tests/e2e/activity-pools-ui.spec.js tests/e2e/task-progress-ui.spec.js --reporter=line` 共 **26 项 Chromium 通过**（身份 9＋工作台 11＋奖池 3＋任务 3），全部 API 为模拟响应。新增覆盖进度刷新不自动领取、在途提交切换页面不重复、原操作派发待确认与 320 px 窄屏／未知进度。截图 `target/task-progress-{desktop,mobile}.png` 已检查，仅证明界面；日志 `/tmp/big-market-task-progress-playwright.log`。
- **收尾与真实限制：** 15 个前端 JS 语法、3 个 shell 语法、迁移文件一致性、`git diff --check`、默认／secure Compose 解析通过；secure 使用配置检查占位值，身份校验仍强制开启、任务开关默认关闭。Mapper／DDL 静态门禁 23 项与运行安全静态门禁 102 项通过。本批再次执行基础环境 Compose 启动，在 mysql／elasticsearch 镜像拉取收到 Docker Hub EOF（`/tmp/big-market-task-progress-infra.log`），未进入真实迁移、启动、RPC／MQ／DLQ／XXL 或全栈业务验收。学习冻结基线保持原证据，不能将本次离线检查写成真实闭环；未提交代码。
- **下一批 E2A-01：** 在 account 增加 P 预留与同用户事务操作凭据，明确 READY／激活／终态结算／释放和原支付数量；冻结／释放不生成假消费，旧扣费只花可用 P，奖励门槛包含预留 P。先完成账户合同及未知结果／迟到命令保护，再接 API Key 范围与窗口联合预留；继续保留原聊天扣费／退款来源及业务键。


## 11. 2026-10-03：全局代理恢复与真实环境验收

- **网络恢复：** 用户启用全局代理后，Docker Hub Registry 能返回正常鉴权响应，`docker pull redis:7.4.9` 成功，六项基础设施镜像与应用镜像构建／启动成功。没有修改系统代理或 Docker 镜像源配置。
- **MySQL 初始化修复：** 原 `localhost` 健康检查连到 entrypoint 的临时 Unix socket，初始化未完成就启动了迁移，出现重试列重复。改用 `127.0.0.1` TCP；重试列过程只补已存在的表，全新聊天会话由后续完整 DDL 创建。初始化曾中断的现有卷保留，通过旧卷迁移接续。
- **发奖 Outbox 恢复：** 消息服务的启动校验准确拦下八张缺失的 `credit_award_task` 分片。完整迁移入口增加原建表 SQL，检查两库各四表及原 `(user_id, award_order_id)` 唯一键；重复迁移保留已有发奖记录，继续启用启动校验。
- **账单 MySQL 兼容：** 实际聊天请求发现 1267 混合排序规则错误。新账单请求的 Unicode 排序规则与旧会话默认 0900 不同，关联查询显式采用账单请求比较口径。旧扣费／退款表、记录与来源键不转换，用户身份仍精确比较。
- **前端运行修复：** 网关重建后 Nginx 缓存旧 IP，页面登录返回 502。使用 Docker DNS 与动态 upstream，API／Actuator 代理保留原 URI／参数；网页启动脚本识别已有 Docker 页面。奖池关闭时明确显示未启用，签到验收区分申请记录与到账；刷新后早开手机抽奖面板的初始化竞争已稳定复现并修复，真实导航仍关闭面板。
- **回归证据：** `python3 tests/test-mysql-initialization.py` 在 MySQL 8.4.5 通过完整 Docker SQL／TCP 就绪、两种排序规则的真实账单关联／用户隔离／请求防重、缺失 Outbox 恢复及重复迁移保留记录；`python3 tests/test-web-gateway-recreation.py` 在隔离 Docker 网络验证换 IP 后前端无需重启即可恢复两个代理入口。两项均先捕获失败再验证修复，只使用临时容器／tmpfs。移动面板定向 Playwright 在延迟初始请求下先失败、修复后通过。日志为 `/tmp/big-market-mysql-bill-join-green.log`、`/tmp/big-market-web-dns-green.log`、`/tmp/big-market-mobile-startup-green.log`。
- **付费退款门禁补强：** 追加账单核查发现旧退款脚本在 `costPerAsk=0` 时也能通过余额不变检查。新增原账单扣／退凭据断言先捕获该假通过，再显式设远程报价 1 P 并等待配置传播；测试后恢复原 provider／key／报价。定向真实验收确认 `chargedCredit=1`、`refundedCredit=1`、`netCredit=0`，以及定时补偿退款；日志 `/tmp/big-market-paid-refund-red.log`、`/tmp/big-market-paid-refund-green.log`。真实网页代理下亦核对账单列表／详情／原请求查询与这些凭据一致。
- **全量构建：** `mvn -B clean verify -DfailIfNoTests=false` 于 2026-10-03 14:19:01 +08:00 成功，19 模块、65 suites、224 项，0 失败／错误／跳过；包含 Context。日志 `/tmp/big-market-global-proxy-clean-verify.log`。Mapper／DDL 23 项、运行安全 102 项及 Compose／脚本语法核验通过。
- **真实验收进展：** 当前未提交工作树（基于 `e983d47`）已完成迁移、七服务健康、HTTP 契约、Smoke 20／20、Nacos 动态配置与 XXL 执行器注册；真实抽奖兑换扣 5 P、发奖 Outbox 派发及账户入账 5 P 成功，聊天提供商失败的立即退款与定时补偿退款均成功。`reward_grant`／`task_progress` 及各自 DLQ 均为 durable、各有一个消费者、核对时无积压；三个新增恢复 handler 和原 SendMessageTaskJob DB1／DB2 已在消息服务注册。新增恢复任务的受控触发尚未执行。
- **最终完整验收通过：** 修复与付费退款门禁补强后执行 `./scripts/acceptance.sh --reuse --skip-build`，全部门禁 PASS；46 项浏览器用例（27 项模拟 API＋19 项真实默认环境）连续两轮通过（约 1.2／1.1 分钟）。Maven 由上面的独立 clean verify 完成，脚本只跳过重复构建；当前镜像包含全部修复。日志 `/tmp/big-market-global-proxy-acceptance-final-check.log`，汇总 `target/acceptance-artifacts/latest-summary.txt`。这份证据对应未提交工作树，不能把元数据中的基准 SHA 当作已提交部署版本。
- **验证边界与接续：** 没有销毁现有卷，没有提交代码。临时数据库全新 SQL 回归不等于整个 fresh 栈；完整 secure 运行和新奖励／随机签到／限时奖池／任务 producer 启用后的并发、未知结果、重启与 DLQ 重放仍待验证。相关开关默认关闭、签到 legacy、三个恢复 seed 暂停。补齐这些启用场景后，继续 E2A-01 用户 P 预留合同及 API Key 依赖工作；E2–E4 尚未交付。


## 12. 2026-10-03：fresh／secure 与新奖励启用验收

证据对应当前未提交工作树（基于 `e983d47`），不把基准 SHA 当作本次代码的已提交部署版本。七个运行 JAR 的 SHA-256 已逐个与最终 clean verify 产物核对，记录 `target/fresh-secure-artifacts/deployed-jars.json`。

- **隔离与 fresh 来源：** `scripts/isolated-acceptance.py` 保留并暂停原 14 个容器，用独立 Compose 项目、网络和此前不存在的六个数据卷初始化 MySQL／Redis／RabbitMQ／Elasticsearch／Prometheus／Grafana；MySQL 完整 init SQL 及 TCP 就绪已确认。Nacos／XXL 使用该全新 MySQL。私有随机凭证和 Compose 文件保存在忽略目录 `data/isolated-acceptance/`（目录 700、文件 600），Maven clean 不删除恢复状态。空卷来源与创建时间见 `fresh-provenance.json`，原基础环境挂载见 `original-storage.json`。
- **启用顺序：** 先以全部扩展开关关闭完成隔离 fresh＋secure 验收，再只在隔离环境启用六个奖励／任务／奖池 storage 与 admissions／producer 开关、random 签到、当天 cutover 和注册；执行器恢复 seed 保持暂停，只受控触发实际 handler。最终完整验收在全部开关开启、最终镜像部署后通过。
- **镜像网络接续：** 监控镜像仍遇到 Docker Hub EOF，使用 Google 的 [Docker Hub 缓存](https://docs.cloud.google.com/artifact-registry/docs/pull-cached-dockerhub-images) 拉取并按上游固定版本标记。Prometheus 2.47.2 digest 为 `sha256:3002935850ea69a59816825d4cb718fafcdb9b124e4e6153ebc6894627525f7f`，Grafana 10.2.0 为 `sha256:1ee0c54286b8ca09a3dd1419ff8653e7780a148a006ac088544203bb0affe550`；没有修改全局代理或 Docker daemon 镜像源配置。

### 12.1 运行发现与修复

1. secure gateway 凭证改为明确要求 `GATEWAY_APP_TOKEN`，由隔离 runner 生成，不再回退开发值。
2. ARM XXL 2.5.0 镜像忽略原大写 token 变量；Compose 增加 `SPRING_APPLICATION_JSON` 中的 `xxl.job.accessToken`，实际安全凭证注册和受控回调通过。
3. Spring AMQP 每次发送使用独立 `CorrelationData`，业务 `messageId` 保持原值；task Outbox 重投传入保存的原 messageId。实际异常与四项 ACK／NACK／重复业务号／无原 ID 测试先失败后通过。
4. 缺失 Redis 计数器被 RAtomicLong 读成 0，新奖池 SKU 因此被误判售罄；先辨别键是否存在，再用原数据库余量和原子 SET NX 初始化。已有消耗余量及真实零库存不被重新补满；两项回归及真实三次兑换、重复兑换／库存投影通过。
5. 有限奖池保存的 `AWARD` grant 映射至原 `AWARD_CREDIT` 账本交易名，保留原 operation 指纹与来源，重复与冲突测试通过；实际奖池只走一笔奖励账户流水，不追加旧发奖 Outbox。
6. 32 字符注册用户＋9 位 SKU＋长 requestId 的原拼接号超出额度订单 64 字符列。已有合法短号逐字保留；超长新号按长度分隔的完整用户／SKU／请求做 SHA-256，形成 64 字符 `sku_…` 来源，所有续作复用它。没有重写旧 pending 记录；两项回归和真实并发重复购买通过。
7. 奖池毫秒开场时间被旧秒精度活动表向后舍入，刚开场的额度请求被拒绝。旧日期起点向下、终点向上取秒以包住精确窗口；奖池仍按原毫秒窗口严格准入。固定 .779／.221 边界先失败后通过，真实 MySQL 校验窗口包含关系并完成开场购买。

### 12.2 实际执行结果

| 验证 | 本次结果与证据 |
| --- | --- |
| 全量 Java | `mvn -B clean verify -DfailIfNoTests=false`，2026-10-03 16:54:49 +08:00 完成；19 模块、69 套件、235 项，0 失败／错误／跳过。`maven-summary.json`；日志 `/tmp/big-market-enabled-rewards-clean-verify-final.log` |
| 静态／监控配置 | Mapper／DDL 23 项、runtime safety 102 项通过；实际 Prometheus 镜像的 promtool 配置和 8 条规则通过。静态结果不替代以下运行检查 |
| 奖励／任务基本流程 | `--case core`：31 条断言，34.3 秒。四个 durable 队列各一个消费者；三个恢复与原两个派发 handler 实际手动回调 200；切换日原 legacy 签到保留；并发签到一份 15–25 P 快照，首抽实际 Owner 事实与进度、独立手动领取一笔 30 P；重复／换信封防重、坏事实 DLQ 审计、原有效事实受控重放；`rewards-core.json` |
| 跨库故障恢复 | `--case recovery`：75 条断言，337.4 秒。领取意图、中央预算 HELD、Outbox 提交、账户 SUCCESS 后中央锁阻塞、预算 USED 后用户终态锁阻塞，五个位置实际退出市场进程并按原号接续；确认唯一账户入账与预算。最后 30 P 两人并发争用不超发，八次自动接续耗尽不换号，补充受控容量后原单手动接续；`rewards-recovery.json` |
| 有限奖池 | `--case pool`：27 条断言，65.1 秒。真实运营创建／重复发布一次持有 27 P、窗口前拒绝、长号三次购买与重复防重；同号并发单号、不同号并发只余一个个人／日名额；暂停后市场重启保留原奖品并到账，重复 grant 不重复入账；实际库存 job 与执行器重启后 SKU 0／奖品 1，终态关闭仅释放未用上界，两笔历史到账；`rewards-pool.json` |
| 签到拒绝／迟到／暂停 | `--case sign_retry`：20 条断言，137.7 秒。用真实鉴权 account grant 建立 500 P 测试持有量，消费者确定拒绝并释放该次预留；真实扣 1 P 后新尝试沿用日键与金额，旧 RPC grant 保持 REJECTED，迟到旧 MQ 不能覆盖或重复发钱；关闭 admissions 保留原申请履约；最后 25 P 并发不超预算，恢复受控容量后原号到账；`rewards-sign_retry.json` |
| 身份与账单 | `--case identity`：19 条断言，22.2 秒。真实注册只授予 USER；禁用旧 Token 在 market／chatbot／admin 拒绝、恢复不复活旧 Token、撤销 OPERATOR、重启保留角色与版本；真实 MySQL 并发不能撤销最后 ADMIN；32 字符用户实际扣 1／退 1／净 0。用真实注册编码的哈希作隔离密码轮换夹具，重启不覆盖存储密码或禁用状态，测试后恢复管理员密码；并非声称新增密码轮换 HTTP API。`rewards-identity.json` |
| secure 运行 | `tests/test-secure-runtime.py`：27 条断言。七服务 secure 与内部 RPC 强制；默认登录凭证拒绝；auth 内部伪造凭证拒绝；真实外部 Dubbo 客户端分别测试 account／market 缺失、伪造与正确 token；三项恢复 seed 仍暂停；Prometheus 七个 target 全部 up，Grafana 全新数据健康、随机管理员可用且默认密码拒绝。`secure-runtime.json` |
| 完整 fresh＋secure | `python3 scripts/isolated-acceptance.py acceptance`：187 秒全部门禁 PASS，包括迁移、七服务／HTTP／Smoke 20/20、Nacos、XXL、真实抽奖到账与实际付费退款、安全检查；47 项 Playwright 连续两轮通过（27 项模拟 API＋20 项真实环境）。新增真实注册→随机签到→首抽手动领取→原操作重载→390 px 手机验证，截图已检查。`fresh-secure-summary.txt`；日志 `/tmp/big-market-fresh-secure-acceptance-final.log` |
| 原默认环境 | `./scripts/acceptance.sh --reuse --skip-build`：149 秒全部门禁 PASS，46 项 Playwright 连续两轮通过（27 模拟 API＋19 真实默认环境）。14 个原容器运行，六个基础服务原挂载未变；七 JAR 同最终 clean 产物。`original-default-summary.txt`／`original-restored.json`；日志 `/tmp/big-market-original-default-acceptance-final.log` |

上述五组奖励／身份共 172 条真实运行断言，安全另有 27 条。完整脚本仅跳过已独立完成的同一批 Maven 构建，没有跳过消息、资金、浏览器或第二轮验证。最终 fresh 证据来自 runner 起始的专属空卷，后续脚本以 reuse 核验其上运行状态，并非销毁原环境的数据卷。新增浏览器用例曾因点击未打开抽屉中的按钮超时，改为真实导航到活动页后已定向通过，再执行完整两轮。

### 12.3 复现与收尾

先完成 clean verify 并构建当前应用镜像，再执行：

```bash
python3 scripts/isolated-acceptance.py start
python3 scripts/isolated-acceptance.py acceptance
python3 scripts/isolated-acceptance.py enable-rewards
python3 tests/test-rewards-runtime.py --case all
python3 tests/test-secure-runtime.py
python3 scripts/isolated-acceptance.py acceptance
python3 scripts/isolated-acceptance.py restore
python3 scripts/isolated-acceptance.py cleanup
```

runner 暂停并恢复原栈，使用专属数据卷；8080–8086／5173 等端口同一时刻由一套栈占用。失败保留私有运行状态，修复后 `resume` 或按原 case 接续；退出测试后执行 restore，只有确认已恢复原栈才能 cleanup。生产部署、生产数据迁移与正常环境扩展开关不由该测试自动启用。

**最终收尾：** 原 14 个容器和六个基础服务数据挂载已恢复并核对，已部署同一批验证通过的镜像；六个扩展开关 false、签到 legacy、注册 false、三个新恢复 seed 暂停。隔离项目、网络与六个专属卷已删除，公开验收证据保留；没有删除原卷，没有提交代码。

**尚未核验／未交付边界：** 不宣称覆盖真实跨午夜的迟到确认、统一 UTC 迁移、运行环境中的既有 P／SKU 快照冲突或全部 award-save 响应丢失位置；这些仍以对应本地合同测试和后续故障注入区分。坏事实 DLQ 行仍待人工审核，本次只重放已经与 Owner 核对的原有效消息，没有自动批准或重放坏行。CREATING 且配额结果不可确认仍保留原记录阻止关闭，尚无配额 query/cancel 凭据合同；有限奖池运营浏览器全流程未单独跑，运营 HTTP 与模拟 UI 已分别核验。真实付费供应商成功及供应商结果 UNKNOWN 尚未用有效外部凭证验证。E2–E4、生产 HA／容量／安全尚未交付。本次不提交代码。


<a id="13-2026-10-03e2e4-合并与最终验收"></a>

## 13. 2026-10-03：E2–E4 合并与当时验收（历史）

本节保留 2026-10-03 归并及暂停时的历史记录；2026-10-04 当前结论以第 15 节、本轮覆盖记录和整合记录为准。第 6–12 节保留各阶段当时的结果；历史“E2–E4 未交付”不再描述当前源码。用户已授权与「审阅并实施平台计划」协调，主线代码逐文件合并到 `codex/ai-credit-platform-20261003`，保留本树的资金、库存、MQ、JWT、DNS、Clock seam 与故障验收修复；双方均未提交代码。原交接清单只证明文件来源。

### 13.1 合并范围

- T01–T05：WebClient 与类型明确的供应商 Adapter、Spring Security 当前身份、TypeScript／Vite 静态多页面、Redis 共享准入、三业务库单一 Flyway runner。隔离验收库迁移到 V18，V1–V17 未改校验和；runner 不增加常驻服务。
- E2：P／G／Key 窗口及模型权益的同用户联合预留、原操作激活／结算／取消、一次原文 Key、网页与 API 共享调用、服务端连连看及独立入场／成绩／首次任务结算。
- E3：六位金额、模型及价格快照、受控与真实 DeepSeek Adapter、用量／上游成本、可续读 SSE、独立成果及复用审核、信誉和有限奖励、加密授权资源及真实用量回馈合同。
- E4／G：资源商品及权益批次、支持申请／成果续期、三步有界工具、活动价名额、注册归因、活动码、独立贡献采纳后的邀请奖励、主题案例及透明报告。T06 Spring AI、T07 Vue、T08 Java 25 仍是独立候选，不属于本批必需交付。
- 用户入口 `/platform.html`，运营入口 `/platform-admin.html`；用户身份确认后安装并启用社区交互，模型读取不阻塞游戏和成果表单。旧工作台、账单、导航、手机焦点与原请求恢复保持原合同。源码仍输出静态 HTML／JS。

### 13.2 本批真实运行发现及修复

1. Vite 共享 CSS 抽取改变旧页面覆盖顺序，手机导航隐藏和焦点检查失败。保留各页面原声明顺序，原静态资产仍有缓存版本；不削弱窄屏／可访问性断言。
2. chatbot 开启目录后同时存在目录与分片数据源，MyBatis 自动配置没有主数据源；market 同时存在两个 SqlSessionFactory。明确分片 MySQL 为 Primary，分别以启用目录和实际 Mapper 资源的 Context 回归验证。
3. 两个线程池使旧单参数关闭钩子注入歧义。关闭钩子接收全部线程池，在同一有界等待期限内关闭，保留中断行为；实际双池 Context 通过。
4. MySQL JSON 规范化使人工 AI／工具原事实重试被误判冲突。比较解析后的类型结果，保留原回答、用量及证据约束；实际重复核验只结算一次。人工调用接口统一返回账单视图。
5. 支持续期重复原成果触发 UNIQUE 后返回 500；同用户锁内先核对已有续期和成果使用凭据，返回明确拒绝，唯一键继续保留。
6. 目录只允许 Adapter 真正实现的五个受控模型；不再接受任意 `controlled-*` 作为可用能力。受控模拟没有真实供应商成本和激活资格。
7. 活动码并发在 REPEATABLE READ 的旧快照中看不到刚提交的领取；改为锁定当前读取，原资格和领取保持唯一。
8. MySQL `INSERT IGNORE` 的共享锁升级在并发账户操作中造成死锁。钱包／G／权益、游戏 Owner 与工具 Owner 采用不改业务值的排他 upsert，保留用户锁顺序。运行回归要求八笔同用户预留全部有 READY 凭据、Key 日上限只消费一笔。
9. 明确未接受的新业务码被统一映射为 500，显式限流 ResponseEntity 也被覆盖。四类 NOT_ACCEPTED 映射 400；显式 429／503 与 Retry-After 保留；工具准入拒绝由 HTTP 层处理，浏览器不保留未被接受的假在途编号。
10. 本机 Java 从 macOS SOCKS 配置继承的 CIDR 私网排除未生效。只对隔离 Java RPC／Redis 探针关闭 SOCKS，直连 Docker 私网；系统和外部 HTTPS 代理不变。
11. 健康汇总函数曾把中间服务失败覆盖为成功；改为汇总全部七个返回值。后续每批均核对七服务 UP、实际业务凭据和运行 JAR 哈希。
12. XXL HTTP 就绪早于执行器地址刷新，Dubbo 重连也有两种未发送 RPC 的暂态。故障验收先核对非空注册地址，同时识别派发失败；只在明确调用前失败时等待重试，实际业务失败仍中止。新浏览器准入回归等待本次提交结束及本地状态清理，不读取上次请求残留提示。
13. 协作树追加的十项 Review 修复已经第九批增量合并：供应商物理身份归一、工具大结果先持久化、DeepSeek 可选响应字段、运营应用服务拆分、资源／贡献者累计及单日限额、游戏实际开局日、同 cohort 成本口径、权益实际到账时间、原调用接受／拒绝门闩、Key 明确拒绝后重建。详细合同及迁移见 [Review 修复交接](./ai-credit-platform-review-fixes.md)。合并保留本树 Clock 与原凭据防重，门闩／回馈政策锁采用排他 upsert；AI_REQUEST_NOT_FOUND 映射 HTTP 404。
14. 补充九项有意义的本地回归：调用门闩两项、实际发放时间一项、DeepSeek 响应协议两项、供应商物理身份两项、跨午夜实际开局两项。游戏服务加入默认行为不变的 Clock 注入，以真实事务核对次日名额不足时释放原预留。

### 13.3 最终验证进度

用户准备合并另一工作树，当前后续验收已暂停。最近 V18 平台运行在资源组失败后退出，暂停时没有继续运行的验收进程。下列证据只覆盖当时已合并的版本，不能证明下一批合并结果通过。

- `mvn clean verify`：2026-10-03 23:23:01 +08:00，20 模块、84 suites、316 项，零失败／错误／跳过。证据 `target/fresh-secure-artifacts/final-maven-tests.json`；日志 `/tmp/big-market-e2e4-v18-clean-verify.log`。
- V18 的 TypeScript 类型检查与 Vite 生产构建通过，七个隔离服务实际 `/app.jar` SHA-256 均与该次 clean 构建一致。此前三条真实浏览器流程通过发生在 V18 之前；V18 完整浏览器复验尚未完成，不能沿用旧结果。
- V18 完整真实 MySQL 初始化、混合排序规则、旧发奖 Outbox 与复用迁移回归三项通过，临时数据库已清理。日志 `/tmp/big-market-e2e4-v18-init-regression.log`。
- V18 平台运行完整通过 7／14 组、163 项实际运行断言：assets 21、invocations 47、keys 22、admission 12、request_gate 11、game 24、contributions 26。资源组仅完成用户准备步骤，新提交被“旧物理资源身份须先沿原目录归一”拒绝；本轮旧测试目录尚未完成带审计的原身份归一，不能绕过保护规则或另建物理 ID 扩充预算。resources、support、offers、tools、large_tools、growth、provider 的完整结果仍待验证。日志 `/tmp/big-market-e2e4-v18-runtime-all.log` 与对应分组 JSON。
- V18 之后的奖励全套、安全专项、启用态完整验收与默认态完整验收均未完成；本次资源组失败后这些后续阶段没有启动。当前 Playwright 清单为默认 64 项、奖励＋平台启用 68 项，各自仍须对最终合并版本连续跑两轮。
- 隔离项目 `bm-verify-20261003185421` 使用六个新卷与专属网络，此前 fresh＋secure 基线已完成；`runtime.json` 的 `acceptance_passed=true` 记录该较早基线，不代表 V18 最终验收。新增恢复任务 seed 保持暂停，部分运行回归已实际受控触发。
- 原 14 个容器已恢复并核对全部七服务 UP；容器 ID 和全部原挂载与运行前证据相同。恢复原容器没有部署 V18 新镜像，也没有对原业务库执行 V18 迁移。隔离容器全部停止，其六个测试卷保留，未清理任何原环境卷。
- 暂停记录为 `data/integration/e2e4-20261003/pause-20261003.json`；本批日志与分组证据另存 `data/integration/e2e4-20261003/pause-evidence/`，避免下一次 clean 覆盖。代码未提交。

### 13.4 外部证据边界

供应商余额查询使用有效凭证得到 `is_available=false`；有界真实 DeepSeek 请求返回 HTTP 402。已经核对原用户预留释放、零收费、唯一上游尝试和容量／成本预算释放；不能将此写为成功付费推理。真实成功、真实贡献资源用量回馈的正向到账，以及依赖真实成功的首用／成熟 cohort 仍需可用供应商余额和相应真实事实。受控模拟、运营审核或注册本身不代替这些事实。没有自动充值，没有虚构有效用量／激活／成本，没有生产 HA、容量或发布证明。

### 13.5 当时拟定的合并后接续事项（历史）

以下是 2026-10-03 暂停时的接续计划，执行结果及调整见第 14 节；本次不升级普通业务库，也不清理隔离卷。T06 Spring AI、T07 Vue、T08 Java 25 仍是独立候选，不计入本批未完成主线。

1. 先合并新增工作树差异，保留当前未提交修复及原 Clock、资金幂等和运行验收合同。V1–V18 已在隔离库使用；新增结构继续追加 V19+，不改旧迁移校验和。
2. 对最终合并源重新执行 clean verify、类型检查、前端构建、镜像及七服务 JAR 对齐检查；按最终代码重算浏览器清单，旧 PASS 保留为历史证据。
3. 沿原模型完成隔离旧物理资源身份核对，再完整运行平台 14 组、奖励全套、安全专项及启用态两轮完整验收；补齐大工具结果、资源回馈限额和其余 V18 专项。不静默合并原物理 ID、成本或在途凭据。
4. 正常环境升级前备份业务库与 XXL 数据，核对原账务和挂载；受控执行 V18 及后续迁移、核验暂停 seed，再部署最终默认开关关闭的镜像，完成默认态两轮完整验收。当前尚未开始该正常环境升级。
5. 汇总最终证据并更新实施计划／交接／运行文档，恢复原环境后仅清理本批隔离资源。供应商真实成功和成熟观测窗口继续按第 13.4 节单列，不用受控模拟代替。

<a id="14-2026-10-04三树归并与验收接续"></a>

## 14. 2026-10-04：首次三树归并验收（历史）

用户要求只归并到本接收工作树，不进入 main、不提交。三树未提交文件已快照保全，45 项非文档差异以接收树已有修复为准；32 个接收树独有文件保留。main 的学习文档与当前代码事实一起归并，主交接补齐 V18。当前源码及操作接续、最终验收证据见 [整合记录](./ai-credit-platform-integration-status.md)。第 12、13 节保留对应阶段证据，不把较早 PASS 写为本次完整通过。

- 原 55 项差异已核对，32 个独有文件中 30 个保持原文、两个运行测试脚本补强隔离门禁与失败恢复。main 的 44 个文件、实现树的 401 个文件及两者 HEAD／分支未改变；28 个 Flyway V1–V18 文件及初始化 tail 保持原校验和。
- 归并后重新完成 clean Maven（20 模块、84 suites、316 项）、前端类型／生产构建、8 个镜像构建与七个实际运行 JAR 哈希对齐。隔离 runner 的重入、状态目录与逐项恢复逻辑已补强，22 项 mock 单测通过；未修改生产 Java 或冻结 SQL 来适应运行测试。
- 原物理身份沿原目录 Owner 带审计对账后，完整平台 14 组 306 条通过。奖励 core／recovery 与策略装配 112 条已完成；全量命令随后在旧小数显示断言失败，修正后奖池 27 条、身份 19 条、签到重试 20 条分别通过，共覆盖 178 条。保留原失败证据，未宣称该次 `--case all` 全程通过。安全专项 27 条通过。
- 保留环境 `bm-verify-20261003185421` 以 reuse 接续，扩展启用态完整门禁及 68 项 Playwright 连续两轮通过（215 秒）。独立环境 `bm-verify-20261004032811` 使用六个新卷，实际扩展开关／注册全部 false、签到 legacy，fresh＋secure 完整门禁及 64 项连续两轮通过（132 秒）。两轮均验证真实抽奖到账、聊天退款、Nacos、XXL 和安全，不升级普通环境来完成默认态验证。
- 当前证据留存于 `data/integration/merge-20261004-000554/evidence/`，两套验收按 prefix／fresh 或 reuse／阶段时间分别归档。完成默认态后恢复原容器，保留原卷和两套隔离卷；最终容器 ID／镜像／挂载复核以整合记录及快照证据为准。没有 git commit 或 push。
- HTTP 402 拒绝、零收费与原预留释放已核验；供应商成功付费推理、真实资源反馈正向到账、首用与成熟 cohort 保持待验证。T06–T08 保持候选，生产部署和普通业务库升级不由这次工作树整合代办。

<!-- completion-sync:closure:start -->
## 15. 2026-10-04：主线收尾与逐项核对（当前）

当前核对：2026-10-04，本地范围完成。41 项保持原编号与验收合同：29 项属于可在本地完成的主线，9 项保留外部真实正向标准，T06–T08 共 3 项保持独立候选。逐项源码、局部证据和状态见 [本轮覆盖记录](./ai-credit-platform-completion-coverage.md)。真实供应商成功付费调用、真实资源回馈正向到账、付费首用及成熟 cohort 仍待验证；不使用受控模拟、合成合同账本或人工审核替代真实业务事实。

验收期间仅在接收工作树推进，未进入 main、未提交。验收完成后，用户已授权在接收分支单独提交；普通业务库升级、生产部署和候选技术采用保持独立。原环境、原业务键、七服务、Java 17 与 V1–V18 保持约定。

| 补齐／复验范围 | 本轮实际状态 | 数量 | 实际证据 |
| --- | --- | --- | --- |
| 配额取消数据库合同 | 通过 | 7 | [build-checks.json](../data/integration/remaining-20261004-074443/evidence/build-checks.json) |
| 配额取消真实 MySQL／RPC | 通过 | 26 | [rewards-remaining-quota.json](../data/integration/remaining-20261004-074443/evidence/enabled-20261004-080943/quota-runtime/target/fresh-secure-artifacts/rewards-remaining-quota.json)、[provenance.json](../data/integration/remaining-20261004-074443/evidence/enabled-20261004-080943/quota-runtime/provenance.json) |
| 资源累计／站点日限额合同 | 通过 | 3 | [build-checks.json](../data/integration/remaining-20261004-074443/evidence/build-checks.json) |
| 支持实际到账前成果拒绝续期 | 通过 | 2 | [build-checks.json](../data/integration/remaining-20261004-074443/evidence/build-checks.json) |
| 同一 cohort 成本分子合同 | 通过 | 4 | [build-checks.json](../data/integration/remaining-20261004-074443/evidence/build-checks.json) |
| 签到 P／SKU 原快照同事务合同（追加 targeted，独立于 clean） | 通过 | 5（1 suite；追加 targeted，不计为 full clean337） | [build-checks.json](../data/integration/remaining-20261004-074443/evidence/build-checks.json)、[sign-contract.log](../data/integration/remaining-20261004-074443/evidence/sign-contract.log) |
| Account Owner 完整凭据与实际原来源账务 | 通过 | 10 | [rewards-remaining-owner.json](../data/integration/remaining-20261004-074443/evidence/enabled-20261004-080943/owner-runtime/target/fresh-secure-artifacts/rewards-remaining-owner.json)、[provenance.json](../data/integration/remaining-20261004-074443/evidence/enabled-20261004-080943/owner-runtime/provenance.json) |
| 审核原有效 durable DLQ fixture／真实 handler 和 consumer | 通过 | 18（18 条实际断言；worker 配置已恢复，未执行批准已沿精确物理 id 撤销；自然失败不作声明） | [rewards-remaining-dlq.json](../data/integration/remaining-20261004-074443/evidence/enabled-20261004-080943/dlq-runtime/target/fresh-secure-artifacts/rewards-remaining-dlq.json)、[provenance.json](../data/integration/remaining-20261004-074443/evidence/enabled-20261004-080943/dlq-runtime/provenance.json) |
| 有限奖池真实运营浏览器组合流程 | 通过 | 1（独立组合用例 1 项；最终版本同时纳入 69 项完整验收的两轮） | [provenance.json](../data/integration/remaining-20261004-074443/evidence/enabled-20261004-075917/real-pool-browser/provenance.json)、[.last-run.json](../data/integration/remaining-20261004-074443/evidence/enabled-20261004-075917/real-pool-browser/test-results/.last-run.json)、[latest-summary.txt](../data/integration/remaining-20261004-074443/evidence/enabled-20261004-080943/enabled-full-acceptance/target/acceptance-artifacts/latest-summary.txt) |
| 本轮全量 clean Maven（追加 targeted 单列） | 通过 | 332（20 modules／88 suites；随后签到5独立 targeted） | [build-checks.json](../data/integration/remaining-20261004-074443/evidence/build-checks.json)、[maven.log](../data/integration/remaining-20261004-074443/evidence/maven.log) |
| 本轮 TypeScript／Vite 前端构建 | 通过 | —（直接执行 npm run typecheck:web 与 npm run build:web；与 Docker 缓存证据分列） | [frontend-typecheck.log](../data/integration/remaining-20261004-074443/evidence/frontend-typecheck.log)、[frontend-build.log](../data/integration/remaining-20261004-074443/evidence/frontend-build.log) |
| 本轮最终应用镜像构建 | 通过 | 8 | [build-checks.json](../data/integration/remaining-20261004-074443/evidence/build-checks.json)、[images.log](../data/integration/remaining-20261004-074443/evidence/images.log) |
| 实际七服务 JAR 与最终构建哈希对齐 | 通过 | 7 | [runtime-jar-hashes.json](../data/integration/remaining-20261004-074443/evidence/enabled-20261004-080943/runtime-jar-hashes.json) |
| 同一最终版本奖励 --case all 全程 | 通过 | 178（735.1s；本轮首次完整 all 成功；前轮分段和失败保留） | [rewards-all.json](../data/integration/remaining-20261004-074443/evidence/enabled-20261004-080943/rewards-all/target/fresh-secure-artifacts/rewards-all.json)、[provenance.json](../data/integration/remaining-20261004-074443/evidence/enabled-20261004-080943/rewards-all/provenance.json) |
| 本轮平台完整运行验收 | 通过 | 309（14 组 306 条业务断言，加 3 条原身份保全；成功付费仍因真实余额不足未验） | [platform-all-checks.json](../data/integration/remaining-20261004-074443/evidence/enabled-20261004-080943/platform-all/target/fresh-secure-artifacts/platform-all-checks.json)、[provenance.json](../data/integration/remaining-20261004-074443/evidence/enabled-20261004-080943/platform-all/provenance.json) |
| 本轮安全专项运行门禁 | 通过 | 27 | [secure-runtime.json](../data/integration/remaining-20261004-074443/evidence/enabled-20261004-080943/secure-runtime/target/fresh-secure-artifacts/secure-runtime.json)、[provenance.json](../data/integration/remaining-20261004-074443/evidence/enabled-20261004-080943/secure-runtime/provenance.json) |
| 本轮扩展启用态完整验收／浏览器连续两轮 | 通过 | 69（全部门禁通过，浏览器 69 项连续两轮；保留隔离卷接续） | [latest-summary.txt](../data/integration/remaining-20261004-074443/evidence/enabled-20261004-080943/enabled-full-acceptance/target/acceptance-artifacts/latest-summary.txt)、[fresh-secure-summary.txt](../data/integration/remaining-20261004-074443/evidence/enabled-20261004-080943/enabled-full-acceptance/target/fresh-secure-artifacts/fresh-secure-summary.txt)、[provenance.json](../data/integration/remaining-20261004-074443/evidence/enabled-20261004-080943/enabled-full-acceptance/provenance.json)、[runtime-jar-hashes.json](../data/integration/remaining-20261004-074443/evidence/enabled-20261004-080943/runtime-jar-hashes.json) |
| 本轮新隔离默认关闭态 fresh＋secure／浏览器连续两轮 | 通过 | 64（全部门禁通过，浏览器 64 项连续两轮；本轮六个新隔离卷，扩展开关／注册 false、legacy 签到） | [latest-summary.txt](../data/integration/remaining-20261004-074443/evidence/defaults-20261004-083410/defaults-full-acceptance/target/acceptance-artifacts/latest-summary.txt)、[fresh-secure-summary.txt](../data/integration/remaining-20261004-074443/evidence/defaults-20261004-083410/defaults-full-acceptance/target/fresh-secure-artifacts/fresh-secure-summary.txt)、[provenance.json](../data/integration/remaining-20261004-074443/evidence/defaults-20261004-083410/defaults-full-acceptance/provenance.json)、[runtime-jar-hashes.json](../data/integration/remaining-20261004-074443/evidence/defaults-20261004-083410/runtime-jar-hashes.json)、[default-isolation.json](../data/integration/remaining-20261004-074443/evidence/defaults-20261004-083410/default-isolation.json) |
| 来源401／main44与三树 HEAD／分支／index 保全 | 通过 | 44 | [preservation-final.json](../data/integration/remaining-20261004-074443/evidence/preservation-final.json) |
| V1–V18共28份与初始化tail保持原文 | 通过 | 28 | [frozen-sql-final.json](../data/integration/remaining-20261004-074443/evidence/frozen-sql-final.json) |
| 14原容器 ID／镜像／挂载恢复与隔离卷保留 | 通过 | 14 | [normal-final.json](../data/integration/remaining-20261004-074443/evidence/normal-final.json) |

本轮补齐范围：配额取消的原号墓碑与迟到扣减保护、资源累计／日限额的跨日合同、支持实际到账前成果的拒绝边界、同一激活 cohort 成本分子，有限奖池运营的真实浏览器组合流程；签到 P／SKU 原快照与领取、两个 Outbox 的同一用户事务，冲突整体回滚，语义相等保留原文，P 新尝试不重复发 SKU；Account Owner 完整凭据的状态、原 operation/source、输入摘要、金额及原 creditOrderId 一致性；以及沿原有效 Owner／Outbox 审核后显式 reviewed 的真实 durable DLQ fixture，实际 handler／consumer 重放仍保持原来源与唯一入账。该 DLQ fixture 是受控注入的输送边界；损坏事实保留 pending，不把它写成自然故障、所有故障位置、自然跨午夜或真实供应商付费成功。上表所有本轮必要检查均有当前实际证据，外部标准继续单列。

首次归并的 316／306／178／27 和 68／64 两轮记录保留第 14 节及原快照，不改写旧失败记录。普通环境原容器和业务卷的暂停、接续与恢复按整合记录逐阶段核对；本轮没有普通库升级、部署、commit 或 push。最终 main/source 保全、V1–V18 校验和与产物哈希由当前整合记录／manifest登记。
<!-- completion-sync:closure:end -->
