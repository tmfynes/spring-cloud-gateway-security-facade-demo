package com.example.mgmt.model;

import java.util.List;

/** One app in the targeted space, as shown in the app picker / apps list. */
public record AppSummary(
    String name,
    String state,
    String processes,
    List<String> publicRoutes,
    List<String> internalRoutes
) {
}
