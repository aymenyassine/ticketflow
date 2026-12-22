package com.ticketflow.eventservice.dto;

/** Public, coarse-grained stock indicator. The raw remaining quantity is never exposed. */
public enum Availability {
    AVAILABLE, LIMITED, SOLD_OUT;

    /**
     * Maps an internal remaining quantity to the public indicator.
     * @param remaining free capacity for the tier
     * @param limitedThreshold how many seats still count as LIMITED before SOLD_OUT
     */
    public static Availability of(int remaining, int limitedThreshold) {
        if (remaining <= 0) return SOLD_OUT;
        return remaining <= limitedThreshold ? LIMITED : AVAILABLE;
    }

    /** Best availability across tiers: the visitor can still buy the cheapest open tier. */
    public static Availability best(Iterable<Availability> tiers) {
        boolean limited = false;
        boolean any = false;
        for (Availability tier : tiers) {
            any = true;
            if (tier == AVAILABLE) return AVAILABLE;
            if (tier == LIMITED) limited = true;
        }
        if (!any) return AVAILABLE; // single-price events carry no tier-level stock
        return limited ? LIMITED : SOLD_OUT;
    }
}
