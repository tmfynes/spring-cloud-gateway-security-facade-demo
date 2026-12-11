package com.example.mgmt.api;

import java.util.Optional;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.example.mgmt.model.Dashboard;
import com.example.mgmt.service.ManagementFacade;

@RestController
public class StatusController {

    private final ManagementFacade facade;

    public StatusController(ManagementFacade facade) {
        this.facade = facade;
    }

    @GetMapping("/api/status")
    public Dashboard status(@RequestParam(name = "app", required = false) String app) {
        return facade.status(Optional.ofNullable(app));
    }
}
