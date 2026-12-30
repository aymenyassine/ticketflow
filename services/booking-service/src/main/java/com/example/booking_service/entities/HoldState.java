package com.example.booking_service.entities;

import java.util.Set;

/** Booking's local view of a hold owned by Event, including the progress of its compensation. */
public enum HoldState {
    /** Intent recorded; Event's answer is unknown or the booking is not saved yet. */
    REQUESTED,
    /** Hold attached to a saved booking. */
    HELD,
    /** Payment known, commit to finish or resume. */
    COMMITTING,
    COMMITTED,
    /** Release to do or resume. */
    RELEASE_PENDING,
    /** Event acknowledged the release, or does not know the hold. */
    RELEASED,
    /** Release never acknowledged, but Event's own deadline has passed. */
    EXPIRED,
    /** Event refused, or was never called: no hold exists. */
    REJECTED,
    /** Event kept refusing the release of a hold no payment explains; needs an operator. */
    FAILED;

    public boolean canTransitionTo(HoldState next) {
        return (switch (this) {
            case REQUESTED -> Set.of(HELD, RELEASE_PENDING, REJECTED);
            case HELD -> Set.of(COMMITTING, RELEASE_PENDING);
            case COMMITTING -> Set.of(COMMITTED, RELEASE_PENDING);
            case COMMITTED -> Set.of(RELEASE_PENDING);
            case RELEASE_PENDING -> Set.of(RELEASED, EXPIRED, REJECTED, FAILED);
            case RELEASED, EXPIRED, REJECTED, FAILED -> Set.<HoldState>of();
        }).contains(next);
    }
}
