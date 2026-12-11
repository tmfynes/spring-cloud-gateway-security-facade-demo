package com.example.mgmt.cf;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

import com.example.mgmt.model.AppStatus;
import com.example.mgmt.model.AppSummary;
import com.example.mgmt.model.CutoverStatus;
import com.example.mgmt.model.Dashboard;
import com.example.mgmt.model.GatewayStatus;
import com.example.mgmt.model.PolicyView;

/**
 * In-memory fixture of echo-server + gateway-facade (+ sample-api for the cutover demo),
 * so the UI and the full inject -&gt; cutover -&gt; bypass flow can be exercised without CF.
 */
public class MockCloudFoundryOperations implements CloudFoundryOperations {

    private record MockApp(String name, List<String> publicRoutes, List<String> internalRoutes, Map<String, String> env) {
    }

    private record Policy(String source, String destination, String protocol, int port) {
    }

    private final Map<String, MockApp> apps = new LinkedHashMap<>();
    private final Set<Policy> policies = new LinkedHashSet<>();
    private final Map<String, List<String>> movedPublicRoutes = new LinkedHashMap<>();

    public MockCloudFoundryOperations() {
        apps.put("echo-server", new MockApp("echo-server",
            new ArrayList<>(), new ArrayList<>(List.of("echo-server.apps.internal")), new LinkedHashMap<>()));
        Map<String, String> gatewayEnv = new LinkedHashMap<>();
        gatewayEnv.put("BLOCKED_STRINGS", "rogue message,drop table");
        gatewayEnv.put("ECHO_URI", "http://echo-server.apps.internal:8080");
        gatewayEnv.put("GATEWAY_PATH", "/echo/**");
        apps.put("gateway-facade", new MockApp("gateway-facade",
            new ArrayList<>(List.of("gateway-facade.homelab1.fynesy.com")), new ArrayList<>(), gatewayEnv));
        apps.put("sample-api", new MockApp("sample-api",
            new ArrayList<>(List.of("sample-api.homelab1.fynesy.com")), new ArrayList<>(), new LinkedHashMap<>()));
        policies.add(new Policy("gateway-facade", "echo-server", "tcp", 8080));
    }

    @Override
    public String mode() { return "mock"; }

    @Override
    public boolean cfReachable() { return true; }

    @Override
    public synchronized List<AppSummary> listApps() {
        return apps.values().stream()
            .map(a -> new AppSummary(a.name(), "STARTED", "1/1", List.copyOf(a.publicRoutes()), List.copyOf(a.internalRoutes())))
            .toList();
    }

    @Override
    public synchronized Dashboard status(Optional<String> extraApp) {
        MockApp echo = apps.get("echo-server");
        MockApp gateway = apps.get("gateway-facade");

        AppStatus echoStatus = new AppStatus("echo-server", "STARTED", "1/1",
            List.copyOf(echo.publicRoutes()), List.copyOf(echo.internalRoutes()),
            echo.publicRoutes().isEmpty() ? "behind-gateway" : "public-direct");

        List<String> blockedStrings = splitBlockedStrings(gateway.env().get("BLOCKED_STRINGS"));
        String backendUri = gateway.env().getOrDefault("BACKEND_URI",
            gateway.env().getOrDefault("ECHO_URI", "http://echo-server.apps.internal:8080"));
        String path = gateway.env().getOrDefault("GATEWAY_PATH", "/echo/**");
        int stripPrefix = Integer.parseInt(gateway.env().getOrDefault("GATEWAY_STRIP_PREFIX", "1"));

        GatewayStatus gatewayStatus = new GatewayStatus("gateway-facade", "STARTED", "1/1",
            List.copyOf(gateway.publicRoutes()), List.copyOf(gateway.internalRoutes()),
            blockedStrings.size(), blockedStrings, backendUri, path, stripPrefix, "UP");

        List<PolicyView> policyViews = policies.stream()
            .map(p -> new PolicyView(p.source(), p.destination(), p.protocol(), p.port(), true))
            .toList();

        boolean echoCutover = !movedPublicRoutes.getOrDefault("echo-server", List.of()).isEmpty();
        CutoverStatus cutover = new CutoverStatus(echoCutover, echoCutover ? "gateway-facade" : "gateway-facade");

        return new Dashboard("mock", echoStatus, gatewayStatus, policyViews, cutover);
    }

