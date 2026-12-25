package com.tomato.live.rider.service;

public enum DispatchAssignmentResult {
    ASSIGNED,
    ALREADY_ASSIGNED,
    ACTIVE_OFFER_EXISTS,
    NOT_DISPATCHABLE,
    PAYMENT_NOT_CONFIRMED,
    NO_ELIGIBLE_RIDERS
}
