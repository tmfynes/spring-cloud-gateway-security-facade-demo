package com.example.mgmt.cf;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Base64;
import java.util.Map;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;
import org.springframework.web.client.RestClient;

/**
 * UAA password grant for the public client {@code cf} (empty secret). Caches the access token
 * in memory and refreshes on expiry or 401; never logs the token, the password, or the raw
 * token response body.
 */
public class UaaTokenService {

    private static final Logger log = LoggerFactory.getLogger(UaaTokenService.class);
    private static final String CF_CLIENT_BASIC = "Basic " + Base64.getEncoder()
        .encodeToString("cf:".getBytes(StandardCharsets.UTF_8));

    private final RestClient uaaClient;
    private final String username;
    private final String password;

    private volatile String accessToken;
    private volatile Instant expiresAt = Instant.EPOCH;

    public UaaTokenService(RestClient uaaClient, String username, String password) {
        this.uaaClient = uaaClient;
        this.username = username;
        this.password = password;
    }

    public synchronized String token() {
        if (accessToken == null || Instant.now().isAfter(expiresAt)) {
            refresh();
        }
        return accessToken;
    }

    public synchronized void invalidate() {
        accessToken = null;
        expiresAt = Instant.EPOCH;
    }

    @SuppressWarnings("unchecked")
    private void refresh() {
        MultiValueMap<String, String> form = new LinkedMultiValueMap<>();
        form.add("grant_type", "password");
        form.add("username", username);
        form.add("password", password);
        form.add("response_type", "token");

        Map<String, Object> body = uaaClient.post()
            .uri("/oauth/token")
            .header(HttpHeaders.AUTHORIZATION, CF_CLIENT_BASIC)
            .header(HttpHeaders.CONTENT_TYPE, MediaType.APPLICATION_FORM_URLENCODED_VALUE)
            .body(form)
            .retrieve()
            .body(Map.class);

        if (body == null || !body.containsKey("access_token")) {
            log.warn("UAA token response did not include access_token");
            throw new IllegalStateException("UAA login failed");
        }
        accessToken = (String) body.get("access_token");
        int expiresIn = body.get("expires_in") instanceof Number n ? n.intValue() : 300;
        expiresAt = Instant.now().plusSeconds(Math.max(30, expiresIn - 30));
        log.info("UAA token acquired, expires in {}s", expiresIn);
    }
}
