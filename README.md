# Big Market AI Platform

Java 微服务学习／作品集项目：抽奖、签到、任务奖励、积分／游戏资产、
AI 调用与账单、资源贡献和运营。固定七个后端服务，前端为 Vite 构建的静态多页面。

## 快速开始

使用 [当前工具版本](docs/technology-stack.md)，从仓库根执行：

```bash
mvn clean package -DskipTests
docker compose -f docs/dev-ops/docker-compose-environment.yml up -d mysql redis rabbitmq nacos xxl-job-admin
./scripts/apply-stack-migrations.sh
docker compose up --build -d
```

Web：`http://127.0.0.1:5173`；API：`http://127.0.0.1:8080/api/v1`。
MySQL healthy 后再迁移。原栈迁移与 AI 平台 V1–V18 是两个入口，
启用新能力按 [迁移指南](docs/platform-migration.md) 执行。

```bash
# 已运行栈的验收；会迁移可达 MySQL 并写演示业务数据
npm ci
npx playwright install chromium
./scripts/acceptance.sh --reuse
```

命令列出不代表已通过；最近结果、静态门禁／CI 差异和未验证项见
[验证基线](docs/LEARNING-FREEZE.md)。完整运行步骤、secure／fresh 和
XXL／告警／原操作恢复见 [运维](docs/operations-checklist.md)。

## 维护文档

| 要做什么 | 入口 |
| --- | --- |
| 了解服务／模块和核心链路 | [架构](docs/MICROSERVICES.md) |
| 核对依赖／工具和兼容处理 | [技术栈](docs/technology-stack.md) |
| 理解 AI 积分平台当前能力 | [业务机制](docs/ai-credit-platform.md) |
| 修改积分／额度／库存／消息 | [数据与一致性](docs/data-and-outbox.md) |
| 修改 DAO／Mapper 或归属 | [DAO ownership](docs/microservices-dao-ownership.md) |
| 迁移库／启用或暂停功能 | [迁移与启用](docs/platform-migration.md) |
| 启动／验收／排障／人工恢复 | [运维](docs/operations-checklist.md) |
| 确认已验证、待验证及维护边界 | [验证基线](docs/LEARNING-FREEZE.md) |

学习入口：[课程](docs/learning/README.md) 与
[动手练习](docs/learning/20-hands-on-workbook.md)。
代理约束：[AGENTS](AGENTS.md) 与 [.cursor](.cursor/README.md)。

## 维护原则

技术事实以代码／配置／SQL 为准，每个主题只在对应文档维护；
学习材料引用维护文档，验收只记录日期与实际产物。已结束的计划、交接过程、
对标研究和文件哈希清单已移出当前文档集合。
本项目没有生产容量、HA、灰度或安全就绪结论。
