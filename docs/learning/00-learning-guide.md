# 00 学习路径总纲

每个单元都按同一节奏进行：提出问题、追代码、观察结果、留下笔记。配套练习见 [20-hands-on-workbook.md](20-hands-on-workbook.md)。

## 先分清证据边界

- **已验证：** 对应日期／产物实际执行过的构建、acceptance 或 E2E；历史结果不自动覆盖当前版本。
- **代码能力：** 当前代码实现了某个 Job、状态或保护机制。
- **未验证：** 当前升级后尚未重跑的完整 acceptance、fresh／secure／浏览器，以及生产 HA／容量；10 月 4 日扩展验收另有对应历史证据。

最新结论以 [`LEARNING-FREEZE`](../LEARNING-FREEZE.md) 为准。

## 主线课程

| 单元 | 要回答的问题 | 阅读 | 动手与过关标准 |
| --- | --- | --- | --- |
| 0. 运行基线 | `reuse`、`fresh`、`secure` 分别证明什么？ | [16](16-local-setup.md)、[`LEARNING-FREEZE`](../LEARNING-FREEZE.md) | 记录环境、命令、结果和未执行项；不把 health 当业务验收 |
| 1. 系统拓扑 | 8080～8086 分别是谁？调用边界在哪里？ | [03](03-architecture-overview.md)、[04](04-module-or-service-boundaries.md)、[08](08-technical-stack.md) | 凭记忆画拓扑；解释 trigger 源码在 market/message-job 中的运行归属 |
| 2. 登录鉴权 | JWT 在哪里签发、校验和吊销？ | [01](01-url-request-flows.md) 登录部分、[05](05-authentication-and-authorization.md) | 完成 login → verify → logout → verify；说明内存吊销为何不能跨服务 |
| 3. 抽奖主链路 | 额度、选奖、库存、中奖记录分别在哪一步发生？ | [01](01-url-request-flows.md) 抽奖部分、[02](02-business-flows-and-diagrams.md)、[09](09-code-map.md) | 画出 Controller → application → strategy → award → MQ；区分同步返回、发奖和入账 |
| 4. 策略算法 | 责任链、规则树、概率表分别解决什么？ | [12](12-raffle-strategy-algorithm.md)、[13](13-ddd-and-design-patterns.md) | 画“候选奖 → 后置校验”流程；解释 O(1) 与 O(log n) 的取舍 |
| 5. 数据与事务 | 配置、分片数据和 Outbox 存在哪里？ | [15](15-data-model.md)、[`data-and-outbox`](../data-and-outbox.md) | 沿 `award_order_id` 找中奖记录、发奖任务和积分流水；整理业务键目录 |
| 6. 一致性 | 系统如何把重复调用收敛为一次业务效果？ | [06](06-high-concurrency-scenarios.md)、[07](07-failure-degradation-and-resilience.md) | 为积分奖或 Chat 扣退画状态机；标出 SUCCESS/REJECTED/UNKNOWN 和人工态 |
| 7. 排障 | 抽中后积分没到账，应从哪里开始查？ | [10](10-troubleshooting.md)、[`operations-checklist`](../operations-checklist.md) | 按业务键写排障顺序；区分 task、award、credit task 与账户流水的证明范围 |
| 8. 扩展链路 | 签到、兑换、Chat、配置如何复用主设计？ | [02](02-business-flows-and-diagrams.md)、[当前平台机制](../ai-credit-platform.md) | 用“入口→鉴权→编排→存储→补偿→结果”模板完成一条当前支线 |
| 9. 设计取舍 | 为什么采用 Dubbo、Outbox、Redis 库存和分库分表？ | [11](11-key-design-decisions.md)、[13](13-ddd-and-design-patterns.md) | 每项写清选择、收益、代价和边界 |
| 10. 项目表达 | 如何准确讲项目而不夸大？ | [18](18-resume-project-deep-dive.md)、[14](14-interview-qa.md)、[19](19-resume-code-walkthrough-and-interview.md) | 完成 30 秒、2 分钟和一条 5 分钟深挖；明确未验证范围 |

## 静态阅读路线

不启动 Docker 也可以完成单元 1～6：

```bash
rg '<module>' pom.xml
rg '@(Get|Post|Request)Mapping' big-market-*/src/main/java
rg 'executeDraw|performRaffle|saveUserAwardRecord' big-market-*/src/main/java
rg '@RabbitListener|@XxlJob|outBusinessNo|awardOrderId|messageId' big-market-*/src/main/java
./scripts/validate-microservices-runtime-safety.sh
```

静态阅读不能替代 Context、运行时注册、数据库终态和浏览器验收。

## 学习笔记模板

```text
问题：
入口与鉴权：
应用编排与领域规则：
状态变化与异步边界：
幂等键与重试者：
最终成功的核对点：
执行命令与结果：
仍未验证的部分：
```

## 结课自测

- [ ] 能默画七服务拓扑并标出同步、异步边界。
- [ ] 能从 `draw_by_token` 追到最终积分流水。
- [ ] 能解释责任链、规则树和概率表的不同职责。
- [ ] 能用具体业务键解释幂等与有界重试。
- [ ] 能区分静态校验、health、smoke、E2E 和 acceptance。
- [ ] 能主动说明方案代价与项目边界。
