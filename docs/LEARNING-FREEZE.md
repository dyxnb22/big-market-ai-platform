# Big Market 学习冻结基线

## 2026-10-19 前端桌面专项

当前工作区的 `npm run typecheck:web`、`npm run build:web`、`npm run lint`
和 `npm run test:unit` 通过，单元测试为 3 文件／21 项。
对本次构建的 `dist/big-market-web` 使用 `tests/preview-console.py 15174`
提供静态预览，执行
`E2E_BASE_URL=http://127.0.0.1:15174 npx playwright test tests/e2e/console-ui.spec.js --grep-invert mobile`，
Chromium 20 项通过。新增检查覆盖活动奖品列表更新、空数据与失败清理，六个页面的
快捷刷新查询、深色标题与命令面板文字对比度，以及聊天成功／失败返回时的跨会话等待状态。
截图在本机 `target/console-dark-palette.png`，运行产物在
`/private/tmp/big-market-frontend-fixes/`。

提交前复审另修复删除会话时的草稿恢复与清理、深色账单回答与管理员表单的背景，
移除快捷签到的固定奖励金额，并将模拟预览改为并发 HTTP 服务。
对最终前端构建复跑 `console-ui`、`identity-ui`、`platform-ui`、`platform-admin-ui`、
`activity-pools-ui`、`task-progress-ui` 六组用例（`--grep-invert mobile`），
**54 项通过**；其中控制台 22 项包含追加的草稿删除和深色表单回归检查。
复跑产物在 `/private/tmp/big-market-frontend-commit-final/`。类型检查、构建、Lint
和 21 项单元测试通过；首次扩大检查的单项失败来自预览静态资源连接重置，
并发预览下最终整组通过。

本次浏览器使用模拟 API，只证明桌面界面与请求接线；移动端、真实后端、到账、
供应商推理和完整 acceptance 未在本次重验。既有后端结论仍以各自日期和产物为准。

<!-- completion-sync:current:start -->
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
<!-- completion-sync:current:end -->

历史基线：2026-07-20；扩展工作树证据补充：2026-10-03、2026-10-04。

## 2026-07-20 历史冻结结论

**有条件冻结（栈已升级）。** 历史 `main` 提交 `03a9a30` 在 **Java 17 + Spring Boot 3.5.16 + Spring Cloud 2025.0.3** 上完成 clean Maven 构建、Context、Mapper/DDL、Compose 配置校验、Prometheus 与安全门禁，以及抽奖发奖 / chat refund E2E；2026-07-20 执行 `./scripts/acceptance.sh --reuse` 已通过全部门禁（含共享演示账号使用单 worker 执行的 Playwright 18 个用例连续两轮）。当时 fresh 空卷和完整 secure overlay 尚未执行，因此不能写成“全环境已验证”或“生产就绪”。

本仓库冻结的是一套可复现、可讲解的本地微服务学习样本，不是生产发布基线。
栈升级决策见 docs/adr/2026-07-18-stack-upgrade.md；当前验证边界以本文为准。

## 2026-10-03 E0–E1 历史扩展证据

该阶段的 `codex/ai-credit-platform-20261003` 未提交工作树已通过 19 模块 clean verify（235 项，零失败／错误／跳过）、真实隔离空卷初始化及完整 secure 验收；六个新奖励／任务／奖池开关和随机签到／注册启用后，真实 RPC／MQ／XXL、五个进程退出边界、唯一入账与预算、身份持久化通过。奖励／身份 172 条运行断言，安全另有 27 条；47 项 Playwright 连续两轮通过。七服务运行 JAR 的 SHA-256 与最终 clean 产物一致。

