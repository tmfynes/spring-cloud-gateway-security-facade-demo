# Management Plane — design

Extension of `spring-cloud-gateway-security-facade-demo` so an authenticated admin can **see** the live echo-server + gateway-facade, **inject** a blocked-string rule, **deploy + cut over** public traffic through the gateway (C2C to the target on `*.apps.internal`), and **bypass/rollback** in one click.

This document is the implementation contract. Do not invent extra CF orgs/spaces, do not delete or restage sibling apps, do not put secrets in the repo, UI, logs, or git history.

## Goals

1. Dashboard: live status of **echo-server** and **gateway-facade** (and, after inject, any chosen target): process state, public + internal routes, protection/rule status (blocked-string **count and names** are OK for the authenticated admin), C2C network-policy status.
2. Injection UI: pick an application, enter the request-string signature the `RogueMessage` filter should match/block.
3. Deploy + Cutover: ensure a gateway sits in front, C2C policy exists, public hostname moves to the gateway; target keeps/gets `*.apps.internal`.
4. Bypass/rollback: reverse the cutover in one click (live demo toggle).
5. Reuse existing `RogueMessageFilter`, INFO blocked-request logging (path + client IP from leftmost `X-Forwarded-For`), `BLOCKED_STRINGS`, and `cf add-network-policy` / Networking API v1.
6. Parameterize the gateway (backend URI, path prefix vs catch-all, strip-prefix, blocked strings) via env/config with **backwards-compatible defaults** so `/echo/**` + `StripPrefix=1` is unchanged. All existing gateway-facade tests stay green; add tests for new behavior.
7. Runnable **MOCK** mode (in-memory fake CF client) so the UI + flow can be tested when CF is down.

Non-goals (this extension): changing echo-server source; a real WAF; multi-foundation; deleting apps; printing or storing CF passwords.

## Current baseline (do not break)

| Piece | Notes |
|---|---|
| `echo-server` | Node, internal route `echo-server.apps.internal` only, port 8080 on CF |
| `gateway-facade` | Spring Boot **3.5.16** + Spring Cloud **2025.0.3**, WebFlux Gateway, `RogueMessageFilter`, actuator health/liveness/readiness |
| Route | `Path=/echo/**`, `StripPrefix=1`, `uri=${ECHO_URI:http://echo-server.apps.internal:8080}` |
| Filter | `BLOCKED_STRINGS` → `facade.blocked-strings`; startup logs **count only**; 403 JSON never echoes the match; INFO log `Blocked request to {path} from {ip} — blocked content detected` |
| Tests | 15 unit tests under `gateway-facade/src/test/java` — all must keep passing |
| CF | `api.homelab1.fynesy.com`, org/space `hermes`, apps domain `homelab1.fynesy.com`, internal domain `apps.internal` |
| Policy | `gateway-facade -> echo-server tcp 8080` (already exists; do not remove) |
| HEAD at branch start | `34a31d1c83ee6cdb2fb56304416aadde2a5c203d` on `feature/management-plane` |

Deployed live apps **must remain running**. Implementation may `cf set-env` / restart **only** if an operator uses the Management Plane against CF; local tests use MOCK. Claude Code / Hermes must **not** `cf delete`, unmap, or restage `echo-server` / `gateway-facade` while coding.

## Architecture

```
 Browser --HTTPS--> management-plane (Spring Boot 3.5 MVC + static SPA)
                         |  Bearer/X-Admin-Token (MGMT_ADMIN_TOKEN)
                         v
              CloudFoundryClient (interface)
                 /                    \
        LiveCfClient                 MockCfClient
        (CAPI v3 +                   (in-memory
         UAA + networking/v1)         fixture of echo-server + gateway-facade)
                         |
                         v  (live only, never logged)
              CF API  https://api.homelab1.fynesy.com
              Networking  /networking/v1/external/policies

 After cutover (unchanged data path):
 Client --HTTPS--> GoRouter --> gateway-facade (RogueMessage)
                                      |  C2C + network policy tcp/8080
                                      v
                                 <target>.apps.internal
```

