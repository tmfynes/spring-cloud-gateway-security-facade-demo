package com.example.mgmt.model;

import java.util.List;

/** Dashboard view of the gateway-facade app: routing config plus blocked-string names (admin-only). */
public record GatewayStatus(
    String name,
    String state,
    String processes,
    List<String> publicRoutes,
    List<String> internalRoutes,
    int blockedStringCount,
    List<String> blockedStrings,
    String backendUri,
    String path,
    int stripPrefix,
    String health
) {
}