    @Override
    public synchronized ActionResult setRule(String gatewayApp, List<String> blockedStrings, String backendUri, String path, Integer stripPrefix) {
        MockApp gateway = apps.get(gatewayApp);
        if (gateway == null) return ActionResult.failed("set rule on " + gatewayApp, "app not found: " + gatewayApp);

        gateway.env().put("BLOCKED_STRINGS", String.join(",", blockedStrings));
        if (backendUri != null) gateway.env().put("BACKEND_URI", backendUri);
        if (path != null) gateway.env().put("GATEWAY_PATH", path);
        if (stripPrefix != null) gateway.env().put("GATEWAY_STRIP_PREFIX", String.valueOf(stripPrefix));

        return ActionResult.ok("set " + blockedStrings.size() + " blocked string(s) on " + gatewayApp + ": " + blockedStrings
            + "; restarted " + gatewayApp);
    }

    @Override
    public synchronized ActionResult inject(String targetApp, String gatewayApp, int port, boolean catchAll) {
        MockApp target = apps.get(targetApp);
        MockApp gateway = apps.get(gatewayApp);
        if (target == null) return ActionResult.failed("inject " + targetApp, "app not found: " + targetApp);
        if (gateway == null) return ActionResult.failed("inject into " + gatewayApp, "push gateway-facade first: app not found: " + gatewayApp);

        String internalRoute = targetApp + ".apps.internal";
        if (!target.internalRoutes().contains(internalRoute)) target.internalRoutes().add(internalRoute);

        boolean policyAdded = policies.add(new Policy(gatewayApp, targetApp, "tcp", port));

        String backendUri = "http://" + internalRoute + ":" + port;
        gateway.env().put("ECHO_URI", backendUri);
        gateway.env().put("BACKEND_URI", backendUri);
        if (catchAll) {
            gateway.env().put("GATEWAY_PATH", "/**");
            gateway.env().put("GATEWAY_STRIP_PREFIX", "0");
        }

        return ActionResult.ok("injected " + targetApp + " behind " + gatewayApp + " (backend=" + backendUri
            + (policyAdded ? ", policy added" : ", policy already present")
            + (catchAll ? ", catch-all" : "") + "); restarted " + gatewayApp);
    }

    @Override
    public synchronized ActionResult cutover(String targetApp, String gatewayApp) {
        MockApp target = apps.get(targetApp);
        MockApp gateway = apps.get(gatewayApp);
        if (target == null) return ActionResult.failed("cutover " + targetApp, "app not found: " + targetApp);
        if (gateway == null) return ActionResult.failed("cutover onto " + gatewayApp, "app not found: " + gatewayApp);

        List<String> publicHostnames = target.publicRoutes().stream()
            .filter(h -> !h.endsWith(".apps.internal"))
            .collect(Collectors.toList());

        if (publicHostnames.isEmpty()) {
            return ActionResult.ok("cutover: already-internal (" + targetApp + " has no public route to move)");
        }

        for (String hostname : publicHostnames) {
            target.publicRoutes().remove(hostname);
            if (!gateway.publicRoutes().contains(hostname)) gateway.publicRoutes().add(hostname);
        }
        movedPublicRoutes.put(targetApp, new ArrayList<>(publicHostnames));

        return ActionResult.ok("cutover: moved " + publicHostnames + " from " + targetApp + " to " + gatewayApp);
    }

    @Override
    public synchronized ActionResult bypass(String targetApp, String gatewayApp) {
        MockApp target = apps.get(targetApp);
        MockApp gateway = apps.get(gatewayApp);
        if (target == null) return ActionResult.failed("bypass " + targetApp, "app not found: " + targetApp);
        if (gateway == null) return ActionResult.failed("bypass via " + gatewayApp, "app not found: " + gatewayApp);

        List<String> moved = movedPublicRoutes.remove(targetApp);
        if (moved == null || moved.isEmpty()) {
            return ActionResult.ok("bypass: " + targetApp + " was not cut over, nothing to restore");
        }

        for (String hostname : moved) {
            gateway.publicRoutes().remove(hostname);
            if (!target.publicRoutes().contains(hostname)) target.publicRoutes().add(hostname);
        }

        return ActionResult.ok("bypass: restored " + moved + " to " + targetApp);
    }

    private static List<String> splitBlockedStrings(String configured) {
        if (configured == null || configured.isBlank()) return List.of();
        return Arrays.stream(configured.split(","))
            .map(String::trim)
            .filter(s -> !s.isEmpty())
            .toList();
    }
}