**Choice: Spring Boot 3.5 + Java 17** for the management plane (same parent version as gateway-facade), **servlet MVC** (`spring-boot-starter-web`) serving a **static single-page UI** from `classpath:/static/`. Not WebFlux: the mgmt app is a control plane, not a proxy. Not Thymeleaf-rendered pages: one HTML/CSS/JS SPA talking JSON to `/api/*`.

Gateway remains a **separate** app. The management plane never proxies user traffic.

## Security model

Runtime-only secrets (never in git, never in `manifest.yml` values, never returned by the API, never written to logs):

| Env / UPS | Purpose |
|---|---|
| `MGMT_ADMIN_TOKEN` | Shared admin token. Required unless `MGMT_CF_MODE=mock` **and** `MGMT_ADMIN_TOKEN` unset — in mock, default token `mock-admin-token` for local tests only (documented). |
| `CF_API` | e.g. `https://api.homelab1.fynesy.com` |
| `CF_USERNAME` / `CF_PASSWORD` | UAA password grant via public client `cf` (Basic `Y2Y6`). Homelab login URL: `https://login.homelab1.fynesy.com` (override `CF_LOGIN`). |
| `CF_SKIP_SSL_VALIDATION` | `true` on this homelab (private CA) |
| `CF_ORG` / `CF_SPACE` | default `hermes` / `hermes` |
| Optional UPS `cf-api` | JSON keys `api`, `login`, `username`, `password`, `skip_ssl_validation`, `org`, `space` — same as other homelab apps. Read from `VCAP_SERVICES` if env vars absent. |

Authn on UI + API:

- All `/api/**` except `GET /api/health` require `Authorization: Bearer <token>` **or** `X-Admin-Token: <token>` **or** HTTP Basic with password equal to the token (username ignored / `admin`).
- Static `/` is served always; the SPA sends the token on every API call (sessionStorage, never localStorage dump to logs). Unauthenticated API → `401`.
- `GET /actuator/health` unauthenticated (CF health check). Do **not** expose env, heapdump, or gateway routes. `management.endpoints.web.exposure.include=health,info`, `show-details=never`.
- Filter/interceptor must not log the token, `Authorization`, `CF_PASSWORD`, or request bodies of login.

Scope rails:

- Live client **only** talks to the configured org/space. Never enumerate other orgs.
- Refuse destructive verbs: no `DELETE /v3/apps`, no `cf delete`. Cutover/bypass only map/unmap routes and destinations.
- Do not remove the existing `gateway-facade -> echo-server tcp 8080` policy unless replacing it with an identical one.
- Optional allowlist env `MGMT_TARGET_ALLOWLIST` (comma-separated app names). If set, inject/cutover/bypass only those names. Default empty = any app in the space (demo flexibility) but the UI highlights `echo-server`.

## Gateway parameterization (backwards compatible)

Edit `gateway-facade/src/main/resources/application.yml` (and `docs/application.properties.example`) so routes are env-driven **without changing defaults**:

| Property / env | Default | Effect |
|---|---|---|
| `ECHO_URI` | `http://echo-server.apps.internal:8080` | existing backend URI |
| `BACKEND_URI` | falls back to `ECHO_URI` | alias for transparent/generic fronting |
| `GATEWAY_PATH` | `/echo/**` | Path predicate |
| `GATEWAY_STRIP_PREFIX` | `1` | `StripPrefix` parts; `0` = transparent (catch-all) |
| `BLOCKED_STRINGS` | `rogue message` | unchanged |

Suggested YAML:

```yaml
facade:
  blocked-strings: ${BLOCKED_STRINGS:rogue message}
  backend-uri: ${BACKEND_URI:${ECHO_URI:http://echo-server.apps.internal:8080}}
  path: ${GATEWAY_PATH:/echo/**}
  strip-prefix: ${GATEWAY_STRIP_PREFIX:1}

spring.cloud.gateway.server.webflux.routes:
  - id: backend
    uri: ${facade.backend-uri}
    predicates: [ "Path=${GATEWAY_PATH:/echo/**}" ]
    filters:
      - StripPrefix=${GATEWAY_STRIP_PREFIX:1}
      - RogueMessage
```

