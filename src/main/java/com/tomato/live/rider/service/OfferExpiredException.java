package com.tomato.live.rider.service;

import com.tomato.live.common.exception.BusinessException;
import org.springframework.http.HttpStatus;

public class OfferExpiredException extends BusinessException {
    public OfferExpiredException() {
        super(HttpStatus.CONFLICT, "OFFER_EXPIRED", "Offer has expired");
    }
}
