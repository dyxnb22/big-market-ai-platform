# AI 积分平台工作树整合记录

日期：2026-10-04。接收工作树 `/Users/diaoyuxuan/big-market-ai-credit-platform`，分支 `codex/ai-credit-platform-20261003`；只推进接收树，保持 main 原样。

提交安排：完整验收后，用户已授权在接收分支单独提交当前代码、测试和文档。本文的“未暂存／未提交”及索引保全记录对应验收完成时刻；实际提交以该分支的 Git 历史为准。运行数据、私有凭证、备份与构建缓存保持原处。其他工作树的移除另行核对，当前保留。

## 1. 本轮范围与实际结论

本轮按原 8 列、41 项综合计划完成非供应商阻塞的主线补齐：29 项本地主线代码与必要验收已完成，9 项保留真实成功付费及正向业务的外部验证标准，T06–T08 共 3 项保持独立候选。原合同见 [综合计划](./ai-credit-platform-consolidated-plan.md) 和 [同字段CSV](./ai-credit-platform-consolidated-plan.csv)；源码、局部证据及各项状态见[逐项覆盖记录](./ai-credit-platform-completion-coverage.md)；普通环境升级、生产部署和候选技术采用不随本次收尾执行。

本轮完整扩展启用态与本轮新默认关闭态验收、原普通环境恢复、三树及冻结SQL最终保全均已完成并有当前实际证据；最终接收树内容由整合manifest登记。首次归并历史和本轮证据分列，不沿用旧恢复记录替代本轮proof。本轮证据目录是 `data/integration/remaining-20261004-074443/`，初始逐文件备份为467个文件，另保留tracked／staged diff与git-index；原被忽略的私有状态与凭证留在原处，公开记录不展示其内容。

## 2. 本轮修复和完整验收

已实际修复 [ActivityQuotaLedgerSupport](../big-market-infrastructure/src/main/java/com/dyx/market/infrastructure/adapter/repository/ActivityQuotaLedgerSupport.java) 的取消／迟到扣减缺陷：原号取消在尚无ledger时也保存既有 `rolled_back` 状态墓碑；重复扣减当前读取原ledger，只对 `applied` 返回已扣减成功，取消过的原号明确拒绝。重复取消与已扣减取消仍沿原用户／活动／业务号和原total、month、day快照恢复一次，不复用已取消账本再次抽奖。Account Mapper／DAO及合同说明一起接续，未新增系统、业务号或DDL，V1–V18不变。此轮包含真实生产Java修复，与首次归并阶段仅修验收脚本的历史范围不同。

另外补齐签到 P／SKU 原快照与领取、两个Outbox的同一用户事务合同：冲突整体回滚，金额语义相等保留原文本，P重试不重复发SKU；资源累计／站点日限额、支持实际到账前成果拒绝续期、同一激活cohort成本分子及真实奖池浏览器组合均已有局部合同／实际证据。Account Owner校验完整原receipt；DLQ补测是审核原有效事实后受控注入真实durable DLQ输送边界，再由真实handler／consumer重放。它不冒充自然故障、全部故障位置、自然跨午夜或供应商真实付费成功。

