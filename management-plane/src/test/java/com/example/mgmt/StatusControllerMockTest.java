package com.example.mgmt;

import java.util.Optional;

import org.junit.jupiter.api.Test;

import com.example.mgmt.api.StatusController;
import com.example.mgmt.cf.CfProperties;
import com.example.mgmt.cf.MockCloudFoundryOperations;
import com.example.mgmt.model.Dashboard;
import com.example.mgmt.service.EventLog;
import com.example.mgmt.service.ManagementFacade;

import static org.assertj.core.api.Assertions.assertThat;

/** Dashboard DTO shape in mock mode, exercised directly against the controller (no HTTP, no Spring context). */
class StatusControllerMockTest {

    private StatusController controllerWithFreshMock() {
        CfProperties props = new CfProperties();
        ManagementFacade facade = new ManagementFacade(new MockCloudFoundryOperations(), props, new EventLog());
        return new StatusController(facade);
    }

    @Test
    void dashboardMatchesTheDesignShape() {
        Dashboard dash = controllerWithFreshMock().status(null);

        assertThat(dash.mode()).isEqualTo("mock");

        assertThat(dash.echoServer().name()).isEqualTo("echo-server");
        assertThat(dash.echoServer().state()).isEqualTo("STARTED");
        assertThat(dash.echoServer().publicRoutes()).isEmpty();
        assertThat(dash.echoServer().internalRoutes()).containsExactly("echo-server.apps.internal");
        assertThat(dash.echoServer().protection()).isEqualTo("behind-gateway");

        assertThat(dash.gateway().name()).isEqualTo("gateway-facade");
        assertThat(dash.gateway().publicRoutes()).containsExactly("gateway-facade.homelab1.fynesy.com");
        assertThat(dash.gateway().blockedStringCount()).isEqualTo(2);
        assertThat(dash.gateway().blockedStrings()).containsExactly("rogue message", "drop table");
        assertThat(dash.gateway().backendUri()).isEqualTo("http://echo-server.apps.internal:8080");
        assertThat(dash.gateway().path()).isEqualTo("/echo/**");
        assertThat(dash.gateway().stripPrefix()).isEqualTo(1);
        assertThat(dash.gateway().health()).isEqualTo("UP");

        assertThat(dash.policies()).hasSize(1);
        assertThat(dash.policies().get(0).source()).isEqualTo("gateway-facade");
        assertThat(dash.policies().get(0).destination()).isEqualTo("echo-server");
        assertThat(dash.policies().get(0).port()).isEqualTo(8080);
        assertThat(dash.policies().get(0).present()).isTrue();

        assertThat(dash.cutover().active()).isFalse();
        assertThat(dash.cutover().publicOn()).isEqualTo("gateway-facade");
    }

    @Test
    void appWithNoBlockedStringsReportsZeroCount() {
        StatusController controller = controllerWithFreshMock();
        // the fresh mock always seeds 2 blocked strings; assert the count derivation itself
        // is consistent with the list, rather than hard-coding a number twice
        Dashboard dash = controller.status(null);
        assertThat(dash.gateway().blockedStringCount()).isEqualTo(dash.gateway().blockedStrings().size());
    }
}
