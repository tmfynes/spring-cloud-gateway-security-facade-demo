package com.example.mgmt.model;

import java.time.Instant;

public record Event(
    Instant ts,
    String action,
    String actor,
    String summary,
    boolean ok,
    String error
) {
}
