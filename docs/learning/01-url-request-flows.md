# 01 URL 请求流程

## big-market-web 页面

用户端与管理端为原生 HTML/CSS＋JS/TS 多页面，使用 Vite 构建静态产物；尚未采用 React／Vue。

| 页面 | 文件 | 说明 |
| --- | --- | --- |
| 用户工作台 | `big-market-web/index.html` + `app.js` + `src/console-*.ts` | 概览、AI 对话、活动与奖励、钱包、账单、设置；活动 ID 从服务端解析 |
| 登录 | `big-market-web/login.html` + `login.js` + `login-common.js` | 调用 `/api/v1/auth/login` |
| 管理端 | `big-market-web/admin.html` + `admin.js` | 平台配置、活动文案、Chatbot 开关 |
| 管理登录 | `big-market-web/admin-login.html` + `admin-login.js` + `login-common.js` | 管理员入口 |
| 注册 | `big-market-web/register.html` + `src/register.ts` | 由服务端注册开关控制，默认关闭 |
| 平台扩展／运营 | `big-market-web/platform.html` / `platform-admin.html` + `src/platform*.ts` | 共享 AI／Key、游戏、资源与社区；业务 storage／admissions 按开关启用 |

前端在解析 `activityId` 后调用公开展示配置 API，并根据 `chatbotEnabled` 控制 Chatbot 入口。

## URL 总览

| URL | Method | 入口 | 鉴权 | 主业务 |
| --- | --- | --- | --- | --- |
| `/api/v1/auth/login` | POST | `AuthAccessController.login` | 账号密码 | 生成 JWT |
| `/api/v1/auth/verify` | GET | `AuthAccessController.verify` | Authorization | 校验 JWT |
| `/api/v1/auth/logout` | POST | `AuthAccessController.logout` | Authorization | 撤销 jti |
| `/api/v1/raffle/activity/query_stage_activity_id` | GET | `RaffleActivityController.queryStageActivityId` | 未见拦截 | 渠道/来源查上架活动 |
| `/api/v1/raffle/activity/armory` | GET | `RaffleActivityController.armory` | OperationalAuthInterceptor | 活动和策略预热 |
| `/api/v1/raffle/activity/draw_by_token` | POST | `RaffleActivityController.draw` | TokenAuthInterceptor | 抽奖 |
| `/api/v1/raffle/activity/calendar_sign_rebate_by_token` | POST | `RaffleActivityController.calendarSignRebateByToken` | TokenAuthInterceptor | 签到返利 |
| `/api/v1/raffle/activity/is_calendar_sign_rebate_by_token` | POST | `RaffleActivityController.isCalendarSignRebateByToken` | TokenAuthInterceptor | 查今日是否签到 |
| `/api/v1/raffle/activity/query_user_activity_account_by_token` | POST | `RaffleActivityController.queryUserActivityAccount` | TokenAuthInterceptor | 查抽奖额度 |
| `/api/v1/raffle/activity/query_sku_product_list_by_activity_id` | POST | `RaffleActivityController.querySkuProductListByActivityId` | 未见拦截 | 查可兑换 SKU |
| `/api/v1/raffle/activity/query_user_credit_account_by_token` | POST | `RaffleActivityController.queryUserCreditAccountByToken` | TokenAuthInterceptor | 查积分 |
| `/api/v1/raffle/activity/query_user_award_record_by_token` | POST | `RaffleActivityController.queryUserAwardRecordsByToken` | Controller `AuthenticatedUserSupport` | 查中奖记录（服务端抽奖历史，含发奖状态） |
| `/api/v1/raffle/activity/query_user_credit_order_by_token` | POST | `RaffleActivityController.queryUserCreditOrdersByToken` | Controller `AuthenticatedUserSupport` | 查积分流水（服务端积分账本） |
| `/api/v1/raffle/activity/credit_pay_exchange_sku_by_token` | POST | `RaffleActivityController.creditPayExchangeSku` | TokenAuthInterceptor | 积分兑换抽奖次数 |
| `/api/v1/raffle/activity/chat_credit_deduct_by_token` | POST | `RaffleActivityController.chatCreditDeductByToken` | TokenAuthInterceptor | AI Chat 扣积分 |
| `/api/v1/internal/raffle/activity/chat_credit_refund_by_token` | POST | `InternalChatCreditController.chatCreditRefundByToken` | `X-Chat-Internal-Token` + 用户 JWT | AI Chat 内部退积分，不对普通前端开放 |
| `/api/v1/internal/raffle/activity/chat_credit_mark_refund_pending_by_token` | POST | `InternalChatCreditController.chatCreditMarkRefundPendingByToken` | `X-Chat-Internal-Token` + 用户 JWT | 退款失败后登记待补偿状态 |
| `/api/v1/raffle/strategy/strategy_armory` | GET | `RaffleStrategyController.strategyArmory` | OperationalAuthInterceptor | 策略装配 |
| `/api/v1/raffle/strategy/query_raffle_award_list_by_token` | POST | `RaffleStrategyController.queryRaffleAwardListByToken` | TokenAuthInterceptor | 查奖品和解锁状态 |
| `/api/v1/raffle/erp/*` | GET/POST | `ErpOperateController` | OperationalAuthInterceptor + Controller 内 `AdminAccessService` | 运营查询/上架 |
| `/api/v1/admin/config/*` | GET/POST | `AdminConfigController` | AdminAuthInterceptor | 平台配置 |
| `/api/v1/admin/config/public/display` | GET | `AdminConfigController.publicDisplay` | 无（`WebMvcConfig` 排除 AdminAuth） | 活动展示配置与 Chatbot 开关（`activityId` 查询参数） |
| `/api/v1/chatbot/ask` | POST | `ChatbotController.ask` | 有扣费时需要 token | AI Chat |