| 本轮范围 | 当前结果 | 实际公开证据 |
| --- | --- | --- |
| 独立全量构建 | 通过：20 modules、88 suites、332 测试，失败／错误／跳过为0；随后签到专项5测试／1suite单列，当前合同合计337；不是 full clean337 | [构建计数](../data/integration/remaining-20261004-074443/evidence/build-checks.json)、[Maven日志](../data/integration/remaining-20261004-074443/evidence/maven.log)、[签到追加日志](../data/integration/remaining-20261004-074443/evidence/sign-contract.log) |
| 前端直接验证 | 通过：npm run typecheck:web 和 npm run build:web；生产静态产物保持原入口 | [直接类型检查](../data/integration/remaining-20261004-074443/evidence/frontend-typecheck.log)、[直接构建](../data/integration/remaining-20261004-074443/evidence/frontend-build.log) |
| 镜像／JAR同一性 | 8个应用镜像构建通过；实际七服务JAR与本轮最终构建SHA-256一致 | [镜像构建](../data/integration/remaining-20261004-074443/evidence/images.log)、[启用态运行JAR](../data/integration/remaining-20261004-074443/evidence/enabled-20261004-080943/runtime-jar-hashes.json)、[默认态运行JAR](../data/integration/remaining-20261004-074443/evidence/defaults-20261004-083410/runtime-jar-hashes.json) |
| 取消配额真实保护 | 真实MySQL／RPC 26条通过；原取消墓碑、重复取消、迟到扣减拒绝和原 total/month/day 桶恢复；数据库合同7项另含在clean332 | [配额运行26](../data/integration/remaining-20261004-074443/evidence/enabled-20261004-080943/quota-runtime/target/fresh-secure-artifacts/rewards-remaining-quota.json)、[配额运行来源](../data/integration/remaining-20261004-074443/evidence/enabled-20261004-080943/quota-runtime/provenance.json) |
| Owner完整凭据 | 10条通过；真实账户查询、重复取消、迟到发放、同号异内容拒绝与成功原账务核对，保持完整原receipt | [Owner运行10](../data/integration/remaining-20261004-074443/evidence/enabled-20261004-080943/owner-runtime/target/fresh-secure-artifacts/rewards-remaining-owner.json)、[Owner运行来源](../data/integration/remaining-20261004-074443/evidence/enabled-20261004-080943/owner-runtime/provenance.json) |
| 审核有效DLQ fixture | 18条通过；沿原有效Owner／Outbox审核后显式reviewed，实际executor／handler／consumer重放，重复触发保持原来源与唯一入账；坏事实保留pending；worker恢复已完成 | [DLQ运行18](../data/integration/remaining-20261004-074443/evidence/enabled-20261004-080943/dlq-runtime/target/fresh-secure-artifacts/rewards-remaining-dlq.json)、[DLQ运行来源](../data/integration/remaining-20261004-074443/evidence/enabled-20261004-080943/dlq-runtime/provenance.json) |
| 有限奖池真实浏览器 | 独立真实运营创建→发布→兑换→参与→发奖组合1项通过；独立执行保留局部来源，最终版本另由启用态69项完整验收连续两轮覆盖 | [奖池浏览器来源](../data/integration/remaining-20261004-074443/evidence/enabled-20261004-075917/real-pool-browser/provenance.json)、[浏览器结果](../data/integration/remaining-20261004-074443/evidence/enabled-20261004-075917/real-pool-browser/test-results/.last-run.json) |
| 奖励完整all | 同一最终版本 --case all 全程178条通过，735.1秒；这是本轮首次完整all成功，旧首次归并分段汇总与失败记录保留 | [完整all178](../data/integration/remaining-20261004-074443/evidence/enabled-20261004-080943/rewards-all/target/fresh-secure-artifacts/rewards-all.json)、[all执行来源](../data/integration/remaining-20261004-074443/evidence/enabled-20261004-080943/rewards-all/provenance.json) |
| 平台完整运行 | 306条业务断言＋3条旧供应商身份保全断言，合计309条通过；真实成功付费仍不宣称通过 | [平台309](../data/integration/remaining-20261004-074443/evidence/enabled-20261004-080943/platform-all/target/fresh-secure-artifacts/platform-all-checks.json)、[平台执行来源](../data/integration/remaining-20261004-074443/evidence/enabled-20261004-080943/platform-all/provenance.json) |
| 安全专项 | 27条真实安全、外部RPC、Prometheus／Grafana断言通过 | [安全27](../data/integration/remaining-20261004-074443/evidence/enabled-20261004-080943/secure-runtime/target/fresh-secure-artifacts/secure-runtime.json)、[安全执行来源](../data/integration/remaining-20261004-074443/evidence/enabled-20261004-080943/secure-runtime/provenance.json) |
| 扩展启用态完整验收 | 通过：bm-verify-20261003185421，entry_mode=reuse，完整门禁和69项Playwright连续两轮，311秒 | [启用态当前验收摘要](../data/integration/remaining-20261004-074443/evidence/enabled-20261004-080943/enabled-full-acceptance/target/acceptance-artifacts/latest-summary.txt)、[启用态阶段摘要](../data/integration/remaining-20261004-074443/evidence/enabled-20261004-080943/enabled-full-acceptance/target/fresh-secure-artifacts/fresh-secure-summary.txt)、[启用态执行来源](../data/integration/remaining-20261004-074443/evidence/enabled-20261004-080943/enabled-full-acceptance/provenance.json) |
| 本轮新默认关闭态 | 通过：bm-verify-20261004083410，6个本轮新卷，entry_mode=fresh，19个运行开关false／注册关闭／签到legacy；完整门禁和64项Playwright连续两轮，150秒 | [默认隔离实值](../data/integration/remaining-20261004-074443/evidence/defaults-20261004-083410/default-isolation.json)、[默认态当前验收摘要](../data/integration/remaining-20261004-074443/evidence/defaults-20261004-083410/defaults-full-acceptance/target/acceptance-artifacts/latest-summary.txt)、[默认态阶段摘要](../data/integration/remaining-20261004-074443/evidence/defaults-20261004-083410/defaults-full-acceptance/target/fresh-secure-artifacts/fresh-secure-summary.txt)、[默认态执行来源](../data/integration/remaining-20261004-074443/evidence/defaults-20261004-083410/defaults-full-acceptance/provenance.json) |

