# 16 本地环境启动指南

本文描述如何从零启动完整的 Big Market 本地开发栈。

---

## 前置条件

| 工具 | 版本要求 |
| ------ | --------- |
| Docker Desktop | 4.x+，建议分配内存 ≥ 12 GB（8 GB 全栈重建曾触发 XXL OOM） |
| JDK | 推荐／本轮验证 21；`mvn -version` 确认实际 JAVA_HOME。编译目标 17，enforcer `[17,22)` |
| Maven | 3.6.3+（Boot 要求；根 enforcer 的 3.6.0 下限较宽） |
| Node.js / npm | 推荐 Node 24，项目声明 `>=22.12.0`；用于 Vite／TypeScript／Playwright |
| curl / jq / screen | curl／jq 用于 API 示例；`web-start.sh` 使用 screen，亦可前台 `npm run dev:web` |

---

## 第一步：启动基础设施

从**项目根目录**执行（与根 `README.md` 一致）：

```bash
docker compose -f docs/dev-ops/docker-compose-environment.yml up -d mysql redis rabbitmq nacos xxl-job-admin
```

这个命令启动五个必要基础设施（版本见 [技术栈](08-technical-stack.md)）：

| 容器 | 端口 | 用途 | 账密 |
| ------ | ------ | ------ | ------ |
| mysql | 13306 | 业务数据库（自动初始化 DDL） | root / 123456 |
| redis | 16379 | 缓存 + 分布式锁 | 无密码 |
| rabbitmq | 5672 / 15672 | 消息队列 | admin / admin |
| nacos | 8848 / 9848 | SDK／API 与 gRPC；控制台 8080 未映射到宿主机 | 控制台默认 nacos / nacos |
| xxl-job-admin | 9090 | 定时任务管理 | admin / 123456 |
管理工具与可观测性按需另启：

```bash
docker compose -f docs/dev-ops/docker-compose-environment.yml up -d phpmyadmin redis-admin prometheus grafana jaeger
```