## 网关请求流

```mermaid
flowchart TD
    Client["Client / big-market-web"] --> Gateway["big-market-gateway:8080"]
    Gateway --> Trace["TraceIdGlobalFilter"]
    Trace --> Route{"Path route"}
    Route -->|/auth/**| Auth["auth-service:8081"]
    Route -->|/admin/**| Admin["admin-service:8082"]
    Route -->|/chatbot/**| Chatbot["chatbot-service:8084"]
    Route -->|/api/**| Market["market-service:8083"]
    Auth --> Resp["Response"]
    Admin --> Resp
    Chatbot --> Resp
    Market --> Resp
    Route -->|downstream failure| Fallback["/fallback/{service} code=0007"]
```

## 登录流程

- URL: `/api/v1/auth/login`
- 入口：`AuthAccessController.login`
- 领域服务：`AuthService.createToken`
- 请求/响应：`LoginRequestDTO` / `LoginResponseDTO`
- 数据访问：Auth 查询 `big_market.auth_user`；本地/验收种子由 `app.auth.seed-users` 提供，启动时哈希后写入表。
- 边界：没有公开注册或密码找回；演示账号仍是固定的学习夹具。

```mermaid
sequenceDiagram
    participant C as Client
    participant A as AuthAccessController
    participant L as LoginApplicationService
    participant DB as auth_user / PasswordEncoder
    participant S as AuthService
    C->>A: POST /auth/login userId/password
    A->>L: login(userId,password)
    L->>DB: find userId + verify password hash
    DB-->>L: active user / no match
    L->>S: createToken(userId)
    S-->>A: JWT(openId,jti,exp)
    A-->>C: LoginResponseDTO
```

## 注销流程

- URL: `/api/v1/auth/logout`
- 入口：`AuthAccessController.logout`
- 领域服务：`ITokenRevocationService.revoke(jti, expiresAt)`
- Auth header: 支持 `Bearer <jwt>`（`JwtTokenUtils` 统一解析）
- 数据写入: Redis key `jwt:revoked:{jti}`（Docker 栈）或进程内 Map（本地默认）
- 失败行为: Redis 写入失败时 `logout` 返回错误，不返回成功；Redis 模式但无 `RedissonClient` 时服务启动 fail-fast

```mermaid
sequenceDiagram
    participant C as Client
    participant A as AuthAccessController
    participant R as ITokenRevocationService
    participant Redis as Redis
    participant M as market-service AuthService
    C->>A: POST /auth/logout Authorization Bearer jwt
    A->>A: extractJti + expiresAt
    A->>R: revoke(jti, expiresAt)
    R->>Redis: SET jwt:revoked:{jti} TTL
    A-->>C: SUCCESS
    Note over C,M: 后续请求
    C->>M: POST draw_by_token Authorization
    M->>R: isRevoked(jti) via checkToken
    R-->>M: true
    M-->>C: TOKEN_ERROR
```