配额26＋Owner10＋DLQ18是本轮额外54条实际运行断言，与奖励完整all178分列；平台309由306条业务与3条身份保全组成。完整验收摘要的 Maven verify 显示 skipped，是因为本轮332项full clean和随后签到5项targeted已独立完成并保存证据，不是本轮没有构建。两态验收均实际执行迁移／HTTP契约、七服务就绪、核心Smoke、Nacos、XXL、真实抽奖到账、付费失败退款与安全门禁；entry_mode依据卷来源分别标reuse和fresh，不混用历史PASS。

真实供应商有效凭证的余额仍不足；真实HTTP402的拒绝、零收费、唯一上游尝试与原预留释放已有证据，但成功付费推理、真实资源用量回馈正向到账、付费首用及成熟cohort仍未验证。受控模拟、合成合同账本、人工审核和上述真实本地奖励闭环不能替代这些外部正向事实。

## 3. 内容保留与最终恢复／保全结果

32个接收树独有文件全部保留，本轮比较为29个逐字节相同、3个有受控改动：`AssetScenarioProbe`、平台运行测试、安全运行测试。平台／安全运行测试继续保存隔离门禁与失败恢复；Probe补真实Owner／配额调用和完整receipt证据。初始与首次归并的来源manifest保留，整合manifest按本轮最终接收树内容刷新，不把来源清单当验收结果。

本轮最终保全通过：source的401个文件与main的44个未提交文件逐文件SHA-256及mode保持原样，三个工作树HEAD／分支／index均未改变；28个Flyway V1–V18文件与初始化tail保留原文。实际证明见 [本轮保全复核](../data/integration/remaining-20261004-074443/evidence/preservation-final.json) 与 [冻结SQL复核](../data/integration/remaining-20261004-074443/evidence/frozen-sql-final.json)。

普通环境已恢复：14个原容器全部运行，原容器ID、镜像ID和全部数据挂载及RW属性与本轮运行前原快照一致，七服务健康与网页就绪通过。三套隔离环境共48个容器全部停止，18个隔离卷保留，失败证据亦保留；[本轮环境最终复核](../data/integration/remaining-20261004-074443/evidence/normal-final.json) 的status为PASSED，本轮 [默认态执行结果](../data/integration/remaining-20261004-074443/evidence/defaults-20261004-083410/run-result.json) 同时记录PASSED与restored=true。

没有普通业务库升级或向普通环境部署新镜像；未git add、commit或push。原业务键、七服务和Java17保持约定。恢复后runner当前共享端口状态不能直接当成仍处于隔离验收态；成功结论由各prefix的current-phase阶段归档证明。

## 4. 首次三树归并记录（历史，保留原来源）

以下记录对应 `data/integration/merge-20261004-000554/` 的首次归并产物：Maven316、平台306、奖励分组覆盖178、安全27、启用68×2及旧默认fresh64×2。它们与本轮332＋追加5、完整all178、启用69×2、新默认64×2分期记录，不覆盖本轮新Java修复，也不替代本轮最终恢复／保全。原中途失败、奖励分段出处和首次环境恢复结果保留。

### 历史 1. 保全与内容归并

快照目录：`data/integration/merge-20261004-000554/`。逐文件 SHA-256 校验完成：实现树 401 个、接收树 445 个、main 44 个未提交文件；包含 tracked diff、暂存 diff、index 与全部 Git 可见的新文件。被忽略的私有状态、凭证和数据卷保留原处，不写入公开源码清单。

两实现树原有 55 项差异以接收树为底稿，保留原 Clock、排他 Owner 锁、原业务键、MQ、JWT、数据源和运行修复；32 个接收树独有文件全部保留，其中 30 个逐字节不变，平台与安全运行测试两个脚本补强隔离入口及失败恢复。十项 Review 修复与 V18 已在接收树，主交接补齐 V18 合同。来源和建议动作见 [原差异清单](./ai-credit-platform-merge-inventory.json)，最终处置与哈希见 [整合清单](./ai-credit-platform-integration-manifest.json)。

main 的 44 项处置：6 项已相同；15 项源码／配置／脚本的基础认证能力由接收树扩展合同覆盖；17 项独立学习文档已复制；4 项共同 Markdown 文档按三方差异整合；2 项认证 SQL 与接收树既有认证初始化／身份扩展核对，保留现有入口，不回退密码、账号状态或角色 seed。main 工作树本身未修改。

28 个 Flyway V1–V18 文件及初始化 tail 保持快照原文；新增结构继续追加版本，不 repair 旧校验和。

### 历史 2. 首次归并验收接续

归并后已完成 `mvn -B clean verify -DfailIfNoTests=false`：20 模块、84 suites、316 项，失败／错误／跳过均为 0；前端类型检查与生产构建通过，8 个 Docker 运行镜像已构建。隔离 runner 的恢复／重入状态门禁及独立状态目录已补强，22 项进程边界 mock 单测通过。七个实际运行 JAR 与本次 clean 产物 SHA-256 一致。

