# 14 面试自测

这章用于检验理解，不提供需要逐字背诵的长答案。每题先独立回答，再用“回答骨架”查漏。

## 1. 如何用一分钟介绍项目？

回答骨架：

- Big Market 是营销抽奖学习项目，固定拓扑为 7 个微服务。
- 主链路是登录、参与活动、策略抽奖、保存中奖记录、异步发奖。
- 核心设计是 DDD 分层、责任链与规则树、Redis 库存、Outbox 和幂等消费。
- 最后说明边界：它是可验证的学习系统，不宣称生产级高可用。

完整叙述见 [18-resume-project-deep-dive.md](18-resume-project-deep-dive.md)。

## 2. DDD 四层怎样落到代码？

| 层 | 职责 | 代表位置 |
| --- | --- | --- |
| trigger | 接收 HTTP、MQ、Job，做协议转换 | Controller、Consumer、Job |
| application | 编排一次完整用例 | `RaffleApplicationService` |
| domain | 表达业务规则和状态变化 | activity、strategy、award 等领域 |
| infrastructure | 实现数据库、Redis、MQ、RPC 端口 | Repository、Port 实现 |

关键点不是目录名称，而是领域层通过 Port/Repository 依赖抽象，不反向依赖基础设施实现。

## 3. 一次抽奖经过哪些步骤？

`RaffleApplicationService.executeDraw()` 的主线：

1. 创建或取得可用抽奖单，并扣减活动额度。
2. 调用策略领域得到候选奖品。
3. 保存中奖记录和 Outbox task。
4. 事务提交后投递 MQ，由 message-job 消费并履约。

若在保存中奖记录前失败，会释放已预占的奖品库存并回滚额度；记录保存后的履约失败交给补偿任务处理。

## 4. 责任链与规则树分别解决什么？

- 责任链回答“先选哪个候选奖品”：黑名单、权重、默认概率抽奖。
- 规则树回答“这个候选奖品最终能否发放”：次数锁、库存、兜底等奖后规则。

`AbstractRaffleStrategy.performRaffle()` 先执行责任链，再调用规则树。黑名单或权重命中并不意味着必然跳过规则树；只有奖品未配置规则树时，结果才原样返回。

## 5. 概率抽奖为什么接近 O(1)？

预装配阶段按最小中奖概率计算 `rateRange`，把奖品 ID 展开、洗牌后写入 Redis。抽奖阶段只需生成随机下标并读取一次映射，因此查询近似 O(1)。

`O1Algorithm` 的表长不是永远固定为 10000；只有 `rateRange <= 10000` 时才选择该算法。更大的范围使用 `OLogNAlgorithm`，通过累计概率区间二分查找。

## 6. 为什么要预热？

预热把概率展开和缓存装配从请求路径移出，降低单次抽奖的计算和数据库读取成本。代价是配置变更后必须重新装配，并处理缓存与数据库版本不一致的问题。

## 7. 如何防止奖品库存超卖？

规则树通过 Redis 原子扣减预占库存，成功后把更新写入延迟队列；`UpdateAwardStockJob` 再同步 MySQL。Redis 负责请求路径上的并发门禁，MySQL 保留持久化库存结果。

这不是“Redis 与 MySQL 实时强一致”，而是预占、异步落库和异常补偿组成的最终收敛方案。

## 8. Outbox 解决了什么问题？

业务记录和 task 在同一本地事务中提交，避免“业务成功但消息没有恢复依据”。提交后尝试发送 MQ：

- 成功：task 进入 `completed`。
- 失败或长时间停在 `create`：由 `SendMessageTaskJob` 重试。
- 达到上限：进入 `manual_pending`，等待人工处理。

Outbox 提供的是至少一次投递和可恢复性，不是 exactly-once；消费者仍需幂等。

## 9. 为什么积分奖还有二级 Outbox？

`SendAwardConsumer` 确认中奖记录后写入 `credit_award_task`，再由 `DispatchCreditAwardTaskJob` 调用 account-service。这样 account RPC 失败时仍有本地恢复依据。

因此 `user_award_record.award_state=completed` 只表示中奖记录侧已处理，不能单独证明积分已到账；还要核对 `credit_award_task` 和 account 积分流水。

## 10. 幂等键怎样设计？

原则是“一次业务事实对应一个稳定键”，并由唯一约束或状态机兜底。