## 抽奖流程

- URL: `/api/v1/raffle/activity/draw_by_token`
- 入口：`RaffleActivityController.draw(String token, ActivityDrawRequestDTO)`
- 应用编排：`RaffleApplicationService.executeDraw`
- 领域调用：`IRaffleActivityPartakeService.createOrder`、`IStrategyDecisionPort.performRaffle`、`IAwardFulfillmentPort.saveUserAwardRecord`
- 持久化：`ActivityPartakeOrderSupport.saveCreatePartakeOrderAggregate`、`AwardRepository.saveUserAwardRecord`
- 存储/消息：MySQL、Redis、RabbitMQ `send_award`
- 鉴权：`TokenAuthInterceptor` 校验 JWT，将 `userId` 写入 request attribute。

```mermaid
flowchart TD
    A["用户点击抽奖"] --> B["Gateway /market route"]
    B --> C["TokenAuthInterceptor 校验 Authorization"]
    C --> D["RaffleActivityController.draw_by_token"]
    D --> E["RaffleApplicationService.executeDraw"]
    E --> F["PartakeService 创建/复用抽奖单并扣额度"]
    F --> G["StrategyDecisionPort 执行策略"]
    G --> H["AwardFulfillmentPort 保存中奖记录"]
    H --> I["AwardRepository 写 user_award_record + task"]
    I --> J["RabbitMQ send_award"]
    J --> K["返回 awardId/awardTitle/awardIndex"]
```

```mermaid
sequenceDiagram
    participant C as Client
    participant I as TokenAuthInterceptor
    participant R as RaffleActivityController
    participant A as RaffleApplicationService
    participant P as PartakeService
    participant S as StrategyDecisionPort
    participant W as AwardFulfillmentPort
    participant DB as MySQL/Redis
    participant MQ as RabbitMQ
    C->>I: POST draw_by_token Authorization
    I->>R: userId attribute
    R->>A: executeDraw(userId, activityId)
    A->>P: createOrder
    P->>DB: 扣额度/写抽奖单
    A->>S: performRaffle
    S->>DB: 查策略/扣奖品库存
    A->>W: saveUserAwardRecord
    W->>DB: 写中奖记录/任务
    W->>MQ: publish send_award
    A-->>R: award result
    R-->>C: Response
```

## 签到返利流程

- URL: `/api/v1/raffle/activity/calendar_sign_rebate_by_token`
- 入口：`RaffleActivityController.calendarSignRebateByToken`
- 领域服务：`BehaviorRebateService.createOrder`
- 持久化：`BehaviorRebateRepository.saveUserRebateRecord`
- MQ Consumer: `RebateMessageConsumer`
- 幂等: 先查 `rebateReadAdapter.isCalendarSignRebate`，并通过唯一索引冲突返回已签到。

```mermaid
flowchart TD
    A["用户签到"] --> B["JWT 校验得到 userId"]
    B --> C["生成 outBusinessNo=yyyyMMdd"]
    C --> D{"今日订单是否存在"}
    D -->|存在| E["返回已签到 + 当前积分"]
    D -->|不存在| F["创建返利订单和 task"]
    F --> G["发布 send_rebate"]
    G --> H["RebateMessageConsumer"]
    H --> I{"rebateType"}
    I -->|integral| J["CreditRepository 增积分"]
    I -->|sku| K["ActivityQuotaOrderSupport 增额度"]
    J --> L["返回签到成功"]
    K --> L
```

## 积分兑换 SKU 流程

- URL: `/api/v1/raffle/activity/credit_pay_exchange_sku_by_token`
- 入口：`RaffleActivityController.creditPayExchangeSku`
- 领域/适配器：`IAccountQuotaWriteAdapter.createOrder`、`IAccountCreditWriteAdapter.createOrder`、`IAccountQuotaWriteAdapter.updateOrder`
- 持久化：`ActivityQuotaOrderSupport.doSaveCreditPayOrder`、`CreditRepository.saveUserCreditTradeOrder`
- 重要机制: SKU 库存按 `outBusinessNo` 建立预占 ledger，积分明确拒绝时幂等恢复 Redis 与 MySQL/队列；未知结果保留订单等待对账，发货失败由 MQ/XXL 补偿。

