package com.example.mgmt.service;

import java.util.ArrayDeque;
import java.util.Collections;
import java.util.Deque;
import java.util.List;

import com.example.mgmt.model.Event;

/** In-memory ring buffer of the last ~200 events, newest first. */
public class EventLog {

    private static final int CAPACITY = 200;

    private final Deque<Event> events = new ArrayDeque<>();

    public synchronized void append(Event event) {
        events.addFirst(event);
        while (events.size() > CAPACITY) events.removeLast();
    }

    public synchronized List<Event> recent() {
        return Collections.unmodifiableList(List.copyOf(events));
    }
}
