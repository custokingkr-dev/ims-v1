package com.custoking.ims.identityservice.security;

import com.nimbusds.jwt.JWTClaimsSet;

import java.util.Collections;
import java.util.Date;
import java.util.LinkedHashSet;
import java.util.Set;

/** The verified claims of an identity token, kept independent of the JWT library that parsed them. */
public final class JwtClaims {

    private final JWTClaimsSet claims;

    JwtClaims(JWTClaimsSet claims) {
        this.claims = claims;
    }

    public String getSubject() {
        return claims.getSubject();
    }

    public String getId() {
        return claims.getJWTID();
    }

    public String getIssuer() {
        return claims.getIssuer();
    }

    /** The audience as a set; identity emits a one-element JSON array, but a plain string is read the same way. */
    public Set<String> getAudience() {
        return Collections.unmodifiableSet(new LinkedHashSet<>(claims.getAudience()));
    }

    public Date getIssuedAt() {
        return claims.getIssueTime();
    }

    public Date getExpiration() {
        return claims.getExpirationTime();
    }

    public Date getNotBefore() {
        return claims.getNotBeforeTime();
    }

    public Object get(String name) {
        return claims.getClaim(name);
    }

    /** The claim as {@code type}, or null when absent; a claim of any other type is an invalid token. */
    public <T> T get(String name, Class<T> type) {
        Object value = claims.getClaim(name);
        if (value == null) {
            return null;
        }
        if (!type.isInstance(value)) {
            throw new InvalidJwtException("JWT claim " + name + " is not a " + type.getSimpleName());
        }
        return type.cast(value);
    }
}
