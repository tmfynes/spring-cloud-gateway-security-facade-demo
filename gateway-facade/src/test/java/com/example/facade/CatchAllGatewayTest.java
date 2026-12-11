package com.example.facade;

import java.io.IOException;
import java.net.ServerSocket;
import java.nio.charset.StandardCharsets;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.reactive.server.WebTestClient;

import reactor.core.publisher.Mono;
import reactor.netty.DisposableServer;
import reactor.netty.http.server.HttpServer;

/**
 * GATEWAY_PATH=/** + GATEWAY_STRIP_PREFIX=0: a transparent catch-all front of a target app.
 *
 * <p>The stub backend is a standalone Reactor Netty server (not a bean in the gateway's own
 * ApplicationContext): with strip-prefix 0 the backend must receive the full, unstripped client
 * path, and a backend route mapped to that same path as a bean sharing the gateway's own
 * WebFlux dispatcher would race the gateway's own route for that path and win, bypassing the
 * gateway (and RogueMessage) entirely.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class CatchAllGatewayTest {

    static int port;
    static DisposableServer backend;

    @BeforeAll
    static void startBackend() {
        backend = HttpServer.create().port(0)
            .route(routes -> routes.post("/echo/ping", (req, res) -> res.sendString(
                req.receive().aggregate().asString(StandardCharsets.UTF_8).defaultIfEmpty("")
                    .map(b -> "backend got: " + b))))
            .bindNow();
    }

    @AfterAll
    static void stopBackend() {
        backend.disposeNow();
    }

    @DynamicPropertySource
    static void props(DynamicPropertyRegistry r) throws IOException {
        try (ServerSocket s = new ServerSocket(0)) { port = s.getLocalPort(); }
        r.add("server.port", () -> port);
        r.add("ECHO_URI", () -> "http://localhost:" + backend.port());
        r.add("GATEWAY_PATH", () -> "/**");
        r.add("GATEWAY_STRIP_PREFIX", () -> "0");
    }

    @Autowired
    WebTestClient client;

    @Test
    void catchAllForwardsFullPathTransparently() {
        client.post().uri("/echo/ping").bodyValue("hello world").exchange()
            .expectStatus().isOk()
            .expectBody(String.class).isEqualTo("backend got: hello world");
    }

    @Test
    void rogueMessageIsStillBlockedUnderCatchAll() {
        client.post().uri("/echo/ping").bodyValue("a rogue message").exchange()
            .expectStatus().isForbidden()
            .expectBody().jsonPath("$.blocked").isEqualTo(true);
    }

    @Test
    void actuatorHealthIsServedByTheGatewayNotProxied() {
        client.get().uri("/actuator/health").exchange()
            .expectStatus().isOk()
            .expectBody().jsonPath("$.status").isEqualTo("UP");
    }
}
