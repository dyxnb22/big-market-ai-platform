# 当前验证基线与维护边界

文档整理：2026-10-19。当前工作区后端构建复验：2026-10-19；最近真实业务运行
核对：2026-10-13，接收分支 `codex/ai-credit-platform-20261003` 的修复。
本文只维护验证结论与限制；
版本见 [技术栈](./technology-stack.md)，执行方式见 [运维](./operations-checklist.md)。

## 最近验证

| 范围 | 2026-10-13 实际结果 |
| --- | --- |
| JDK 21 clean Maven | `mvn -B -o clean verify -DfailIfNoTests=false`：20 模块、92 suites、348 项，0 失败／错误／跳过 |
| 静态结构 | Mapper/DDL 23 项与模块边界通过 |
| 本地复用环境 | 七应用健康；运行 JAR 的 SHA-256 与最终构建全部一致 |
| 抽奖与发奖 | 原兑换扣款、额度、奖品 101、MQ、积分 outbox 和原账户流水核对通过 |
| Chat 退款 | 立即退款与 XXL pending 对账退款通过，扣 1／退 1／净 0 |
| JWT | 登出后在 expiry 前后均拒绝；Redis 保留完整剩余毫秒 TTL |
| HTTP／Dubbo 追踪 | Jaeger 收到 gateway → market → account 的同一 trace，共 10 spans |
| 完整 acceptance／fresh／secure／浏览器 | 本次未重跑 |

2026-10-04 的扩展版本另有隔离验收：20 模块／332 项 clean 测试，随后签到
5 项独立 targeted；奖励 178 条、平台 309 条、安全 27 条，启用态 69 项及
默认关闭态 64 项浏览器各连续两轮通过。它证明当时版本，不能覆盖后续栈升级。

必要证据保留在本机：扩展验收 [build-checks](../data/integration/remaining-20261004-074443/evidence/build-checks.json)、
[启用态汇总](../data/integration/remaining-20261004-074443/evidence/enabled-20261004-080943/enabled-full-acceptance/target/acceptance-artifacts/latest-summary.txt)、
[默认态汇总](../data/integration/remaining-20261004-074443/evidence/defaults-20261004-083410/defaults-full-acceptance/target/acceptance-artifacts/latest-summary.txt)。
这些 `data/integration/` 归档被 Git 忽略；10 月 13 日修复日志在本机
`/private/tmp/big-market-upgrade-fix-20261013/`。新 clone 不自带运行证据。

### 2026-10-19 前端桌面专项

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

### 2026-10-19 后端与文档复验

JDK 21 执行 `mvn -B -o clean verify -DfailIfNoTests=false`，20 个模块全部成功；
Surefire XML 汇总 93 suites／349 项，失败、错误、跳过均为 0。
首次执行因本地 Docker 引擎未运行而在 chatbot Context 测试失败；启动引擎并将
`DOCKER_HOST` 指向本机 OrbStack socket 后，完整 clean 复验通过。
MySQL Context 测试使用 Testcontainers 自管临时容器，没有执行业务库迁移脚本。

本轮包含统一 JWT 解码的算法／过期边界、登出后过期令牌拒绝、吊销 TTL 不提前失效、
外部调额非 2xx／不重试／不跟随实际重定向、OTLP 本地接收与 Dubbo 观测过滤器激活检查。
模块边界与 Mapper／DDL 静态检查通过（后者 23 项）；现存 Markdown／MDC 本地链接、
标题锚点和删除文档的引用已核对。运行日志在本机
`/private/tmp/big-market-backend-review-final-20261019.log`。

以上证明本次构建及所执行测试；未重新执行七服务真实业务验收、供应商付费推理或
账户实际到账核对，10 月 13 日的运行证据不能直接归为本次产物结果。

## 当前待验证与配置差异

- 升级后的完整 acceptance、fresh／secure／浏览器，以及真实跨午夜、全部进程退出
  和响应丢失位置仍需按目标产物独立验证；本地合同测试不等同于覆盖所有运行故障。
- runtime-safety 本次为 **139 通过／4 失败**：脚本漏扫
  `zz-platform-recovery-handlers.sql`，误判四个已播种、默认暂停的平台恢复 handler。
  未修正脚本前，不能登记该门禁或包含它的完整 acceptance 为 PASS。
- CI acceptance 仍配置 Node 20，低于当前前端要求；根 pom 的应用 parent 与
  `spring-boot-maven-plugin` 版本也不同。取值见技术栈，不能声称 CI 或全部插件已对齐。
- 真实供应商成功付费推理、正向流式／用量成本、资源回馈到账、付费首用、
  外部 API 示例和成熟 cohort 尚缺真实正向证据。HTTP 402 拒绝／释放、
  受控模拟回答、合成账本或人工审核不能替代它们。
- 配额 rollback 已有原号取消墓碑，但没有完整的 typed quota operation query/cancel
  凭据 API；未知 CREATING 仍保留原单和预算。统一 UTC 存储、自动正文清理尚未实现。
- 共享物理 MySQL、共享 infrastructure 与 Mapper 副本仍在使用；DAO 归属是逻辑
  约定和部分门禁，不能描述为独立权限／故障域。
- 默认开发凭据、宽松 RPC 和关闭的扩展开关用于本地学习；生产 HA、容量、
  灾备、安全审计、灰度与真实外部奖品履约没有验证结论。

## 维护规则

1. 以代码、配置、初始化 SQL 和已执行迁移为事实来源；验收结论标明日期、产物与模式。
2. 拓扑固定七服务；策略／返利在 market，奖品积分 outbox 在 message-job。
3. 积分、额度、奖品、返利和库存保留原业务幂等键；遵守
   [钱路径维护约束](./data-and-outbox.md#维护约束)。
4. 改业务后重新核对 Context、真实执行器／消息链路与账户凭据；health、
   HTTP 200、静态 validator 或 award completed 都不能单独证明到账。
5. V1–V18 保持原校验和，新结构追加版本；迁移、启用和暂停遵守
   [迁移指南](./platform-migration.md)。
6. 大规模框架迁移、物理拆库、拓扑扩张和候选技术采用另设目标；历史阶段编号不构成待办。
7. 当前结论只在本文维护。完成的开发计划、交接过程和逐文件哈希清单不再复制到其他文档。
