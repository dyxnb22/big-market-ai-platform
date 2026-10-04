# AI 积分平台 2026-10-03 Review 源码修复交接（历史）

<!-- completion-sync:current:start -->
当前核对：2026-10-04，本地范围完成。41 项保持原编号与验收合同：29 项属于可在本地完成的主线，9 项保留外部真实正向标准，T06–T08 共 3 项保持独立候选。逐项源码、局部证据和状态见 [本轮覆盖记录](./ai-credit-platform-completion-coverage.md)。真实供应商成功付费调用、真实资源回馈正向到账、付费首用及成熟 cohort 仍待验证；不使用受控模拟、合成合同账本或人工审核替代真实业务事实。

验收期间仅在接收工作树推进，未进入 main、未提交。验收完成后，用户已授权在接收分支单独提交；普通业务库升级、生产部署和候选技术采用保持独立。原环境、原业务键、七服务、Java 17 与 V1–V18 保持约定。

原十项修复映射、迁移合同和源工作树 2026-10-03 未执行记录属于交付历史；本轮专项合同、运行与浏览器补证按覆盖记录分别登记。
<!-- completion-sync:current:end -->

历史交付日期：2026-10-03。协作工作树 `/Users/diaoyuxuan/big-market-ai-credit-platform-plan`，分支 `codex/ai-credit-platform-plan-20261003`。

2026-10-03 协作树交付时落实上一轮 Review 的全部 10 项源码修复。**当时仅做源码阅读与修改、追加迁移和交接文件生成；遵照用户安排，未执行构建、类型检查、静态验证器、测试、SQL、Docker 或业务验收，未提交，未修改另一验收工作树。** “源码已修复”不代表运行通过，当时将专项用例留待合并后验收；原清单保留为历史标准，当前实际覆盖见顶部入口。

## 修复映射

