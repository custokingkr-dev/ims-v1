package com.custoking.ims.identityservice.security;

import com.custoking.ims.identityservice.application.AuthenticatedUserSnapshot;
import com.nimbusds.jose.JOSEException;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.JWSObject;
import com.nimbusds.jose.Payload;
import com.nimbusds.jose.crypto.MACSigner;
import com.nimbusds.jose.crypto.MACVerifier;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.beans.factory.annotation.Autowired;

import java.nio.charset.StandardCharsets;
import java.text.ParseException;
import java.util.Date;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * Issues and verifies identity's HS256 access and refresh tokens.
 *
 * <p>Only compact three-part JWS tokens are parsed: a five-part JWE is refused as malformed before any
 * decryption or decompression, and nothing but HS256 under the current or previous key is accepted.
 */
@Service
public class JwtService {

    private static final String REFRESH_AUDIENCE = "ims-identity-refresh";
    private static final Pattern COMPACT_JWS = Pattern.compile("[A-Za-z0-9_-]+\\.[A-Za-z0-9_-]+\\.[A-Za-z0-9_-]+");

    private final MACSigner signer;
    private final MACVerifier verifier;
    private final MACVerifier previousVerifier;
    private final String issuer;
    private final String accessAudience;
    private final long expirationMs;
    private final long refreshExpirationMs;

    public JwtService(
            String secret, long expirationMs, long refreshExpirationMs) {
        this(secret, expirationMs, refreshExpirationMs, "", "ims-identity", "ims-api");
    }

    @Autowired
    public JwtService(
            @Value("${app.jwt-secret}") String secret,
            @Value("${app.jwt-expiration-ms:900000}") long expirationMs,
            @Value("${app.refresh-token-expiration-ms:604800000}") long refreshExpirationMs,
            @Value("${app.jwt-previous-secret:}") String previousSecret,
            @Value("${app.jwt-issuer:ims-identity}") String issuer,
            @Value("${app.jwt-audience:ims-api}") String accessAudience) {
        if (secret == null || secret.length() < 32) {
            throw new IllegalStateException("APP_JWT_SECRET must be at least 32 characters");
        }
        byte[] secretBytes = secret.getBytes(StandardCharsets.UTF_8);
        try {
            this.signer = new MACSigner(secretBytes);
            this.verifier = new MACVerifier(secretBytes);
        } catch (JOSEException ex) {
            throw new IllegalStateException("APP_JWT_SECRET is not a usable HMAC key", ex);
        }
        if (previousSecret != null && !previousSecret.isBlank() && previousSecret.length() < 32) {
            throw new IllegalStateException("Previous JWT key must be at least 32 characters");
        }
        try {
            this.previousVerifier = previousSecret == null || previousSecret.isBlank() ? null
                    : new MACVerifier(previousSecret.getBytes(StandardCharsets.UTF_8));
        } catch (JOSEException ex) {
            throw new IllegalStateException("Previous JWT key is not a usable HMAC key", ex);
        }
        if (issuer == null || issuer.isBlank() || accessAudience == null || accessAudience.isBlank()) {
            throw new IllegalStateException("JWT issuer and audience are required");
        }
        this.issuer = issuer;
        this.accessAudience = accessAudience;
        this.expirationMs = expirationMs;
        this.refreshExpirationMs = refreshExpirationMs;
    }

    public String generateAccessToken(AuthenticatedUserSnapshot user) {
        return generateAccessToken(user, java.util.List.of());
    }

    public String generateAccessToken(AuthenticatedUserSnapshot user, java.util.List<String> permissions) {
        return generateAccessToken(user, permissions, java.util.List.of());
    }

    public String generateAccessToken(AuthenticatedUserSnapshot user, java.util.List<String> permissions,
                                       java.util.List<Long> opsSchools) {
        return generateAccessToken(user, permissions, opsSchools, java.util.List.of());
    }

    /** {@code opsScopes} are item-specific operator scopes as {@code schoolId:CATEGORY}; {@code opsSchools} stay school-wide only. */
    public String generateAccessToken(AuthenticatedUserSnapshot user, java.util.List<String> permissions,
                                       java.util.List<Long> opsSchools, java.util.List<String> opsScopes) {
        Map<String, Object> claims = new HashMap<>();
        claims.put("role", user.role());
        claims.put("type", "access");
        claims.put("uid", user.id());
        if (user.branchId() != null) {
            claims.put("sid", user.branchId());
        }
        if (user.zoneId() != null) {
            claims.put("zid", user.zoneId());
        }
        claims.put("perms", permissions == null ? java.util.List.of() : permissions);
        claims.put("ver", 3);
        claims.put("ops_schools", opsSchools == null ? java.util.List.of() : opsSchools);
        claims.put("ops_scopes", opsScopes == null ? java.util.List.of() : opsScopes);
        return token(user.email(), claims, expirationMs);
    }

