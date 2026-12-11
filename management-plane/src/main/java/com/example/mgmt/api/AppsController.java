package com.example.mgmt.api;

import java.util.List;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

import com.example.mgmt.model.AppSummary;
import com.example.mgmt.service.ManagementFacade;

@RestController
public class AppsController {

    private final ManagementFacade facade;

    public AppsController(ManagementFacade facade) {
        this.facade = facade;
    }

    @GetMapping("/api/apps")
    public List<AppSummary> apps() {
        return facade.apps();
    }
}