| Review 项 | 本轮实现 | 主要源码 |
| --- | --- | --- |
| Standards S1：同一供应商 Key 可通过 BaseURL 写法分出物理预算 | 统一 HTTPS 根地址、主机大小写、尾斜杠及默认 443 端口；身份摘要使用规范地址。模型发布保存规范地址，每次新请求核对唯一物理绑定。旧资源保留原 ID 和账务，不通过新地址分配第二份预算。 | `types/security/SupplierResourceIdentity`，`chatbot/invocation/ModelCatalog`、`CatalogOperationsController`，`market/platform/ResourceService` |
| Standards S2：工具总回答超出 TEXT 导致扣费后任务卡住 | 用户库 V18 将父任务结果扩为 MEDIUMTEXT；统一每步 262144 UTF-8 字节上界，三步聚合按 `3*262144+256` 字节检查，并在账户结算前持久化不可变总结果。有界步骤摘要改为一次 UTF-8 截取。 | `chatbot/invocation/ToolTaskService`，`chatbot/provider/AiProviderAdapter` |
| Standards S3：SSE 可选字段被严格 Message 解析拒绝 | 响应使用独立 `ResponseMessage`，允许忽略 `reasoning_content`、tool calls 等可选字段；请求仍使用原请求 Message。保留完整 usage、DONE、请求编号及输出字节上界检查。 | `chatbot/provider/DeepSeekProviderAdapter` |
| Standards S4：运营 Controller 堆积多个 Owner 的 SQL 与事务 | Controller 保留鉴权和 HTTP 映射；奖励、营销活动、资源商品分别由应用服务处理。运营查询与人工接续独立；命令 DTO 不依赖 Controller。保留原路径和 JSON 字段，事务路由在服务内明确。 | `market/platform/PlatformOperationsController`，`RewardPublicationService`、`GrowthPublicationService`、`ResourceProductPublicationService`、`PlatformOperationsService`、`PlatformCommands` |
| Spec P1：缺少资源／贡献者／单日回馈上限 | 新增物理资源 RESOURCE、贡献者 CONTRIBUTOR 两类政策，各自同时具有累计和站点日限额。接受时先锁两类政策，将 HELD 的最大金额与 CLAIMED 的确认金额合计检查，再与奖励预算在同一中央事务保存意图及限额快照。逻辑资源别名、多个资源贡献不扩充上限；取消释放，迟到结算归原接受日。 | `market/platform/ResourceFeedbackLimits`、`ResourceFeedbackService`、`ResourceController`、`ResourceService`，后台限额表单 |
| Spec P2：游戏接受日与实际开始日不同，跨日绕过两局上限 | 在保存 ARMED 的同一用户事务按实际开始的 Asia/Shanghai 日期占用日计数并保存 day_key。当天无名额则释放尚未开局的原资产／奖励预留。V18 根据原 started_at 重建旧日计数，不改原账户金额或支付窗口。 | `market/platform/GameService`，用户库 V18 |
| Spec P3：激活成本分子包含老用户、分母只含新用户 | 请求编号保存用户归属，使用同一新激活 cohort 的窗口内已确认成本计算平均值。全窗口成本继续单列；新增 cohort 成本、确认次数、未知次数与上界，报告契约升为 2 并写明口径。 | `market/platform/PlatformMetrics`，中央库 V18 指标定义 |
| Spec P4：支持续期误用兑换意图时间，到账前成果可被计入 | 账户发放事务记录 granted_at，并在重复请求／查询凭据中返回；中央兑换保存该事实。续期要求成果提交严格晚于原 GRANTED 批次的发放时间。旧批次缺失账户时间时保留未知，使用首次到账确认的保守边界，绝不使用 accepted_at／not_before 伪造发放时间。 | `api/dto/EntitlementReceiptDTO`，`account/asset/EntitlementLedger`，`market/platform/SupportService`、`PlatformMetrics` |
| Spec P5：未接受的 AI 请求让前端永久 busy | 空白内容本地拒绝；GET 查不到原请求时沿同一 requestId 和原内容重提 POST。数据库 `ai_request_gate` 串行化接受与拒绝，明确拒绝保存墓碑，迟到 POST 不能在 UI 清理后另行接受。网络未知继续保存原请求；迟到响应和流块核对原请求，不污染下一次调用。 | `chatbot/invocation/AiRequests`、`InvocationRepository`、`SharedInvocationService`、`AiInvocationController`，`web/src/platform.ts` |
| Spec P6：Key 限额校验错误后仍重提旧表单 | 创建前的数量／小数精度／单次≤日≤累计校验统一返回 KEY_NOT_ACCEPTED；前端只在这种明确未创建结果下删除原创建意图，允许改正后用新编号提交。响应未知时仍保留原编号，不重复建 Key；提示区分这两种结果。 | `auth/key/ApiKeyApplicationService`，`web/src/platform.ts` |

## 合并与迁移

V1–V17 原文保持不变。只追加：

- [中央库 V18](./sql/flyway/central/V18__review_resource_limits_and_grant_time.sql)：物理身份规范摘要唯一键、回馈限额政策与历史意图归属／确认金额、账户发放事实的中央投影、指标口径。
- [两用户库共同 V18](./sql/flyway/users/common/V18__review_request_gate_tool_result_and_grant_time.sql)：AI 请求门闩及原请求回填、MEDIUMTEXT、账户 grant 时间、按真实开始日重建游戏计数。

先合并源码与 API 契约，在暂停新接受和相关游戏恢复的条件下执行三库迁移，再逐步开放能力。初始化 tail 由 `scripts/sync-platform-init.py` 复制版本化来源；2026-10-03 交付时只生成该文件，不执行 SQL。

合并 `EntitlementLedger` 时保留验收树已有的 Clock seam 和构造器注入，将本轮 granted_at 记录叠加到其发放事务，并使用其已有 Clock 取得时间；不能用本树整文件覆盖。其余保留项继续以 [主交接文件](./ai-credit-platform-code-handoff.md) 为准。

