package com.example.facade;

import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.Set;
import java.util.Arrays;
import java.util.List;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.cloud.gateway.filter.GatewayFilter;
import org.springframework.cloud.gateway.support.ServerWebExchangeUtils;
import org.springframework.cloud.gateway.filter.factory.AbstractGatewayFilterFactory;
import org.springframework.core.io.buffer.DataBufferUtils;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.server.reactive.ServerHttpRequest;
import org.springframework.http.server.reactive.ServerHttpRequestDecorator;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ServerWebExchange;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

/** Usable in YAML as "- RogueMessage". Blocks bodies containing any string from BLOCKED_STRINGS (comma-separated). */
@Component
public class RogueMessageFilter extends AbstractGatewayFilterFactory<Object> {

    private static final Logger log = LoggerFactory.getLogger(RogueMessageFilter.class);
    private static final String BLOCKED = "{\"blocked\": true, \"reason\": \"blocked content detected\"}";

    private final List<String> blockedStrings;   // parsed once at startup

    public RogueMessageFilter(@Value("${facade.blocked-strings:rogue message}") String configured) {
        super(Object.class);
        this.blockedStrings = Arrays.stream(configured.split(","))
            .map(String::trim).filter(s -> !s.isEmpty()).toList();
        if (blockedStrings.isEmpty()) log.warn("RogueMessage filter: 0 blocked strings configured - nothing will be blocked");
        else log.info("RogueMessage filter: {} blocked string(s) configured", blockedStrings.size());
    }

    @Override
    public String name() { return "RogueMessage"; }

    @Override
    public GatewayFilter apply(Object config) {
        return (exchange, chain) -> DataBufferUtils.join(exchange.getRequest().getBody())
            .map(buf -> { byte[] b = new byte[buf.readableByteCount()]; buf.read(b); DataBufferUtils.release(buf); return b; })
            .defaultIfEmpty(new byte[0])
            .flatMap(bytes -> isBlocked(new String(bytes, StandardCharsets.UTF_8))
                ? block(exchange)
                : chain.filter(exchange.mutate().request(replay(exchange, bytes)).build()));   // forward, body intact
    }

    private boolean isBlocked(String body) {
        return blockedStrings.stream().anyMatch(body::contains);   // case-sensitive
    }

    /** Original client IP: leftmost X-Forwarded-For entry, else the connection's remote address, else "unknown". */
    private static String clientIp(ServerHttpRequest request) {
        String forwarded = request.getHeaders().getFirst("X-Forwarded-For");
        if (forwarded != null && !forwarded.isBlank()) return forwarded.split(",")[0].trim();
        InetSocketAddress remote = request.getRemoteAddress();
        if (remote == null) return "unknown";
        InetAddress address = remote.getAddress();
        return address != null ? address.getHostAddress() : remote.getHostString();
    }

    /** Path as the client sent it (before StripPrefix), e.g. /echo/ping. */
    private static String originalPath(ServerWebExchange exchange) {
        Set<URI> originals = exchange.getAttribute(ServerWebExchangeUtils.GATEWAY_ORIGINAL_REQUEST_URL_ATTR);
        if (originals != null && !originals.isEmpty()) return originals.iterator().next().getRawPath();
        return exchange.getRequest().getPath().value();
    }

    private Mono<Void> block(ServerWebExchange exchange) {
        // path and client IP only; never the body or the matched string
        log.info("Blocked request to {} from {} — blocked content detected",
            originalPath(exchange), clientIp(exchange.getRequest()));
        exchange.getResponse().setStatusCode(HttpStatus.FORBIDDEN);
        exchange.getResponse().getHeaders().setContentType(MediaType.APPLICATION_JSON);
        var body = exchange.getResponse().bufferFactory().wrap(BLOCKED.getBytes(StandardCharsets.UTF_8));
        return exchange.getResponse().writeWith(Mono.just(body));
    }

    private ServerHttpRequest replay(ServerWebExchange exchange, byte[] bytes) {
        return new ServerHttpRequestDecorator(exchange.getRequest()) {
            @Override public Flux<org.springframework.core.io.buffer.DataBuffer> getBody() {
                return Flux.just(exchange.getResponse().bufferFactory().wrap(bytes));
            }
        };
    }
}
