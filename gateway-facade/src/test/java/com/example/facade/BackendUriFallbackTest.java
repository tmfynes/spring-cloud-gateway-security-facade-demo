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

/** BACKEND_URI is used as the backend when ECHO_URI is unset (BACKEND_URI is the generic alias). */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class BackendUriFallbackTest {

    static int port;

    @DynamicPropertySource
    static void props(DynamicPropertyRegistry r) throws IOException {
        try (ServerSocket s = new ServerSocket(0)) { port = s.getLocalPort(); }
        r.add("server.port", () -> port);
        r.add("BACKEND_URI", () -> "http://localhost:" + port);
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
    void backendUriIsUsedWhenEchoUriIsUnset() {
        client.post().uri("/echo/ping").bodyValue("hello world").exchange()
            .expectStatus().isOk()
            .expectBody(String.class).isEqualTo("backend got: hello world");
    }

    @Test
    void rogueMessageIsStillBlockedViaBackendUri() {
        client.post().uri("/echo/ping").bodyValue("this has a rogue message in it").exchange()
            .expectStatus().isForbidden()
            .expectBody().jsonPath("$.blocked").isEqualTo(true);
    }
}
