package com.example.mgmt.api;

import java.util.Map;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

import com.example.mgmt.service.ManagementFacade;

/** Unauthenticated; no secrets. */
@RestController
public class HealthController {

    private final ManagementFacade facade;

    public HealthController(ManagementFacade facade) {
        this.facade = facade;
    }

    @GetMapping("/api/health")
    public Map<String, Object> health() {
        return Map.of("status", "UP", "mode", facade.mode(), "cfReachable", facade.cfReachable());
    }
}
