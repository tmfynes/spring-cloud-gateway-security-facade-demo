# Spring Cloud Gateway as a Security Facade
Protect a live microservice without touching it - Cloud Foundry on VCF / Tanzu. Mark Fynes, 2026

---
## Threat model
- A **zero-day** is disclosed in a microservice that is already live
- You **can't patch fast**: no fix yet, code owned by another team, or a days-long rebuild/redeploy cycle
- The exploit arrives as a recognisable request payload (e.g. a poisoned body)
- How do we cut exposure *today*, without modifying the app?

---
## The pattern: security facade
- An **API gateway** in front of the service is the single **enforcement point**
- Inspect and reject malicious traffic *before* it reaches the app
- Rules are tiny, **route-scoped** filters: one threat signature, one path
- The app keeps only an internal route; the gateway owns the public one

---
## Architecture
Client -> CF GoRouter -> **gateway-facade** (Spring Cloud Gateway + `RogueMessage`)
-> internal route `echo-server.apps.internal` (network policy :8080) -> **echo-server** (untouched)

    /echo/** -> [RogueMessage] -> StripPrefix=1 -> http://echo-server.apps.internal:8080/**
    body contains "rogue message"?  yes -> 403 {"blocked": true, "reason": "blocked content detected"}
                                     no -> forward, body intact

---
(One-pager: see architecture-one-pager.md - "A per-microservice WAF you add after the build")

---
## The filter (the centrepiece)
See `gateway-facade/src/main/java/com/example/facade/RogueMessageFilter.java`.
Wired in YAML with `- RogueMessage` under the route's `filters`.

---
## Demo flow
1. `cf push` **echo-server** (internal route only, no security code)
2. `cf push` **gateway-facade** with the RogueMessage filter
3. `cf add-network-policy gateway-facade echo-server --port 8080 --protocol tcp`
4. `node demo.js`: clean POST -> **200** echoed; rogue POST -> **403** JSON block

---
## Takeaway
- Protection was added **post-build**
- **Zero changes** to the microservice: same code, same artifact
- ~20 lines of Java + 1 line of YAML bought time to patch properly
- Think *per-microservice WAF*, tailored to the attack vector

---
## Caveats and next steps
- String matching is a **stop-gap**, not a fix: still patch the app
- Layer in a real **WAF** / managed rule sets for generic attacks
- **Rate limiting** (`RequestRateLimiter`) and request size limits
- **mTLS** / app identity so only the gateway can reach the app
- Productionise with **Spring Cloud Gateway for VMware Tanzu** (`p.gateway`), packaging the filter as an extension
