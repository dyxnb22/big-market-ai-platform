---
name: local-verify
description: >-
  Chooses and runs Big Market local verification (Maven tests, Docker stack
  scripts, smoke API, Playwright). Use after code changes, before claiming a
  BM fixed or closed loop, or when the user asks how to verify / smoke-test.
---

# Local verify

## Trust ladder (low → high)

| Check | Catches | Limitation |
| --- | --- | --- |
| `mvn -pl <module> -am test` | Selected module tests, including Context tests if present | Depends on the selected tests; does not prove Docker runtime |
| `mvn -B clean verify -DfailIfNoTests=false` | Clean 20-module reactor and Context tests | Does not prove Docker runtime or business state |
| Service `@SpringBootTest` | Missing beans, bad scan | Needs test deps/config |
| Mapper SqlSessionFactory test | Duplicate statement ids | Per-launcher XML only |
| `./scripts/validate-microservices-stack.sh` | Verify + migrations + health + smoke (auto-start only with `--start-stack`) | Mutates reachable MySQL; not the full business path |
| `./scripts/smoke-test-microservices.sh` | Basic health/routing | Not logged-in draw/MQ final state |
| `./scripts/smoke-api.sh` | HTTP reachability | Often prints only — weak assertions |
| `./scripts/validate-microservices-runtime-safety.sh` | Some static patterns | Can miss runtime failures or report static false alarms; exact current limitations are in LEARNING-FREEZE |
| Manual/DB check after Docker | Real closed loop | Heavier |
| `npm test` (Playwright) | Mocked API UI cases and real-stack flows | Mocked cases do not prove authorization or account effects |

## Recommended by change type

- **Boot/scan/mapper/XXL:** clean Context tests + mapper parse + (if Docker) health on 8083/8085/8080; do not add extra Provider applications to the test matrix.
- **Money/stock/MQ:** unit/integration for idempotency + one end-to-end DB/Redis/MQ state check.
- **Frontend stage/logout:** Playwright or manual assert activityId + revoked JWT.
- **Docs-only:** no stack required.

## Execution entry

Use `docs/operations-checklist.md` for commands, modes, side effects and isolated verification;
`docs/platform-migration.md` for storage/admissions and cutover.
Read tool versions from `docs/technology-stack.md` and current gate limitations from LEARNING-FREEZE.
Both stack validation and acceptance can migrate reachable MySQL without start-stack.

## Reporting

When summarizing verification, state **what ran** and **what it cannot prove**. Do not say “closed loop verified” after only runtime-safety, compile, or a health endpoint; the current seven-service stack needs `acceptance.sh` for that claim.
