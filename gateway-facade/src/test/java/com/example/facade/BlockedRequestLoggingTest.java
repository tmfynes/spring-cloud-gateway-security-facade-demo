package com.example.facade;

import java.io.IOException;
import java.net.ServerSocket;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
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

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.web.reactive.function.server.RequestPredicates.POST;

/** A blocked request logs one INFO line with the path, never the body or the matched blocked string. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class BlockedRequestLoggingTest {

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

    private final ListAppender<ILoggingEvent> appender = new ListAppender<>();
    private Logger logger;

    @BeforeEach
    void attach() {
        logger = (Logger) LoggerFactory.getLogger(RogueMessageFilter.class);
        appender.start();
        logger.addAppender(appender);
    }

    @AfterEach
    void detach() {
        logger.detachAppender(appender);
    }

    private ILoggingEvent onlyEvent() {
        assertThat(appender.list).hasSize(1);
        return appender.list.get(0);
    }

    @Test
    void blockedRequestLogsInfoWithPathAndLeftmostForwardedIp() {
        String body = "payload with a rogue message and secret-token-xyz";
        client.post().uri("/echo/ping").header("X-Forwarded-For", "203.0.113.42, 10.0.0.1")
            .bodyValue(body).exchange().expectStatus().isForbidden();

        ILoggingEvent event = onlyEvent();
        assertThat(event.getLevel()).isEqualTo(Level.INFO);
        assertThat(event.getFormattedMessage())
            .isEqualTo("Blocked request to /echo/ping from 203.0.113.42 — blocked content detected")
            .doesNotContain("rogue message")
            .doesNotContain("secret-token-xyz")
            .doesNotContain("10.0.0.1");
    }

    @Test
    void blockedRequestFallsBackToRemoteAddressWhenNoForwardedHeader() {
        client.post().uri("/echo/ping").bodyValue("a rogue message").exchange().expectStatus().isForbidden();

        ILoggingEvent event = onlyEvent();
        assertThat(event.getLevel()).isEqualTo(Level.INFO);
        assertThat(event.getFormattedMessage())
            .startsWith("Blocked request to /echo/ping from ")
            .contains("blocked content detected")
            .doesNotContain("rogue message")
            .doesNotContain("from unknown");
    }

    @Test
    void cleanRequestLogsNothing() {
        client.post().uri("/echo/ping").bodyValue("hello world").exchange().expectStatus().isOk();
        assertThat(appender.list).isEmpty();
    }
}
