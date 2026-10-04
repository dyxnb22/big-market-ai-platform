# 02 业务流程与业务机制

## 业务域

当前代码实现营销抽奖平台，包含活动、策略、账户额度、积分、返利、发奖、运营、AI Chat 等业务。

主要角色：

- 普通用户：登录、签到、兑换抽奖次数、抽奖、查询账户/奖品、使用 AI Chat。
- 管理员/运营：查询抽奖订单、上架活动、动态配置、平台配置。
- 系统任务：MQ 消费、XXL-Job 补偿、库存异步落库。

## 业务总流程

```mermaid
flowchart TD
    A["用户登录"] --> B["获得 JWT"]
    B --> C["查询上架活动/奖品/额度"]
    C --> D{"是否有抽奖次数"}
    D -->|没有| E["签到返利或积分兑换 SKU"]
    E --> F["获得积分或抽奖额度"]
    F --> G["发起抽奖"]
    D -->|有| G
    G --> H["校验活动状态/日期/额度"]
    H --> I["创建或复用抽奖单"]
    I --> J["执行策略规则链/规则树"]
    J --> K["扣奖品库存并生成中奖结果"]
    K --> L["写中奖记录 + 发奖任务"]
    L --> M["MQ 异步发奖"]
    M --> N["奖品完成或失败"]
```

## 机制 1：活动装配和策略预热

- 作用：运营把活动与策略配置加载进缓存，减少抽奖时的数据库访问。
- 代码：`RaffleActivityController.armory`、`ActivityArmory`、`StrategyArmoryDispatch`。
- 数据：活动、SKU、策略、奖品、规则表和 Redis 缓存。
- 鉴权：Controller 不重复写鉴权逻辑；market-service 的
  `OperationalAuthInterceptor` 保护活动/策略 armory，要求 `X-Admin-Token` 或管理员 JWT。

```mermaid
flowchart TD
    A["运营/系统触发 armory"] --> B["校验 activityId"]
    B --> C["装配活动 SKU 库存到 Redis"]
    C --> D["按 activityId 找 strategyId"]
    D --> E["装配策略概率表/规则缓存"]
    E --> F["返回装配成功"]
```

## 机制 2：签到返利

- 作用：用户每天签到获得积分或 SKU 返利。
- 代码：`RaffleActivityController.calendarSignRebate`、`BehaviorRebateService`、`BehaviorRebateRepository`、`RebateMessageConsumer`。
- 数据：`user_behavior_rebate_order`、task/outbox、`user_credit_account` 或活动额度表。
- 幂等：`outBusinessNo=yyyyMMdd`；重复签到返回已签到。

```mermaid
stateDiagram-v2
    [*] --> NotSigned
    NotSigned --> RebateOrderCreated: 首次签到
    RebateOrderCreated --> MessageSent: publish send_rebate
    MessageSent --> Credited: 积分/SKU入账
    NotSigned --> Signed: 唯一索引冲突或已存在订单
    Credited --> Signed
```

## 机制 3：积分兑换抽奖次数

- 作用：用户用积分购买活动 SKU，增加抽奖额度。
- 代码：`RaffleActivityController.creditPayExchangeSku`、`ActivityQuotaOrderSupport.doSaveCreditPayOrder`、`CreditRepository.saveUserCreditTradeOrder`、`CreditAdjustSuccessConsumer`。
- 数据：活动订单、积分订单、账户额度。
- 失败：积分明确拒绝时按业务号幂等恢复 SKU 预占；结果未知时保留订单等待对账，发货失败由 MQ/XXL 补偿。

```mermaid
flowchart TD
    A["用户选择 SKU 兑换"] --> B["检查 JWT 和 sku"]
    B --> C["创建活动订单并扣 SKU 库存"]
    C --> D{"积分是否足够"}
    D -->|足够| E["写积分扣减订单"]
    E --> F["发出 credit_adjust_success"]
    F --> G["完成活动订单/增加额度"]
    D -->|不足或扣减失败| H["恢复 Redis SKU 库存"]
    H --> I["返回积分不足或错误"]
```

## 机制 4：抽奖

