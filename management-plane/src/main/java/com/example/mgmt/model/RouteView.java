package com.example.mgmt.model;

/** A single CF route, as parsed from CAPI, before being bucketed into public/internal. */
public record RouteView(String guid, String host, String domain, boolean internal) {

    public String hostname() {
        return domain == null || domain.isBlank() ? host : host + "." + domain;
    }
}
