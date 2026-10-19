# 微服务架构

维护固定拓扑、运行归属与核心调用边界。版本见 [技术栈](./technology-stack.md)，
验证见 [基线](./LEARNING-FREEZE.md)，业务规则见 [平台机制](./ai-credit-platform.md)。

## 服务与模块

| 服务 | 默认端口 | 运行职责 |
| --- | ---: | --- |
| gateway | 8080 | 路由、入口限流、trace、Resilience4j fallback |
| auth | 8081 | 持久身份／角色／版本会话、JWT、API Key |
| admin | 8082 | Nacos 平台配置 API、公开 display |
| market | 8083 | 抽奖／活动、策略／返利本地能力、奖励／奖池、游戏／社区／增长 Owner |
| chatbot | 8084 | 原 Chat 与共享 AI、模型／供给、usage／成本、SSE 与工具 Owner |
| message-job | 8085 | MQ、XXL、Outbox、各 Owner 原操作恢复 |
| account | 8086 | 积分／配额、P/G 预留、Key 窗口、奖励／权益 RPC |
| Web | 5173 | Vite 静态多页面，nginx 代理到 gateway；开发可用独立 Vite 端口 |

根 `docker-compose.yml` 是应用入口，secure overlay 调整同一拓扑的凭据／profiles。
没有额外 strategy／rebate／fulfillment Provider 进程。

共享 domain、infrastructure、api、types、trigger、management 与 starters 是 JAR；
`big-market-migration-runner` 是显式 Flyway CLI，不是第八个后端服务。
根项目及依赖模块组成当前 20-module reactor。

- market 激活 trigger.http／rpc／application／support／adapter，排除 job／listener。
- message-job 激活 trigger.job／listener 和所需 application，排除 HTTP／普通 trigger RPC。
- strategy／rebate 通过 market 本地 Port／adapter；奖品积分经 message-job 本地
  `credit_award_task` 派发，Docker 积分／额度写入 account RPC。
- 本地／test 适配器用于单进程学习；其事务边界不代表 Docker 的跨 JVM 原子性。
- 配置／表归属见 [ownership](./microservices-dao-ownership.md)，跳转索引见
  [代码地图](./learning/09-code-map.md)。

## 核心链路

```mermaid
flowchart TD
    Web[Web] --> Gateway[gateway]
    Gateway --> Auth[auth]
    Gateway --> Admin[admin]
    Gateway --> Market[market]
    Gateway --> Bot[chatbot]
    Bot -->|原 Chat 扣退 HTTP| Market
    Bot -->|新资产 RPC| Account[account]
    Market -->|额度／积分 RPC| Account
    Market --> MQ[RabbitMQ]
    MQ --> Job[message-job]
    Job -->|奖品积分 outbox／账户凭据| Account
    Job -->|平台原操作恢复 RPC| Market
    Job -->|AI／工具恢复 RPC| Bot
    Job -->|注册／回调| XXL[XXL Admin]
    XXL -->|调度| Job
```

| 流程 | 同步边界与异步结果 |
| --- | --- |
| 登录／权限 | auth 数据库凭证与 Argon2id → JWT；调用方检查吊销并查询当前会话，auth 失败即拒绝 |
| 抽奖 | Controller → RaffleApplicationService → account 配额 → 本地策略／库存 → 中奖与 task 同用户事务 |
| 原积分奖 | send_award → message-job 写 credit_award_task → XXL → account 原业务号入账 |
| 签到／任务奖励 | 原事实／事件核对 → market 资格与预算 → reward_grant → account operation → market 确认 |
| 有限奖池 | 发布持有最坏预算；参与／中奖固定版本与原票据，budget_credit 不再建 legacy 积分任务 |
| 原 Chat | SQL 调用意图／报价快照 → market 扣费 → 上游 → 原会话退款／对账；旧业务号不改 |
| 共享 AI／工具 | 持久请求 → 资产／Key／物理供给预留 → 单次尝试 → 结果／usage → 原操作结算 |
| 社区／资源／游戏 | 业务 Owner 保存证据／来源／预算；message-job 按 Owner 合同确认和恢复 |

HTTP 抽奖结果、MQ ACK、award completed 与账户到账是不同事实；
完整终态和补偿见 [数据与一致性](./data-and-outbox.md)。

## 数据、配置与公开查询

中央 `big_market` 与两个用户库位于同一 MySQL；logical Owner 与已登记的共享写／读
例外并存，没有独立物理故障域。先选用户库，再开始该服务的本地事务；
market 请求与 account RPC 不在同一个事务。

Admin Nacos publish 是配置提交点，以 content hash 乐观并发控制。
SDK empty tenant 为权威写目标，JDBC fail-closed 确认并镜像 public twin；
Redis 仅重试通知，失败返回 notificationPending，不回滚已提交配置。
服务刷新完整 DataId，空／删除／非法开关回安全默认值，listener／启动读取负责收敛。

用户中奖／积分历史来自 MySQL／account RPC，最多 50 条并按当前用户授权；
原 Chat 与新 AI 各读自身账单。ES ERP 跨用户订单搜索已移除，没有同能力替代接口，
残留 Canal 示例不属于当前启动入口。公开 display／报价不等于供应商健康或接受账单。

## 变更入口

启动／profiles／XXL 与 replay：[运维](./operations-checklist.md)；
SQL／启用／回滚：[迁移指南](./platform-migration.md)；
具体业务合同：[平台机制](./ai-credit-platform.md)；
课堂解释：[学习课程](./learning/README.md)。
