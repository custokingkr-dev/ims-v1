package com.custoking.ims.schoolcoreservice.persistence;

import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

/**
 * A 409 because the caller's quotation version is not the stored one (or the quotation vanished). The screen shows its
 * "someone else changed this" reload prompt only for this kind of conflict; the advice marks the body with
 * {@link #CODE}. Other 409s (cancelled order, wrong status) keep their own message.
 */
public class QuotationVersionConflictException extends ResponseStatusException {
    public static final String CODE = "QUOTATION_VERSION_CONFLICT";

    public QuotationVersionConflictException(String message) {
        super(HttpStatus.CONFLICT, message);
    }
}
