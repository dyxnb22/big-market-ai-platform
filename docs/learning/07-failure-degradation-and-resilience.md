# 07 故障、降级与回滚

## 网关韧性

网关熔断在下游不可用时返回统一 JSON 响应。

代码路径：

- `big-market-gateway/src/main/resources/application.yml`
- `big-market-gateway/src/main/java/com/dyx/market/gateway/fallback/FallbackController.java`
- `big-market-gateway/src/main/java/com/dyx/market/gateway/filter/TraceIdGlobalFilter.java`

```mermaid
flowchart TD
    Client["Client / big-market-web"] --> Gateway["Gateway route"]
    Gateway --> Healthy{"下游健康?"}
    Healthy -->|是| Service["下游服务"]
    Healthy -->|否| Fallback["FallbackController code=0007"]
```

前端 `big-market-web` 在网关或业务错误时通过 toast 提示；`loadDisplayConfig` 失败时回退默认活动标题，不阻断主流程。

## 抽奖回滚

抽奖编排失败且额度已消耗时，应用服务记录失败订单路径，并通过配置的账户端口恢复额度。

代码路径：

- `big-market-domain/src/main/java/com/dyx/market/domain/activity/application/RaffleApplicationService.java`
- `big-market-domain/src/main/java/com/dyx/market/domain/activity/adapter/port/IActivityAccountPort.java`
- `big-market-infrastructure/src/main/java/com/dyx/market/infrastructure/adapter/port/LocalActivityAccountPort.java`
- `big-market-account-service/src/main/java/com/dyx/market/account/application/AccountQuotaApplicationService.java`
- `big-market-account-service/src/main/java/com/dyx/market/account/provider/AccountQuotaServiceRPC.java`
- `big-market-message-job-service/src/main/java/com/dyx/market/message/job/config/WriteAdapterLocalConfig.java`

## 任务重试与 MQ 失败

Repository 在业务事务中写入 task/outbox 行。MQ 发送成功则标记完成；发送失败保留可重试 task 状态供 XXL-Job 扫描。

代码路径：

- `big-market-infrastructure/src/main/java/com/dyx/market/infrastructure/adapter/repository/AwardRepository.java`
- `big-market-infrastructure/src/main/java/com/dyx/market/infrastructure/adapter/repository/CreditRepository.java`
- `big-market-infrastructure/src/main/java/com/dyx/market/infrastructure/adapter/repository/BehaviorRebateRepository.java`
- `big-market-trigger/src/main/java/com/dyx/market/trigger/job/SendMessageTaskJob.java`
- `big-market-message-job-service/src/main/java/com/dyx/market/message/job/config/RabbitMQDlqConfig.java`

## 积分退款

Chatbot 扣费在 AI 调用失败时显式退款。退款请求以
`chat_refund_{userId}_{requestId}` 为幂等键；退款接口位于内部路由，并额外校验
`X-Chat-Internal-Token`。失败会登记 `pending`，message-job 用 CAS 状态机做有界重试，
超过上限进入 `manual_pending`。

代码路径：

- `big-market-chatbot-service/src/main/java/com/dyx/market/chatbot/ChatbotController.java`
- `big-market-trigger/src/main/java/com/dyx/market/trigger/http/RaffleActivityController.java`
- `big-market-infrastructure/src/main/java/com/dyx/market/infrastructure/adapter/repository/CreditRepository.java`

前端的聊天记录保存在 `localStorage`；积分流水由
`query_user_credit_order_by_token` 从服务端 `user_credit_order` 查询，不能用本地展示代替账本终态。

## 运营回滚

本地回滚先核对接受中的操作，修改 outbox 行为前停止派发 Job；关闭新接受时保留 storage／恢复，再按原凭据核对。执行见 [运维](../operations-checklist.md)，切换合同见 [迁移指南](../platform-migration.md#暂停与回滚)。

## 高风险变更区域

项目为学习稳定而维护。涉及积分、额度、奖品或返利语义的变更，需 DDL 评审、冒烟测试、幂等检查与回滚验证后方可视为完成。

| 区域 | 风险原因 | 学习处理方式 |
| --- | --- | --- |
| 远程额度扣减 | RPC 超时后结果可能未知，不能假定“恰好一次” | 保持账本幂等；区分 SUCCESS / REJECTED / UNKNOWN，UNKNOWN 交给对账 |
| Award-credit outbox | 奖品完成从直写变为异步派发 | 保持 DDL、dispatcher 与重复键行为有文档 |
| 各领域 task outbox | 改变任务归属与重试面 | 保持 outbox DDL 引用与共享 task 派发路径有文档 |
| DLQ 重放 | 自动重放可能重复积分或发奖 | 保持 DLQ 日志；重放前需人工幂等评审 |
| 真实用户体系 | 持久化凭证、身份与会话版本改变认证依赖 | 当前已实现；保留原账务 userId，种子不覆盖既有权限；实际验证见 LEARNING-FREEZE |

回滚原则：

- 服务路由与写适配器选择优先用配置回滚。
- 保留幂等键：`out_business_no`、`award_order_id`、`message_id`、`requestId` 及额度账本键。
- 修改 outbox 归属前先停止派发 Job。
- 任何重试或回滚练习后，核对账户余额、额度剩余、中奖记录与 task 状态。

维护约束见 [数据与一致性](../data-and-outbox.md#维护约束)，启用／回滚见 [迁移指南](../platform-migration.md)。
