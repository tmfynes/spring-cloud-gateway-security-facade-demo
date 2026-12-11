package com.example.mgmt.api;

import java.util.List;

import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

import com.example.mgmt.model.Event;
import com.example.mgmt.service.ManagementFacade;

@RestController
public class RuleController {

    private final ManagementFacade facade;

    public RuleController(ManagementFacade facade) {
        this.facade = facade;
    }

    public record RuleRequest(String gatewayApp, List<String> blockedStrings, String backendUri, String path, Integer stripPrefix) {
    }

    @PostMapping("/api/rules")
    public Event setRule(@RequestBody RuleRequest request) {
        return facade.setRule(request.gatewayApp(), request.blockedStrings(), request.backendUri(), request.path(), request.stripPrefix());
    }
}
