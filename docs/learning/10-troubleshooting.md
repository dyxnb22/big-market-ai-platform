# 10 常见问题与排查

> **排查原则：** 先用业务键或 `traceId` 缩小范围，再读状态，最后才做恢复动作。每一步都记录“预期/实际/结论”，避免靠重启掩盖根因。

## 排查思路：从外到内

```text
Gateway 日志 → 目标 Service 日志 → Domain 日志 → 数据库/Redis 状态
```

每个请求都有 `traceId`：网关侧由 `TraceIdGlobalFilter` 注入；各微服务由 `big-market-starter-web` 的 `TraceIdFilter` 写入 MDC。日志中用 `traceId` 跨服务串联。

---

## 场景 1：登录失败

**现象：** `/api/v1/auth/login` 返回错误或 401。

**排查路径：**

1. 检查请求参数：`userId` 和 `password` 是否正确。
2. 查 `big_market.auth_user`：确认 `user_id` 存在、`status=active`；本地/验收的启动种子来自 Auth profile 的 `app.auth.seed-users`。
3. 检查 `AuthAccessController.login()` 日志，确认是"用户不存在"还是"密码错误"。
4. 检查 `DefaultCredentialGuard`：非 dev 环境下若使用默认密码会被拒绝。

---

## 场景 1.1：logout 后仍能访问受保护接口

**现象：** 调用 `/api/v1/auth/logout` 返回成功，但 `draw_by_token` 仍可通过。

**排查路径：**

1. 确认运行的是 Docker 栈（`docker compose up`），而非多个独立的 `mvn spring-boot:run` 进程。
2. 检查 `docker-compose.yml` 中 auth / market / admin 是否设置了 `TOKEN_REVOCATION_REDIS_ENABLED=true`。
3. 检查 Redis 是否可达（`redis-cli -p 16379 ping` 或容器内 `redis:6379`）。
4. 若 Redis 模式开启但服务启动失败，查看是否报 `RedissonClient is not on classpath` — 这是 **fail-fast**，不会退回内存黑名单。
5. 若 `logout` 返回 `Token revocation failed`，说明 Redis 写入失败，注销**未生效**（不会假装成功）。

---

## 场景 1.2：verify / logout 带 Bearer 前缀失败

**现象：** 请求头为 `Authorization: Bearer <jwt>` 时鉴权失败。

**说明：** `JwtTokenUtils` 已在 `AbstractAuthService` 中统一剥离 `Bearer` 前缀。若仍失败，检查 JWT 是否过期或已被注销。

---

## 场景 1.3：armory / strategy_armory 返回 APP_TOKEN_ERROR

**现象：** 调用预热接口返回业务码 `0008`（`APP_TOKEN_ERROR`）。

**排查路径：**

1. 确认请求携带 `X-Admin-Token: admin-dev-token`，或管理员 JWT（`Authorization: Bearer <token>`，且 auth 当前会话仍有效、角色为 ADMIN／OPERATOR；平台配置只允许 ADMIN）。
2. 确认请求经网关到达 **market-service**（非 admin-service）。
3. 检查 `OperationalAuthInterceptor` 与 `AdminAccessService` 配置：静态运营 token、auth 服务地址与内部凭证、当前账号状态／角色／token_version；旧用户名白名单不是授权依据。

---

## 场景 2：抽奖返回"活动不存在"或"活动未开启"

**现象：** `draw_by_token` 返回 `ACTIVITY_STATE_ERROR` 或 `ACTIVITY_DATE_ERROR`。

**排查路径：**

1. 确认 `activityId` 正确。
2. 查 `raffle_activity` 表：`state` 是否为 `open`，`begin_date_time` / `end_date_time` 是否覆盖当前时间。
3. 确认已调用 `armory` 接口完成活动预热（Redis 缓存中是否有活动数据）。
4. 代码：`AbstractRaffleActivityPartake.createOrder()` 第 50、55 行的校验。

---

## 场景 3：抽奖返回"超出日/月/总次数限制"

**现象：** 返回 `ACTIVITY_DATE_ERROR` 类相关额度错误。

**排查路径：**

1. 查 `raffle_activity_account`（总账户）、`raffle_activity_account_day`、`raffle_activity_account_month` 三张表的 `surplus` 字段。
2. 如果 `surplus = 0`，说明额度已用完。
3. 检查 `AbstractRaffleActivityPartake.doFilterAccount()` 的账户查询逻辑。