```mermaid
flowchart TD
    A["用户用积分兑换抽奖次数"] --> B["JWT userId 覆盖请求 userId"]
    B --> C["生成 outBusinessNo"]
    C --> D["创建 SKU 订单/扣库存"]
    D --> E["创建积分扣减订单"]
    E -->|成功| F["同步完成额度发货 updateOrder"]
    E -->|明确 REJECTED| G["幂等 restoreActivitySkuStock"]
    E -->|UNKNOWN| J["保留 wait_pay 与原库存预占\n沿原号查询／对账"]
    F --> H["返回兑换成功"]
    G --> I["返回业务错误"]
```

## AI Chat 流程

- URL: `/api/v1/chatbot/ask`
- 入口：`ChatbotController.ask`
- AI 调用：`provider=deepseek` 且配置 apiKey 时调用 DeepSeek HTTP API，否则使用本地 fallback。
- 内部调用：扣费走用户接口 `chat_credit_deduct_by_token`；退款与登记 pending 走
  `/internal/raffle/activity/*`，同时携带用户 JWT 和 `X-Chat-Internal-Token`。普通前端没有公开退款面。

```mermaid
sequenceDiagram
    participant C as Client
    participant Bot as ChatbotController
    participant M as Market credit API
    participant AI as DeepSeek/localFallback
    C->>Bot: POST /chatbot/ask
    Bot->>Bot: 读取平台配置 enabled/cost/provider
    Bot->>M: query credit / deduct credit
    M-->>Bot: balance
    Bot->>AI: ask message
    alt AI success
        AI-->>Bot: answer
        Bot-->>C: success + balance
    else AI failed after deduction
        Bot->>M: refund credit
        Bot-->>C: failed + refunded
    end
```

Chat 幂等键包含用户维度：扣费为 `chat_{userId}_{requestId}`，退款为
`chat_refund_{userId}_{requestId}`。远程扣费结果为 UNKNOWN 时保留
`deducting` 交给对账；退款失败则进入 `pending`，由 message-job 有界重试。

## 公开展示配置流

- URL: `/api/v1/admin/config/public/display?activityId={id}`
- 入口：`AdminConfigController.publicDisplay`
- 鉴权：无需管理员 token；`WebMvcConfig` 排除 `/api/*/admin/config/public/**`
- 网关：走现有 `/admin/**` 路由
- 前端：`big-market-web/app.js` 的 `resolveActivityId()` → `loadDisplayConfig()`
- 响应：`title`、`copy`、`state`、`chatbotEnabled`

```mermaid
sequenceDiagram
    participant W as big-market-web
    participant G as Gateway
    participant M as market-service
    participant A as admin-service
    W->>G: GET query_stage_activity_id
    G->>M: 解析 activityId
    M-->>W: activityId
    W->>G: GET admin/config/public/display?activityId=
    G->>A: publicDisplay
    A-->>W: title/copy/chatbotEnabled
    W->>W: applyChatbotGate + 更新活动标题
```

## ERP / Admin 配置流

- ERP/armory：由 **market-service** 的 `OperationalAuthInterceptor` 调用 `AdminAccessService`，支持独立 `X-Admin-Token`，或 auth 当前版本／状态确认的 ADMIN／OPERATOR JWT；旧白名单不赋予权限。Controller 执行业务，不重复鉴权；Dubbo 入口由 `DubboRpcAuthSupport` 显式校验后委托业务。运行时开关由 Admin 发布到 Nacos。
- Admin Config：`AdminAuthInterceptor` 仅在 **admin-service** 拦截 `/api/*/admin/**`；`AdminConfigController` 读写 `PlatformConfigService`（`public/display` 除外）。

```mermaid
flowchart TD
    A["管理员请求"] --> B{"目标路径"}
    B -->|/admin/**| C["admin-service\nAdminAuthInterceptor"]
    B -->|/raffle/erp/**\narmory| D["market-service\nOperationalAuthInterceptor"]
    C --> E["AdminConfigController"]
    D --> F{"鉴权方式"}
    F -->|X-Admin-Token| G["AdminAccessService"]
    F -->|Authorization JWT| G
    G --> H["ERP / armory 业务"]
    E --> I["平台配置 / public/display"]
```
