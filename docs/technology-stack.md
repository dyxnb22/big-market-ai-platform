# 技术栈与兼容处理

核对：2026-10-19。版本依据根 pom、npm 清单、Dockerfile 和 Compose；
运行证据统一见 [验证基线](./LEARNING-FREEZE.md)。

## 当前取值

| 项目 | 当前取值 | 配置来源 |
| --- | --- | --- |
| JDK 运行／CI | Docker 与 build-verify 为 21；openai-code-review／SBOM 为 17 | `Dockerfile.service` 的 Temurin 21 JRE jammy 固定 digest；各 workflow 的 setup-java |
| Java 编译目标 | 17；enforcer `[17,22)` | 根 `pom.xml` |
| Spring Boot／Cloud BOM | 4.1.1／2025.1.3 | 根 pom |
| Boot 打包插件 | 3.5.16 | 根 pluginManagement，尚未与 parent 对齐 |
| MyBatis starter／core | 4.1.0／3.5.19 | 根依赖管理，db-router 共用 core |
| Dubbo／Nacos client | 3.3.6／3.2.4 | 根依赖管理 |
| Redisson／springdoc | 3.52.0／3.1.1 | 纯 Redisson client；HTTP OpenAPI starter |
| MySQL／Connector/J | 8.4.5／8.4.0 | 基础设施 Compose／根 pom |
| Redis／RabbitMQ | 8.4.0／4.3.6 | 基础设施 Compose |
| Nacos server | v3.2.4-slim | 映射 8848／9848；控制台容器 8080 未映射宿主机 |
| XXL core／admin | 2.5.0／2.5.0 | ARM admin 镜像 `kuschzzp/xxl-job-aarch64` |
| Prometheus／Grafana／Jaeger | 2.47.2／10.2.0／1.66.0 | 按需启动的基础设施 |
| H2／Testcontainers | 2.3.232／1.21.4 | 当前测试兼容 pin |
| 前端 | HTML/CSS＋JS/TS；Vite 8.3.2／TypeScript 7.0.2 | 根 npm 清单，多页面静态产物 |
| Node | 推荐／Docker 24；清单最低 22.12.0；CI acceptance 仍是 20 | npm engines／Web Dockerfile／workflow |
| 测试入口 | JUnit Jupiter／Playwright／Vitest | Java tests／`npm test`／`npm run test:unit` |

Boot 4 最低要求仍为 **Java 17**，本仓库 Docker 运行与主要构建／验收 CI 选择 JDK 21，
代码审查与 SBOM workflow 保留 JDK 17；编译目标与运行选择分开。
Maven 使用 3.6.3+，以 `mvn -version` 确认实际 JVM。依据：
[Boot 系统要求](https://docs.spring.io/spring-boot/4.1/system-requirements.html)、
[迁移指南](https://github.com/spring-projects/spring-boot/wiki/Spring-Boot-4.0-Migration-Guide)。

## 保留的兼容处理

- 自有自动配置通过 `AutoConfiguration.imports` 注册；Gateway 使用
  `spring-cloud-starter-gateway-server-webflux`，AOP 显式引入 `aspectjweaver`。
- Nacos 使用直接 client／Dubbo 集成，未引入 Spring Cloud Alibaba。Redis Lua
  的数值参数显式用 StringCodec，公共 JSON codec 不替代其 tonumber 输入合同。
- Boot MVC／RestClient 使用 Jackson 3；公共 `JsonUtils`、应用调用点和 Redisson
  codec 保留 Jackson 2，由 `Jackson2ObjectMapperAutoConfiguration` 提供 Bean。
  Retrofit、jjwt、Hystrix 和应用直接 fastjson 依赖已移除，传递依赖另看解析结果。
- JWT 由 Nimbus 签发 HS256；公共 decoder 只额外接受本密钥升级前实际使用的
  HS384／HS512，时间容差 0，Redis 吊销 TTL 保留到原 expiry。
- 外部调额 RestClient 使用专属 Apache pool、10 秒连接／读取超时，关闭自动重试
  与重定向，非 2xx 失败；远端没有业务幂等键，MQ 重投效果不能据此视为幂等。
- Boot 管理 OpenTelemetry Tracer／OTLP Exporter，Prometheus 继续负责指标；
  OTLP 属性为 `management.opentelemetry.tracing.export.otlp.endpoint`。
  market／message-job／account 排除 Dubbo 旧 OpenTelemetry 自动配置；
  starter-dubbo 用公开 ObservationRegistry API 激活原 RPC filters，避免旧标记类
  已被移除导致追踪静默停用。
- Docker／Surefire 的临时 Hessian `--add-opens` 已移除。Docker 的 market／chatbot
  设置 `SPRING_THREADS_VIRTUAL_ENABLED=true`，基础 YAML 默认 false；
  虚拟线程不扩大数据库或供应商容量。
- Elasticsearch／Kibana 和 ES ERP 查询已移除；Canal 配置及辅助 Compose 残留为旧示例。
  当前应用启动入口是根 Compose 与其 secure overlay。
- JWT 在 sessionStorage；本地聊天历史在 localStorage。Markdown／净化资源在
  `big-market-web/public/vendor`，依赖不可用时回退纯文本。

## 后续技术选择

现有 Hessian2、XXL 2.5 与 Jackson 双栈按实际问题维护；Triple、XXL 3.x、
Jackson 全量迁移、Spring AI、Vue、Java 25 均需独立目标和兼容／收益证据。
框架内置 API versioning、全面空值标注、GraalVM、service mesh 或 Seata 没有在当前
业务中采用。Boot 4.0 → 4.1 是 minor，4.1.x 内才是 patch；
Renovate 的 Spring 来源包单独月初评审，没有配置自动合并。
