# Spring Cloud Gateway as a Security Facade (demo)

Protect a live microservice **without touching it**. A Node.js `echo-server` stays completely untouched; a Spring Cloud Gateway app (`gateway-facade`) sits in front of it and a ~20-line custom filter (`RogueMessage`) returns `403` for any request body containing one of the configured blocked strings (env var `BLOCKED_STRINGS`, comma-separated; default `rogue message`). Think of it as a **per-microservice WAF** added after the build, tailored to one threat signature on one route.

## Architecture

```
 Client --HTTPS--> CF GoRouter --> gateway-facade (Spring Cloud Gateway, RogueMessage filter)
                                        |  Path=/echo/** , StripPrefix=1
                                        v  internal route + network policy (tcp/8080)
                                   echo-server.apps.internal  (Node.js, no security logic)
```

| Piece | Path | What it is |
|---|---|---|
| Echo server | `echo-server/` | Dependency-free Node.js server echoing method, path, query, headers, body as JSON |
| Gateway facade | `gateway-facade/` | Spring Boot 3.5 + Spring Cloud 2025.0 (Gateway Server WebFlux), `RogueMessageFilter`, tests |
| Demo client | `demo-client/` | `demo.js` (Node 18+, global `fetch`) and optional `index.html` |
| Slides | `slides/` | reveal.js deck (`index.html`, `slides.md`) and the one-pager (`architecture-one-pager.html/.md`) |

The filter: [`gateway-facade/src/main/java/com/example/facade/RogueMessageFilter.java`](gateway-facade/src/main/java/com/example/facade/RogueMessageFilter.java). Route wiring: [`application.yml`](gateway-facade/src/main/resources/application.yml); a properties-format equivalent is in [`docs/application.properties.example`](docs/application.properties.example).

```yaml
spring.cloud.gateway.server.webflux.routes:
  - id: echo
    uri: ${ECHO_URI:http://echo-server.apps.internal:8080}
    predicates: [ "Path=/echo/**" ]
    filters:
      - StripPrefix=1
      - RogueMessage
```

> Note: with Spring Cloud 2025.0 the starter is `spring-cloud-starter-gateway-server-webflux` (the old `spring-cloud-starter-gateway` name is deprecated) and properties live under `spring.cloud.gateway.server.webflux`.

## Prerequisites

- CF CLI v8 and access to a Cloud Foundry / Tanzu foundation (VCF) with an org/space you can push to, `nodejs_buildpack` and a Java buildpack, and the `apps.internal` domain. Marketplace access is only needed for the optional Tanzu service path below.
- Java 17+ and Maven (the gateway ships a Maven wrapper, `./mvnw`)
- Node.js 18+

## Deploy to Cloud Foundry

```bash
cf login -a https://api.<your-system-domain> --sso     # or -u/-p
cf target -o <org> -s <space>

# 1. Echo server (untouched backing app, internal route only)
cd echo-server
cf push                      # manifest.yml: echo-server, nodejs_buildpack, 128M, echo-server.apps.internal
cd ..

# 2. Gateway facade
cd gateway-facade
./mvnw -q clean package      # builds target/gateway-facade.jar (runs the tests)
# public route in manifest.yml: gateway-facade.homelab1.fynesy.com
cf push                      # manifest.yml: java buildpack, JRE 17, 1G, ECHO_URI env
cd ..

# 3. Allow gateway -> echo-server container-to-container traffic (required: echo-server only has the internal route)
cf add-network-policy gateway-facade echo-server --protocol tcp --port 8080
cf network-policies      # expect: gateway-facade   echo-server   tcp   8080   <org>   <space>

# 4. Verify
curl -s -X POST https://gateway-facade.homelab1.fynesy.com/echo/ -d 'hello'                 # 200, echoed JSON
curl -s -i -X POST https://gateway-facade.homelab1.fynesy.com/echo/ -d 'a rogue message'    # 403 {"blocked": true, "reason": "blocked content detected"}
curl -s -i -X POST https://gateway-facade.homelab1.fynesy.com/echo/ -d 'drop table users'     # 403 (second configured string)

# Health of the gateway itself (Spring Boot Actuator; served by the gateway, not routed to echo-server)
curl -s -i https://gateway-facade.homelab1.fynesy.com/actuator/health                       # 200 {"status":"UP"}
curl -s https://gateway-facade.homelab1.fynesy.com/actuator/health/liveness                 # 200 {"status":"UP"}
curl -s https://gateway-facade.homelab1.fynesy.com/actuator/health/readiness                # 200 {"status":"UP"}
```

`manifest.yml` uses `java_buildpack_offline`; switch to `java_buildpack` if your foundation only has the online one. On CF the echo server's container port is 8080 (the platform sets `$PORT`), hence `ECHO_URI=http://echo-server.apps.internal:8080`.

