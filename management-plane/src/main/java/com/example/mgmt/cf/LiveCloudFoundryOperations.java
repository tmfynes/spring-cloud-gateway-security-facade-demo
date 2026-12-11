package com.example.mgmt.cf;

import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

import javax.net.ssl.SSLContext;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpHeaders;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.web.client.RestClient;

import com.example.mgmt.model.AppStatus;
import com.example.mgmt.model.AppSummary;
import com.example.mgmt.model.CutoverStatus;
import com.example.mgmt.model.Dashboard;
import com.example.mgmt.model.GatewayStatus;
import com.example.mgmt.model.PolicyView;
import com.example.mgmt.model.RouteView;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.net.http.HttpClient;

/**
 * Talks to a real CF foundation: CAPI v3 for apps/routes/env, UAA for auth, networking v1 for
 * C2C policies. Only ever targets the configured org/space; never enumerates others. Never
 * logs tokens, passwords, or raw {@code /v3/apps/:guid/env} documents.
 */
public class LiveCloudFoundryOperations implements CloudFoundryOperations {

    private static final Logger log = LoggerFactory.getLogger(LiveCloudFoundryOperations.class);
    private static final Set<String> TRACKED_ENV_KEYS = Set.of(
        "BLOCKED_STRINGS", "ECHO_URI", "BACKEND_URI", "GATEWAY_PATH", "GATEWAY_STRIP_PREFIX");
    private static final String APPS_INTERNAL_DOMAIN = "apps.internal";

    private final CfProperties props;
    private final RestClient capi;
    private final UaaTokenService tokens;
    private final ObjectMapper mapper = new ObjectMapper();

    private volatile String spaceGuid;

