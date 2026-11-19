package com.ticketflow.eventservice.dto;

import com.fasterxml.jackson.annotation.JsonUnwrapped;
import com.ticketflow.eventservice.entities.Event;

public record AdminEventResponse(@JsonUnwrapped EventResponse event, long version) {
    public static AdminEventResponse from(Event event) {
        return new AdminEventResponse(EventResponse.from(event), event.getVersion());
    }
}
