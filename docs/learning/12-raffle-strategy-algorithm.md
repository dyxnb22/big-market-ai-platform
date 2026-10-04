# 12 抽奖策略算法

抽奖分两步：责任链选出候选奖品，规则树判断候选奖品能否发放。

```text
用户 + 策略
  → 责任链：黑名单 / 权重 / 默认概率表
  → 候选 awardId
  → 规则树：次数锁 / 库存 / 幸运奖兜底
  → 最终奖品
```

入口是 `AbstractRaffleStrategy.performRaffle()`。当前代码会把责任链产出的所有候选奖交给 `raffleLogicTree`；奖品没有配置规则树时才直接返回。

## 1. 活动装配

`StrategyArmoryDispatch` 在 armory 阶段读取 `strategy_award`：

1. 将各奖品剩余库存写入 Redis。
2. 根据最小概率计算整数 `rateRange`。
3. 装配默认概率表。
4. 若配置 `rule_weight`，为每个权重奖品子集再装一张表。

装配把概率计算移出抽奖热点路径。抽奖时只生成随机数并读取已经装好的数据。

## 2. O(1) 与 O(log n)

`StrategyArmoryDispatch` 以 10000 为阈值选择算法：

| 条件 | 算法 | 实现 |
| --- | --- | --- |
| `rateRange <= 10000` | `O1Algorithm` | 按概率重复填入奖品 ID、打乱、存成 `index → awardId` |
| `rateRange > 10000` | `OLogNAlgorithm` | 保存区间结构，避免超大展开表 |

例如 `rateRange=10000`：

| 奖品 | 概率 | 表中格数 |
| --- | ---: | ---: |
| 101 | 1% | 100 |
| 102 | 5% | 500 |
| 103 | 94% | 9400 |

`O1Algorithm.dispatchAlgorithm` 在 `[0, rateRange)` 生成随机下标，然后从 Redis Hash 取出奖品 ID。它用内存换取 O(1) 查询；范围过大时切到 O(log n) 控制内存。

概率表 Key 与库存 Key 不同：概率表使用 `big_market_strategy_rate_table_key_`，库存使用 `strategy_award_count_key_`。

## 3. 责任链：选择候选奖品

典型顺序：

```text
rule_blacklist → rule_weight → rule_default
```

| 节点 | 行为 |
| --- | --- |
| `BlackListLogicChain` | 命中黑名单时选择配置的兜底候选奖 |
| `RuleWeightLogicChain` | 精确匹配当前积分值，在对应奖品子集表中抽取 |
| `DefaultLogicChain` | 从默认概率表抽取 |

权重规则示例：

```text
4000:102,103,104,105 5000:102,103,104,105,106,107
```

当前使用 `AnalyticalEqual`，用户分值必须与 4000、5000 等键精确相等才命中；代码中虽保留区间匹配实现，但未启用。

链节点使用 Prototype scope。节点保存 `next` 引用，若使用单例，不同策略构建的链可能互相覆盖。

## 4. 规则树：校验候选奖品

规则树来自：

- `rule_tree`：树与根节点。
- `rule_tree_node`：节点及配置值。
- `rule_tree_line`：节点之间的条件边。

典型结构：

```text
                rule_lock
              /           \
       达到门槛             未达到
          /                   \
    rule_stock          rule_luck_award
      /     \
   有库存   无库存
     |        \
   原奖品   rule_luck_award
```

| 节点 | 行为 |
| --- | --- |
| `RuleLockLogicTreeNode` | 检查今日抽奖次数，未解锁则转幸运奖 |
| `RuleStockLogicTreeNode` | Redis 原子预占库存；成功保留原奖，失败转幸运奖 |
| `RuleLuckAwardLogicTreeNode` | 返回配置的兜底奖品 |

`ALLOW` / `TAKE_OVER` 是树边语义，不能脱离具体节点机械翻译成“成功/失败”。

## 5. 库存预占与落库

```text
RuleStockLogicTreeNode
  → Redis DECR，生成 reservation
  → 中奖记录保存成功：confirm，进入延迟队列
  → 保存前失败：release，恢复 Redis
  → UpdateAwardStockJob：幂等回写 MySQL
```

Redis 负责热点并发控制，MySQL 保存持久化投影。确认失败会进入补偿任务，不能直接释放已产生中奖记录的库存。

代码入口：`StrategyArmoryDispatch`、`O1Algorithm`、`DefaultChainFactory`、`DecisionTreeEngine`、`RuleStockLogicTreeNode`。