Keep route id `echo` **or** keep `echo` as the id (prefer **keep `id: echo`**) so existing mental model / docs stay valid.

Catch-all (transparent front of an app): `GATEWAY_PATH=/**` and `GATEWAY_STRIP_PREFIX=0`. Actuator must still be served by the gateway app, not proxied. Add a test that with catch-all, `GET /actuator/health` is `200 {"status":"UP"}` from the gateway.

`RogueMessageFilter` stays as-is (reuse). Do not log blocked-string values at startup (count only remains).

Existing tests bind `ECHO_URI` and hit `/echo/ping` — they must pass with no test changes required. Add **new** test classes for catch-all and `BACKEND_URI`.

## Management plane module

New top-level `management-plane/` (not a Maven reactor parent unless you add a trivial aggregator; **do not** turn gateway-facade into a submodule in a way that breaks `cd gateway-facade && ./mvnw -q clean verify`).

### Files to add

```
management-plane/
  pom.xml                          # Boot 3.5.16, java 17, web, actuator, test
  manifest.yml                     # NO secrets; host management-plane
  src/main/java/com/example/mgmt/
    ManagementPlaneApplication.java
    config/WebConfig.java          # CORS off by default; same-origin SPA
    security/AdminTokenFilter.java
    cf/CloudFoundryOperations.java # interface
    cf/LiveCloudFoundryOperations.java
    cf/MockCloudFoundryOperations.java
    cf/UaaTokenService.java        # live only; never log token
    cf/CfProperties.java           # @ConfigurationProperties("mgmt.cf")
    api/ApiExceptionHandler.java
    api/StatusController.java
    api/AppsController.java
    api/RuleController.java
    api/CutoverController.java
    api/EventsController.java
    api/HealthController.java
    service/ManagementFacade.java  # orchestrates actions + event log
    service/EventLog.java          # in-memory ring buffer (last ~200)
    model/*.java                   # DTOs: Dashboard, AppView, RouteView, PolicyView, Event
  src/main/resources/
    application.yml
    static/index.html
    static/css/app.css
    static/js/app.js
  src/test/java/com/example/mgmt/
    MockFlowIntegrationTest.java   # full inject → cutover → bypass in mock
    AdminAuthTest.java
    StatusControllerMockTest.java
    LiveClientParsingTest.java     # JSON fixtures, no network
  src/test/resources/cf-fixtures/  # sample CAPI JSON (no credentials)
```

### Files to modify

| File | Change |
|---|---|
| `gateway-facade/src/main/resources/application.yml` | env-driven path / strip / backend-uri alias |
| `docs/application.properties.example` | same keys |
| `gateway-facade/src/test/java/...` | **add** catch-all + BACKEND_URI tests; do not weaken existing tests |
| `README.md` | new section **Management Plane** (runbook below) |
| `.gitignore` | already ignores `.env`, `target/`, `*.log` — keep |

No secrets in any of the above.

### Manifest (`management-plane/manifest.yml`)

```yaml
applications:
  - name: management-plane
    path: target/management-plane.jar
    memory: 768M
    disk_quota: 1G
    instances: 1
    buildpacks:
      - java_buildpack_offline
    env:
      JBP_CONFIG_OPEN_JDK_JRE: '{ jre: { version: 17.+ } }'
      JBP_CONFIG_SPRING_AUTO_RECONFIGURATION: '{ enabled: false }'
      MGMT_CF_MODE: live
      CF_API: https://api.homelab1.fynesy.com
      CF_LOGIN: https://login.homelab1.fynesy.com
      CF_ORG: hermes
      CF_SPACE: hermes
      CF_SKIP_SSL_VALIDATION: "true"
      # MGMT_ADMIN_TOKEN, CF_USERNAME, CF_PASSWORD: cf set-env or UPS cf-api — never here
    health-check-type: http
    health-check-http-endpoint: /actuator/health
    routes:
      - route: management-plane.homelab1.fynesy.com
```

