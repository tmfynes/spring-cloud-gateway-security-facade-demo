package com.example.mgmt;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
    properties = { "mgmt.cf.mode=mock", "mgmt.admin-token=mock-admin-token" })
class AdminAuthTest {

    @Autowired
    TestRestTemplate rest;

    @Test
    void statusWithoutTokenIsUnauthorized() {
        ResponseEntity<String> response = rest.getForEntity("/api/status", String.class);
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
    }

    @Test
    void statusWithWrongTokenIsUnauthorized() {
        HttpHeaders headers = new HttpHeaders();
        headers.set("X-Admin-Token", "nope");
        ResponseEntity<String> response = rest.exchange("/api/status", org.springframework.http.HttpMethod.GET,
            new HttpEntity<>(headers), String.class);
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
    }

    @Test
    void statusWithCorrectBearerTokenIsOk() {
        HttpHeaders headers = new HttpHeaders();
        headers.set("Authorization", "Bearer mock-admin-token");
        ResponseEntity<String> response = rest.exchange("/api/status", org.springframework.http.HttpMethod.GET,
            new HttpEntity<>(headers), String.class);
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
    }

    @Test
    void statusWithCorrectAdminHeaderTokenIsOk() {
        HttpHeaders headers = new HttpHeaders();
        headers.set("X-Admin-Token", "mock-admin-token");
        ResponseEntity<String> response = rest.exchange("/api/status", org.springframework.http.HttpMethod.GET,
            new HttpEntity<>(headers), String.class);
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
    }

    @Test
    void apiHealthIsUnauthenticated() {
        ResponseEntity<String> response = rest.getForEntity("/api/health", String.class);
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
    }

    @Test
    void actuatorHealthIsUnauthenticated() {
        ResponseEntity<String> response = rest.getForEntity("/actuator/health", String.class);
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(response.getBody()).contains("\"status\":\"UP\"");
    }
}
