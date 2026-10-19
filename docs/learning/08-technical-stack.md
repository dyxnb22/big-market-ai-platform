# 08 技术栈：各组件解决什么问题

准确版本与兼容处理只在 [技术栈维护文档](../technology-stack.md) 更新；
本课解释用途。工具准备见 [16](16-local-setup.md)，运行证据见
[验证基线](../LEARNING-FREEZE.md)。

| 组件 | 在项目里的作用 | 阅读入口 |
| --- | --- | --- |
| Java／Spring Boot | 服务运行、依赖／自动配置、MVC 与测试模块 | 根 pom、启动器、starter-web |
| Spring Cloud Gateway／Resilience4j | HTTP 路由、入口保护、fallback | gateway config／filters |
| Dubbo／Nacos | Owner RPC、注册与配置；不代替业务幂等 | api、starter-dubbo、平台配置 |
| MyBatis／MySQL／DB router | 条件更新、唯一键、用户分片和本地事务 | DAO／Mapper、HashDBRouterStrategy |
| Redis／Redisson | 缓存、吊销、快锁、库存和共享限流 | RedissonService、stock、rate-limiter |
| RabbitMQ／XXL | 至少一次消息、持久 Outbox、定时恢复与审核重放 | trigger listener／job；只在 message-job 激活 |
| Spring Security／Nimbus | JWT 解码、HTTP 入口与当前身份政策 | JwtTokenUtils、HttpSecurityAutoConfiguration |
| Jackson | 公共 JSON／codec 与 HTTP converter，当前保留双栈边界 | JsonUtils、Jackson2ObjectMapperAutoConfiguration |
| Micrometer／OpenTelemetry／Jaeger | HTTP／RPC spans 与传播；不是业务流水 | Boot tracing 与 Dubbo observation filters |
| Prometheus／Grafana | 指标、backlog、异常趋势与仪表盘 | dev-ops provisioning 与 BusinessMetricsPublisher |
| Flyway | 三业务库版本／校验和与显式迁移 | migration-runner、platform-migrate.sh |
| HTML/CSS＋JS/TS／Vite | 原生多页面和静态产物；尚未采用 SPA 框架 | web、vite.config.ts、npm scripts |
| DOMPurify／marked | 自托管 Markdown 渲染与 HTML 净化 | web/public/vendor，失败回退纯文本 |
| sessionStorage／localStorage | JWT 与本地聊天历史分别保存 | api-client.js、console-shared.ts |
| JUnit／Playwright／Vitest | JVM 单元／Context、浏览器、前端单元测试 | src/test、tests/e2e、npm scripts |

源码模块与实际进程归属见 [04](04-module-or-service-boundaries.md)，
跳转见 [09](09-code-map.md)，XXL 完整目录见
[运维](../operations-checklist.md#任务与xxl)。

理解边界：Redis 锁不证明账务成功；MQ ACK 不证明到账；
trace 不代替原业务凭据；SQL 共用宿主机不构成独立故障域。
当前没有 OAuth2 授权服务器、Seata 或 service mesh。