已通过原目录 Owner 完成旧物理身份带审计对账，原 ID、绑定、容量、成本和预留未改变；资源组 20 条实际运行断言与 3 条身份保全断言通过。完整平台 14 组、306 条实际运行断言通过，奖励各范围共 178 条运行断言完成，安全专项 27 条通过。启用态与独立默认关闭态完整验收均通过，结果分列如下。7／14 组、163 条断言为归并前历史记录，原身份阻塞已在本次沿 Owner 解除。

| 验收范围 | 首次归并结果（历史） | 留存证据（首次快照 `evidence/` 下） |
| --- | --- | --- |
| 构建与版本 | Maven 316 项、前端类型／生产构建、8 镜像、七个运行 JAR 对齐通过；runner 22 项 mock 通过 | `build-checks.json`、`integrated-jar-hashes.json` |
| 原物理身份 | 原目录 Owner 带审计对账通过，3 条保全断言；未重建物理 ID 或扩大预算 | `legacy-supplier-identities.json` |
| 平台 | 14 组共 306 条实际 MySQL／Redis／RPC／MQ／XXL 运行断言通过 | `platform-final/platform-all-checks.json` 及 14 组 JSON |
| 奖励 | core／recovery、奖池、身份、签到重试全部范围完成，共 178 条；按不同执行合并覆盖 | `rewards-final-coverage.json` 及所引用原始 JSON |
| 安全专项 | 27 条实际安全／外部 Dubbo RPC／Prometheus／Grafana 断言通过 | `acceptance-20261004-032328/enabled-final/fresh-secure-artifacts/secure-runtime.json` |
| 扩展启用态 | 保留隔离环境 `bm-verify-20261003185421`，`entry_mode=reuse`；完整门禁通过，68 项 Playwright 连续两轮；215 秒 | `acceptance-20261004-032328/enabled-final/` |
| 默认关闭态 | 独立新环境 `bm-verify-20261004032811`，六个新卷，`entry_mode=fresh`；全部扩展开关与注册 false、签到 legacy；完整门禁通过，64 项 Playwright 连续两轮；132 秒 | `acceptance-20261004-032328/defaults-final/`、`acceptance-20261004-032328/default-isolation.json` |

两次完整验收均包含复用迁移、七服务与 HTTP 契约、Smoke 20/20、Nacos 动态配置、真实 XXL 注册、抽奖发奖到账、付费聊天失败退款和安全门禁。脚本仅跳过已经独立完成的同一批 Maven 构建；默认态虽然沿用 `acceptance.sh --reuse` 检查已启动的栈，卷来源确为本次全新隔离卷，与启用态的旧卷接续分别标记。阶段归档包含当前 prefix／开始时间／结果；失败时旧摘要单独标记为历史来源，不充当本次通过证明。

奖励证据按实际执行分列：全量命令完成 core／recovery 及策略装配的 112 条后，在奖池旧小数格式断言处失败；修正后奖池 27 条、身份 19 条、签到重试 20 条分别通过。原失败 JSON 不改为 PASS，汇总见快照 `evidence/rewards-final-coverage.json`。

真实供应商有有效凭证但余额不足，HTTP 402 的拒绝、零收费、唯一上游尝试和原预留释放路径已验证；成功付费调用、真实资源用量回馈的正向到账、首用及成熟 cohort 仍未验证，不用受控模拟或人工审核代替。

普通环境已恢复：14 个原容器全部运行，容器 ID、镜像 ID 和全部数据挂载与运行前快照一致，七服务健康及网页就绪通过；证据 `evidence/normal-final.json`。本次不迁移普通业务库或部署其新镜像。两套隔离环境共 32 个容器全部停止，12 个隔离卷全部保留，失败证据亦保留；runner 恢复后主动使当前 `fresh_initialized`／`acceptance_passed` 失效，成功结论由阶段归档证明，不能对已恢复的共享端口直接继续测试。

最终保全复核见 `evidence/preservation-final.json` 和 `evidence/frozen-sql-final.json`。来源树、main 及三个工作树 HEAD／分支均保持原样；本次只修改接收树，未暂存、提交或推送。接收树实际文件哈希及本次新增文件记录在整合清单；清单自身不递归记入自己的哈希。


首次归并阶段的验收修复仅涉及隔离 runner 和运行用例：恢复状态门禁、独立状态目录、fresh/reuse 证据标签、签到跨日 fixture、工具异步状态等待与正确核实入口、持锁中断的真实预结算恢复边界，以及失败 fixture 沿原受控 Owner 审计释放。前次失败证据与对账记录保留在快照的 `evidence/`；该首次归并阶段未修改生产 Java 或 V1–V18 来适应测试。本轮配额取消／迟到扣减已另行修复生产 Java，见本文当前范围；冻结 SQL 仍保持原文。
