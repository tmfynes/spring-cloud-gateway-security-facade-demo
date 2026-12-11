package com.example.mgmt.cf;

import java.util.List;
import java.util.Optional;

import com.example.mgmt.model.AppSummary;
import com.example.mgmt.model.Dashboard;

/**
 * One interface, two implementations: {@link LiveCloudFoundryOperations} talks to a real
 * foundation; {@link MockCloudFoundryOperations} is an in-memory fixture for demos and tests.
 * Implementations must never log secrets (tokens, passwords, raw env documents).
 */
public interface CloudFoundryOperations {

    /** "live" or "mock". */
    String mode();

    boolean cfReachable();

    List<AppSummary> listApps();

    Dashboard status(Optional<String> extraApp);

    ActionResult setRule(String gatewayApp, List<String> blockedStrings, String backendUri, String path, Integer stripPrefix);

    ActionResult inject(String targetApp, String gatewayApp, int port, boolean catchAll);

    ActionResult cutover(String targetApp, String gatewayApp);

    ActionResult bypass(String targetApp, String gatewayApp);
}
