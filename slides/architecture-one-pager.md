## A per-microservice WAF you add *after* the build

Injecting a safety layer in front of a live app is a web application firewall
scoped to **one** microservice, tailored to specific threat or attack-vector types.

**Layers**

1. **External client** - browser, partner API, attacker (`POST ... "rogue message"`)
2. **Spring Cloud Gateway facade** - route `Path=/echo/**` -> `StripPrefix=1` -> `RogueMessage`;
   buffers the body, matches the signature, returns `403` JSON or forwards intact
3. **echo-server (untouched)** - same code, same image, internal route `echo-server.apps.internal`

**What the operator gains**

- **Zero changes to the microservice** - no source, rebuild or redeploy of the vulnerable app
- **Protection in minutes** - one small filter + `cf push` of the gateway
- **Scoped to one route / one signature** - tailor the rule to the exact threat and path

| | Patch the app | Traditional WAF | Gateway security facade |
|---|---|---|---|
| Speed | Slow: find fix, code, test, ship | Fast, but central change process | Minutes: one filter, one push |
| Needs app code? | Yes, plus a rebuild and a redeploy | No | No, app is a black box |
| Precision | Exact, in the code | Coarse, app-agnostic generic rules | Per-service, per-route, per-signature |
