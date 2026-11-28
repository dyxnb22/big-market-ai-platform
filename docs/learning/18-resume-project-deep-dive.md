# 18 项目讲解：从主链路到设计亮点

本文把项目整理成一条可口述的故事。技术细节回到对应专题，代码锚点见 [19](19-resume-code-walkthrough-and-interview.md)。

## 1. 一句话介绍

Big Market 是一个基于 DDD 的营销抽奖平台：活动域编排参与和额度，策略域用 Redis 概率表、责任链和规则树完成选奖，奖品与积分链路通过 Outbox、幂等键和补偿任务处理异步失败。

## 2. 一次抽奖发生了什么

```text
draw_by_token
  → RaffleActivityController
  → RaffleActivityFacade / RaffleDrawApplicationService
  → RaffleApplicationService.executeDraw
      ① createOrder：创建或复用抽奖单，消费额度
      ② performRaffle：责任链选候选奖，规则树校验次数与库存
      ③ saveUserAwardRecord：中奖记录与 task 同事务落库
  → RabbitMQ send_award
  → SendAwardConsumer（message-job）
  → credit_award_task
  → DispatchCreditAwardTaskJob
  → account RPC / user_credit_order
```

同步请求在中奖结果返回时结束；发奖和积分入账继续异步执行。因此“抽奖成功”“发奖已接管”“积分已入账”是三个不同状态。

## 3. 亮点一：DDD 边界

| 领域 | 职责 | 关键对象 |
| --- | --- | --- |
| activity | 活动参与、额度、抽奖单、跨域编排 | `RaffleApplicationService`、`CreatePartakeOrderAggregate` |
| strategy | 概率表、责任链、规则树、奖品库存预占 | `AbstractRaffleStrategy`、`StrategyArmoryDispatch` |
| award | 中奖记录、发奖 Outbox、奖品分发 | `AwardService`、`UserAwardRecordAggregate` |
| credit | 积分账户与流水 | `CreditAdjustService`、`TradeAggregate` |

解耦不是简单分包，而是两点：

1. activity 通过 `IStrategyDecisionPort`、`IAwardFulfillmentPort` 调用其他领域，不依赖具体实现。
2. 聚合定义本地事务边界，例如额度与抽奖单、中奖记录与 task 分别同事务提交。

代价是接口和适配器数量增加；边界较小、变化很少的逻辑未必需要同等复杂度。

## 4. 亮点二：Redis 概率表

活动装配阶段先读取奖品概率与库存：

```text
strategy_award
  → 缓存奖品库存
  → 装配默认概率表
  → 按 rule_weight 装配子集概率表
  → 写入 Redis
```

抽奖阶段只生成随机下标并读取 Redis：

| 范围 | 算法 | 取舍 |
| --- | --- | --- |
| `rateRange <= 10000` | `O1Algorithm` | 展开为索引表，读取 O(1)，占用更多内存 |
| `rateRange > 10000` | `OLogNAlgorithm` | 避免超大 Hash，以查找计算换内存 |

准确表述是“活动装配时预热概率表”。O(1) 概率表本身不是多线程装配；线程池主要出现在 O(log n) 大表查找和库存异步回写。

## 5. 亮点三：责任链与规则树

| 阶段 | 解决的问题 | 典型节点 |
| --- | --- | --- |
| 责任链 | 先选哪个候选奖品 | 黑名单、积分权重、默认概率表 |
| 规则树 | 候选奖品能否发放 | 次数锁、库存、幸运奖兜底 |

责任链产出的候选奖仍会进入 `raffleLogicTree`；奖品未配置规则树时才原样返回。这样黑名单或权重路径也不会绕过库存校验。

链节点使用 Prototype scope，因为节点保存 `next` 引用；若使用单例，不同策略的链可能互相污染。

## 6. 亮点四：Outbox 与库存

### 消息 Outbox

中奖记录、task 和抽奖单状态在同一本地事务中提交，事务后发送 MQ：

```text
create → completed
   └→ fail → 到点重试 → completed / manual_pending
```

`SendMessageTaskJob` 扫描失败或超时未确认的任务。投递可能重复，消费者必须按 `message_id`、`award_order_id` 等业务键幂等。Outbox 提供可恢复的至少一次投递，不提供端到端 exactly-once。

积分奖还有第二层 Outbox：

```text
SendAwardConsumer
  → 同事务更新中奖记录并写 credit_award_task(pending)
  → DispatchCreditAwardTaskJob
  → account RPC
  → dispatched / failed
```

`award_state=completed` 只表示发奖流程已持久化接管。确认积分到账还要检查 `credit_award_task=dispatched` 和 `user_credit_order`。

### 奖品库存

```text
Redis 原子预占
  → 成功后确认并进入延迟队列
  → UpdateAwardStockJob 回写 MySQL
```

Redis 控制实时并发，MySQL 保存持久化投影。中奖记录落库前失败可以释放预占；落库后确认失败不能直接释放，而是写补偿任务，避免重复发奖。

## 7. 两分钟项目介绍

> 我做的是一个营销抽奖平台。系统按 DDD 划分活动、策略、奖品和积分领域，由活动应用服务编排抽奖主链路，跨域通过 Port 隔离。
>
> 性能方面，活动上线时把概率表预热到 Redis，小概率范围使用 O(1) 查表，范围过大切换 O(log n)。规则分两层：责任链负责黑名单、权重等候选奖分流，规则树负责次数锁和库存校验。
>
> 可靠性方面，中奖记录和待发消息同事务写入 Outbox，失败由 message-job 有界重试，消费端按业务键幂等；积分奖再经过 `credit_award_task` 派发到 account。库存由 Redis 原子预占、Job 异步回写 MySQL。自动恢复超过上限会进入人工处理，不把它包装成 exactly-once 或生产级高可用。

## 8. 表达边界

| 不准确 | 更准确 |
| --- | --- |
| “DDD 就是按包拆分” | “通过 Port 倒置依赖，通过聚合定义事务边界” |
| “多线程预装配 O(1) 概率表” | “概率表预装配；线程池用于部分查找与异步任务” |
| “Outbox 保证消息绝不丢、绝不重” | “可恢复的至少一次投递，消费端幂等，失败可转人工” |
| “award completed 就是积分到账” | “还要核对 credit task 和账户流水” |
| “Redis 与 MySQL 强一致” | “Redis 控制热点库存，MySQL 异步追平” |

继续学习：[12 抽奖算法](12-raffle-strategy-algorithm.md)、[13 DDD](13-ddd-and-design-patterns.md)、[`data-and-outbox`](../data-and-outbox.md)。
