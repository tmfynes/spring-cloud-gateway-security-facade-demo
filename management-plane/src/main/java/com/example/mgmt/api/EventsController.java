package com.example.mgmt.api;

import java.util.List;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

import com.example.mgmt.model.Event;
import com.example.mgmt.service.ManagementFacade;

@RestController
public class EventsController {

    private final ManagementFacade facade;

    public EventsController(ManagementFacade facade) {
        this.facade = facade;
    }

    @GetMapping("/api/events")
    public List<Event> events() {
        return facade.events();
    }
}