    public LiveCloudFoundryOperations(CfProperties props) {
        this.props = props;
        HttpClient.Builder httpClientBuilder = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10));
        if (props.isSkipSslValidation()) {
            httpClientBuilder.sslContext(trustAllSslContext());
        }
        JdkClientHttpRequestFactory requestFactory = new JdkClientHttpRequestFactory(httpClientBuilder.build());

        this.capi = RestClient.builder().baseUrl(props.getApi()).requestFactory(requestFactory).build();
        RestClient uaaClient = RestClient.builder().baseUrl(props.getLogin()).requestFactory(requestFactory).build();
        this.tokens = new UaaTokenService(uaaClient, props.getUsername(), props.getPassword());
    }

    @Override
    public String mode() { return "live"; }

    @Override
    public boolean cfReachable() {
        try {
            capi.get().uri("/v3/info").retrieve().toBodilessEntity();
            return true;
        } catch (Exception e) {
            log.warn("CF not reachable: {}", e.getClass().getSimpleName());
            return false;
        }
    }

    private String auth() { return "Bearer " + tokens.token(); }

    /**
     * TAS networking v1 returns JSON with Content-Type text/plain;charset=utf-8.
     * RestClient will not bind that to JsonNode. Never log raw — env docs have secrets.
     */
    private JsonNode asJson(String raw) {
        try {
            return mapper.readTree(raw == null || raw.isBlank() ? "{}" : raw);
        } catch (Exception e) {
            throw new IllegalStateException("CAPI response was not JSON");
        }
    }

    private synchronized String spaceGuid() {
        if (spaceGuid != null) return spaceGuid;
        JsonNode orgs = asJson(capi.get().uri(uri -> uri.path("/v3/organizations").queryParam("names", props.getOrg()).build())
            .header(HttpHeaders.AUTHORIZATION, auth()).retrieve().body(String.class));
        String orgGuid = orgs.path("resources").path(0).path("guid").asText(null);
        if (orgGuid == null) throw new IllegalStateException("org not found: " + props.getOrg());

        JsonNode spaces = asJson(capi.get().uri(uri -> uri.path("/v3/spaces")
                .queryParam("names", props.getSpace()).queryParam("organization_guids", orgGuid).build())
            .header(HttpHeaders.AUTHORIZATION, auth()).retrieve().body(String.class));
        String guid = spaces.path("resources").path(0).path("guid").asText(null);
        if (guid == null) throw new IllegalStateException("space not found: " + props.getSpace());
        spaceGuid = guid;
        return guid;
    }

    private JsonNode getApps() {
        return asJson(capi.get().uri(uri -> uri.path("/v3/apps")
                .queryParam("space_guids", spaceGuid()).queryParam("per_page", 100).build())
            .header(HttpHeaders.AUTHORIZATION, auth()).retrieve().body(String.class));
    }

    private Optional<CapiJson.AppRef> findApp(String name) {
        return CapiJson.parseApps(getApps()).stream().filter(a -> name.equals(a.name())).findFirst();
    }

    private Map<String, String> getTrackedEnv(String guid) {
        // never log or return the raw document: only the named keys are extracted
        JsonNode env = asJson(capi.get().uri("/v3/apps/{guid}/env", guid)
            .header(HttpHeaders.AUTHORIZATION, auth()).retrieve().body(String.class));
        return CapiJson.parseEnv(env, TRACKED_ENV_KEYS);
    }

    private List<RouteView> getRoutes(String appGuid) {
        JsonNode routes = asJson(capi.get().uri("/v3/apps/{guid}/routes", appGuid)
            .header(HttpHeaders.AUTHORIZATION, auth()).retrieve().body(String.class));
        JsonNode domains = asJson(capi.get().uri("/v3/domains").header(HttpHeaders.AUTHORIZATION, auth())
            .retrieve().body(String.class));
        return CapiJson.parseRoutes(routes, domains);
    }

    @Override
    public List<AppSummary> listApps() {
        List<AppSummary> result = new ArrayList<>();
        for (CapiJson.AppRef app : CapiJson.parseApps(getApps())) {
            List<RouteView> routes = getRoutes(app.guid());
            result.add(new AppSummary(app.name(), app.state(), "1/1",
                publicHostnames(routes), internalHostnames(routes)));
        }
        return result;
    }

    @Override
    public Dashboard status(Optional<String> extraApp) {
        CapiJson.AppRef echo = findApp("echo-server").orElseThrow(() -> new IllegalStateException("echo-server not found"));
        CapiJson.AppRef gateway = findApp("gateway-facade").orElseThrow(() -> new IllegalStateException("gateway-facade not found"));

        List<RouteView> echoRoutes = getRoutes(echo.guid());
        AppStatus echoStatus = new AppStatus(echo.name(), echo.state(), "1/1",
            publicHostnames(echoRoutes), internalHostnames(echoRoutes),
            publicHostnames(echoRoutes).isEmpty() ? "behind-gateway" : "public-direct");

        List<RouteView> gatewayRoutes = getRoutes(gateway.guid());
        Map<String, String> gatewayEnv = getTrackedEnv(gateway.guid());
        List<String> blockedStrings = splitBlockedStrings(gatewayEnv.get("BLOCKED_STRINGS"));
        String backendUri = gatewayEnv.getOrDefault("BACKEND_URI", gatewayEnv.getOrDefault("ECHO_URI", "http://echo-server.apps.internal:8080"));
        String path = gatewayEnv.getOrDefault("GATEWAY_PATH", "/echo/**");
        int stripPrefix = Integer.parseInt(gatewayEnv.getOrDefault("GATEWAY_STRIP_PREFIX", "1"));

        GatewayStatus gatewayStatus = new GatewayStatus(gateway.name(), gateway.state(), "1/1",
            publicHostnames(gatewayRoutes), internalHostnames(gatewayRoutes),
            blockedStrings.size(), blockedStrings, backendUri, path, stripPrefix, cfReachable() ? "UP" : "DOWN");

        List<PolicyView> policyViews = listPolicyViews();
        boolean active = !publicHostnames(echoRoutes).isEmpty()
            && policyViews.stream().noneMatch(p -> p.source().equals("echo-server"));
        CutoverStatus cutover = new CutoverStatus(active, active ? "gateway-facade" : "gateway-facade");

        return new Dashboard("live", echoStatus, gatewayStatus, policyViews, cutover);
    }

    private List<PolicyView> listPolicyViews() {
        JsonNode body = asJson(capi.get().uri("/networking/v1/external/policies")
            .header(HttpHeaders.AUTHORIZATION, auth()).retrieve().body(String.class));
        Map<String, String> nameByGuid = new LinkedHashMap<>();
        for (CapiJson.AppRef app : CapiJson.parseApps(getApps())) nameByGuid.put(app.guid(), app.name());
        List<PolicyView> result = new ArrayList<>();
        for (CapiJson.PolicyRef p : CapiJson.parsePolicies(body)) {
            result.add(new PolicyView(
                nameByGuid.getOrDefault(p.sourceId(), p.sourceId()),
                nameByGuid.getOrDefault(p.destinationId(), p.destinationId()),
                p.protocol(), p.port(), true));
        }
        return result;
    }

    @Override
    public ActionResult setRule(String gatewayApp, List<String> blockedStrings, String backendUri, String path, Integer stripPrefix) {
        CapiJson.AppRef gateway = findApp(gatewayApp).orElse(null);
        if (gateway == null) return ActionResult.failed("set rule on " + gatewayApp, "app not found: " + gatewayApp);

        Map<String, Object> vars = new LinkedHashMap<>();
        vars.put("BLOCKED_STRINGS", String.join(",", blockedStrings));
        if (backendUri != null) vars.put("BACKEND_URI", backendUri);
        if (path != null) vars.put("GATEWAY_PATH", path);
        if (stripPrefix != null) vars.put("GATEWAY_STRIP_PREFIX", String.valueOf(stripPrefix));

        patchEnv(gateway.guid(), vars);
        restart(gateway.guid());
        return ActionResult.ok("set " + blockedStrings.size() + " blocked string(s) on " + gatewayApp + "; restarted " + gatewayApp);
    }

    @Override
    public ActionResult inject(String targetApp, String gatewayApp, int port, boolean catchAll) {
        CapiJson.AppRef target = findApp(targetApp).orElse(null);
        CapiJson.AppRef gateway = findApp(gatewayApp).orElse(null);
        if (target == null) return ActionResult.failed("inject " + targetApp, "app not found: " + targetApp);
        if (gateway == null) return ActionResult.failed("inject into " + gatewayApp, "push gateway-facade first: app not found: " + gatewayApp);

        ensureInternalRoute(target.guid(), targetApp);
        boolean policyAdded = ensurePolicy(gateway.guid(), target.guid(), port);

        String backendUri = "http://" + targetApp + "." + APPS_INTERNAL_DOMAIN + ":" + port;
        Map<String, Object> vars = new LinkedHashMap<>();
        vars.put("ECHO_URI", backendUri);
        vars.put("BACKEND_URI", backendUri);
        if (catchAll) {
            vars.put("GATEWAY_PATH", "/**");
            vars.put("GATEWAY_STRIP_PREFIX", "0");
        }
        patchEnv(gateway.guid(), vars);
        restart(gateway.guid());

        return ActionResult.ok("injected " + targetApp + " behind " + gatewayApp + " (backend=" + backendUri
            + (policyAdded ? ", policy added" : ", policy already present")
            + (catchAll ? ", catch-all" : "") + "); restarted " + gatewayApp);
    }

    @Override
    public ActionResult cutover(String targetApp, String gatewayApp) {
        CapiJson.AppRef target = findApp(targetApp).orElse(null);
        CapiJson.AppRef gateway = findApp(gatewayApp).orElse(null);
        if (target == null) return ActionResult.failed("cutover " + targetApp, "app not found: " + targetApp);
        if (gateway == null) return ActionResult.failed("cutover onto " + gatewayApp, "app not found: " + gatewayApp);

        List<RouteView> targetRoutes = getRoutes(target.guid()).stream().filter(r -> !r.internal()).toList();
        if (targetRoutes.isEmpty()) {
            return ActionResult.ok("cutover: already-internal (" + targetApp + " has no public route to move)");
        }

        List<String> moved = new ArrayList<>();
        for (RouteView route : targetRoutes) {
            addDestination(route.guid(), gateway.guid());
            removeDestination(route.guid(), target.guid());
            moved.add(route.hostname());
        }
        return ActionResult.ok("cutover: moved " + moved + " from " + targetApp + " to " + gatewayApp);
    }

    @Override
    public ActionResult bypass(String targetApp, String gatewayApp) {
        CapiJson.AppRef target = findApp(targetApp).orElse(null);
        CapiJson.AppRef gateway = findApp(gatewayApp).orElse(null);
        if (target == null) return ActionResult.failed("bypass " + targetApp, "app not found: " + targetApp);
        if (gateway == null) return ActionResult.failed("bypass via " + gatewayApp, "app not found: " + gatewayApp);

        List<RouteView> gatewayRoutes = getRoutes(gateway.guid()).stream().filter(r -> !r.internal()).toList();
        List<String> restored = new ArrayList<>();
        for (RouteView route : gatewayRoutes) {
            if (route.host().startsWith(targetApp)) {
                addDestination(route.guid(), target.guid());
                removeDestination(route.guid(), gateway.guid());
                restored.add(route.hostname());
            }
        }
        if (restored.isEmpty()) return ActionResult.ok("bypass: " + targetApp + " was not cut over, nothing to restore");
        return ActionResult.ok("bypass: restored " + restored + " to " + targetApp);
    }

    private void patchEnv(String guid, Map<String, Object> vars) {
        capi.patch().uri("/v3/apps/{guid}/environment_variables", guid)
            .header(HttpHeaders.AUTHORIZATION, auth())
            .body(Map.of("var", vars))
            .retrieve().toBodilessEntity();
    }

    private void restart(String guid) {
        capi.post().uri("/v3/apps/{guid}/actions/restart", guid)
            .header(HttpHeaders.AUTHORIZATION, auth()).retrieve().toBodilessEntity();
    }

    private void ensureInternalRoute(String appGuid, String appName) {
        boolean exists = getRoutes(appGuid).stream().anyMatch(r -> r.internal() && r.host().equals(appName));
        if (exists) return;

        JsonNode domains = asJson(capi.get().uri("/v3/domains").header(HttpHeaders.AUTHORIZATION, auth())
            .retrieve().body(String.class));
        String domainGuid = null;
        for (JsonNode d : domains.path("resources")) {
            if (APPS_INTERNAL_DOMAIN.equals(d.path("name").asText())) { domainGuid = d.path("guid").asText(); break; }
        }
        if (domainGuid == null) throw new IllegalStateException("apps.internal domain not found");

        Map<String, Object> routeReq = Map.of(
            "host", appName,
            "relationships", Map.of(
                "domain", Map.of("data", Map.of("guid", domainGuid)),
                "space", Map.of("data", Map.of("guid", spaceGuid()))));
        JsonNode created = asJson(capi.post().uri("/v3/routes").header(HttpHeaders.AUTHORIZATION, auth())
            .body(routeReq).retrieve().body(String.class));
        String routeGuid = created.path("guid").asText();
        addDestination(routeGuid, appGuid);
    }

    private void addDestination(String routeGuid, String appGuid) {
        Map<String, Object> body = Map.of("destinations", List.of(Map.of("app", Map.of("guid", appGuid))));
        capi.post().uri("/v3/routes/{guid}/destinations", routeGuid)
            .header(HttpHeaders.AUTHORIZATION, auth()).body(body).retrieve().toBodilessEntity();
    }

    private void removeDestination(String routeGuid, String appGuid) {
        JsonNode route = asJson(capi.get().uri("/v3/routes/{guid}", routeGuid)
            .header(HttpHeaders.AUTHORIZATION, auth()).retrieve().body(String.class));
        for (JsonNode dest : route.path("destinations")) {
            if (appGuid.equals(dest.path("app").path("guid").asText())) {
                String destGuid = dest.path("guid").asText();
                capi.delete().uri("/v3/routes/{routeGuid}/destinations/{destGuid}", routeGuid, destGuid)
                    .header(HttpHeaders.AUTHORIZATION, auth()).retrieve().toBodilessEntity();
            }
        }
    }

    private boolean ensurePolicy(String sourceGuid, String destGuid, int port) {
        JsonNode existing = asJson(capi.get().uri("/networking/v1/external/policies")
            .header(HttpHeaders.AUTHORIZATION, auth()).retrieve().body(String.class));
        boolean present = false;
        for (CapiJson.PolicyRef p : CapiJson.parsePolicies(existing)) {
            if (p.sourceId().equals(sourceGuid) && p.destinationId().equals(destGuid) && p.port() == port) present = true;
        }
        if (present) return false;

        Map<String, Object> policy = Map.of("policies", List.of(Map.of(
            "source", Map.of("id", sourceGuid),
            "destination", Map.of("id", destGuid, "protocol", "tcp", "ports", Map.of("start", port, "end", port)))));
        capi.post().uri("/networking/v1/external/policies")
            .header(HttpHeaders.AUTHORIZATION, auth()).body(policy).retrieve().toBodilessEntity();
        return true;
    }

    private static List<String> publicHostnames(List<RouteView> routes) {
        return routes.stream().filter(r -> !r.internal()).map(RouteView::hostname).collect(Collectors.toList());
    }

    private static List<String> internalHostnames(List<RouteView> routes) {
        return routes.stream().filter(RouteView::internal).map(RouteView::hostname).collect(Collectors.toList());
    }

    private static List<String> splitBlockedStrings(String configured) {
        if (configured == null || configured.isBlank()) return List.of();
        return List.of(configured.split(",")).stream().map(String::trim).filter(s -> !s.isEmpty()).toList();
    }

    private static SSLContext trustAllSslContext() {
        try {
            SSLContext ctx = SSLContext.getInstance("TLS");
            ctx.init(null, new javax.net.ssl.TrustManager[] { new javax.net.ssl.X509TrustManager() {
                public void checkClientTrusted(java.security.cert.X509Certificate[] c, String a) { }
                public void checkServerTrusted(java.security.cert.X509Certificate[] c, String a) { }
                public java.security.cert.X509Certificate[] getAcceptedIssuers() { return new java.security.cert.X509Certificate[0]; }
            } }, new java.security.SecureRandom());
            return ctx;
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }
}
