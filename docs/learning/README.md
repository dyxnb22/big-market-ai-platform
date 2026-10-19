# Big Market 学习课程

沿着真实请求学习本项目：先看服务边界，再追抽奖主链路，最后理解并发、一致性与故障恢复。

## 从这里开始

1. 阅读 [00-learning-guide.md](00-learning-guide.md)，选择学习路线。
2. 按 [16-local-setup.md](16-local-setup.md) 启动项目；资源不足时可先走静态阅读路线。
3. 用 [20-hands-on-workbook.md](20-hands-on-workbook.md) 完成练习并记录结果。
4. 找代码用 [09-code-map.md](09-code-map.md)，排查运行问题用 [10-troubleshooting.md](10-troubleshooting.md)。

章节按主题编排；已移除 ES 的第 17 课一并删除，其余编号保留以便旧学习笔记继续使用。
工具版本统一见 [技术栈](../technology-stack.md)，启动／练习从第 16／20 课开始。

## 学习路线

| 路线 | 顺序 |
| --- | --- |
| 快速了解（3～4 小时） | 16 → 03 → 01（登录/抽奖/发奖）→ 12 → 07 → 11 |
| 完整学习 | 按 [00-learning-guide.md](00-learning-guide.md) 的单元顺序 |
| 面试复习 | 18 → 11 → 14 → 19；不熟的知识点返回对应技术课 |

先追完一次抽奖和异步发奖，再读面试材料。

## 权威来源

| 主题 | 文档 |
| --- | --- |
| 验证范围 | [`LEARNING-FREEZE`](../LEARNING-FREEZE.md) |
| 服务拓扑与核心流程 | [`MICROSERVICES`](../MICROSERVICES.md) |
| Outbox、幂等与重复处理 | [`data-and-outbox`](../data-and-outbox.md) |
| 表与 DAO 归属 | [`microservices-dao-ownership`](../microservices-dao-ownership.md) |
| 运行与验收 | [`operations-checklist`](../operations-checklist.md) |

代码、配置或 Docker 初始化 SQL 与文档冲突时，以前三者为准。代码中存在某项能力，不等于它已经过运行验证。

## 学完的标准

- 能画出七个应用服务及 HTTP、Dubbo、MQ、本地调用边界。
- 能从 `draw_by_token` 追到额度、策略、中奖记录、Outbox 和积分流水。
- 能用具体业务键解释重试为何不会重复记账。
- 能说明 `award_state=completed` 为什么不等于积分最终到账。
- 能按 Gateway → market → MQ/message-job → account 的顺序排查发奖问题。