原默认环境保留数据卷，新扩展开关仍默认关闭、签到 legacy、三个恢复 seed 暂停。完整证据、默认环境恢复复验及未核验的跨日／供应商 UNKNOWN／部分奖池响应丢失边界见 [实施计划第 12 节](./ai-credit-platform-implementation-plan.md#12-2026-10-03freshsecure-与新奖励启用验收)。该证据不替换上面的历史提交，不证明 E2–E4 或生产就绪。

## 2026-10-04 首次三树归并验收（历史）

E2–E4、十项 Review 修复与 V18 已归并到接收工作树。2026-10-04 对首次归并产物执行 20 模块、316 项 clean Maven 验证、前端类型／生产构建及镜像／七运行 JAR 对齐检查，均通过。原物理供应商身份已沿原目录带审计对账；平台 14 组、306 条运行断言、奖励各范围 178 条及安全 27 条通过。奖励覆盖由完成的 core／recovery 与后续单独重跑的奖池、身份、签到重试组成，原中途失败记录保留。保留隔离卷的扩展启用态完整验收通过，68 项 Playwright 连续两轮；另一套全新六卷的默认关闭态 fresh＋secure 完整验收通过，64 项连续两轮。该首次归并历史证据与恢复状态见 [整合记录](./ai-credit-platform-integration-status.md) 和 [实施计划第 14 节](./ai-credit-platform-implementation-plan.md#14-2026-10-04三树归并与验收接续)，第 13 节的 7／14 组结果属于前一阶段历史记录。

main 的 44 个未提交文件保持原样，V1–V18 的 28 个文件及初始化 tail 未改变。普通运行环境继续保留原镜像和业务卷，尚未执行本批 V18 迁移或部署；两套验证均属于隔离环境。真实供应商 HTTP 402 拒绝及原预留释放已经核验，但成功付费推理、真实资源用量回馈正向到账、首用和成熟 cohort 仍未验证。生产 HA／容量／安全和发布不在此本地学习验收结论中。

## 固定拓扑与业务合同（验证结果分期记录）

    big-market-web :5173
           |
    gateway :8080
           |-- auth :8081
           |-- admin :8082
           |-- market :8083 -- local rebate/strategy capabilities
           +-- chatbot :8084

    message-job :8085 -- RabbitMQ consumers + XXL executor
    account :8086     -- credit/quota RPC

中间件默认镜像（docs/dev-ops/docker-compose-environment.yml）：
MySQL **8.4.5**、Redis **7.4.9**、RabbitMQ **4.3.2**、Nacos **v3.2.3-slim**、
XXL-Job Admin **2.5.0**（Apple Silicon 用 `kuschzzp/xxl-job-aarch64:2.5.0`）。
docker-compose.yml 是最终应用入口，仅包含 8080-8086。策略与返利固定在 market 内部执行，积分奖固定由
message-job 本地 outbox 派发到 account。

默认 compose 中积分奖走本地 outbox：SendAwardConsumer 写
credit_award_task，DispatchCreditAwardTaskJob 派发到账户服务。
user_award_record.award_state=completed 表示发奖已被持久化接管，不单独证明
账户已入账；最终结果应同时检查 outbox 与账户流水。

## 2026-07-20 历史基线证据

| 项目 | 2026-07-20（main@03a9a30）结果 |
| --- | --- |
| Maven | 19 个 reactor 模块 `mvn clean verify` 通过（Boot 3.5.16） |
| Mapper/DDL 门禁 | 通过 |
| 运行时安全门禁 | 通过 |
| Compose 配置 | 默认配置通过 |
| 核心 Docker smoke | 健康检查与路由 smoke 通过（偶发 chatbot AI 配置残留时 ask 可能非 0000） |
| 抽奖发奖 E2E | `smoke-raffle-award-e2e.sh` PASSED |
| Chat refund E2E | `smoke-chat-refund-e2e.sh` PASSED |
| 完整 acceptance | `./scripts/acceptance.sh --reuse` 通过；Playwright 18/18，单 worker 连续两轮 |

静态门禁不能替代 fresh、secure 和业务状态验收。

## 最短启动与验收

    docker compose -f docs/dev-ops/docker-compose-environment.yml up -d mysql redis rabbitmq nacos xxl-job-admin elasticsearch
    docker compose up --build -d
    npm install
    npx playwright install chromium
    ./scripts/acceptance.sh --reuse --start-stack
    ./scripts/smoke-security.sh

acceptance.sh 默认不会替你启动容器；需要脚本启动时加 --start-stack。
全新卷验收会删除数据，必须显式确认：

    ./scripts/acceptance.sh --fresh --confirm-destroy-volumes --start-stack

secure overlay 需要非默认 JWT、内部 RPC、管理、XXL、MySQL 和 RabbitMQ 凭据：

    ./scripts/acceptance.sh --secure --start-stack

## 学习顺序

1. 先读 docs/MICROSERVICES.md，画出默认拓扑和同步/异步边界。
2. 跟踪登录：gateway → auth → JWT → Redis 吊销。
3. 跟踪抽奖：RaffleActivityController → RaffleApplicationService →
   activity/strategy/award repository。
4. 跟踪发奖：SendAwardConsumer → AwardService → credit_award_task →
   DispatchCreditAwardTaskJob → account RPC。
5. 跟踪失败路径：docs/data-and-outbox.md 中的幂等键、UNKNOWN、补偿与 DLQ。
6. 按 docs/learning/00-learning-guide.md 和 docs/learning/16-local-setup.md
   动手验证。

## 冻结后约束

- 不为“更像微服务”而拆物理库、重写共享 kernel 或再次大迁移框架。
- 不改变积分、额度、发奖、返利、SKU/奖品库存的业务幂等键。
- 不让 market 扫描 trigger.job / trigger.listener；消息消费与 XXL 归 message-job。
- 不把静态 validator、健康端点或 award_state=completed 单独当作业务闭环证据。
- 不把默认开发凭据、secure 配置文件存在、一次本地通过描述成生产安全。
- 冻结后只接受明确缺陷、依赖安全修复或学习文档事实错误；大规模重构另立目标。

## 已知边界

- 历史冻结提交当时只完成 reuse 与钱路径 E2E；扩展工作树首次归并 fresh／secure 与本轮证据分别记录于历史节和顶部覆盖入口，不能相互替代。
- 默认拓扑仍共享物理 MySQL，DAO 归属主要靠文档和部分 ArchUnit 规则；
  Mapper XML 有多份启动器副本。
- account 的失败注入覆盖仍可加强；已有最小 `@SpringBootTest` Context 门禁。
- 栈基线为 Java 17 / Spring Boot 3.5；CI 默认生成 CycloneDX SBOM，但本轮未声称完成全量 CVE 审计。
- 前端 JWT 仅放在 sessionStorage；聊天历史仍在 localStorage（抽奖历史与积分流水已改为服务端查询：`query_user_award_record_by_token` / `query_user_credit_order_by_token`），默认凭据、宽松 RPC 和关闭限流仅适用于本地隔离环境。
- 没有生产灰度、容量、HA、灾备或真实外部奖品履约证明。
- Dubbo Hessian 仍保留窄范围 `--add-opens`（见 Dockerfile.service / Surefire）；Nacos 3.x 学习栈关闭 namespace compatible mode；平台 DataId 以 empty 为 SDK 写入 SoT，admin 通过 JDBC fail-closed 确认并镜像 `public` twin。Nacos publish 是配置提交点，Redis fan-out 只作可重试通知；通知暂挂会返回 `notificationPending`，Nacos listener/启动读取负责最终收敛。

代码落点、迁移、幂等和验证证据见本文、`docs/data-and-outbox.md` 与 `docs/operations-checklist.md`。
