package com.example.mgmt.model;

public record PolicyView(
    String source,
    String destination,
    String protocol,
    int port,
    boolean present
) {
}
