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

/** facade.blocked-strings = " rogue message , drop table " (whitespace around entries is trimmed). */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
    properties = "facade.blocked-strings= rogue message , drop table ")
class BlockedStringsMultipleTest {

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

    private void expectBlocked(String body) {
        client.post().uri("/echo/ping").bodyValue(body).exchange()
            .expectStatus().isForbidden()
            .expectBody().jsonPath("$.blocked").isEqualTo(true)
            .jsonPath("$.reason").isEqualTo("blocked content detected");
    }

    @Test
    void firstConfiguredStringIsBlocked() { expectBlocked("this has a rogue message in it"); }

    @Test
    void secondConfiguredStringIsBlocked() { expectBlocked("please DROP? no: drop table users"); }

    @Test
    void cleanRequestIsForwarded() {
        client.post().uri("/echo/ping").bodyValue("hello world").exchange()
            .expectStatus().isOk()
            .expectBody(String.class).isEqualTo("backend got: hello world");
    }

    @Test
    void matchIsCaseSensitive() {
        client.post().uri("/echo/ping").bodyValue("ROGUE MESSAGE and DROP TABLE").exchange()
            .expectStatus().isOk();
    }
}
