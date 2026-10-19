# 03 架构总览

> 服务端口、职责与核心流程的权威表见 [`../MICROSERVICES.md`](../MICROSERVICES.md)。就绪边界见 [`../LEARNING-FREEZE.md`](../LEARNING-FREEZE.md)。本文保留总览图与前端要点，避免与 MICROSERVICES 重复维护服务清单。

## 架构图

```mermaid
flowchart TD
    Web["big-market-web\n(静态 HTML/CSS＋JS/TS)"] --> Gateway["gateway:8080"]
    Gateway --> Auth["auth-service:8081"]
    Gateway --> Admin["admin-service:8082"]
    Gateway --> Market["market-service:8083"]
    Gateway --> Chatbot["chatbot-service:8084"]
    Market --> Account["account-service:8086"]
    Chatbot -->|"原 Chat 扣退 HTTP"| Market
    Chatbot -->|"新平台资产 RPC"| Account
    Market -->|"本地策略 + 返利"| Embedded["market 内部领域能力"]
    Market --> MQ["RabbitMQ"]
    MQ --> MessageJob["message-job-service:8085"]
    MessageJob -->|"credit_award_task"| Account
    MessageJob -->|"注册／回调"| XXL["XXL-Job Admin"]
    XXL -->|"调度"| MessageJob
    Auth --> Redis["Redis"]
    Market --> MySQL["MySQL"]
    Auth --> MySQL
    Account --> MySQL
    Chatbot --> MySQL
    MessageJob --> MySQL
    Admin --> Nacos["Nacos"]
    Chatbot --> Nacos
    Market --> Nacos
    Metrics["Prometheus/Grafana"] -->|"抓取／查看指标"| Gateway
```

> **说明：** 默认 Compose 含七个后端应用（8080-8086）与静态 Web（5173）。策略／返利固定在 market 内部；`SendAwardConsumer`（message-job）写积分 outbox，dispatcher 再调 account。2026-10-13 已核对本地复用环境的抽奖入账等回归，未重跑完整 acceptance、fresh／secure 或浏览器；历史 main／扩展验收不能代表后续升级产物，见 LEARNING-FREEZE。

## 主要职责（摘要）

| 组件 | 要点 |
| --- | --- |
| Gateway | 路由、trace、Resilience4j fallback |
| Auth | 持久账号／角色／版本会话、JWT 签发／校验／吊销，注册默认关闭 |
| Market | raffle / activity / strategy / ERP HTTP / Nacos runtime switches；不扫 `trigger.job`/`listener` |
| Message-job | RabbitMQ 消费者 + XXL-Job（含积分 outbox 派发） |
| Account | 积分／配额、奖励凭据、P/G 预留与权益 Dubbo |
| Admin | 平台配置；`GET .../public/display` 公开只读 |
| Web | 原生 HTML/CSS＋JS/TS，Vite 输出静态页面，API 经 `8080` |

共享库：`domain` / `infrastructure` / `api` / `types` / starters。模块边界见 [04-module-or-service-boundaries.md](04-module-or-service-boundaries.md)。

## 前端与公开配置

`big-market-web` 启动流程要点：

1. `query_stage_activity_id` 按渠道/来源解析 `activityId`。
2. `GET /api/v1/admin/config/public/display?activityId=` 取标题、文案、`chatbotEnabled`。
3. 按 `chatbotEnabled` 控制 Chatbot；消息渲染用 DOMPurify。
4. 抽奖记录与积分流水由服务端查询（`query_user_award_record_by_token` /
   `query_user_credit_order_by_token`，进入活动／钱包工作区时按需加载）；聊天历史仍在
   `localStorage`，JWT 在 `sessionStorage`。
5. 登录后工作台使用可回退／重载的 hash 导航，六个工作区为概览、AI 对话、活动与奖励、钱包与流水、使用账单、账户设置。

## 基础设施

本地中间件：`docs/dev-ops/docker-compose-environment.yml`。应用容器：`docker-compose.yml`。启动步骤：[16-local-setup.md](16-local-setup.md)。
