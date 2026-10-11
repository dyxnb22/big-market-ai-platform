# JDK 21 与 Spring Boot 4 升级评估（2026-10-11）

状态：**两步均已于 2026-10-11 执行完毕**。

- 第一步（JDK 21）：enforcer `[17,22)`、Dockerfile 切 `temurin:21-jre-jammy`（digest 固定）、
  surefire 与运行镜像的 `--add-opens` 全部移除（JDK 21 上实测 Dubbo Hessian2 无需模块开放）、
  market/chatbot 启用虚拟线程（env 可关）。
- 第二步（Boot 4）：parent **4.1.1** + Spring Cloud **2025.1.3** + mybatis-spring-boot **4.1.0** +
  springdoc **3.1.1**。适配点：gateway starter 更名、starter-aop 移除、RestTemplateBuilder/
  MockMvc 测试模块化、Jackson 3（tools.jackson）成为 Boot 内置而应用层 Jackson 2 由
  starter-web 的 `Jackson2ObjectMapperAutoConfiguration` 显式供 bean（待 Retrofit/jjwt 生态
  适配 Jackson 3 后移除）、H2 固定 2.3.232（2.4 CHECK 回归）、Redisson 改用纯客户端
  （starter 仅支持 Boot 3）、testcontainers 固定 1.21.4（docker-java 兼容 Docker 29）、
  chatbot 补齐 RabbitMQ publisher confirms（spring-amqp 4 语义变化）。
- 验证：337 项测试全绿（JDK 21）、smoke 20/20、抽奖发奖钱路径 E2E 通过（Boot 4 运行栈）。
- 后续节奏：4.1.x 补丁交给 Renovate 月度 major PR；Jackson 3 迁移单独立项。

## 1. 为什么分两步

Spring Boot 4.0（2025-11 发布，Framework 7）**要求 Java 21+ 基线**，因此必须先做 JDK 升级。
两步各自有独立验收口径，混在一次迁移里出问题时无法归因。

## 2. 第一步：Java 17 → 21（仍在 Boot 3.5）

### 需要改动的点

| 位置 | 现状 | 改动 |
| --- | --- | --- |
| 根 pom enforcer | `requireJavaVersion [17,18)` | 放宽到 `[17,22)`（允许 17 与 21 双跑） |
| `Dockerfile.service` | `eclipse-temurin:17-jre-jammy`（digest 固定） | 换 `21-jre-noble` 并重新固定 digest |
| surefire `argLine` | `--add-opens java.lang/java.math/java.util`（Dubbo Hessian2 临时项） | 在 21 上实测是否仍需要；若 Dubbo 3.3.6 已适配则整体移除 |
| `Dockerfile.service` `JAVA_OPTS` | 同上三组 `--add-opens` | 与 surefire 同步移除 |
| CI（build-verify.yml） | `java-version: "17"` | 可选：17/21 双矩阵跑 verify |
| 虚拟线程 | 未启用 | `spring.threads.virtual.enabled=true`（建议先只给 chatbot / market 开，观察） |

### 已知风险

- **Dubbo Hessian2 序列化**是唯一的 `--add-opens` 依赖方。两处注解都写明“待 Dubbo 完成 JDK 17 适配后移除”；
  在 21 上的正确验证方式是：用 JDK21 构建镜像后跑完整 `acceptance.sh`（含真实抽奖到账 E2E），
  移除 `--add-opens` 后若启动或 RPC 解码失败即回退。这是钱路径，必须以 E2E 为准，不能只看健康检查。
- MyBatis / Redisson / springdoc 2.8.x 均官方支持 21，无需动作。
- Lombok 1.18.38 支持 21。

### 验收

`mvn -B verify`（JDK21）+ `./scripts/acceptance.sh --reuse --start-stack` 两轮 + 移除 `--add-opens` 后复跑。

## 3. 第二步：Spring Boot 4.0/4.1 + Spring Cloud 2025.1（Oakwood）

### 依赖适配矩阵（以官方发布为准，升级前逐项核实）

| 组件 | 现状 | Boot 4 对应版本 | 备注 |
| --- | --- | --- | --- |
| Spring Boot | 3.5.16 | 4.1.x（2026-06 起） | Jakarta EE 11、Framework 7、JSpecify null-safety |
| Spring Cloud | 2025.0.3 | 2025.1.x | 兼容 Boot 4.0.x/4.1.x；注意 2025.0 与 Boot 4.0.1+ 不兼容的历史坑 |
| springdoc | 2.8.17 | 3.1.x | 中央仓库已有 3.1.1 |
| mybatis-spring-boot | 3.0.5 | 需确认 4.x 线 GA 情况 | **最大不确定点**；db-router 插件与 mybatis core 版本需同步 |
| Dubbo | 3.3.6 | 3.3.x 继续可用（需实测 Boot 4 自动配置） | Hessian2 + `--add-opens` 问题同样适用 |
| XXL-Job core | 2.5.0 | 2.5.0（框架无关） | 建议同窗口升 3.4（数据模型向前兼容） |
| jjwt / Redisson / Retrofit | 已在当前线 | 不变 | |

### Boot 4 对本仓库的实质收益

- **内置 API 版本管理**（Framework 7）：现有 `/api/v1` 网关前缀可以下沉为框架能力。
- JSpecify null-safety：与 domain 层大量 builder 风格代码契合。
- Spring Cloud Gateway（2025.1）与 resilience4j 配置沿用。

### 建议顺序与验收

1. JDK 21（Boot 3.5.16 不动）→ 全量验收，观察一周。
2. Boot 3.5.16 → 4.0.x（Spring Cloud 2025.1.x、springdoc 3.1.x、mybatis 4.x 同步）→
   全量 `mvn verify` + fresh/secure 双口径 acceptance + 47 项 Playwright 两轮。
3. 4.0 → 4.1 属补丁级节奏，交给 Renovate 月度 major PR。

## 4. 明确不做

- GraalVM native-image（Dubbo Hessian2 + MyBatis XML 反射面太大）。
- 拆物理库 / 改七服务拓扑（冻结约束）。
- 直接跳过 JDK 21 上 Boot 4（基线不允许）。

## 5. 明确不升级项与重新开动条件（2026-10-11 评估）

| 项 | 决定 | 重新开动的触发条件 |
| --- | --- | --- |
| Dubbo Hessian2 → Triple 协议 | 暂缓 | 出现真实跨语言/外部消费方；Hessian2 安全通告；专门学习 Triple 时开独立分支 |
| XXL-Job 2.5 → 3.4 | 暂缓 | 2.5 出现 bug/安全通告；arm64 镜像源腐烂（届时先固化 2.5.0 digest 再议） |

依据：Triple 的全部卖点（跨语言/性能/流式）在本仓库不成立，且迁移面落在
14 个 DubboService、21 个消费文件的钱路径载荷上；XXL-Job 3.4 的 arm64
第三方镜像缺失（404）且 xxl_job.sql 在冻结初始化内，收益仅为"翻新"。
