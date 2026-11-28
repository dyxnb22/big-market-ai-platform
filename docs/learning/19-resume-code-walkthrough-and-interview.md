# 19 代码走读与表述纠偏

本文只做两件事：给出代码走读顺序，指出容易说错的地方。项目叙事见 [18](18-resume-project-deep-dive.md)，通用问答见 [14](14-interview-qa.md)。

## 1. 30 分钟主链路

按顺序打开以下代码，不要横向浏览整个仓库：

1. `RaffleActivityController.draw`
2. `RaffleActivityFacade.draw` → `RaffleDrawApplicationService.draw`
3. `RaffleApplicationService.executeDraw`
4. `AbstractRaffleActivityPartake.createOrder`
5. `AbstractRaffleStrategy.performRaffle`
6. `AwardService.saveUserAwardRecord` → `AwardDispatchSupport`
7. `SendMessageTaskJob` → `SendAwardConsumer`
8. `DispatchCreditAwardTaskJob` → account RPC

每一步只记录四项：输入、状态变化、输出、失败后的接手者。

## 2. 活动与 DDD 边界

### 走读路径

```text
RaffleApplicationService.executeDraw
  → IRaffleActivityPartakeService.createOrder
  → IStrategyDecisionPort.performRaffle
  → IAwardFulfillmentPort.saveUserAwardRecord
```

activity 只依赖 Port，不直接依赖策略和奖品实现。对应适配器：

| Port | 实现 | 委托对象 |
| --- | --- | --- |
| `IStrategyDecisionPort` | `LocalStrategyDecisionPort` | `IRaffleStrategy` |
| `IAwardFulfillmentPort` | `LocalAwardFulfillmentPort` | `AwardService` |
| `IActivityAccountPort` | local / docker Profile 实现 | 本地仓储或 account RPC |

### 额度真正在哪里扣

`executeDraw` 只调用 `createOrder`。继续进入：

```text
AbstractRaffleActivityPartake.createOrder
  → 复用未使用的 create 订单，或
  → doFilterAccount
  → doSavePartakeOrder
```

- `dev/local/test`：`LocalActivityAccountPort`，额度与订单走本地事务/账本。
- `docker`：`RemoteActivityAccountPort`，先用订单号幂等扣减 account 配额，再写本地订单；写单失败触发回滚，UNKNOWN 写待对账任务。

### 失败补偿

`RaffleApplicationService` 只有在中奖记录尚未落库时才补偿额度。若奖品库存已预占且中奖记录未保存，同时释放库存；中奖记录已保存则保留中奖事实，不能再返还额度。

### 易错表述

| 容易说错 | 准确表述 |
| --- | --- |
| “executeDraw 直接扣额度” | 它编排 `createOrder`，扣减发生在账户 Port/仓储中 |
| “DDD 就是按目录分包” | 关键是 Port 倒置依赖和聚合事务边界 |
| “trigger 是独立服务” | trigger 是源码模块；HTTP/RPC 在 market，listener/job 在 message-job |

## 3. 概率表与算法选择

### 走读路径

```text
StrategyArmoryDispatch.assembleLotteryStrategy
  → AbstractStrategyAlgorithm.assembleLotteryStrategy
  → O1Algorithm / OLogNAlgorithm
  → StrategyAwardCacheSupport
```

装配过程：读取 `strategy_award`、缓存库存、装配默认概率表，再按 `rule_weight` 装配子集表。

算法选择在 `StrategyArmoryDispatch`：

- `rateRange <= 10000`：`O1Algorithm`，展开、洗牌后存为索引表。
- `rateRange > 10000`：`OLogNAlgorithm`，避免 Redis 中出现过大的展开表。

抽奖阶段根据随机数读取已装配数据，不再现场计算奖品概率。

### 关键 Redis Key

定义在 `Constants.RedisKey`，实现在 `StrategyAwardCacheSupport`：

| 用途 | 前缀 |
| --- | --- |
| 概率表 | `big_market_strategy_rate_table_key_` |
| 概率范围 | `big_market_strategy_rate_range_key_` |
| 算法选择 | `strategy_armory_algorithm_key_` |
| 奖品库存 | `strategy_award_count_key_` |

### 易错表述

