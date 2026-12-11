package com.example.mgmt.cf;

import java.io.IOException;
import java.io.InputStream;
import java.util.List;
import java.util.Set;

import org.junit.jupiter.api.Test;

import com.example.mgmt.model.RouteView;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import static org.assertj.core.api.Assertions.assertThat;

/** Pure JSON parsing against CAPI/networking-v1 fixtures; no network calls. */
class LiveClientParsingTest {

    private final ObjectMapper mapper = new ObjectMapper();

    private JsonNode fixture(String name) throws IOException {
        try (InputStream in = getClass().getResourceAsStream("/cf-fixtures/" + name)) {
            return mapper.readTree(in);
        }
    }

    @Test
    void parseAppsReadsGuidNameAndState() throws IOException {
        List<CapiJson.AppRef> apps = CapiJson.parseApps(fixture("apps.json"));
        assertThat(apps).hasSize(2);
        assertThat(apps).anySatisfy(a -> {
            assertThat(a.name()).isEqualTo("echo-server");
            assertThat(a.guid()).isEqualTo("echo-server-guid");
            assertThat(a.state()).isEqualTo("STARTED");
        });
        assertThat(apps).anySatisfy(a -> assertThat(a.name()).isEqualTo("gateway-facade"));
    }

    @Test
    void parseEnvExtractsOnlyTheNamedKeys() throws IOException {
        var env = CapiJson.parseEnv(fixture("env.json"), Set.of("BLOCKED_STRINGS", "ECHO_URI", "GATEWAY_PATH", "GATEWAY_STRIP_PREFIX"));

        assertThat(env).containsEntry("BLOCKED_STRINGS", "rogue message,drop table");
        assertThat(env).containsEntry("ECHO_URI", "http://echo-server.apps.internal:8080");
        assertThat(env).containsEntry("GATEWAY_PATH", "/echo/**");
        assertThat(env).containsEntry("GATEWAY_STRIP_PREFIX", "1");

        // the fixture's env doc also has SOME_UNRELATED_SECRET; only requested keys ever surface
        assertThat(env).doesNotContainKey("SOME_UNRELATED_SECRET");
        assertThat(env.values()).noneMatch(v -> v.contains("REDACTED"));
    }

    @Test
    void parseRoutesBucketsPublicAndInternalByDomain() throws IOException {
        List<RouteView> routes = CapiJson.parseRoutes(fixture("routes.json"), fixture("domains.json"));
        assertThat(routes).hasSize(2);

        RouteView publicRoute = routes.stream().filter(r -> r.host().equals("gateway-facade")).findFirst().orElseThrow();
        assertThat(publicRoute.internal()).isFalse();
        assertThat(publicRoute.hostname()).isEqualTo("gateway-facade.homelab1.fynesy.com");

        RouteView internalRoute = routes.stream().filter(r -> r.host().equals("echo-server")).findFirst().orElseThrow();
        assertThat(internalRoute.internal()).isTrue();
        assertThat(internalRoute.hostname()).isEqualTo("echo-server.apps.internal");
    }

    @Test
    void parsePoliciesReadsSourceDestinationAndPort() throws IOException {
        List<CapiJson.PolicyRef> policies = CapiJson.parsePolicies(fixture("policies.json"));
        assertThat(policies).hasSize(1);
        CapiJson.PolicyRef policy = policies.get(0);
        assertThat(policy.sourceId()).isEqualTo("gateway-facade-guid");
        assertThat(policy.destinationId()).isEqualTo("echo-server-guid");
        assertThat(policy.protocol()).isEqualTo("tcp");
        assertThat(policy.port()).isEqualTo(8080);
    }
}
