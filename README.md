# Big Market AI Platform

Big Market is a Java microservices learning and portfolio project for a
marketing raffle platform. It includes gateway routing, authentication,
admin/config APIs, raffle/activity APIs, chatbot credit charging, account and
quota services, local award/rebate/strategy capabilities, RabbitMQ messages,
XXL-Job tasks, MySQL, Redis, Nacos, Prometheus, and Grafana.

AI 积分平台扩展的业务、增长与技术范围见 [41 项综合计划](docs/ai-credit-platform-consolidated-plan.md) 和 [CSV](docs/ai-credit-platform-consolidated-plan.csv)。代码及 V18 Review 修复已归并到本工作树，入口、默认关闭的开关和迁移合同见 [代码交接](docs/ai-credit-platform-code-handoff.md)。当前整合与验收状态见 [整合记录](docs/ai-credit-platform-integration-status.md)；2026-10-03 的 316 项 Maven、7／14 组平台结果为前一版本证据，最终验收仍在接续。

## Services

| Service | Port | Responsibility |
| --- | ---: | --- |
| `big-market-gateway` | 8080 | Gateway routing, trace id propagation, circuit-breaker response |
| `big-market-auth-service` | 8081 | Login, JWT issuing, token verification, logout revocation |
| `big-market-admin-service` | 8082 | Admin configuration APIs |
| `big-market-market-service` | 8083 | Core raffle, activity, ERP, runtime switches, and strategy HTTP APIs |
| `big-market-chatbot-service` | 8084 | Chatbot API and credit charge/refund integration |
| `big-market-message-job-service` | 8085 | MQ consumers, XXL-Job handlers, retry dispatch |
| `big-market-account-service` | 8086 | Credit and quota RPC provider |

Shared modules such as `big-market-domain`, `big-market-infrastructure`,
`big-market-api`, `big-market-types`, and starter modules are reused as JAR
dependencies.

> **Deployment note:** the final learning topology is the seven-service
> `docker-compose.yml` stack (8080-8086). Rebate and strategy execute inside
> `market-service`; award credit dispatch is handled by `message-job-service`
> through the local outbox and account RPC. Provider topology is fixed and
> contains no optional deployment mode.

## Build

```bash
mvn clean package -DskipTests
```

## Start

```bash
docker compose -f docs/dev-ops/docker-compose-environment.yml up -d mysql redis rabbitmq nacos xxl-job-admin elasticsearch
docker compose up --build -d
```

Gateway address: `http://127.0.0.1:8080`.

## Verify

```bash
./scripts/validate-module-boundaries.sh
./scripts/validate-mapper-ddl-gates.sh
./scripts/validate-microservices-runtime-safety.sh
./scripts/validate-prometheus-config.sh
mvn -B verify -DfailIfNoTests=false
# Start stack yourself first (acceptance does NOT auto-start Docker):
docker compose -f docs/dev-ops/docker-compose-environment.yml up -d mysql redis rabbitmq nacos xxl-job-admin elasticsearch
./scripts/apply-stack-migrations.sh
docker compose up --build -d
npm ci
npx playwright install chromium
./scripts/acceptance.sh --reuse --start-stack
# Clean volumes: --fresh --confirm-destroy-volumes --start-stack
# Reuse an already-running stack: omit --start-stack
```

Focused unit/context tests:

```bash
mvn -pl big-market-market-service,big-market-message-job-service,big-market-domain,big-market-infrastructure -am test \
  -DfailIfNoTests=false -Dsurefire.failIfNoSpecifiedTests=false
docker compose -f docs/dev-ops/docker-compose-environment.yml up -d mysql redis rabbitmq nacos xxl-job-admin elasticsearch
docker compose up --build -d
./scripts/validate-microservices-stack.sh   # no auto-start; add --start-stack to compose up
./scripts/smoke-api.sh
./scripts/smoke-test-microservices.sh
./scripts/web-start.sh   # separate terminal
npx playwright test --workers=1
```

E2E 使用同一个演示账号并会改变积分/额度状态，因此
`playwright.config.js` 固定为单 worker，避免并发用例互相污染业务断言。

`validate-microservices-runtime-safety.sh` is a guardrail, not closed-loop proof. Prefer `./scripts/acceptance.sh` plus Maven tests. Docker Desktop should have at least 12 GB available for a reliable full-stack rebuild; an 8 GB allocation can OOM the XXL-Job container.

### Acceptance evidence

| Field | Value |
| --- | --- |
| Evidence date | 2026-07-20 |
| Git | `main` at `03a9a30` (`Improve platform services and frontend workflows`) |
| Command | `mvn -B verify -DfailIfNoTests=false`, static/Compose/Prometheus/security gates, and `./scripts/acceptance.sh --reuse` |
| Result | **PASS** — 19 reactor modules, runtime safety 99 checks/0 failures, Mapper/DDL 23 checks/0 failures (`compared=145`, `exceptions=8`), Compose and Prometheus configuration valid. |
| Scope | Full reuse acceptance passed: all seven applications healthy, Web HTTP 200, microservice smoke 20/20, Nacos runtime configuration, XXL executor registration, raffle-award/account closure, chat-refund E2E, and Playwright 18/18 in two consecutive single-worker runs. Fresh-volume and secure-overlay checks were not executed for this historical baseline. |

This table records the historical 2026-07-20 baseline. Its fresh/secure limits
are separate from the 2026-10-03 expansion evidence below; see
[docs/LEARNING-FREEZE.md](docs/LEARNING-FREEZE.md).

## Frontend

```bash
./scripts/web-start.sh
open http://127.0.0.1:5173/login.html
```

Frontend API calls use `http://127.0.0.1:8080/api/v1` by default.

## Documentation

- [AGENTS.md](AGENTS.md) - guidance for Cursor/Codex agents (rules & skills under `.cursor/`)
- [docs/LEARNING-FREEZE.md](docs/LEARNING-FREEZE.md) - current learning baseline, evidence, and limits
- [docs/MICROSERVICES.md](docs/MICROSERVICES.md) - authoritative architecture entry
- [docs/learning/README.md](docs/learning/README.md) - final-state learning guide
- [docs/production-readiness-learning.md](docs/production-readiness-learning.md) - learning readiness notes
- [docs/operations-checklist.md](docs/operations-checklist.md) - local operations checklist
- [docs/data-and-outbox.md](docs/data-and-outbox.md) - data, outbox, idempotency, duplicate handling
- [docs/microservices-dao-ownership.md](docs/microservices-dao-ownership.md) - DAO/table ownership matrix

## Scope

This repository is a learning environment. Build success, local smoke tests,
guardrail scripts, and code/documentation consistency are the completion
standard. It does not include a real production canary or observation period.


The user-authorized expansion branch `codex/ai-credit-platform-20261003` has
separate E0–E1 working-tree evidence from 2026-10-03: clean verification (19 modules,
235 tests), full isolated fresh/secure acceptance, and activated random sign,
manual first-draw rewards, task-event ingestion, finite pools and recovery.
The enabled stack passed 47 Playwright tests in two consecutive runs
(27 mocked API / 20 real-stack cases). Five actual process-exit boundaries,
budget races, late rejected grants, identity persistence and live RPC security
were checked with 172 reward/identity assertions plus 27 secure assertions.
See [implementation plan section 12](docs/ai-credit-platform-implementation-plan.md#12-2026-10-03freshsecure-与新奖励启用验收)
for artifact hashes, default-stack restoration and precise unverified boundaries.
This evidence does not change the historical freeze commit or establish
production readiness; expansion flags remain off in the normal environment.