| 容易说错 | 准确表述 |
| --- | --- |
| “多线程装配 O(1) 概率表” | O(1) 表顺序装配；线程用于部分 O(log n) 查找和异步 Job |
| “每次抽奖都算概率” | 概率在 armory 阶段预装配，抽奖读取表 |
| “概率表 Key 就是 award_count” | `rate_table` 是概率表，`award_count` 是库存 |

## 4. 责任链与规则树

### 走读路径

```text
AbstractRaffleStrategy.performRaffle
  → DefaultChainFactory.openLogicChain
  → BlackList / RuleWeight / DefaultLogicChain
  → DefaultRaffleStrategy.raffleLogicTree
  → DecisionTreeEngine
  → RuleLock / RuleStock / RuleLuckAward
```

责任链从策略 `rule_models` 装配，尾部固定追加 `rule_default`。节点使用 Prototype scope，避免不同策略共享可变的 `next` 引用。

规则树从 `rule_tree`、`rule_tree_node`、`rule_tree_node_line` 读取。`DecisionTreeEngine` 根据节点结果选择 ALLOW 或 TAKE_OVER 边。

当前代码中，责任链给出的所有候选奖都会调用 `raffleLogicTree`；只有候选奖未配置规则树时才直接返回。黑名单或权重接管因此仍受库存规则约束。

### 易错表述

| 容易说错 | 准确表述 |
| --- | --- |
| “责任链和规则树都是过滤器” | 链负责候选奖分流，树负责后置校验与兜底 |
| “权重命中后跳过规则树” | 当前代码仍调用规则树；未配置树时才原样返回 |
| “权重是规则树节点” | 权重在责任链；次数锁和库存在树中 |
| “库存不足直接报错” | 库存节点沿规则边进入幸运奖兜底 |

## 5. Outbox 与积分奖终态

### 第一层 Outbox

```text
AwardService.saveUserAwardRecord
  → UserAwardRecordAggregate
  → AwardDispatchSupport 本地事务：
       insert user_award_record
       insert task
       user_raffle_order create → used
  → 事务后发送 MQ
```

task 的数据库状态：

```text
create → completed
   └→ fail → completed / manual_pending
```

`SendMessageTaskJob` 扫描 `fail`，以及超时仍为 `create` 且到达重试时间的任务。领域枚举可能写 `complete`，数据库完成值以 `completed` 为准。

### 第二层 Outbox

```text
SendAwardConsumer
  → AwardCreditGrantSupport
  → 同事务：award_state=completed + credit_award_task(pending)
  → DispatchCreditAwardTaskJob
  → account RPC
  → credit_award_task(dispatched) + user_credit_order
```

沿同一个 `award_order_id` 核对这条链。`award_state=completed` 只证明发奖任务已被持久化接管，不能单独证明积分入账。

### 易错表述

| 容易说错 | 准确表述 |
| --- | --- |
| “MQ 事务消息” | 本项目使用本地 Outbox + 补偿 Job |
| “Outbox 保证 exactly-once” | 投递可重复，消费端按业务键幂等；自动重试有上限 |
| “task completed 代表发奖完成” | 只表示该 MQ 消息已发送 |
| “award completed 代表积分到账” | 还要检查 credit task 与账户流水 |

## 6. 库存预占、确认与释放

```text
RuleStockLogicTreeNode
  → reserveStock：Redis DECR，生成 reservation
  → 中奖记录落库成功：confirm，进入回写队列
  → 落库前失败：release，Redis INCR
  → 落库后 confirm 失败：写 strategy_award_stock_confirm_task
  → StrategyAwardStockConfirmJob 补偿
```

落库后的确认失败不能直接 release，否则可能既保留中奖记录又把库存放回，造成重复售出。MySQL 回写由 `UpdateAwardStockJob` 处理，并通过持久化 ledger 保证重复队列事件不会重复扣减。

## 7. 面试前检查

- 能在 30 分钟内按第 1 节顺序走完代码。
- 能指出每个跨服务步骤的业务幂等键。
- 能区分抽奖成功、发奖接管、积分到账三个状态。
- 能说明 local 与 docker 的账户 Port 差异。
- 能主动纠正“多线程预装配”“exactly-once”“completed 即到账”等夸大表述。

需要快速问答时查 [14-interview-qa.md](14-interview-qa.md)；Outbox 状态与幂等键以 [`data-and-outbox`](../data-and-outbox.md) 为准。