Elasticsearch／Kibana 与其 ERP 查询已移除。残留 Canal 容器和配置为旧示例，不属于当前启动／验收入口；查询边界见 [架构](../MICROSERVICES.md#数据配置与公开查询)。

> **等待提示：** 以 healthcheck 为准，不用固定 30 秒作为就绪保证。MySQL 的临时初始化实例只接受 socket；等待 TCP 探针 healthy 后再迁移。默认学习凭据仅适用于隔离本地环境；已有卷的密码不会因改 seed 自动轮换。

---

## 第二步：验证基础设施

```bash
# 确认所有容器状态
docker ps --format "table {{.Names}}\t{{.Status}}\t{{.Ports}}"

# 验证 MySQL（应能查到 big_market 库）
mysql -h 127.0.0.1 -P 13306 -u root -p123456 -e "show databases;"

# 验证 Redis
redis-cli -p 16379 ping   # 返回 PONG

# 验证 RabbitMQ（浏览器访问）
open http://127.0.0.1:15672   # admin/admin

# 验证 Nacos 3 控制台就绪（当前 Compose 未暴露其 8080 端口）
docker exec nacos curl -fsS http://localhost:8080/v3/console/health/readiness

# TCP 初始化完成后迁移 legacy／E0–E1 表与 XXL seeds
./scripts/apply-stack-migrations.sh
```

---

AI 平台 V1–V18 使用另一条 `scripts/platform-migrate.sh` 入口，按 [迁移与启用](../platform-migration.md) 先停新流量、核对结构／校验和再执行；栈迁移脚本不能替代它。

## 第三步：构建代码

```bash
# 从项目根目录执行
mvn -version   # 应显示 JDK 21
mvn clean package -DskipTests

# 如果构建失败，查看第一个报错的模块
mvn clean package -DskipTests 2>&1 | rg 'BUILD|ERROR'
```

---

## 第四步：启动应用服务

### 方式一：用 Docker Compose 启动默认服务（推荐学习用）

```bash
# 从项目根目录（需先完成第三步 mvn package）
docker compose up --build -d
```

查看各服务端口：

| 服务 | 端口 | 说明 |
| ------ | ------ | ------ |
| big-market-gateway | 8080 | API 网关（所有请求入口） |
| big-market-auth-service | 8081 | 登录鉴权 |
| big-market-admin-service | 8082 | 管理配置 |
| big-market-market-service | 8083 | 核心抽奖业务 |
| big-market-chatbot-service | 8084 | AI Chat |
| big-market-message-job-service | 8085 | MQ 消费 + XXL-Job |
| big-market-account-service | 8086 | 积分/额度 RPC |
| big-market-web | 5173 | nginx 提供 Vite 静态构建，代理 API 到 gateway |

> **注意：** 默认且最终的应用栈是 8080-8086 七个服务。返利与策略固定在
> `market-service` 内，积分奖固定由 `message-job-service` 的本地 outbox 派发；
> 应用栈不包含额外 Provider 启动入口。
>
> **Token 注销：** Docker 栈为 `auth-service`、`admin-service`、`market-service` 设置了
> `TOKEN_REVOCATION_REDIS_ENABLED=true`，这三个服务的 dev profile 也默认开启。
> 使用同一 Redis 时，logout 写入的 JTI 黑名单可由三服务共同校验。
> 若显式关闭 Redis 注销，各进程改用内存黑名单，logout 无法保证跨服务生效。
> 当前身份／版本检查另外向 auth 查询账号状态和版本，不能替代 JTI 黑名单共享。

### 方式二：IDE／单服务调试

下面列出各服务的手工命令；全部执行仍会启动七服务。先将共享模块安装到本地 Maven 仓库，下游依赖就绪后再启动 gateway：

```bash
# 1. 从根目录安装共享模块，再在独立终端启动所需服务
mvn install -DskipTests
# 下游：auth/admin/chatbot/market/account/message-job
# 每个命令应从项目根目录在独立终端执行，例如：
mvn -pl big-market-auth-service spring-boot:run
mvn -pl big-market-admin-service spring-boot:run
mvn -pl big-market-chatbot-service spring-boot:run
mvn -pl big-market-market-service spring-boot:run
mvn -pl big-market-account-service spring-boot:run
mvn -pl big-market-message-job-service spring-boot:run

# 2. 下游健康后再启动 gateway
mvn -pl big-market-gateway spring-boot:run
```

手工模式容易漏掉 Docker compose 提供的环境变量和跨服务 Redis token 吊销，因此只适合单服务调试；完整学习验收使用方式一。

---

## 第五步：活动预热（必须操作）

启动后，抽奖前必须先调用 armory 接口预热缓存，否则抽奖会因策略数据不在 Redis 而失败。

```bash
# 从 stage 动态解析活动；默认学习数据应返回 100401
ACTIVITY_ID=$(curl -s \
  "http://127.0.0.1:8080/api/v1/raffle/activity/query_stage_activity_id?channel=c01&source=s01" \
  | jq -r '.data')

# 使用管理员 JWT（admin/admin 仅为本地演示账号）
ADMIN_TOKEN=$(curl -s -X POST http://127.0.0.1:8080/api/v1/auth/login \
  -H 'Content-Type: application/json' \
  -d '{"userId":"admin","password":"admin"}' | jq -r '.data.token')
curl -H "Authorization: Bearer $ADMIN_TOKEN" \
  "http://127.0.0.1:8080/api/v1/raffle/activity/armory?activityId=${ACTIVITY_ID}"

# 冻结演示活动 100401 对应 strategyId=10007
curl -H "Authorization: Bearer $ADMIN_TOKEN" \
  "http://127.0.0.1:8080/api/v1/raffle/strategy/strategy_armory?strategyId=10007"
```

---

## 第六步：冒烟测试

```bash
# 结构和配置一致性验证（无需 Docker）
./scripts/validate-microservices-runtime-safety.sh

# 栈验证：构建／迁移／健康／smoke（会迁移可达的 MySQL）
./scripts/validate-microservices-stack.sh

# API 接口冒烟测试（需要完整环境 + 预热）
./scripts/smoke-api.sh

# 推荐：完整门禁，含真实抽奖入账、Chat 补偿和 Playwright 双跑
npm ci
npx playwright install chromium
./scripts/acceptance.sh --reuse
```

当前 runtime-safety 脚本漏扫四个已播种恢复 handler，完整 acceptance 会在该静态门禁停止；已知误报与本次验证范围见 [LEARNING-FREEZE](../LEARNING-FREEZE.md#当前待验证与配置差异)。`--reuse` 保留卷，但仍迁移可达 MySQL 并写演示业务数据。

可选：验证 logout 跨服务生效（Docker 栈 + Redis 注销已开启）：

```bash
TOKEN=$(curl -s -X POST http://127.0.0.1:8080/api/v1/auth/login \
  -H 'Content-Type: application/json' \
  -d '{"userId":"xiaofuge","password":"demo"}' | jq -r '.data.token')
curl -s -X POST http://127.0.0.1:8080/api/v1/auth/logout -H "Authorization: Bearer $TOKEN"
curl -s http://127.0.0.1:8080/api/v1/auth/verify -H "Authorization: Bearer $TOKEN"
# 第二次应返回 TOKEN_ERROR
```

---

## 第七步：启动前端（可选）

```bash
npm ci
./scripts/web-start.sh
open http://127.0.0.1:5173/login.html
```

前端 API 默认请求 `http://127.0.0.1:8080/api/v1`（经 gateway）。第四步已启动 Web 容器时，`web-start.sh` 会复用它；需要即时开发构建时，在空闲端口运行 `npm run dev:web -- --port 5174`，访问 `http://127.0.0.1:5174`。

---

## 常见启动问题

### 问题 1：Nacos 启动报错 "wait for mysql"

MySQL healthcheck 未通过。等待 30 秒后再看，或检查 MySQL 日志：

```bash
docker logs mysql --tail 30
```

### 问题 2：应用报 "No provider available" (Dubbo)

这是远程 account／market 等 Owner RPC 的注册或可达性问题；本地策略／返利不需要额外 Dubbo Provider。检查 Nacos 与实际 provider 注册，再检查调用方地址／凭证：

```bash
rg 'dubbo:|registry:|protocol:|address:|port:' big-market-account-service/src/main/resources/application*.yml big-market-market-service/src/main/resources/application*.yml
```

### 问题 3：抽奖返回 "活动未开启" 或策略数据为空

未执行预热，或 armory 未带管理员凭证。重新执行第五步的 armory 调用（需 `X-Admin-Token` 或管理员 JWT）。若返回 `0008`，见 `10-troubleshooting.md` 场景 1.3。

### 问题 4：XXL-Job 任务不执行

访问 <http://127.0.0.1:9090/xxl-job-admin>（admin/123456），在“执行器管理”确认 `big-market-message-job` 执行器有非空在线地址。Admin 页面健康但执行器地址为空时，任务仍不会执行；可重启 message-job 后再检查注册。

---

## 管理界面速查

| 界面 | 地址 | 账密 |
| ------ | ------ | ------ |
| phpMyAdmin（MySQL） | <http://127.0.0.1:8899> | root / 123456 |
| Redis Commander | <http://127.0.0.1:18081> | admin / admin |
| RabbitMQ Management | <http://127.0.0.1:15672> | admin / admin |
| Nacos Console | 未映射到宿主机；容器内 `http://localhost:8080`（需显式端口映射后用浏览器） | nacos / nacos |
| XXL-Job Admin | <http://127.0.0.1:9090/xxl-job-admin> | admin / 123456 |
| Prometheus | <http://127.0.0.1:9091> | 无密码 |
| Grafana（可选） | <http://127.0.0.1:4000> | big-market-admin / big-market-grafana-dev（仅新卷默认值） |
| Jaeger（可选） | <http://127.0.0.1:16686> | — |
