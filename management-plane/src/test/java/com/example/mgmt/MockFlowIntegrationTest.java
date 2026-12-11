package com.example.mgmt;

import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.test.annotation.DirtiesContext;

import com.example.mgmt.model.AppSummary;
import com.example.mgmt.model.Dashboard;
import com.example.mgmt.model.Event;

import static org.assertj.core.api.Assertions.assertThat;

/** Full inject -> cutover -> bypass flow against the mock CF client, driven over real HTTP. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
    properties = { "mgmt.cf.mode=mock", "mgmt.admin-token=mock-admin-token" })
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_EACH_TEST_METHOD)
class MockFlowIntegrationTest {

    @Autowired
    TestRestTemplate rest;

    private HttpHeaders authHeaders() {
        HttpHeaders headers = new HttpHeaders();
        headers.set("X-Admin-Token", "mock-admin-token");
        headers.setContentType(org.springframework.http.MediaType.APPLICATION_JSON);
        return headers;
    }

    private <T> ResponseEntity<T> get(String path, Class<T> type) {
        return rest.exchange(path, HttpMethod.GET, new HttpEntity<>(authHeaders()), type);
    }

    private <T> ResponseEntity<T> post(String path, Object body, Class<T> type) {
        return rest.exchange(path, HttpMethod.POST, new HttpEntity<>(body, authHeaders()), type);
    }

    @Test
    void listAppsIncludesEchoServerAndGatewayFacade() {
        ResponseEntity<AppSummary[]> response = get("/api/apps", AppSummary[].class);
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        List<String> names = List.of(response.getBody()).stream().map(AppSummary::name).toList();
        assertThat(names).contains("echo-server", "gateway-facade", "sample-api");
    }

    @Test
    void dashboardShowsPolicyPresentAndBaselineCutoverInactive() {
        ResponseEntity<Dashboard> response = get("/api/status", Dashboard.class);
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        Dashboard dash = response.getBody();

        assertThat(dash.mode()).isEqualTo("mock");
        assertThat(dash.echoServer().internalRoutes()).contains("echo-server.apps.internal");
        assertThat(dash.gateway().blockedStrings()).contains("rogue message", "drop table");
        assertThat(dash.policies()).anyMatch(p -> p.source().equals("gateway-facade")
            && p.destination().equals("echo-server") && p.present());
        assertThat(dash.cutover().active()).isFalse();
    }

    @Test
    void setRuleUpdatesBlockedStringsInStatus() {
        Map<String, Object> body = Map.of("gatewayApp", "gateway-facade", "blockedStrings", List.of("new-signature"));
        ResponseEntity<Event> ruleResponse = post("/api/rules", body, Event.class);
        assertThat(ruleResponse.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(ruleResponse.getBody().ok()).isTrue();

        Dashboard dash = get("/api/status", Dashboard.class).getBody();
        assertThat(dash.gateway().blockedStrings()).containsExactly("new-signature");
    }

    @Test
    void injectOnSampleApiSetsBackendUriAndPolicy() {
        Map<String, Object> body = Map.of("targetApp", "sample-api", "gatewayApp", "gateway-facade", "port", 9090);
        ResponseEntity<Event> injectResponse = post("/api/inject", body, Event.class);
        assertThat(injectResponse.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(injectResponse.getBody().ok()).isTrue();

        Dashboard dash = get("/api/status", Dashboard.class).getBody();
        assertThat(dash.gateway().backendUri()).isEqualTo("http://sample-api.apps.internal:9090");
        assertThat(dash.policies()).anyMatch(p -> p.source().equals("gateway-facade")
            && p.destination().equals("sample-api") && p.port() == 9090);
    }

    @Test
    void cutoverThenBypassRoundTripsSampleApisPublicRoute() {
        ResponseEntity<AppSummary[]> before = get("/api/apps", AppSummary[].class);
        AppSummary sampleApiBefore = List.of(before.getBody()).stream()
            .filter(a -> a.name().equals("sample-api")).findFirst().orElseThrow();
        assertThat(sampleApiBefore.publicRoutes()).contains("sample-api.homelab1.fynesy.com");

        Map<String, Object> cutoverBody = Map.of("targetApp", "sample-api", "gatewayApp", "gateway-facade");
        ResponseEntity<Event> cutoverResponse = post("/api/cutover", cutoverBody, Event.class);
        assertThat(cutoverResponse.getBody().ok()).isTrue();

        ResponseEntity<AppSummary[]> afterCutover = get("/api/apps", AppSummary[].class);
        AppSummary sampleApiAfterCutover = List.of(afterCutover.getBody()).stream()
            .filter(a -> a.name().equals("sample-api")).findFirst().orElseThrow();
        AppSummary gatewayAfterCutover = List.of(afterCutover.getBody()).stream()
            .filter(a -> a.name().equals("gateway-facade")).findFirst().orElseThrow();
        assertThat(sampleApiAfterCutover.publicRoutes()).doesNotContain("sample-api.homelab1.fynesy.com");
        assertThat(gatewayAfterCutover.publicRoutes()).contains("sample-api.homelab1.fynesy.com");

        ResponseEntity<Event> bypassResponse = post("/api/bypass", cutoverBody, Event.class);
        assertThat(bypassResponse.getBody().ok()).isTrue();

        ResponseEntity<AppSummary[]> afterBypass = get("/api/apps", AppSummary[].class);
        AppSummary sampleApiAfterBypass = List.of(afterBypass.getBody()).stream()
            .filter(a -> a.name().equals("sample-api")).findFirst().orElseThrow();
        assertThat(sampleApiAfterBypass.publicRoutes()).contains("sample-api.homelab1.fynesy.com");
    }

    @Test
    void eventLogRecordsEachMutatingAction() {
        post("/api/rules", Map.of("gatewayApp", "gateway-facade", "blockedStrings", List.of("x")), Event.class);
        ResponseEntity<Event[]> events = get("/api/events", Event[].class);
        assertThat(events.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(events.getBody()).isNotEmpty();
        assertThat(events.getBody()[0].action()).isEqualTo("set-rule");
    }

    @Test
    void noResponseEverContainsCfPassword() {
        ResponseEntity<String> status = get("/api/status", String.class);
        ResponseEntity<String> apps = get("/api/apps", String.class);
        ResponseEntity<String> events = get("/api/events", String.class);
        assertThat(status.getBody()).doesNotContain("CF_PASSWORD").doesNotContain("hunter2");
        assertThat(apps.getBody()).doesNotContain("CF_PASSWORD");
        assertThat(events.getBody()).doesNotContain("CF_PASSWORD");
    }
}
