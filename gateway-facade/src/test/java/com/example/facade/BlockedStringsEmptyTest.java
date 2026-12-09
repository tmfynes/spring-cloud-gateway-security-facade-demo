package com.example.facade;

import java.io.IOException;
import java.net.ServerSocket;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.http.MediaType;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.reactive.server.WebTestClient;
import org.springframework.web.reactive.function.server.RouterFunction;
import org.springframework.web.reactive.function.server.RouterFunctions;
import org.springframework.web.reactive.function.server.ServerResponse;

import static org.springframework.web.reactive.function.server.RequestPredicates.POST;

/** facade.blocked-strings set but empty: nothing is blocked. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
    properties = "facade.blocked-strings=")
class BlockedStringsEmptyTest {

    static int port;

    @DynamicPropertySource
    static void props(DynamicPropertyRegistry r) throws IOException {
        try (ServerSocket s = new ServerSocket(0)) { port = s.getLocalPort(); }
        r.add("server.port", () -> port);
        r.add("ECHO_URI", () -> "http://localhost:" + port);
    }

    @TestConfiguration
    static class Stub {
        @Bean
        RouterFunction<ServerResponse> ping() {
            return RouterFunctions.route(POST("/ping"),
                req -> req.bodyToMono(String.class).defaultIfEmpty("")
                    .flatMap(b -> ServerResponse.ok().contentType(MediaType.TEXT_PLAIN).bodyValue("backend got: " + b)));
        }
    }

    @Autowired
    WebTestClient client;

    @Test
    void rogueMessageIsForwardedWhenNothingIsConfigured() {
        client.post().uri("/echo/ping").bodyValue("this has a rogue message in it").exchange()
            .expectStatus().isOk()
            .expectBody(String.class).isEqualTo("backend got: this has a rogue message in it");
    }

    @Test
    void dropTableIsForwardedWhenNothingIsConfigured() {
        client.post().uri("/echo/ping").bodyValue("drop table users").exchange()
            .expectStatus().isOk();
    }
}
