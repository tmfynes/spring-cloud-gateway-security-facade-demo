package com.example.mgmt.cf;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import com.example.mgmt.model.RouteView;
import com.fasterxml.jackson.databind.JsonNode;

/**
 * Pure CAPI v3 / networking-v1 JSON parsing, with no network calls. Kept separate from
 * {@link LiveCloudFoundryOperations} so it can be unit-tested against fixtures.
 *
 * <p>{@link #parseEnv} extracts only the named keys from an app's environment_variables
 * document; the full document (which may hold other secrets) is never logged or returned.
 */
final class CapiJson {

    private CapiJson() { }

    record AppRef(String guid, String name, String state) { }

    record PolicyRef(String sourceId, String destinationId, String protocol, int port) { }

    static List<AppRef> parseApps(JsonNode appsResponse) {
        List<AppRef> result = new ArrayList<>();
        for (JsonNode app : appsResponse.path("resources")) {
            result.add(new AppRef(
                app.path("guid").asText(null),
                app.path("name").asText(null),
                app.path("state").asText(null)));
        }
        return result;
    }

    /** Only the requested keys are extracted; everything else in the document is discarded. */
    static Map<String, String> parseEnv(JsonNode envResponse, Set<String> keys) {
        Map<String, String> result = new LinkedHashMap<>();
        JsonNode vars = envResponse.path("environment_variables");
        for (String key : keys) {
            JsonNode value = vars.path(key);
            if (!value.isMissingNode() && !value.isNull()) {
                result.put(key, value.asText());
            }
        }
        return result;
    }

    static List<RouteView> parseRoutes(JsonNode routesResponse, JsonNode domainsResponse) {
        Map<String, Boolean> internalByDomainGuid = new LinkedHashMap<>();
        Map<String, String> domainNameByGuid = new LinkedHashMap<>();
        for (JsonNode domain : domainsResponse.path("resources")) {
            String guid = domain.path("guid").asText(null);
            domainNameByGuid.put(guid, domain.path("name").asText(null));
            internalByDomainGuid.put(guid, domain.path("internal").asBoolean(false));
        }

        List<RouteView> result = new ArrayList<>();
        for (JsonNode route : routesResponse.path("resources")) {
            String guid = route.path("guid").asText(null);
            String host = route.path("host").asText("");
            String domainGuid = route.path("relationships").path("domain").path("data").path("guid").asText(null);
            String domainName = domainNameByGuid.getOrDefault(domainGuid, "");
            boolean internal = internalByDomainGuid.getOrDefault(domainGuid, domainName.equals("apps.internal"));
            result.add(new RouteView(guid, host, domainName, internal));
        }
        return result;
    }

    static List<PolicyRef> parsePolicies(JsonNode policiesResponse) {
        List<PolicyRef> result = new ArrayList<>();
        for (JsonNode policy : policiesResponse.path("policies")) {
            JsonNode destination = policy.path("destination");
            result.add(new PolicyRef(
                policy.path("source").path("id").asText(null),
                destination.path("id").asText(null),
                destination.path("protocol").asText("tcp"),
                destination.path("ports").path("start").asInt(0)));
        }
        return result;
    }
}
