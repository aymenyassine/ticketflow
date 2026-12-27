package com.ticketflow.ticketservice;

import com.ticketflow.kafka.exceptions.InvalidEventException;
import java.util.*;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.*;

class ConfirmedBookingViewTest {
    @Test void rejectsIncoherentIdentifiersAndQuantities() {
        UUID id = UUID.randomUUID(), event = UUID.randomUUID();
        var view = new ConfirmedBookingView(id, 42, event, 2, "CONFIRMED", null);
        assertThatThrownBy(() -> view.seats(event, 42, event, 2)).isInstanceOf(InvalidEventException.class);
        assertThatThrownBy(() -> view.seats(id, 41, event, 2)).isInstanceOf(InvalidEventException.class);
        assertThatThrownBy(() -> view.seats(id, 42, id, 2)).isInstanceOf(InvalidEventException.class);
        assertThatThrownBy(() -> view.seats(id, 42, event, 3)).isInstanceOf(InvalidEventException.class);
        var line = new ConfirmedBookingView.Line(UUID.randomUUID(), event, 1);
        var mismatch = new ConfirmedBookingView(id, 42, event, 2, "CONFIRMED", List.of(line));
        assertThatThrownBy(() -> mismatch.seats(id, 42, event, 2)).isInstanceOf(InvalidEventException.class);
    }
}