---

## 场景 4：抽奖成功但奖品一直未发放

**现象：** `user_award_record` 中 `award_state = create`，长时间未变为 `completed`。

**排查路径（outbox 链路；消费者与 Job 在 message-job，不在 market）：**

1. 查 `task` 表：找到对应 `orderId` 的 task 行，区分 `create`（新建或超时未确认）、`fail`（发送失败、等待有界重试）、`manual_pending`（超过自动重试上限）与 `completed`（已发送）。
2. 若 task state = `create` / `fail`：检查 `next_retry_time`、`retry_count`、`last_error`，再确认 RabbitMQ 和 `SendMessageTaskJob`（message-job）是否正常；不要盲目清空重试元数据。
3. 若 task state = `completed`：查 **message-job** 日志中的 `SendAwardConsumer`，确认是否正常处理。
4. 积分奖额外查 `credit_award_task` 是否 `dispatched`，以及账户流水；见 `docs/data-and-outbox.md`。
5. 查 MQ 死信：`RabbitMQDlqConfig`（message-job）与 `mq_dead_letter`。

---

## 场景 5：积分签到后积分未到账

**现象：** `calendarSignRebateByToken` 返回成功，但用户积分未增加。

**排查路径：**

1. 查 `user_behavior_rebate_order` 表：确认签到订单已创建。
2. 查 `task` 表（rebate task）：`state` 是 `create`、`fail`、`manual_pending` 还是 `completed`，并结合重试字段判断。
3. 检查 `RebateMessageConsumer` 消费日志：`send_rebate` topic 是否被消费。
4. 查 `user_credit_account` 表：确认积分账户是否已创建（首次签到积分账户可能异步创建，`calendarSignRebate()` 中捕获异常返回 0）。

---

## 场景 6：积分兑换 SKU 失败（积分不足）

**现象：** `credit_pay_exchange_sku_by_token` 返回失败。

**排查路径：**

1. 查 `user_credit_account.available_amount`：当前积分余额。
2. 查 `raffle_activity_sku` 表：该 SKU 对应的 `product_amount`（积分价格）。
3. 检查 `RaffleActivityController.creditPayExchangeSku()` 中的库存恢复逻辑：积分扣减明确拒绝后是否按 `outBusinessNo` 进入 SKU restore ledger；该流程会原子恢复 Redis、取消待落账队列，并在已落账时补回 MySQL，重复执行不会重复恢复。

---

## 场景 7：Gateway 返回 `code=0007`（服务熔断）

**现象：** 所有请求返回 `{"code":"0007","info":"服务熔断，系统繁忙"}`。

**排查路径：**

1. 检查下游服务是否正常启动（`docker ps` 或 healthcheck）。
2. 查 Gateway 日志：`TraceIdGlobalFilter` 和路由配置中的 circuit breaker 状态。
3. 代码：`big-market-gateway/src/main/java/com/dyx/market/gateway/fallback/FallbackController.java`。
4. 等待熔断窗口恢复（默认配置），或重启下游服务。

---

## 场景 8：MQ 消息积压 / 消费者不消费

**排查路径：**

1. 登录 RabbitMQ 管理界面（默认 `http://127.0.0.1:15672`）查看队列积压数量。
2. 检查消费者 prefetch 配置（`application.yml` 中 `listener.simple.prefetch: 1`）是否过低。
3. 检查 **message-job** 中 `SendAwardConsumer`、`RebateMessageConsumer`、`CreditAdjustSuccessConsumer` 的异常日志；消费失败会触发重试，最终进 DLQ。
4. 查 `RabbitMQDlqConfig`：DLQ 中积压的消息需手动处理后再重新入队。

---

## 常用验证命令

```bash
# 构建验证
mvn clean package -DskipTests

# 代码结构和配置一致性验证（无需 Docker）
./scripts/validate-microservices-runtime-safety.sh

# 服务健康检查（需要 Docker 环境）
./scripts/validate-microservices-stack.sh

# API 接口冒烟测试（需要完整环境）
./scripts/smoke-api.sh
```

完整练习可直接使用 [20-hands-on-workbook.md](20-hands-on-workbook.md) 的“积分奖闭环”和“排障树”。