旧运营物理身份没有规范摘要时，新模型调用和新资源提交保持关闭；原已接受调用继续沿原快照结算。迁移仅能识别原资源提交产生的规范地址身份，其他身份需要凭证参与核对：运营调用 `POST /api/v1/ai/operations/models/{原模型编号}/identity`，正文为 `{"evidence":"旧绑定核对依据"}`。该带审计动作支持已暂停模型，并在保留原物理 ID 的情况下补写规范摘要；后台“沿原模型归一供应商身份”表单接到同一路径。多个旧绑定逐个核对，不重新发布或改写旧模型版本。普通报价查询也可补写其原绑定，但剩余身份未完成时仍返回“旧物理资源身份尚未归一”。若发现同 Key 对应多个旧物理 ID，必须先暂停这些入口、核对和完成原在途凭据，再通过单独受控迁移核对累计成本和未来统一绑定；本轮代码拒绝冲突，不静默合并、删除或重新解释历史预算、供应商预留和账务记录。

回馈政策不自动授予默认额度。运营使用 `GET/POST /api/v1/platform/resources/limits` 分别发布：

```json
{
  "scopeType": "RESOURCE",
  "scopeId": "原 physical_id",
  "totalCredit": "10.000000",
  "dailyCredit": "1.000000",
  "expectedVersion": 0,
  "evidence": "额度批准依据"
}
```

贡献者政策将 `scopeType` 改为 `CONTRIBUTOR`、`scopeId` 改为原 user_id；两种范围均须发布。已有 HELD 和 CLAIMED 历史意图纳入上限，金额事实缺失时保守保留原上界。新正额回馈无法取得限额即拒绝接受，不影响旧意图取消和确认。下调额度不能低于已确认与在途占用；更新使用当前 expectedVersion，后台查询同时展示政策。

旧 GRANTED 批次没有可信历史时间，V18 用迁移观察时间作为保守到账确认边界，不追溯推断更早发放。已批准的续期意图保持原合同，新申请只能使用该边界之后提交并采纳的成果。新批次沿账户凭据记录的时间判断。

## 2026-10-03 交付时拟定的合并后专项清单（历史标准）

1. 同 Key、主机大小写／尾斜杠／`:443` 变体只能共用一份物理预算；旧身份归一、重复旧 ID、暂停及已接受调用恢复不扩大预算。
2. 三步分别提供接近 262144 UTF-8 字节的中文／emoji 回答；聚合超过 65535 字节仍完整保存。覆盖结果落库后账户响应丢失、重复恢复、重启与 owner 释放，不重复扣费。
3. 非流式和 SSE 的 `reasoning_content:null`、tool calls、usage-only chunk、完整 DONE 均可处理；畸形协议仍保留 UNKNOWN／USAGE_PENDING。
4. 原运营 HTTP 路径、JSON、角色、原版本不可改写、暂停与审计行为保持。应用服务加载在现有 market 扫描范围内，无新增服务或 market job 扫描。
5. 资源和贡献者并发触碰累计／单日末份限额；同 contributor 多资源、同 physical_id 多逻辑资源、旧在途纳入额度、自用／邀请排除、重复预留／取消／确认、午夜迟到结算不超额且不释放新日占用。
6. 23:59 接受、次日实际开始；与次日其他两局竞争，只能实际开始两局。原日名额不误占；失败开局沿原账务释放，V18 兼容已有 game 记录。
7. 同一窗口同时有老用户高成本和新用户低成本：总成本包含两者，激活平均仅用新 cohort；按币种检查未知上界、最小样本、数据截断与渠道筛选。
8. 支持批准后账户延迟发放：到账前提交的采纳成果不能续期，到账后新成果可以；重复账户请求返回同 granted_at；旧批次不伪造历史时间。
9. 空白输入、报价失效、chatbot 429、请求尚未到服务端、POST 响应丢失、刷新与并发恢复：明确拒绝可重新编辑，未知原请求只沿原编号恢复，上游至多一次；旧流／迟到 POST 不污染新请求。
10. Key 单次大于日额、日额大于累计额、负数和过精度返回 KEY_NOT_ACCEPTED；改正表单后成功。创建已提交而响应丢失时重提同编号只返回原 metadata。

上列保留 2026-10-03 的验收标准与原来源；接收树按综合计划登记实际代码、迁移、业务和浏览器覆盖。当前逐项结论、局部证据及尚未验证的外部正向标准见本轮覆盖记录，不能把这份历史清单读成当前全部未执行，也不能据此声称所有自然故障位置均已验证。
