package com.custoking.ims.identityservice.security;

/** A token that is malformed, wrongly signed, expired, or bound to the wrong issuer, audience or purpose. */
public class InvalidJwtException extends RuntimeException {

    public InvalidJwtException(String message) {
        super(message);
    }

    public InvalidJwtException(String message, Throwable cause) {
        super(message, cause);
    }
}
