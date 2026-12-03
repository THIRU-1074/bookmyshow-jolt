# BookMyShow on Jolt 1.1.0

Upgrades BookMyShow on Jolt from `1.0.0` (Jolt `v0.4.1` via JitPack) to **Jolt `0.5.1` from Maven Central**, updates the seeded catalog to 2026 Indian releases, and integrates Jolt's agentic developer-experience features end to end.

## Maven Central dependency

Removes the JitPack `<repositories>` configuration and resolves Jolt directly from Maven Central (`io.github.thiru-1074:jolt-core:0.5.1`, `jolt-auth:0.5.1`, `jolt-db:0.5.1`).

## Highlights

- **Transactional Plan & Apply (`Prefer: dry-run` + `X-Confirm-Token`)**: Dry-run rollback support via `Db.inDryRunTransaction` (`SqliteDb`) wired on booking cancellation (`POST /api/bookings/:id/cancel`) and show cancellation (`POST /api/admin/shows/:id/cancel`, `POST /api/owner/shows/:id/cancel`), recording preview effects while holding gateway refunds until live confirmation (`Idempotent` bypasses idempotency storage on dry runs).
- **Durable `AsyncAction` report exports**: SQLite-backed `DbActionStore` powering checkpointed admin summary report exports (`POST /api/admin/reports/export`, `GET /api/admin/reports/export/:id`, `GET /api/admin/reports/export/:id/events`, `DELETE /api/admin/reports/export/:id`) with SSE progress streaming.
- **Zero-drift contracts and Agent Map**: `.returns(...)` annotations on typed endpoints, generated TypeScript client (`web/src/api/jolt-client.gen.ts`), `docs/app-llms.txt`, and opt-in `/.well-known/llms.txt` in dev mode (`Main.isBackendPath` updated so SPA fallback does not shadow `/.well-known/`).
- **Catalog V6 & contract lockstep**: V6 real catalog seed data, synchronized RBAC (`docs/RBAC.md`, `web.Permissions`, `RbacTest`), OpenAPI (`api/openapi.yaml`, `ApiCoverageTest`, `ApiSchemaTest`, `web/src/api/schema.d.ts`), and `AgenticDxTest` proving Plan & Apply, `AsyncAction` persistence/SSE, `Contracts`, capability scopes, `OutcomeMap`, and `Migrations.runNamespace`.

## Verification

- `mvn -B clean verify` after clearing local `~/.m2/repository/io/github/thiru-1074`: resolves Jolt `0.5.1` directly from `repo.maven.apache.org`, runs all JUnit suites, Spotless check, and JaCoCo report.
- `web/`: `npm run gen:api`, `npm run lint` (`eslint` + `tsc --noEmit`), `npm test` (`vitest run`), and `npm run build` (`vite build`).
