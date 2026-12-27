package com.custoking.ims.identityservice.security;

import com.custoking.ims.identityservice.application.AuthenticatedUserSnapshot;
import com.nimbusds.jose.util.JSONObjectUtils;
import org.junit.jupiter.api.Test;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class JwtServiceTest {

    private static final String SECRET = "test-jwt-secret-at-least-32-characters-long";
    private final JwtService jwtService = new JwtService(SECRET, 900_000L, 604_800_000L);

    private AuthenticatedUserSnapshot user(Long id, String role, Long branchId, Long zoneId) {
        return new AuthenticatedUserSnapshot(id, "Full Name", "user@example.com", role, branchId, "Branch", zoneId, "Zone");
    }

    @Test
    void accessTokenCarriesEnrichmentClaims() {
        String token = jwtService.generateAccessToken(user(42L, "ADMIN", 7L, 3L));
        JwtClaims claims = jwtService.claims(token);

        assertEquals("user@example.com", claims.getSubject());
        assertEquals("ADMIN", claims.get("role"));
        assertEquals(42L, ((Number) claims.get("uid")).longValue());
        assertEquals(7L, ((Number) claims.get("sid")).longValue());
        assertEquals(3L, ((Number) claims.get("zid")).longValue());
        assertEquals(3, ((Number) claims.get("ver")).intValue());
    }

    @Test
    void superadminTokenOmitsSchoolAndZoneButKeepsVersion() {
        String token = jwtService.generateAccessToken(user(1L, "SUPERADMIN", null, null));
        JwtClaims claims = jwtService.claims(token);

        assertEquals(3, ((Number) claims.get("ver")).intValue());
        assertEquals(1L, ((Number) claims.get("uid")).longValue());
        assertNull(claims.get("sid"));
        assertNull(claims.get("zid"));
    }

    @Test
    void accessTokenCarriesPermissionsAndVer3() {
        JwtService jwt = new JwtService("0123456789012345678901234567890123456789", 900000, 604800000);
        AuthenticatedUserSnapshot user = new AuthenticatedUserSnapshot(
                7L, "Ann", "ann@x", "ADMIN", 10L, "Br", null, null);
        String token = jwt.generateAccessToken(user, java.util.List.of("firefighting:approve", "firefighting:read"));
        JwtClaims claims = jwt.claims(token);
        assertEquals(3, ((Number) claims.get("ver")).intValue());
        assertEquals(java.util.List.of("firefighting:approve", "firefighting:read"),
                claims.get("perms", java.util.List.class));
        assertEquals(7, ((Number) claims.get("uid")).intValue());
    }

    @Test
    void accessTokenCarriesOpsSchoolsClaimForOperator() {
        JwtService jwt = new JwtService("0123456789012345678901234567890123456789", 900000, 604800000);
        AuthenticatedUserSnapshot user = new AuthenticatedUserSnapshot(
                7L, "Ann", "ann@x", "OPERATIONS", null, null, null, null);
        String token = jwt.generateAccessToken(user, java.util.List.of("firefighting:read"), java.util.List.of(10L, 20L));
        JwtClaims claims = jwt.claims(token);
        assertEquals(3, ((Number) claims.get("ver")).intValue());
        assertEquals(java.util.List.of(10L, 20L), claims.get("ops_schools", java.util.List.class));
    }

    @Test
    void accessTokenTwoArgOverloadDelegatesWithEmptyOpsSchools() {
        JwtService jwt = new JwtService("0123456789012345678901234567890123456789", 900000, 604800000);
        AuthenticatedUserSnapshot user = new AuthenticatedUserSnapshot(
                7L, "Ann", "ann@x", "ADMIN", 10L, "Br", null, null);
        String token = jwt.generateAccessToken(user, java.util.List.of("firefighting:approve"));
        JwtClaims claims = jwt.claims(token);
        assertEquals(java.util.List.of(), claims.get("ops_schools", java.util.List.class));
    }

    @Test
    void refreshTokenIsUnchanged() {
        String token = jwtService.generateRefreshToken(user(42L, "ADMIN", 7L, 3L));
        JwtClaims claims = jwtService.claims(token);

        assertEquals("refresh", claims.get("type"));
        assertNull(claims.get("uid"));
        assertNull(claims.get("sid"));
        assertNull(claims.get("ver"));
    }

    @Test
    void rejectsWrongPurposeIssuerAudienceAndAlgorithmAndSupportsExplicitRotation() {
        var user = user(42L, "ADMIN", 7L, 3L);
        String previous = "old-signing-key-at-least-32-characters-AAAA";
        var rotated = new JwtService(SECRET, 900000, 604800000, previous, "ims-identity", "ims-api");
        var old = new JwtService(previous, 900000, 604800000);
        assertDoesNotThrow(() -> rotated.claims(old.generateAccessToken(user)));
        assertThrows(InvalidJwtException.class, () -> jwtService.claims(old.generateAccessToken(user)));
        for (String[] values : new String[][]{{"wrong", "ims-api", "access"}, {"ims-identity", "wrong", "access"},
                {"ims-identity", "ims-api", "recovery"}}) {
            String token = hs256(SECRET, HS256_HEADER, payload(values[0], values[1], values[2], FUTURE));
            assertThrows(InvalidJwtException.class, () -> jwtService.claims(token));
        }
        String longSecret = "A".repeat(80);
        var service = new JwtService(longSecret, 900000, 604800000);
        String hs512 = sign("HmacSHA512", longSecret, "{\"alg\":\"HS512\"}", payload("ims-identity", "ims-api", "access", FUTURE));
        assertThrows(InvalidJwtException.class, () -> service.claims(hs512));
    }

    @Test
    void tokensKeepTheWireFormatTheGatewayAndOlderRevisionsRead() throws Exception {
        String access = jwtService.generateAccessToken(user(42L, "OPERATIONS", 7L, 3L),
                List.of("workflow:read"), List.of(10L), List.of("4:TIES"));
        String refresh = jwtService.generateRefreshToken(user(42L, "OPERATIONS", 7L, 3L));
        for (String token : List.of(access, refresh)) {
            assertEquals("{\"alg\":\"HS256\"}", decode(token.split("\\.")[0]));
        }
        Map<String, Object> accessClaims = JSONObjectUtils.parse(decode(access.split("\\.")[1]));
        assertEquals(Set.of("role", "type", "uid", "sid", "zid", "perms", "ver", "ops_schools", "ops_scopes",
                "jti", "sub", "iss", "aud", "iat", "exp"), accessClaims.keySet());
        assertEquals(List.of("ims-api"), accessClaims.get("aud"));
        assertEquals(List.of(10L), accessClaims.get("ops_schools"));
        long iat = (Long) accessClaims.get("iat");
        assertEquals(900L, (Long) accessClaims.get("exp") - iat, 1L);
        Map<String, Object> refreshClaims = JSONObjectUtils.parse(decode(refresh.split("\\.")[1]));
        assertEquals(Set.of("role", "type", "jti", "sub", "iss", "aud", "iat", "exp"), refreshClaims.keySet());
        assertEquals(List.of("ims-identity-refresh"), refreshClaims.get("aud"));
    }

    @Test
    void acceptsTokensIssuedBeforeTheLibraryChange() {
        JwtClaims access = jwtService.claims(JJWT_ACCESS_TOKEN);
        assertEquals("user@example.com", access.getSubject());
        assertEquals("access", access.get("type", String.class));
        assertEquals(Set.of("ims-api"), access.getAudience());
        assertEquals(42L, ((Number) access.get("uid")).longValue());
        assertEquals(List.of("4:TIES"), access.get("ops_scopes", List.class));
        assertEquals("384d2892-2ec8-4b3b-80e0-45a86488b242", access.getId());
        assertEquals(4102444800L, access.getExpiration().getTime() / 1000);

        JwtClaims refresh = jwtService.claims(JJWT_REFRESH_TOKEN);
        assertEquals("refresh", refresh.get("type", String.class));
        assertEquals(Set.of("ims-identity-refresh"), refresh.getAudience());
        assertTrue(jwtService.isRefreshToken(JJWT_REFRESH_TOKEN));
        assertTrue(jwtService.isTokenValid(JJWT_ACCESS_TOKEN, "user@example.com"));
    }

    @Test
    void acceptsAPlainStringAudience() {
        String token = hs256(SECRET, HS256_HEADER, payload("ims-identity", "ims-api", "access", FUTURE)
                .replace("[\"ims-api\"]", "\"ims-api\""));
        assertEquals(Set.of("ims-api"), jwtService.claims(token).getAudience());
    }

    @Test
    void refusesEncryptedUnsignedAndCriticalHeaderTokensBeforeReadingClaims() {
        String jwe = String.join(".", encode("{\"alg\":\"RSA-OAEP\",\"enc\":\"A256GCM\",\"zip\":\"DEF\"}"),
                encode("key"), encode("iv0123456789"), encode("ciphertext"), encode("tag0123456789abc"));
        assertThrows(InvalidJwtException.class, () -> jwtService.claims(jwe));
        String unsigned = encode("{\"alg\":\"none\"}") + "." + encode(payload("ims-identity", "ims-api", "access", FUTURE)) + ".";
        assertThrows(InvalidJwtException.class, () -> jwtService.claims(unsigned));
        String critical = hs256(SECRET, "{\"alg\":\"HS256\",\"crit\":[\"exp\"],\"exp\":1}",
                payload("ims-identity", "ims-api", "access", FUTURE));
        assertThrows(InvalidJwtException.class, () -> jwtService.claims(critical));
        String unencoded = hs256(SECRET, "{\"alg\":\"HS256\",\"b64\":false,\"crit\":[\"b64\"]}",
                payload("ims-identity", "ims-api", "access", FUTURE));
        assertThrows(InvalidJwtException.class, () -> jwtService.claims(unencoded));
        assertThrows(InvalidJwtException.class, () -> jwtService.claims(""));
        assertThrows(InvalidJwtException.class, () -> jwtService.claims(null));
        assertThrows(InvalidJwtException.class, () -> jwtService.claims("not-a-token"));
    }

    @Test
    void refusesExpiredNotYetValidAndTamperedTokens() {
        long now = System.currentTimeMillis() / 1000;
        String expired = hs256(SECRET, HS256_HEADER, payload("ims-identity", "ims-api", "access", now - 1));
        assertThrows(InvalidJwtException.class, () -> jwtService.claims(expired));
        String premature = hs256(SECRET, HS256_HEADER, payload("ims-identity", "ims-api", "access", FUTURE)
                .replace("}", ",\"nbf\":" + (now + 600) + "}"));
        assertThrows(InvalidJwtException.class, () -> jwtService.claims(premature));
        String valid = hs256(SECRET, HS256_HEADER, payload("ims-identity", "ims-api", "access", FUTURE));
        assertDoesNotThrow(() -> jwtService.claims(valid));
        String[] parts = valid.split("\\.");
        String tampered = parts[0] + "." + encode(payload("ims-identity", "ims-api", "access", FUTURE)
                .replace("user@example.com", "admin@example.com")) + "." + parts[2];
        assertThrows(InvalidJwtException.class, () -> jwtService.claims(tampered));
        String wrongType = hs256(SECRET, HS256_HEADER, payload("ims-identity", "ims-api", "access", FUTURE)
                .replace("\"type\":\"access\"", "\"type\":7"));
        assertThrows(InvalidJwtException.class, () -> jwtService.claims(wrongType));
    }

    @Test
    void refusesAlteredTokenStringsThatStillDecodeToTheSameBytes() {
        String valid = jwtService.generateAccessToken(user(42L, "ADMIN", 7L, 3L));
        assertDoesNotThrow(() -> jwtService.claims(valid));
        String[] parts = valid.split("\\.");
        int middle = parts[2].length() / 2;
        for (String altered : List.of(" " + valid, valid + "\n", valid + "=", parts[0] + "\t." + parts[1] + "." + parts[2],
                parts[0] + "." + parts[1] + "." + parts[2].substring(0, middle) + "!!" + parts[2].substring(middle),
                valid.replace('-', '+').replace('_', '/'))) {
            if (altered.equals(valid)) continue;
            assertThrows(InvalidJwtException.class, () -> jwtService.claims(altered), () -> "accepted: " + altered);
        }
        // The fixture's signature contains '_', so the standard-alphabet spelling is always exercised.
        assertTrue(JJWT_ACCESS_TOKEN.split("\\.")[2].contains("_"));
        assertThrows(InvalidJwtException.class, () -> jwtService.claims(JJWT_ACCESS_TOKEN.replace('_', '/')));
    }

    @Test
    void refusesAnUnencodedPayloadHeaderEvenWithoutCrit() {
        String unencoded = hs256(SECRET, "{\"alg\":\"HS256\",\"b64\":false}", payload("ims-identity", "ims-api", "access", FUTURE));
        assertThrows(InvalidJwtException.class, () -> jwtService.claims(unencoded));
    }

    @Test
    void acceptsARefreshTokenSignedWithThePreviousKeyDuringRotation() {
        String previous = "old-signing-key-at-least-32-characters-AAAA";
        var rotated = new JwtService(SECRET, 900000, 604800000, previous, "ims-identity", "ims-api");
        String oldRefresh = new JwtService(previous, 900000, 604800000).generateRefreshToken(user(42L, "ADMIN", 7L, 3L));
        assertTrue(rotated.isRefreshToken(oldRefresh));
        assertTrue(rotated.isTokenValid(oldRefresh, "user@example.com"));
        assertThrows(InvalidJwtException.class, () -> jwtService.claims(oldRefresh));
    }

    // The exact header and claims the jjwt 0.13.0 JwtService emitted (SECRET above, expiry 2100-01-01) just
    // before the library change. HMAC-SHA256 is deterministic, so signing these bytes rebuilds those tokens
    // byte for byte; kept as JSON so no signed token literal sits in the source.
    private static final String JJWT_ACCESS_CLAIMS = "{\"ops_schools\":[10],\"uid\":42,\"ver\":3,\"role\":\"OPERATIONS\",\"zid\":3,"
            + "\"ops_scopes\":[\"4:TIES\"],\"perms\":[\"workflow:read\"],\"type\":\"access\",\"sid\":7,"
            + "\"jti\":\"384d2892-2ec8-4b3b-80e0-45a86488b242\",\"sub\":\"user@example.com\",\"iss\":\"ims-identity\","
            + "\"aud\":[\"ims-api\"],\"iat\":1798277812,\"exp\":4102444800}";
    private static final String JJWT_REFRESH_CLAIMS = "{\"role\":\"OPERATIONS\",\"type\":\"refresh\","
            + "\"jti\":\"364fb230-47b4-4d17-9acb-db5105269b72\",\"sub\":\"user@example.com\",\"iss\":\"ims-identity\","
            + "\"aud\":[\"ims-identity-refresh\"],\"iat\":1798277812,\"exp\":4102444800}";
    private static final String JJWT_ACCESS_TOKEN = hs256(SECRET, "{\"alg\":\"HS256\"}", JJWT_ACCESS_CLAIMS);
    private static final String JJWT_REFRESH_TOKEN = hs256(SECRET, "{\"alg\":\"HS256\"}", JJWT_REFRESH_CLAIMS);

    private static final String HS256_HEADER = "{\"alg\":\"HS256\"}";
    private static final long FUTURE = 4102444800L;

    private static String payload(String issuer, String audience, String type, long exp) {
        return "{\"type\":\"" + type + "\",\"jti\":\"id\",\"sub\":\"user@example.com\",\"iss\":\"" + issuer
                + "\",\"aud\":[\"" + audience + "\"],\"iat\":1798277812,\"exp\":" + exp + "}";
    }

    private static String hs256(String secret, String header, String payload) {
        return sign("HmacSHA256", secret, header, payload);
    }

    private static String sign(String mac, String secret, String header, String payload) {
        try {
            String input = encode(header) + "." + encode(payload);
            Mac hmac = Mac.getInstance(mac);
            hmac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), mac));
            return input + "." + Base64.getUrlEncoder().withoutPadding()
                    .encodeToString(hmac.doFinal(input.getBytes(StandardCharsets.US_ASCII)));
        } catch (Exception ex) {
            throw new IllegalStateException(ex);
        }
    }

    private static String encode(String json) {
        return Base64.getUrlEncoder().withoutPadding().encodeToString(json.getBytes(StandardCharsets.UTF_8));
    }

    private static String decode(String part) {
        return new String(Base64.getUrlDecoder().decode(part), StandardCharsets.UTF_8);
    }
}