### Optional: Spring Cloud Gateway for VMware Tanzu

On foundations with the Tanzu marketplace tile, `cf create-service p.gateway <plan> my-gateway` provisions a managed gateway where routes are supplied as config and custom filters can be packaged as an extension. That is the production-grade alternative; this repo keeps the self-contained `cf push` app as the primary path because it runs on any CF.

## Demo runbook

1. **Show the app naked**: `cf push` echo-server. Point out it has an internal route only, and the code contains no security logic.
2. **Describe the zero-day**: pretend the payload `rogue message` exploits it; the fix will take days.
3. **Show the filter** (`RogueMessageFilter.java`) and the one-line YAML (`- RogueMessage`).
4. **Push the facade**: `./mvnw -q clean package && cf push`, then `cf add-network-policy ...`.
   **Health check**: `curl -s https://gateway-facade.homelab1.fynesy.com/actuator/health` -> `{"status":"UP"}` (CF itself probes `/actuator/health/liveness`, see `health-check-type: http` in the gateway manifest).
5. **Run the client**: `GATEWAY_URL=https://gateway-facade.homelab1.fynesy.com node demo-client/demo.js` – expect `200` for the clean request, `403` for the rogue one and `403` for the `drop table` one (exit code 0).
6. **Takeaway**: `git diff` on `echo-server/` is empty – protection added post-build, zero changes to the microservice.
7. Slides: open `slides/index.html` (reveal.js from CDN); the one-pager is `slides/architecture-one-pager.html`.

## Run locally

```bash
# terminal 1: echo server on 8081
PORT=8081 node echo-server/server.js

# terminal 2: gateway on 8080
cd gateway-facade && ./mvnw -q clean package
ECHO_URI=http://localhost:8081 java -jar target/gateway-facade.jar

# terminal 3: demo client
GATEWAY_URL=http://localhost:8080 node demo-client/demo.js
```

Tests only: `cd gateway-facade && ./mvnw -q verify` (WebTestClient: clean -> 200 with body intact, rogue -> 403 JSON, empty body -> forwarded; multiple configured strings; empty `BLOCKED_STRINGS` blocks nothing; health endpoints).

## Cleanup

```bash
cf delete gateway-facade -f -r
cf delete echo-server -f -r
cf remove-network-policy gateway-facade echo-server --port 8080 --protocol tcp   # if the apps still exist
```

## Caveats

Literal string matching is a stop-gap that buys time, not a fix: still patch the app. Layer in a real WAF, rate limiting, request-size limits and mTLS for production.

## License

MIT, see [LICENSE](LICENSE).

## Blocked strings (`BLOCKED_STRINGS`)

`RogueMessageFilter` reads the comma-separated env var `BLOCKED_STRINGS` once at startup, via the property `facade.blocked-strings: ${BLOCKED_STRINGS:rogue message}` in `application.yml`.

| `BLOCKED_STRINGS` | Behaviour |
|---|---|
| not set | defaults to `rogue message` |
| `rogue message,drop table` (gateway manifest) | blocks bodies containing either string |
| ` rogue message , drop table ` | whitespace around entries is trimmed |
| set but empty | blocks nothing; logs a `WARN` at startup |

Matching is a case-sensitive `contains` on the request body. At startup the filter logs only the **count** of configured strings, never their values, and the 403 body never echoes the matched string: `{"blocked": true, "reason": "blocked content detected"}`. Change the list with `cf set-env gateway-facade BLOCKED_STRINGS '...'` followed by `cf restart gateway-facade`.

## Deployed configuration (homelab CF, org/space `hermes`)

- Gateway route: `https://gateway-facade.homelab1.fynesy.com` (apps domain `homelab1.fynesy.com`)
- echo-server: internal route `echo-server.apps.internal` only, listens on port 8080 on CF
- Network policy: `gateway-facade -> echo-server tcp 8080`

| Env var (gateway-facade) | Value | Purpose |
|---|---|---|
| `ECHO_URI` | `http://echo-server.apps.internal:8080` | Backend the `echo` route proxies to |
| `BLOCKED_STRINGS` | `rogue message,drop table` | Comma-separated strings the `RogueMessage` filter blocks |
| `LOGGING_LEVEL_REACTOR_NETTY` | `INFO` | Reactor Netty (the gateway's HTTP server/client) log level; flip to `DEBUG` when needed |
| `LOGGING_LEVEL_ORG_APACHE_CATALINA` | `INFO` | Tomcat logger; no effect here because the gateway runs on Netty, kept as a knob (flip to `DEBUG` if needed) |

All four are in `gateway-facade/manifest.yml`. Vars set with `cf set-env` and not listed in the manifest are also kept by a later `cf push`.

The echo-server logs every incoming POST body to stdout (`Received POST: ...`), so `cf logs echo-server --recent` shows requests forwarded by the gateway.
