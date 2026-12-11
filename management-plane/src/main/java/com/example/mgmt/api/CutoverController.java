package com.example.mgmt.api;

import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

import com.example.mgmt.model.Event;
import com.example.mgmt.service.ManagementFacade;

@RestController
public class CutoverController {

    private final ManagementFacade facade;

    public CutoverController(ManagementFacade facade) {
        this.facade = facade;
    }

    public record InjectRequest(String targetApp, String gatewayApp, Integer port, Boolean catchAll) {
    }

    public record CutoverRequest(String targetApp, String gatewayApp) {
    }

    @PostMapping("/api/inject")
    public Event inject(@RequestBody InjectRequest request) {
        int port = request.port() != null ? request.port() : 8080;
        boolean catchAll = Boolean.TRUE.equals(request.catchAll());
        return facade.inject(request.targetApp(), request.gatewayApp(), port, catchAll);
    }

    @PostMapping("/api/cutover")
    public Event cutover(@RequestBody CutoverRequest request) {
        return facade.cutover(request.targetApp(), request.gatewayApp());
    }

    @PostMapping("/api/bypass")
    public Event bypass(@RequestBody CutoverRequest request) {
        return facade.bypass(request.targetApp(), request.gatewayApp());
    }
}