| 场景 | 关键幂等标识 |
| --- | --- |
| 签到 | 用户、返利类型、日期组成的业务键 |
| Chat 扣费 | `chat_{userId}_{requestId}` |
| Chat 退款 | `chat_refund_{userId}_{requestId}` |
| SKU 兑换 | 用户、SKU、客户端复用的 `requestId` |
| 积分奖 | `award_order_id` |
| Outbox | `message_id` + 消费端业务键 |

重复键只有在代表同一业务事实时才是幂等；不同请求误用同一个键属于调用错误。完整目录见 [data-and-outbox.md](../data-and-outbox.md)。

## 11. 积分扣减如何防止余额变成负数？

更新 SQL 把条件放在数据库中：

```sql
UPDATE user_credit_account
SET available_amount = available_amount + #{adjustAmount}
WHERE user_id = #{userId}
  AND available_amount + #{adjustAmount} >= 0
```

影响行数为 0 时按余额不足处理。以用户为粒度的分布式锁减少同一账户的并发竞争，条件更新负责最终防线。

## 12. 分库分表怎样路由？

`HashDBRouterStrategy` 对 `userId` 取正整数 hash，再映射到 2 个库和每库 4 张表。同一用户稳定落到同一分片，使其账户、订单和流水可在单库事务中处理。

回答时也要指出代价：跨用户统计、扩容迁移和热点用户处理更复杂。

## 13. 七个服务为什么这样拆？

| 服务 | 边界 |
| --- | --- |
| gateway | 统一入口和路由 |
| auth | 登录、验签、注销 |
| admin | 平台配置 |
| market | 活动、策略、抽奖；返利保持为本地能力 |
| chatbot | Chat 编排和扣费 |
| message-job | MQ 消费、发奖和定时补偿 |
| account | 积分与额度 RPC |

拆分依据是业务职责、数据所有权和异步边界，而不是把每个领域对象都拆成服务。

## 14. 本地模式与 Docker 模式有什么差别？

本地 `dev/local/test` 可使用进程内 adapter，便于单体式学习；`docker` profile 通过远程 adapter 调 account-service。实现由启动配置决定，不在一次请求中动态切换，避免同一业务链路写入两个数据源。

## 15. 鉴权有哪些层次？

- 用户接口：JWT；服务端从 token 提取 `userId`，不信任请求体身份。
- 管理接口：静态运营 token 或 auth 当前会话／角色授权；平台配置要求 ADMIN，ERP 允许 ADMIN／OPERATOR，旧用户名白名单不授予 JWT 权限。
- 注销：Docker 环境使用共享 Redis 黑名单；本地内存实现不跨进程同步。

Redis 黑名单不可用时采用 fail-fast 或 fail-closed，避免安全能力静默降级。

## 16. RabbitMQ 与 XXL-Job 如何分工？

RabbitMQ 承担低延迟事件通知；XXL-Job 负责扫描数据库或 Redis 中仍未收敛的任务。常见 Job 包括消息补偿、奖品库存同步、SKU 库存同步和积分奖派发。

MQ 是正常路径，Job 是恢复路径，两者共同构成可观测、可补偿的异步闭环。

## 17. 项目的主要一致性边界是什么？

- 同一数据库内：用本地事务和唯一约束。
- Redis 与 MySQL：原子预占后异步同步。
- 跨服务：Outbox、RPC 幂等和状态机。
- 无法自动恢复：进入 `manual_pending` 或失败状态，暴露给人工处理。

不要把这些机制概括成“强一致”或“绝不丢消息”。

## 18. 如果继续改进，优先做什么？

先从可验证的风险出发，而不是罗列技术名词：

1. 修正当前 XXL seed 静态漏扫，核对 CI Node 与打包插件版本边界。
2. 对升级后的同一产物复跑 fresh／secure／浏览器完整验收。
3. 补真实供应商成功付费、资源正向到账与成熟 cohort 的外部证据。
4. 有明确目标时做容量压测，确认 Redis、数据库分片和 MQ 的瓶颈。
5. 持久身份、配置 hash 并发控制和 HTTP／RPC 追踪已有实现；容灾／多副本与生产 SLO 仍需独立环境和目标。

## 自测标准

每题能在 60～90 秒内说清“问题、机制、边界”，并能指出一个对应类或表，即算掌握。说不清代码落点时，回到 [09-code-map.md](09-code-map.md)；说不清完整链路时，回到 [19-resume-code-walkthrough-and-interview.md](19-resume-code-walkthrough-and-interview.md)。
