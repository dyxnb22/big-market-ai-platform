# AGENTS.md — Big Market AI Platform

Java 抽奖与 AI 积分学习项目；固定 gateway、auth、admin、market、chatbot、
message-job、account 七服务，共享 domain／infrastructure／api／types／starters。
前端为原生 HTML/CSS＋JS/TS 的 Vite 多页面。

## 按任务读取

| 任务 | 权威文档 |
| --- | --- |
| 判断验证状态、已知差异或是否可继续扩大改动 | `docs/LEARNING-FREEZE.md` |
| 改服务接线、扫描、路由或模块边界 | `docs/MICROSERVICES.md` |
| 改依赖／运行或编译配置 | `docs/technology-stack.md` |
| 改奖励、AI、游戏、贡献／资源业务 | `docs/ai-credit-platform.md` |
| 改积分、额度、库存、Outbox 或恢复 | `docs/data-and-outbox.md` |
| 改 DAO／Mapper／数据归属 | `docs/microservices-dao-ownership.md` |
| 迁移、功能启用／暂停／回滚 | `docs/platform-migration.md` |
| 启动、验收、XXL／MQ、人工恢复或告警 | `docs/operations-checklist.md` |
| 学习／代码跳转／面试讲解 | `docs/learning/README.md` |

代码、配置、初始化 SQL 和已执行迁移优先于描述；历史 PASS 不自动验证当前树。
版本只在 technology-stack、证据只在 LEARNING-FREEZE 更新。

## 必须保持的约束

1. 按用户当前任务做最小必要修改；历史 BM／阶段编号不构成待办。
2. 策略／返利留在 market，本地奖品积分 outbox 派发留在 message-job；资产写入按 Docker account RPC。
3. market 不扫描 trigger.job／listener，message-job 不扫描 trigger.http／rpc。
4. 保留钱路径业务键和 SUCCESS／REJECTED／UNKNOWN；先读 data-and-outbox 的维护约束及 money-path-change 技能。
5. Mapper 副本按启动器维护，避免重复 statement id；DAO 归属是逻辑约定。
6. XXL appname 固定 big-market-message-job，新 handler 核对 seed 状态、开关和真实注册／callback。
7. V1–V18 保持校验和，后续 DDL 追加版本；关闭新接受时保留在途 storage 和恢复。
8. 编译／静态门禁／health／award completed 不单独证明到账；按实际执行范围报告验证。
9. 仅在用户要求时提交。

本地命令在 README／operations-checklist；验收脚本可能迁移已有库并写演示数据。
规则和技能索引在 `.cursor/README.md`。
