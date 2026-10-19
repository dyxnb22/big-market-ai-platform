# 20 配套实战练习册

本文不是第 20 课，而是贯穿整套课程的练习册。每个练习都要求留下证据；只看懂答案不算完成。

## 使用原则

- 先写预期，再执行命令，最后解释实际结果。
- 标注练习模式：静态、`reuse`、`fresh` 或 `secure`。
- `smoke`、E2E、Playwright 会改变演示账号的积分、额度或订单状态，不要把它们用于真实数据。
- 不要为了制造故障直接改业务表状态；优先使用现有测试、受控停服务或只读观察。
- `fresh` 会删除本地卷，只有明确接受数据重建时才使用带确认参数的命令。

## 练习 1：从 Compose 还原拓扑

目标：不依赖架构图，从部署配置中找出七个应用和它们的依赖。

```bash
docker compose config --services
rg -n '808[0-6]|depends_on|SPRING_PROFILES_ACTIVE' docker-compose.yml
```

记录：

| 问题 | 你的答案 |
| --- | --- |
| 唯一公网 API 入口是谁？ |  |
| 哪个服务扫描 HTTP Controller？ |  |
| 哪个服务扫描 listener/job？ |  |
| 积分最终由哪个服务持久化？ |  |
| strategy/rebate 是独立进程吗？ |  |

完成标准：答案能与 [04-module-or-service-boundaries.md](04-module-or-service-boundaries.md) 相互印证。

## 练习 2：追一次登录与注销

前置：完整 Docker 栈已启动。默认账号仅用于本地学习。

```bash
TOKEN=$(curl -s -X POST http://127.0.0.1:8080/api/v1/auth/login \
  -H 'Content-Type: application/json' \
  -d '{"userId":"xiaofuge","password":"demo"}' | jq -r '.data.token')

curl -s http://127.0.0.1:8080/api/v1/auth/verify \
  -H "Authorization: Bearer $TOKEN"

curl -s -X POST http://127.0.0.1:8080/api/v1/auth/logout \
  -H "Authorization: Bearer $TOKEN"

curl -s http://127.0.0.1:8080/api/v1/auth/verify \
  -H "Authorization: Bearer $TOKEN"
```

观察并解释：

1. 第一次 verify 与 logout 后 verify 的业务码有何不同？
2. Redis 中保存的是整段 token，还是 `jti` 对应的吊销键？TTL 从哪里来？
3. 如果 auth 与 market 各用自己的内存 Map，logout 后抽奖为什么仍可能通过？

## 练习 3：制作抽奖调用链卡片

不启动服务也可完成。

```bash
rg -n 'draw_by_token|executeDraw|performRaffle|saveUserAwardRecord' \
  big-market-trigger big-market-domain big-market-infrastructure
```

把找到的方法整理为：

```text
HTTP 入口
  → 用户身份覆盖请求体 userId
  → 创建或复用参与订单 / 消耗额度
  → 策略责任链
  → 策略规则树与库存
  → 保存中奖记录 + task
  → 发布 send_award
  → message-job 消费
  → credit_award_task
  → account RPC
  → user_credit_order
```

为每个箭头写出“同步还是异步”“失败后谁处理”。答不出时查 [09-code-map.md](09-code-map.md)，不要盲目全文阅读。

## 练习 4：验证积分奖闭环

前置：完整栈健康、活动已预热。该脚本会改变演示数据。

```bash
./scripts/smoke-raffle-award-e2e.sh
```

不要只记 `PASSED`。从输出或数据库中记录同一个 `award_order_id` 在以下位置的状态：

| 观察点 | 它能证明什么 | 它不能单独证明什么 |
| --- | --- | --- |
| `user_award_record` | 发奖流程已持久化接管 | 积分已经进入账户 |
| shared `task` | `send_award` 投递进度 | account RPC 已成功 |
| `credit_award_task` | 二级 Outbox 派发进度 | 前端一定已刷新 |
| `user_credit_order` / balance | 账户侧最终业务效果 | 上游所有消息只发送过一次 |

完成标准：能解释为什么同一条链路需要多个状态，而不是一个“成功”字段。

## 练习 5：用测试理解 Chat 扣退幂等

```bash
mvn -pl big-market-market-service -am test \
  -Dtest=ChatCreditApplicationServiceTest \
  -Dsurefire.failIfNoSpecifiedTests=false
```

阅读测试与实现后回答：

1. 扣费键为什么是 `chat_{userId}_{requestId}`？
2. 退款为什么必须先找到原扣费 session？
3. `none|pending → refunding → refunded` 为什么使用 CAS？
4. 超过自动重试上限后为什么进入 `manual_pending`，而不是无限循环？

## 练习 6：做一份 Outbox 故障矩阵

选择 `send_award`，填写下表：

| 故障时刻 | 已持久化内容 | 下一位恢复者 | 去重依据 | 需要人工介入吗？ |
| --- | --- | --- | --- | --- |
| 业务事务提交前失败 |  |  |  |  |
| 事务提交后、MQ 发送前宕机 |  |  |  |  |
| MQ 已发送、task 更新前宕机 |  |  |  |  |
| 消费成功、ACK 前宕机 |  |  |  |  |
| account RPC 返回 UNKNOWN |  |  |  |  |
| 重试达到上限 |  |  |  |  |

参考 [`../data-and-outbox.md`](../data-and-outbox.md)，但必须用自己的话填写。核心结论应是“至少一次重试 + 业务幂等 + 可观测状态”，而不是“消息永不重复”。

## 练习 7：从现象写排障树

现象：用户看到抽奖成功，五分钟后积分流水仍没有对应入账。

按下面顺序写出每一步的“检查对象、预期、异常时下一步”：

```text
请求 traceId
  → market 抽奖返回与中奖记录
  → shared task
  → RabbitMQ / DLQ
  → message-job 的 SendAwardConsumer
  → credit_award_task
  → DispatchCreditAwardTaskJob
  → account RPC
  → user_credit_order / balance
```

限制：不能把“重启所有容器”作为第一步；不能在没有核对业务键时手工重放消息。

## 练习 8：浏览器闭环

```bash
./scripts/web-start.sh
open http://127.0.0.1:5173/login.html
```

完成登录、签到、兑换、抽奖，进入活动与奖励／钱包与流水工作区，发送一次 Chat 消息，随后在浏览器 Network 面板中找到：

- `query_stage_activity_id`
- `public/display`
- `draw_by_token`
- `query_user_award_record_by_token`
- `query_user_credit_order_by_token`

观察：聊天记录保存在浏览器本地；抽奖记录和积分流水由服务端接口查询。解释两者在跨设备、一致性和隐私方面的差别。

## 练习 9：最终验收与证据边界

已有健康栈时：

```bash
./scripts/acceptance.sh --reuse
```

执行后不要只写“全部通过”，而是记录：

```text
Git 工作树/提交：
模式：reuse / fresh / secure
实际命令：
通过的门禁：
失败产物目录：target/acceptance-artifacts/
本次没有证明的内容：
```

`reuse` 证明旧卷兼容，不证明 fresh 初始化；默认开发配置通过，也不证明 secure 配置或生产安全。

## 结课复盘

用 2 分钟回答：

1. 项目解决什么问题？
2. 一次抽奖的同步边界在哪里结束？
3. 最有价值的两个设计是什么，各有什么代价？
4. 最危险的失败点在哪里，系统如何恢复？
5. 哪些能力只是学习样本，不能包装成生产能力？

如果其中一个回答只能背术语，就回到对应练习补证据。
