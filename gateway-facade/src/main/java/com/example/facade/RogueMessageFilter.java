package com.example.facade;

import java.nio.charset.StandardCharsets;

import org.springframework.cloud.gateway.filter.GatewayFilter;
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

/** Usable in YAML as "- RogueMessage". Blocks request bodies containing the literal "rogue message". */
@Component
public class RogueMessageFilter extends AbstractGatewayFilterFactory<Object> {

    private static final String SIGNATURE = "rogue message";
    private static final String BLOCKED = "{\"blocked\": true, \"reason\": \"rogue message detected\"}";

    public RogueMessageFilter() { super(Object.class); }

    @Override
    public String name() { return "RogueMessage"; }

    @Override
    public GatewayFilter apply(Object config) {
        return (exchange, chain) -> DataBufferUtils.join(exchange.getRequest().getBody())
            .map(buf -> { byte[] b = new byte[buf.readableByteCount()]; buf.read(b); DataBufferUtils.release(buf); return b; })
            .defaultIfEmpty(new byte[0])
            .flatMap(bytes -> new String(bytes, StandardCharsets.UTF_8).contains(SIGNATURE)
                ? block(exchange)
                : chain.filter(exchange.mutate().request(replay(exchange, bytes)).build()));   // forward, body intact
    }

    private Mono<Void> block(ServerWebExchange exchange) {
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