    public String generateRefreshToken(AuthenticatedUserSnapshot user) {
        Map<String, Object> claims = new HashMap<>();
        claims.put("role", user.role());
        claims.put("type", "refresh");
        return token(user.email(), claims, refreshExpirationMs);
    }

    public String extractUsername(String token) {
        return claims(token).getSubject();
    }

    public boolean isTokenValid(String token, String username) {
        return extractUsername(token).equals(username) && claims(token).getExpiration().after(new Date());
    }

    public boolean isRefreshToken(String token) {
        return "refresh".equals(claims(token).get("type"));
    }

    public Date extractExpiration(String token) {
        return claims(token).getExpiration();
    }

    public JwtClaims claims(String token) {
        // Nimbus trims the string and its Base64 decoder skips foreign characters; insist on the exact
        // compact form so an altered string is refused, as the previous library refused it.
        if (token == null || !COMPACT_JWS.matcher(token).matches()) throw new InvalidJwtException("Malformed JWT");
        SignedJWT jwt;
        try {
            jwt = SignedJWT.parse(token);
        } catch (ParseException ex) {
            throw new InvalidJwtException("Malformed JWT", ex);
        }
        JWSHeader header = jwt.getHeader();
        if (!JWSAlgorithm.HS256.equals(header.getAlgorithm())) throw new InvalidJwtException("Unsupported JWT algorithm");
        Set<String> critical = header.getCriticalParams();
        if ((critical != null && !critical.isEmpty()) || !header.isBase64URLEncodePayload()) {
            throw new InvalidJwtException("Unsupported JWT header");
        }
        if (!signedBy(jwt, verifier) && (previousVerifier == null || !signedBy(jwt, previousVerifier))) {
            throw new InvalidJwtException("JWT signature does not match");
        }
        JWTClaimsSet verified;
        try {
            verified = jwt.getJWTClaimsSet();
        } catch (ParseException ex) {
            throw new InvalidJwtException("Malformed JWT claims", ex);
        }
        JwtClaims claims = new JwtClaims(verified);
        if (!issuer.equals(claims.getIssuer())) throw new InvalidJwtException("Invalid JWT issuer");
        Date now = new Date();
        if (claims.getExpiration() != null && now.after(claims.getExpiration())) throw new InvalidJwtException("Expired JWT");
        if (claims.getNotBefore() != null && now.before(claims.getNotBefore())) throw new InvalidJwtException("JWT not yet valid");
        String purpose = claims.get("type", String.class);
        String audience = "access".equals(purpose) ? accessAudience
                : "refresh".equals(purpose) ? REFRESH_AUDIENCE : null;
        if (audience == null || !claims.getAudience().equals(Set.of(audience))) {
            throw new InvalidJwtException("Invalid JWT purpose or audience");
        }
        if (claims.getSubject() == null || claims.getId() == null || claims.getIssuedAt() == null
                || claims.getExpiration() == null) throw new InvalidJwtException("Missing JWT lifecycle claims");
        return claims;
    }

    private static boolean signedBy(SignedJWT jwt, MACVerifier candidate) {
        try {
            return jwt.verify(candidate);
        } catch (JOSEException ex) {
            throw new InvalidJwtException("JWT signature could not be checked", ex);
        }
    }

    private String token(String subject, Map<String, Object> claims, long ttlMs) {
        long nowMs = System.currentTimeMillis();
        Map<String, Object> payload = new LinkedHashMap<>(claims);
        payload.put("jti", UUID.randomUUID().toString());
        payload.put("sub", subject);
        payload.put("iss", issuer);
        // A one-element array, byte for byte as the previous library emitted it; Nimbus's claims builder
        // would collapse it to a plain string.
        payload.put("aud", List.of("refresh".equals(claims.get("type")) ? REFRESH_AUDIENCE : accessAudience));
        payload.put("iat", nowMs / 1000);
        payload.put("exp", (nowMs + ttlMs) / 1000);
        JWSObject jws = new JWSObject(new JWSHeader(JWSAlgorithm.HS256), new Payload(payload));
        try {
            jws.sign(signer);
        } catch (JOSEException ex) {
            throw new IllegalStateException("JWT signing failed", ex);
        }
        return jws.serialize();
    }
}
