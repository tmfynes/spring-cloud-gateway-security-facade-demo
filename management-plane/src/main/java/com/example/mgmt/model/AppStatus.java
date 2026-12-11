package com.example.mgmt.model;

import java.util.List;

/** Dashboard view of a plain (non-gateway) app, e.g. echo-server. */
public record AppStatus(
    String name,
    String state,
    String processes,
    List<String> publicRoutes,
    List<String> internalRoutes,
    String protection
) {
}