Java app must bind `server.port=${PORT:8080}` and `server.address=0.0.0.0`. Fat JAR via `spring-boot-maven-plugin`, `finalName: management-plane`. Package with `./mvnw -q clean verify` then `cf push` from `management-plane/` so `path:` uploads the JAR. **Do not push during implementation unless asked.**

## HTTP API (management plane)

Base: same origin. JSON. Auth as above.

| Method | Path | Action |
|---|---|---|
| GET | `/api/health` | `{ status, mode: live\|mock, cfReachable }` — no secrets |
| GET | `/api/status` | Dashboard DTO (echo-server + gateway-facade always, plus `?app=` extras) |
| GET | `/api/apps` | Apps in the targeted space: name, guid, state, routes, process `1/1` style |
| GET | `/api/events` | Recent in-memory events (newest first) |
| POST | `/api/rules` | Body: `{ "gatewayApp": "gateway-facade", "blockedStrings": ["…"], "backendUri": "optional", "path": "optional", "stripPrefix": optional int }` → set env on gateway, restart |
| POST | `/api/inject` | Body: `{ "targetApp": "echo-server", "gatewayApp": "gateway-facade", "port": 8080, "catchAll": false }` → ensure gateway exists, C2C policy, set `BACKEND_URI`/`ECHO_URI` to `http://<target>.apps.internal:<port>`, internal route on target |
| POST | `/api/cutover` | Body: `{ "targetApp": "echo-server", "gatewayApp": "gateway-facade" }` → move **public** route(s) to gateway; target retains/gains internal route |
| POST | `/api/bypass` | Reverse cutover: public route(s) back on target; gateway may keep its own `gateway-facade.homelab1.fynesy.com` |

Idempotent where possible. Each mutating call appends an `Event` `{ ts, action, actor: "admin", summary, ok, error? }` — summaries may include app names and blocked-string **names** (admin-only UI); never passwords.

`GET /api/status` shape (illustrative):

```json
{
  "mode": "mock",
  "echoServer": {
    "name": "echo-server",
    "state": "STARTED",
    "processes": "1/1",
    "publicRoutes": [],
    "internalRoutes": ["echo-server.apps.internal"],
    "protection": "behind-gateway"
  },
  "gateway": {
    "name": "gateway-facade",
    "state": "STARTED",
    "processes": "1/1",
    "publicRoutes": ["gateway-facade.homelab1.fynesy.com"],
    "internalRoutes": [],
    "blockedStringCount": 2,
    "blockedStrings": ["rogue message", "drop table"],
    "backendUri": "http://echo-server.apps.internal:8080",
    "path": "/echo/**",
    "stripPrefix": 1,
    "health": "UP"
  },
  "policies": [
    { "source": "gateway-facade", "destination": "echo-server", "protocol": "tcp", "port": 8080, "present": true }
  ],
  "cutover": { "active": false, "publicOn": "gateway-facade" }
}
```

Blocked-string names come from the gateway app’s **env** (`BLOCKED_STRINGS`), not from logs.

## CF API calls (live client)

Auth: UAA password grant `POST {CF_LOGIN}/oauth/token` with `grant_type=password`, client `cf` / empty secret. Cache access token in memory; refresh on 401. Skip TLS verify only when `CF_SKIP_SSL_VALIDATION=true`.

CAPI (this foundation is CAPI **3.217** — do **not** use `states=` query on `GET /v3/apps`; it rejects `Unknown query parameter`. Filter `state` in the client).

