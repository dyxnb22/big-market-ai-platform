# 13 DDD 架构与设计模式

本章只回答两个问题：业务代码放在哪一层，以及各设计模式解决了什么变化。

## 四层如何协作

```text
HTTP / MQ / Job
      │
      ▼
trigger          接收请求、鉴权、参数与协议转换
      │
      ▼
application      编排一次完整用例
      │
      ▼
domain           执行业务规则与状态变化
      │ Port / Repository
      ▼
infrastructure   实现 MyBatis、Redis、MQ、RPC、ES
```

| 层 | 典型代码 | 不应承担的职责 |
| --- | --- | --- |
| trigger | Controller、Consumer、Job | 核心业务判断 |
| application | `RaffleApplicationService` | 数据库和 RPC 细节 |
| domain | activity、strategy、award、credit、rebate | 依赖具体基础设施实现 |
| infrastructure | Repository、Port 实现、配置类 | 决定业务规则 |

判断分层是否合理，不看类名是否带 `Service`，而看依赖方向：领域层定义自己需要的接口，基础设施层负责实现。

## Domain 内部结构

以 activity 域为例：

```text
domain/activity/
├── adapter/
│   ├── port/          对外能力抽象
│   └── repository/    数据访问抽象
├── model/
│   ├── aggregate/     事务一致性边界
│   ├── entity/        有身份和生命周期的对象
│   └── valobj/        描述状态或类型的值
├── service/           领域规则
└── application/       用例编排
```

`CreatePartakeOrderAggregate` 把活动总、月、日额度与抽奖单组织成一次参与活动的整体；`ActivityPartakeOrderSupport` 在一个本地事务中保存它们。聚合根不是简单的数据集合，而是业务一致性边界。

Port 用于隔离跨边界调用。例如 `IStrategyDecisionPort` 只声明“根据抽奖因子取得奖品”，领域层不关心它最终是进程内调用还是 RPC。当前策略决策走 market 内部实现；account 写入则由 profile 选择本地或远程 adapter。

## 模式 1：模板方法

位置：`AbstractRaffleActivityPartake`、`AbstractRaffleStrategy`。

适合“流程固定，个别步骤变化”的场景。例如参与活动固定经过状态校验、获取订单、额度处理和保存；父类控制顺序，子类实现变化点。它避免多个实现各自复制整段主流程。

阅读时关注两件事：父类保证了哪些不变量，子类允许改变哪些步骤。不要只因为存在抽象类，就把它称作模板方法。

## 模式 2：责任链

位置：`strategy/service/rule/chain/`。

责任链负责选择候选奖品：

```text
rule_blacklist → rule_weight → rule_default
```

- 黑名单命中时返回配置的兜底奖品。
- 权重规则按用户积分匹配一个奖品子集。
- 前面都未接管时，由默认节点按完整概率表抽奖。

节点按策略配置动态组装，并使用 prototype scope，避免复用 Bean 时污染 `next` 引用。责任链的价值是让前置规则可以独立增删和排序。

## 模式 3：规则树

位置：`strategy/service/rule/tree/`。

责任链给出候选奖品后，`DecisionTreeEngine` 根据奖品关联的树继续判断次数锁、库存和兜底。节点返回 `ALLOW` 或 `TAKE_OVER`，引擎据此选择下一条边。

| 对比 | 责任链 | 规则树 |
| --- | --- | --- |
| 解决的问题 | 选择候选奖品 | 判断候选奖品最终如何发放 |
| 结构 | 线性传递 | 条件分支 |
| 配置 | `strategy.rule_models` | `rule_tree*` 三张表 |
| 扩展方式 | 增加或调整链节点 | 增加节点与边 |

当前入口始终先走责任链，再尝试执行规则树；奖品没有配置树时，才直接返回候选结果。

## 模式 4：策略模式

位置：`activity/service/quota/policy/`。

积分兑换和返利赠送都能创建 SKU 订单，但交易过程不同。`ITradePolicy` 统一入口，工厂根据 `OrderTradeTypeVO` 选择实现：

- `CreditPayTradePolicy`：需要扣减积分。
- `RebateNoPayTradePolicy`：无需支付。

策略模式把“选择哪个流程”和“流程如何执行”分开，新增交易类型时不用在主流程里继续堆条件分支。

## 模式 5：适配器与 Port

同一业务能力在不同部署模式下可能有不同实现。以 account 为例：

```text
领域/应用调用统一接口
        │
        ├── dev/local/test → 本地实现
        └── docker         → account-service RPC 实现
```

实现由 Spring profile 在启动时确定，不在请求执行中临时切换。这样既保留本地学习的便利，也明确 Docker 拓扑中的服务边界。

适配器与策略模式都能替换实现，但关注点不同：策略模式表达业务选择；适配器负责把外部能力转换成内部需要的接口。

## 模式 6：Outbox

位置：`AwardRepository`、`CreditRepository`、`BehaviorRebateRepository` 及 task 表。

Outbox 处理“数据库已提交，但消息发送失败”的双写问题：

```text
本地事务：业务记录 + task(create)
                │
                ▼
事务提交后发送 MQ
   ├── 成功 → completed
   └── 失败 → fail → Job 有界重试 → manual_pending
```

它保证业务提交后仍有发送依据，但允许重复投递，所以消费者必须使用业务唯一键和状态机幂等。积分奖还有 `credit_award_task` 二级 Outbox：中奖记录侧完成不等于 account 已入账。

完整状态与重试规则见 [data-and-outbox.md](../data-and-outbox.md)。

## 读代码时怎样判断模式是否有价值

对每个模式问四个问题：

1. 它隔离了哪一种变化？
2. 不使用它，哪些代码会重复或耦合？
3. 它引入了什么额外复杂度？
4. 当前项目是否真的存在两个以上实现或变化方向？

能结合具体类回答这四问，才算理解；只记住模式名称没有意义。