- 作用：用户消耗一次活动额度，按策略和规则抽出奖品。
- 代码：`RaffleApplicationService.executeDraw`、`AbstractRaffleActivityPartake`、`DefaultRaffleStrategy`、`AwardRepository.saveUserAwardRecord`。
- Business validations: 活动状态 open、活动日期、额度足够、抽奖单未使用。
- 状态：`user_raffle_order` 从 create 变为 used；失败时标记 failed 或回滚额度。

```mermaid
stateDiagram-v2
    [*] --> Create: 创建抽奖单
    Create --> Used: 写中奖记录成功并标记已使用
    Create --> Failed: 策略/发奖前异常后补偿
    Used --> [*]
    Failed --> [*]
```

## 机制 5：发奖

- 作用： 抽中奖品后异步完成奖品发放。
- 代码： `AwardRepository.saveUserAwardRecord`、`SendAwardConsumer`（**message-job**）、`AwardService.distributeAward`、`AwardCreditGrantSupport` / `DispatchCreditAwardTaskJob`。
- 数据： `user_award_record`、shared `task` outbox、默认 Docker 下积分奖另写 `credit_award_task`；或外部 OpenAI 额度。
- 异步： `send_award` MQ → message-job 消费。
- 边界： 外部 OpenAI 额度网关失败依赖异常和任务补偿；`award_state=completed` 不单独证明账户已入账。权威细节：[`docs/data-and-outbox.md`](../data-and-outbox.md)。
- 用户可见性: 工作台「活动与奖励」中的最近抽奖经 `query_user_award_record_by_token`
  读 `user_award_record` 并展示发放中／发放已接管／发放失败。
  completed 仅证明持久接管，不能单独宣称积分已到账；「钱包与流水」经
  `query_user_credit_order_by_token` 读账户的 `user_credit_order`，最终入账还需核对
  原 outbox 与对应交易。扩展奖励的“已到账”由 account 操作凭据确认。

```mermaid
flowchart TD
    A["中奖记录 + task Outbox"] --> B["发布 send_award"]
    B --> C["SendAwardConsumer\n(message-job)"]
    C --> D{"奖品类型"}
    D -->|积分 + Docker 默认 outbox| E["写 credit_award_task"]
    E --> F["DispatchCreditAwardTaskJob"]
    F --> G["account RPC 入账"]
    D -->|积分 + outbox 关闭| H["直接写用户积分账户"]
    D -->|OpenAI额度| I["调用外部额度网关"]
    E --> J["user_award_record\naward_state=completed\n表示已被发奖流程持久化接管"]
    H --> J
    I --> J
    G --> K["user_credit_order / balance\n才证明积分账户效果"]
```

## 机制 6：运营上架和查询

- 作用：管理员查询 ES 订单、查看上架列表，并把 `raffle_activity_stage` 从 `create` 改为 `active` 后触发 armory。
- 代码：`ErpOperateController`、`RaffleActivityStageService`、`ESUserRaffleOrderRepository`。
- 鉴权：`X-Admin-Token` 或管理员 JWT。
- 数据：ES 查询和 `raffle_activity_stage` 状态。活动开闭状态位于 `raffle_activity.state`，两者不要混淆。
- ES 同步原理见 [17-canal-es-sync.md](17-canal-es-sync.md)。

## 机制 7：AI Chat 积分消费

- 作用：用户使用 AI Chat 前扣积分，AI 调用失败则退款。
- 代码：`ChatbotController.ask`、`RaffleActivityController.chatCreditDeductByToken`、`InternalChatCreditController.chatCreditRefundByToken`。
- 数据：积分账户、积分流水和 `chat_credit_session`。
- 幂等：requestId 与用户共同组成 `chat_{userId}_{requestId}` 和
  `chat_refund_{userId}_{requestId}`，避免不同用户使用相同 requestId 时冲突。

```mermaid
flowchart TD
    A["用户提问"] --> B{"Chatbot enabled?"}
    B -->|否| C["返回关闭提示"]
    B -->|是| D{"是否收费"}
    D -->|收费| E["查询余额并扣积分"]
    D -->|免费| F["直接调用 AI/local"]
    E --> G{"AI 调用成功?"}
    F --> G
    G -->|成功| H["返回回答和余额"]
    G -->|失败且已扣费| I["退还积分"]
    I --> J["返回失败和退还后余额"]
```