| Use | Call |
|---|---|
| Space GUID | `GET /v3/organizations?names=` then `GET /v3/spaces?names=&organization_guids=` |
| List apps | `GET /v3/apps?space_guids=&per_page=100` |
| App env (blocked strings, ECHO_URI, …) | `GET /v3/apps/:guid/env` — parse `environment_variables` only in-process; **never log the document** (may contain other secrets). Extract named keys only. |
| Processes | `GET /v3/apps/:guid/processes` then `GET /v3/processes/:guid/stats` for instance state |
| Routes | `GET /v3/apps/:guid/routes` include destinations; domains `GET /v3/domains` |
| Set rule | `PATCH /v3/apps/:guid/environment_variables` `{ "var": { "BLOCKED_STRINGS": "a,b" } }` plus optional `BACKEND_URI` / `ECHO_URI` / `GATEWAY_PATH` / `GATEWAY_STRIP_PREFIX` |
| Restart | `POST /v3/apps/:guid/actions/restart` (or rolling `POST /v3/deployments` if restart is too blunt — restart is OK for this demo) |
| Ensure internal route | `POST /v3/routes` `{ host, relationships: { domain: apps.internal, space } }` then `POST /v3/routes/:guid/destinations` |
| Cutover | Add destination of existing **public** route to gateway; remove destination of target for that route. Do not delete the route object. |
| Bypass | Inverse destinations. |
| Policies list | `GET /networking/v1/external/policies` |
| Policies add | `POST /networking/v1/external/policies` `{ "policies": [ { "source": { "id": "<gw-guid>" }, "destination": { "id": "<tgt-guid>", "protocol": "tcp", "ports": { "start": 8080, "end": 8080 } } } ] }` |
| Ensure gateway droplet | If `gateway-facade` exists and is STARTED, **reuse it** (do not copy droplet, do not `cf push`). Only if missing: return a clear error “push gateway-facade first” — do **not** silently create apps from droplets in v1 unless copy is straightforward; prefer reuse. |

Inject algorithm:

1. Resolve target + gateway GUIDs in the space.
2. Ensure target has `http://<target-name>.apps.internal` mapped (create if missing).
3. `POST` network policy gateway → target tcp/`port` (default 8080) if not already present.
4. `PATCH` gateway env: `ECHO_URI` and `BACKEND_URI` = `http://<target-name>.apps.internal:<port>`; if `catchAll` then `GATEWAY_PATH=/**`, `GATEWAY_STRIP_PREFIX=0`, else leave path defaults (`/echo/**`, strip 1) when target is echo-server.
5. Restart gateway. Wait until process `STARTED` (poll stats, timeout ~120s).
6. Event log.

Cutover algorithm:

1. List public routes (domain not `apps.internal`) currently destined to target.
2. For each: add gateway as destination, remove target destination.
3. Gateway keeps its own original public route (`gateway-facade.homelab1.fynesy.com`) so the existing demo URL still works.
4. If target is echo-server and its only routes were internal, cutover is a no-op on routes (already true today) — still succeed and record `cutover: already-internal`. For a generic app with a public hostname, this is the real demo move.
5. Dashboard `cutover.active` true when any former public hostname of the target now points at the gateway.

Bypass: reverse destinations; do not delete policies; do not unset `BLOCKED_STRINGS`.

## MOCK mode

`MGMT_CF_MODE=mock` (or `CF_MOCK=true`) → `MockCloudFoundryOperations` seeded with:

- `echo-server` STARTED 1/1, internal `echo-server.apps.internal`, no public route
- `gateway-facade` STARTED 1/1, public `gateway-facade.homelab1.fynesy.com`, env `BLOCKED_STRINGS=rogue message,drop table`, `ECHO_URI=http://echo-server.apps.internal:8080`, `GATEWAY_PATH=/echo/**`
- policy gateway-facade → echo-server tcp 8080
- extra app `sample-api` STARTED 1/1, public `sample-api.homelab1.fynesy.com` (for cutover demo without CF)

Mutations update in-memory state so the UI can be walked: set rule, inject, cutover, bypass. Integration tests drive HTTP against `@SpringBootTest` with `MGMT_CF_MODE=mock` and `MGMT_ADMIN_TOKEN=mock-admin-token`.

Live client is not constructed in mock (no UAA).

