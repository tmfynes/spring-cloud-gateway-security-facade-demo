# Implementation notes — Management Plane

Implements `docs/MANAGEMENT_PLANE_DESIGN.md` on branch `feature/management-plane`. No secrets committed; no `cf push`/`delete`/`restage` run against live apps during implementation.

## What landed

### 1. `gateway-facade` parameterization (backwards compatible)

`application.yml` / `docs/application.properties.example` now resolve the route from:

- `BACKEND_URI` (new, generic alias) falling back to `ECHO_URI` (unchanged default `http://echo-server.apps.internal:8080`)
- `GATEWAY_PATH` (default `/echo/**`)
- `GATEWAY_STRIP_PREFIX` (default `1`; `0` = transparent catch-all)

Route `id: echo` kept. `RogueMessageFilter` untouched. New tests: `BackendUriFallbackTest` (`BACKEND_URI` used when `ECHO_URI` unset), `CatchAllGatewayTest` (`GATEWAY_PATH=/**` + `GATEWAY_STRIP_PREFIX=0` forwards transparently, `RogueMessage` still blocks, `/actuator/health` still served by the gateway itself). The catch-all test's stub backend runs as a standalone Reactor Netty server rather than a `RouterFunction` bean in the same `ApplicationContext` — a bean mapped to the same full path as the gateway's own route would race Spring's `RouterFunctionMapping` against the gateway's `RoutePredicateHandlerMapping` for that exchange and could win, silently bypassing the gateway (and `RogueMessageFilter`) entirely. All 15 pre-existing tests pass unmodified.

### 2. `management-plane/` module (new)

Spring Boot 3.5.16, Java 17, `spring-boot-starter-web` (servlet MVC) + `spring-boot-starter-actuator`, static SPA under `src/main/resources/static/`. Own Maven wrapper, independent of `gateway-facade`'s build.

- `cf.CloudFoundryOperations` — one interface, two implementations:
  - `MockCloudFoundryOperations` — in-memory fixture (`echo-server`, `gateway-facade`, `sample-api`), used by default and by all tests.
  - `LiveCloudFoundryOperations` — CAPI v3 (apps/env/routes/destinations/restart) + UAA password grant (`UaaTokenService`, client `cf`, empty secret) + networking v1 external policies. TLS verification is skipped only when `MGMT_CF_SKIP_SSL_VALIDATION=true` (or the legacy `CF_SKIP_SSL_VALIDATION`, kept for consistency with this homelab's other CF apps) — never by default.
  - `CapiJson` — pure JSON parsing (apps, env, routes+domains, policies), split out so it can be unit-tested against fixtures with no network calls.
- `security.AdminTokenFilter` — guards every `/api/**` route except `/api/health`; accepts `Authorization: Bearer <token>`, `X-Admin-Token: <token>`, or HTTP Basic password. In mock mode with no `MGMT_ADMIN_TOKEN` set, defaults to `mock-admin-token` (local tests/demo only); in live mode an unset token means no request can ever authenticate.
- `service.ManagementFacade` + `service.EventLog` — orchestrates every mutating call (`setRule`/`inject`/`cutover`/`bypass`) and appends an `Event` to a 200-entry ring buffer; enforces `MGMT_TARGET_ALLOWLIST` before any CF call.
- REST API: `GET /api/health`, `GET /api/status`, `GET /api/apps`, `GET /api/events`, `POST /api/rules`, `POST /api/inject`, `POST /api/cutover`, `POST /api/bypass` — all under `api/`, matching the design doc's table.
- SPA (`static/index.html` + `css/app.css` + `js/app.js`, vanilla JS, no build step): token gate (sessionStorage, or one-shot `?token=`), dashboard cards for echo-server/gateway (state, routes, blocked strings, policy, health), inject form (target app picker, blocked-string input, catch-all checkbox), Deploy+Cutover / Bypass buttons with a confirm on cutover, scrolling events log, 5s auto-refresh paused while an action is in flight.
- `manifest.yml` — `java_buildpack_offline`, JRE 17, 1G memory/disk, route `management-plane.homelab1.fynesy.com`, `MGMT_CF_MODE=live` plus `CF_API`/`CF_LOGIN`/`CF_ORG`/`CF_SPACE`/`MGMT_CF_SKIP_SSL_VALIDATION`. No token, username, or password in the manifest — those are `cf set-env` or a bound `cf-api` UPS only.
- `application-mock.yml` — `SPRING_PROFILES_ACTIVE=mock` is an explicit, env-var-free way to get the same result as `MGMT_CF_MODE=mock` plus a default admin token, for a zero-config local run.

## Run it locally (mock, no CF)

```bash
cd management-plane
./mvnw -q clean package
SPRING_PROFILES_ACTIVE=mock java -jar target/management-plane.jar
# open http://localhost:8080 — token: mock-admin-token
```

Manually verified over real HTTP against the packaged jar: `/api/health` (200, unauthenticated), `/api/status` (401 without a token, 200 with `mock-admin-token`), `/`, `/api/apps`, and a live `inject` → `cutover` round trip on `sample-api`, each producing the expected `Event` in `/api/events`.

## Test counts (Surefire, this run)

- `gateway-facade`: **20/20** passing, 0 failures/errors (`./mvnw -q clean verify`) — 15 pre-existing + 5 new (`BackendUriFallbackTest` ×2, `CatchAllGatewayTest` ×3).
- `management-plane`: **19/19** passing, 0 failures/errors (`./mvnw -q clean verify`) — `AdminAuthTest` ×6, `MockFlowIntegrationTest` ×7, `StatusControllerMockTest` ×2, `LiveClientParsingTest` ×4.

No secrets appear in any committed file, test fixture, log, or API response; `src/test/resources/cf-fixtures/env.json` includes a deliberately unrelated, redacted-looking key to prove `CapiJson.parseEnv` only ever extracts the named tracked keys.

## Known gaps / not done

- `LiveCloudFoundryOperations` is implemented against the design doc's CAPI/networking-v1 call table but has no automated smoke test against a real foundation (design doc marks this optional, "skip by default"); it's covered only via the pure-parsing fixtures in `LiveClientParsingTest`.
- `GET /api/status?app=` (the "plus extras" clause in the design doc) is not wired up; the dashboard always returns `echo-server` + `gateway-facade`, matching the documented JSON shape.
