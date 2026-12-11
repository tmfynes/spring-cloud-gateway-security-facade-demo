package com.example.mgmt.service;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

import com.example.mgmt.cf.ActionResult;
import com.example.mgmt.cf.CfProperties;
import com.example.mgmt.cf.CloudFoundryOperations;
import com.example.mgmt.model.AppSummary;
import com.example.mgmt.model.Dashboard;
import com.example.mgmt.model.Event;

/** Orchestrates CF operations and records an {@link Event} for every mutating call. */
public class ManagementFacade {

    private static final String ACTOR = "admin";

    private final CloudFoundryOperations cf;
    private final CfProperties props;
    private final EventLog eventLog;

    public ManagementFacade(CloudFoundryOperations cf, CfProperties props, EventLog eventLog) {
        this.cf = cf;
        this.props = props;
        this.eventLog = eventLog;
    }

    public String mode() { return cf.mode(); }

    public boolean cfReachable() { return cf.cfReachable(); }

    public Dashboard status(Optional<String> extraApp) { return cf.status(extraApp); }

    public List<AppSummary> apps() { return cf.listApps(); }

    public List<Event> events() { return eventLog.recent(); }

    public Event setRule(String gatewayApp, List<String> blockedStrings, String backendUri, String path, Integer stripPrefix) {
        return record("set-rule", () -> cf.setRule(gatewayApp, blockedStrings, backendUri, path, stripPrefix));
    }

    public Event inject(String targetApp, String gatewayApp, int port, boolean catchAll) {
        Optional<Event> denied = denyIfNotAllowed("inject", targetApp);
        if (denied.isPresent()) return denied.get();
        return record("inject", () -> cf.inject(targetApp, gatewayApp, port, catchAll));
    }

    public Event cutover(String targetApp, String gatewayApp) {
        Optional<Event> denied = denyIfNotAllowed("cutover", targetApp);
        if (denied.isPresent()) return denied.get();
        return record("cutover", () -> cf.cutover(targetApp, gatewayApp));
    }

    public Event bypass(String targetApp, String gatewayApp) {
        Optional<Event> denied = denyIfNotAllowed("bypass", targetApp);
        if (denied.isPresent()) return denied.get();
        return record("bypass", () -> cf.bypass(targetApp, gatewayApp));
    }

    private Optional<Event> denyIfNotAllowed(String action, String targetApp) {
        if (props.allows(targetApp)) return Optional.empty();
        Event event = new Event(Instant.now(), action, ACTOR,
            action + " refused: " + targetApp + " is not in MGMT_TARGET_ALLOWLIST", false,
            "target not allowed: " + targetApp);
        eventLog.append(event);
        return Optional.of(event);
    }

    private Event record(String action, java.util.function.Supplier<ActionResult> operation) {
        ActionResult result = operation.get();
        Event event = new Event(Instant.now(), action, ACTOR, result.summary(), result.ok(), result.error());
        eventLog.append(event);
        return event;
    }
}