## UI

Single page, dark, demo-friendly, no external build step (vanilla JS). Auto-refresh `/api/status` every 5s (pause while a modal/action is in flight).

Sections:

1. **Dashboard** — two primary cards: Echo server, Gateway. Status pill (STARTED/STOPPED), public vs internal routes, blocked-string count + chips (names), policy present/missing, cutover active/inactive.
2. **Inject rule** — app `<select>` from `/api/apps`, textarea/input “Request string to block”, optional catch-all checkbox, Submit → `POST /api/rules` and/or `POST /api/inject`.
3. **Deploy + Cutover** — one primary button; confirmation on the public hostname being moved.
4. **Bypass / rollback** — toggle or button, equally obvious for live demos.
5. **Events** — scrolling log.

No CF credentials fields in the UI. Token prompt on first load (or `?token=` once then stripped). Do not render env dumps.

## Test plan

### gateway-facade (must)

```
cd gateway-facade && ./mvnw -q clean verify
```

Sum Surefire `Tests run:` from `target/surefire-reports/*.txt`. Failures and errors must be 0. Existing 15 tests remain. New tests:

- Default path still `/echo/**` + strip 1 (covered by existing).
- `BACKEND_URI` used when `ECHO_URI` unset.
- `GATEWAY_PATH=/**` + `GATEWAY_STRIP_PREFIX=0` forwards `/echo/ping` to backend `/echo/ping` (stub maps that path); health still UP.
- Catch-all does not break RogueMessage 403.

### management-plane

```
cd management-plane && ./mvnw -q clean verify
```

- Unauthenticated `/api/status` → 401; `/api/health` and `/actuator/health` → 200.
- Wrong token → 401.
- Mock: list apps includes echo-server + gateway-facade; policy present; set rule updates blocked strings in status; inject on `sample-api` sets backend URI + policy; cutover moves public route; bypass restores it.
- Event log records each action.
- Responses and logs in tests never contain `CF_PASSWORD` or dummy passwords from fixtures (fixtures use empty/redacted).

Do not require a live CF for CI/unit tests.

## Demo runbook (README section “Management Plane”)

Local mock:

```bash
cd management-plane && ./mvnw -q clean package
MGMT_CF_MODE=mock MGMT_ADMIN_TOKEN=mock-admin-token java -jar target/management-plane.jar
# open http://localhost:8080  — token mock-admin-token
```

CF (after fat JAR; secrets via set-env / UPS, not manifest):

```bash
cd management-plane
./mvnw -q clean verify
cf push
cf set-env management-plane MGMT_ADMIN_TOKEN '<runtime>'
# CF_USERNAME / CF_PASSWORD or bind UPS cf-api
cf restage management-plane   # only this app
```

Live demo:

1. Open `https://management-plane.homelab1.fynesy.com`, authenticate.
2. Dashboard: echo-server internal-only, gateway public, policy tcp/8080, blocked strings visible.
3. Inject a new request string → gateway env + restart (existing `/echo/**` demo still works).
4. Optional: cutover a public app; show traffic through gateway; bypass restores.
5. Do not delete echo-server or gateway-facade.

## Implementation order

1. Gateway env parameterization + new gateway tests; `./mvnw -q clean verify` in `gateway-facade`.
2. `management-plane` skeleton, mock client, API, SPA, tests.
3. Live CF client behind the same interface (tested with fixtures; optional `@EnabledIfEnvironmentVariable` smoke — skip by default).
4. README + manifest.
5. Never commit `.env`, tokens, `cf env` output, or `application-local.yml` with passwords.

## Out of scope / do not do

- Do not `cf delete` / unmap live `echo-server` or `gateway-facade` while developing.
- Do not print or commit secrets, CF passwords, or `.env`.
- Do not touch Home Assistant, UniFi, other CF orgs/spaces, or other repos.
- Do not add a Maven parent that breaks `gateway-facade/mvnw`.
- Do not log `GET /v3/apps/:guid/env` payloads.
)
