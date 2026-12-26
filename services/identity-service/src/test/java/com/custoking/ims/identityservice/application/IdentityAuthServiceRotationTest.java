package com.custoking.ims.identityservice.application;

import com.custoking.ims.identityservice.persistence.AppUserEntity;
import com.custoking.ims.identityservice.persistence.AppUserRepository;
import com.custoking.ims.identityservice.persistence.AuthAuditRepository;
import com.custoking.ims.identityservice.persistence.AuthSessionEntity;
import com.custoking.ims.identityservice.persistence.AuthSessionRepository;
import com.custoking.ims.identityservice.persistence.RbacLookupRepository;
import com.custoking.ims.identityservice.persistence.RbacReadRepository;
import com.custoking.ims.identityservice.security.JwtService;
import com.custoking.ims.identityservice.security.JwtClaims;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.web.server.ResponseStatusException;

import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Date;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class IdentityAuthServiceRotationTest {

    private AppUserRepository users;
    private AuthSessionRepository sessions;
    private RbacLookupRepository rbac;
    private RbacReadRepository rbacRead;
    private PasswordEncoder passwordEncoder;
    private JwtService jwtService;
    private AuthAuditRepository authAudit;
    private IdentityAuthService service;

    private static final String EMAIL = "test@example.com";
    private static final String RAW_TOKEN = "raw-refresh-token";
    private static final String FAMILY_ID = "F";

    @BeforeEach
    void setUp() {
        users = mock(AppUserRepository.class);
        sessions = mock(AuthSessionRepository.class);
        rbac = mock(RbacLookupRepository.class);
        rbacRead = mock(RbacReadRepository.class);
        passwordEncoder = mock(PasswordEncoder.class);
        jwtService = mock(JwtService.class);
        authAudit = mock(AuthAuditRepository.class);
        service = new IdentityAuthService(users, sessions, rbac, rbacRead, passwordEncoder, jwtService, authAudit);
    }

    /** Builds a mock user with id=7 and email=EMAIL. */
    private AppUserEntity mockUser() {
        AppUserEntity user = mock(AppUserEntity.class);
        when(user.getId()).thenReturn(7L);
        when(user.getEmail()).thenReturn(EMAIL);
        when(user.getFullName()).thenReturn("Test User");
        when(user.getRole()).thenReturn("ADMIN");
        when(user.isDisabled()).thenReturn(false);
        return user;
    }

    /** Builds a session fixture with the given status; user is set to a mock with id=7. */
    private AuthSessionEntity sessionFixture(String status, OffsetDateTime expiresAt) {
        AppUserEntity user = mockUser();
        AuthSessionEntity session = new AuthSessionEntity();
        session.setId("old-session-id");
        session.setCreatedAt(OffsetDateTime.now(ZoneOffset.UTC));
        session.setFamilyId(FAMILY_ID);
        session.setStatus(status);
        session.setUser(user);
        session.setAccessTokenHash("old-access-hash");
        session.setRefreshTokenHash("old-refresh-hash");
        session.setExpiresAt(expiresAt);
        return session;
    }

    /** Stubs the JWT validation prologue so extractUsername, isRefreshToken, isTokenValid all succeed. */
    private void stubJwtPrologue() {
        when(jwtService.extractUsername(RAW_TOKEN)).thenReturn(EMAIL);
        when(jwtService.isRefreshToken(RAW_TOKEN)).thenReturn(true);
        when(jwtService.isTokenValid(RAW_TOKEN, EMAIL)).thenReturn(true);
    }

    /** Stubs JwtService to generate new tokens, without touching any rbac/rbacRead stubs. */
    private void stubJwtTokenGeneration() {
        when(jwtService.generateAccessToken(any())).thenReturn("new-access-token");
        when(jwtService.generateAccessToken(any(), any())).thenReturn("new-access-token");
        when(jwtService.generateAccessToken(any(), any(), any())).thenReturn("new-access-token");
        when(jwtService.generateAccessToken(any(), any(), any(), any())).thenReturn("new-access-token");
        when(jwtService.generateRefreshToken(any())).thenReturn("new-refresh-token");
        when(jwtService.extractExpiration("new-refresh-token"))
                .thenReturn(new Date(System.currentTimeMillis() + 3_600_000));
    }

    /** Stubs JwtService to generate new tokens and stubs rbac/rbacRead for responseFor(). */
    private void stubTokenGeneration(AppUserEntity user) {
        stubJwtTokenGeneration();
        when(rbac.roleNames(7L)).thenReturn(List.of());
        when(rbacRead.effectivePermissions(eq(7L), any(), any())).thenReturn(List.of());
        when(rbacRead.operatorSchoolIds(7L)).thenReturn(List.of());
    }

    @Test
    void refresh_activeToken_rotatesWithinFamily() {
        // Arrange
        AppUserEntity user = mockUser();
        AuthSessionEntity activeSession = sessionFixture(AuthSessionEntity.ACTIVE,
                OffsetDateTime.now(ZoneOffset.UTC).plusHours(1));
        stubJwtPrologue();
        when(sessions.findByRefreshTokenHashForUpdate(any())).thenReturn(Optional.of(activeSession));
        when(users.findByEmailIgnoreCase(EMAIL)).thenReturn(Optional.of(user));
        stubTokenGeneration(user);

        // Act
        IdentityAuthService.LoginResult result = service.refresh(RAW_TOKEN);

        // Assert: the old session was saved as ROTATED
        ArgumentCaptor<AuthSessionEntity> captor = ArgumentCaptor.forClass(AuthSessionEntity.class);
        verify(sessions, times(2)).save(captor.capture());

        AuthSessionEntity savedOld = captor.getAllValues().get(0);
        assertThat(savedOld.getStatus()).isEqualTo(AuthSessionEntity.ROTATED);
        assertThat(savedOld.getRotatedAt()).isNotNull();

        AuthSessionEntity savedNew = captor.getAllValues().get(1);
        assertThat(savedNew.getStatus()).isEqualTo(AuthSessionEntity.ACTIVE);
        assertThat(savedNew.getFamilyId()).isEqualTo(FAMILY_ID);
        assertThat(savedNew.getId()).isNotEqualTo("old-session-id");

        // revokeFamily and audit must never be called
        verify(sessions, never()).revokeFamily(any());
        verify(authAudit, never()).recordRefreshTokenReuse(any(), anyString(), anyString());

        assertThat(result).isNotNull();
    }

    @Test
    void refresh_disabledUser_401_revokesFamily_issuesNothing() {
        // Disabling a user deletes their sessions today; this makes refresh safe even if a future
        // writer sets deleted_at without doing so.
        AppUserEntity user = mockUser();
        when(user.isDisabled()).thenReturn(true);
        AuthSessionEntity activeSession = sessionFixture(AuthSessionEntity.ACTIVE,
                OffsetDateTime.now(ZoneOffset.UTC).plusHours(1));
        stubJwtPrologue();
        when(sessions.findByRefreshTokenHashForUpdate(any())).thenReturn(Optional.of(activeSession));
        when(users.findByEmailIgnoreCase(EMAIL)).thenReturn(Optional.of(user));

        assertThatThrownBy(() -> service.refresh(RAW_TOKEN))
                .isInstanceOf(ResponseStatusException.class);

        verify(sessions).revokeFamily(FAMILY_ID);
        verify(sessions, never()).save(any());
        verify(jwtService, never()).generateRefreshToken(any());
    }

    @Test
    void introspect_refreshToken_isAlwaysInactive() {
        JwtClaims claims = mock(JwtClaims.class);
        when(claims.get("type", String.class)).thenReturn("refresh");
        when(jwtService.claims(RAW_TOKEN)).thenReturn(claims);

        IdentityAuthService.IntrospectionResponse response = service.introspect(RAW_TOKEN);

        assertThat(response.active()).isFalse();
        assertThat(response.principal()).isNull();
        verify(users, never()).findByEmailIgnoreCase(anyString());
    }

    @Test
    void refresh_rotatedToken_reuseDetected_revokesFamily() {
        // Arrange: presented token is already ROTATED — theft signal
        AuthSessionEntity rotatedSession = sessionFixture(AuthSessionEntity.ROTATED,
                OffsetDateTime.now(ZoneOffset.UTC).plusHours(1));
        stubJwtPrologue();
        when(sessions.findByRefreshTokenHashForUpdate(any())).thenReturn(Optional.of(rotatedSession));

        // Act + Assert
        assertThatThrownBy(() -> service.refresh(RAW_TOKEN))
                .isInstanceOf(ResponseStatusException.class)
                .hasMessageContaining("Refresh token reuse detected - session revoked");

        verify(sessions).revokeFamily(FAMILY_ID);
        verify(authAudit).recordRefreshTokenReuse(7L, EMAIL, FAMILY_ID);
    }

    private void stubAccessToken() {
        JwtClaims claims = mock(JwtClaims.class);
        when(claims.getSubject()).thenReturn(EMAIL);
        when(claims.get("type", String.class)).thenReturn("access");
        when(jwtService.claims("access-token")).thenReturn(claims);
        when(jwtService.isTokenValid("access-token", EMAIL)).thenReturn(true);
    }

    @Test
    void introspectionCapsSuperadminEvenWithExtraAssignmentsAndStaleGrants() {
        stubAccessToken();
        AppUserEntity user = mockUser();
        when(user.getRole()).thenReturn("SUPERADMIN");
        when(user.getBranchId()).thenReturn(19L);
        when(user.getZoneId()).thenReturn(null);
        when(users.findByEmailIgnoreCase(EMAIL)).thenReturn(Optional.of(user));
        var activeSession = sessionFixture(AuthSessionEntity.ACTIVE, OffsetDateTime.now(ZoneOffset.UTC).plusHours(1));
        when(sessions.findByAccessTokenHash(anyString())).thenReturn(Optional.of(activeSession));
        when(rbac.roleNames(7L)).thenReturn(List.of("SUPERADMIN", "OPERATOR_SUPERADMIN", "ADMIN"));
        when(rbacRead.effectivePermissions(7L, 19L, null)).thenReturn(List.of(
                "workspace:access", "order:read", "order:approve", "catalog:quote", "notebook-tracker:act",
                "workflow:setup", "student:export", "student:photo-import", "invoice:create", "order:create", "report:read"));
        when(rbacRead.operatorSchoolIds(7L)).thenReturn(List.of(19L));
        when(rbacRead.permissionCodesForRole("OPERATIONS")).thenReturn(List.of("student:export", "order:create"));

        var principal = service.introspect("access-token").principal();

        assertThat(principal.permissions()).containsExactlyInAnyOrder(
                "workspace:access", "order:read", "order:approve", "catalog:quote", "notebook-tracker:act");
        assertThat(principal.roles()).containsExactly("SUPERADMIN");
        assertThat(principal.branchId()).isNull();
        assertThat(principal.operatorSchools()).isEmpty();
    }

    @Test
    void operatorSuperadminLoginAndRefreshRetainDistinctRoleWithoutSchoolContext() {
        AppUserEntity user = mockUser();
        when(user.getRole()).thenReturn("OPERATOR_SUPERADMIN");
        when(user.getBranchId()).thenReturn(19L);
        when(user.getZoneId()).thenReturn(null);
        when(user.getPasswordHash()).thenReturn("hashed-password");
        when(users.findByEmailIgnoreCase(EMAIL)).thenReturn(Optional.of(user));
        when(passwordEncoder.matches("secret", "hashed-password")).thenReturn(true);
        stubJwtTokenGeneration();
        when(rbac.roleNames(7L)).thenReturn(List.of("OPERATOR_SUPERADMIN"));
        when(rbacRead.effectivePermissions(7L, 19L, null)).thenReturn(List.of("workflow:setup", "order:read"));
        when(rbacRead.operatorSchoolIds(7L)).thenReturn(List.of(19L));
        var login = service.login(new IdentityAuthService.LoginRequest(EMAIL, "secret"));
        assertThat(login.authResponse().role()).isEqualTo("OPERATOR_SUPERADMIN");
        assertThat(login.authResponse().permissions()).contains("workflow:setup", "order:read");
        assertThat(login.authResponse().branchId()).isNull();
        assertThat(login.authResponse().operatorSchools()).isEmpty();
        stubJwtPrologue();
        var activeSession = sessionFixture(AuthSessionEntity.ACTIVE, OffsetDateTime.now(ZoneOffset.UTC).plusHours(1));
        when(sessions.findByRefreshTokenHashForUpdate(any())).thenReturn(Optional.of(activeSession));
        assertThat(service.refresh(RAW_TOKEN).authResponse().branchId()).isNull();
    }

    @Test
    void ordinaryOperationsCannotRetainOperationalImportExportThroughExtraAssignments() {
        AppUserEntity user = mockUser();
        when(user.getRole()).thenReturn("OPERATIONS");
        when(user.getBranchId()).thenReturn(19L);
        when(user.getZoneId()).thenReturn(null);
        when(user.getPasswordHash()).thenReturn("hashed-password");
        when(users.findByEmailIgnoreCase(EMAIL)).thenReturn(Optional.of(user));
        when(passwordEncoder.matches("secret", "hashed-password")).thenReturn(true);
        stubJwtTokenGeneration();
        when(rbacRead.effectivePermissions(7L, 19L, null)).thenReturn(List.of(
                "order:read", "student:create", "student:photo-import", "student:export", "workflow:setup"));
        assertThat(service.login(new IdentityAuthService.LoginRequest(EMAIL, "secret")).authResponse().permissions())
                .containsExactlyInAnyOrder("order:read", "student:create");
    }

    @Test
    void introspectRequiresAnExistingUnrevokedUnexpiredSession() {
        stubAccessToken();
        assertThat(service.introspect("access-token").active()).isFalse();
        for (String status : List.of(AuthSessionEntity.REVOKED, "UNKNOWN")) {
            var session = sessionFixture(status, OffsetDateTime.now(ZoneOffset.UTC).plusHours(1));
            when(sessions.findByAccessTokenHash(anyString())).thenReturn(Optional.of(session));
            assertThat(service.introspect("access-token").active()).isFalse();
        }
        var expired = sessionFixture(AuthSessionEntity.ACTIVE, OffsetDateTime.now(ZoneOffset.UTC).minusSeconds(1));
        when(sessions.findByAccessTokenHash(anyString())).thenReturn(Optional.of(expired));
        assertThat(service.introspect("access-token").active()).isFalse();
        verify(users, never()).findByEmailIgnoreCase(anyString());
    }

    @Test
    void introspectReadsCurrentScopeAndRetainsAccessDuringOrdinaryRotation() {
        stubAccessToken();
        AppUserEntity user = mockUser();
        when(user.getBranchId()).thenReturn(19L);
        when(user.getZoneId()).thenReturn(null);
        when(users.findByEmailIgnoreCase(EMAIL)).thenReturn(Optional.of(user));
        when(rbacRead.effectivePermissions(7L, 19L, null)).thenReturn(List.of("student:read"));
        when(rbacRead.operatorSchoolIds(7L)).thenReturn(List.of());
        for (String status : List.of(AuthSessionEntity.ACTIVE, AuthSessionEntity.ROTATED)) {
            var session = sessionFixture(status, OffsetDateTime.now(ZoneOffset.UTC).plusHours(1));
            when(sessions.findByAccessTokenHash(anyString())).thenReturn(Optional.of(session));
            var response = service.introspect("access-token");
            assertThat(response.active()).isTrue();
            assertThat(response.principal().branchId()).isEqualTo(19L);
            assertThat(response.principal().permissions()).containsExactly("student:read");
            assertThat(response.principal().operatorSchools()).isEmpty();
        }
    }

    @Test
    void introspectRejectsDisabledOrMismatchedOwnerAndDoesNotHideDatabaseOutages() {
        stubAccessToken();
        var session = sessionFixture(AuthSessionEntity.ACTIVE, OffsetDateTime.now(ZoneOffset.UTC).plusHours(1));
        when(sessions.findByAccessTokenHash(anyString())).thenReturn(Optional.of(session));
        AppUserEntity user = mockUser();
        when(users.findByEmailIgnoreCase(EMAIL)).thenReturn(Optional.of(user));
        when(user.isDisabled()).thenReturn(true);
        assertThat(service.introspect("access-token").active()).isFalse();
        when(user.isDisabled()).thenReturn(false);
        when(user.getId()).thenReturn(8L);
        assertThat(service.introspect("access-token").active()).isFalse();
        when(sessions.findByAccessTokenHash(anyString())).thenThrow(new IllegalStateException("database offline"));
        assertThatThrownBy(() -> service.introspect("access-token"))
                .isInstanceOf(IllegalStateException.class).hasMessage("database offline");
    }

    @Test
    void refresh_revokedToken_reuseDetected() {
        // Arrange: presented token is REVOKED — also a theft signal
        AuthSessionEntity revokedSession = sessionFixture(AuthSessionEntity.REVOKED,
                OffsetDateTime.now(ZoneOffset.UTC).plusHours(1));
        stubJwtPrologue();
        when(sessions.findByRefreshTokenHashForUpdate(any())).thenReturn(Optional.of(revokedSession));

        // Act + Assert
        assertThatThrownBy(() -> service.refresh(RAW_TOKEN))
                .isInstanceOf(ResponseStatusException.class)
                .hasMessageContaining("Refresh token reuse detected - session revoked");

        verify(sessions).revokeFamily(FAMILY_ID);
        verify(authAudit).recordRefreshTokenReuse(7L, EMAIL, FAMILY_ID);
    }

    @Test
    void refresh_unknownHash_401_noRevoke() {
        // Arrange: hash not found in DB
        stubJwtPrologue();
        when(sessions.findByRefreshTokenHashForUpdate(any())).thenReturn(Optional.empty());

        // Act + Assert
        assertThatThrownBy(() -> service.refresh(RAW_TOKEN))
                .isInstanceOf(ResponseStatusException.class)
                .hasMessageContaining("Invalid refresh token");

        verify(sessions, never()).revokeFamily(any());
        verify(authAudit, never()).recordRefreshTokenReuse(any(), anyString(), anyString());
    }

    @Test
    void refresh_expiredActive_401_noRevoke() {
        // Arrange: ACTIVE but expired
        AuthSessionEntity expiredSession = sessionFixture(AuthSessionEntity.ACTIVE,
                OffsetDateTime.now(ZoneOffset.UTC).minusHours(1));
        stubJwtPrologue();
        when(sessions.findByRefreshTokenHashForUpdate(any())).thenReturn(Optional.of(expiredSession));

        // Act + Assert
        assertThatThrownBy(() -> service.refresh(RAW_TOKEN))
                .isInstanceOf(ResponseStatusException.class)
                .hasMessageContaining("Refresh token expired");

        verify(sessions, never()).revokeFamily(any());
        verify(authAudit, never()).recordRefreshTokenReuse(any(), anyString(), anyString());
    }

    @Test
    void logout_revokesFamily() {
        // Arrange
        AuthSessionEntity session = sessionFixture(AuthSessionEntity.ACTIVE,
                OffsetDateTime.now(ZoneOffset.UTC).plusHours(1));
        when(sessions.findByRefreshTokenHash(any())).thenReturn(Optional.of(session));

        // Act
        service.logout(RAW_TOKEN);

        // Assert: revokeFamily called with the session's familyId
        verify(sessions).revokeFamily(FAMILY_ID);
    }

    @Test
    void login_startsNewFamily() {
        // Arrange
        AppUserEntity user = mockUser();
        when(user.getPasswordHash()).thenReturn("hashed-password");
        when(users.findByEmailIgnoreCase(EMAIL)).thenReturn(Optional.of(user));
        when(passwordEncoder.matches("secret", "hashed-password")).thenReturn(true);
        stubTokenGeneration(user);

        // Act
        service.login(new IdentityAuthService.LoginRequest(EMAIL, "secret"));

        // Assert: saved session has ACTIVE status and a non-null familyId (new UUID)
        ArgumentCaptor<AuthSessionEntity> captor = ArgumentCaptor.forClass(AuthSessionEntity.class);
        verify(sessions).save(captor.capture());
        AuthSessionEntity saved = captor.getValue();
        assertThat(saved.getStatus()).isEqualTo(AuthSessionEntity.ACTIVE);
        assertThat(saved.getFamilyId()).isNotNull().isNotBlank();
    }

    // --- Per-school permission resolution (no cross-school union) ---

    @Test
    void login_permissions_scopedToActiveSchool_notUnionedAcrossSchools() {
        // Arrange: user's active school is 1. effectivePermissions(userId, 1, zone) -> CODE_A only;
        // a role granting CODE_B at school 2 must NOT leak in (that's the bug being fixed).
        AppUserEntity user = mockUser();
        when(user.getPasswordHash()).thenReturn("hashed-password");
        when(user.getBranchId()).thenReturn(1L);
        when(user.getZoneId()).thenReturn(null);
        when(users.findByEmailIgnoreCase(EMAIL)).thenReturn(Optional.of(user));
        when(passwordEncoder.matches("secret", "hashed-password")).thenReturn(true);
        stubJwtTokenGeneration();
        when(rbac.roleNames(7L)).thenReturn(List.of());
        when(rbacRead.effectivePermissions(7L, 1L, null)).thenReturn(List.of("CODE_A"));
        when(rbacRead.operatorSchoolIds(7L)).thenReturn(List.of());

        // Act
        IdentityAuthService.LoginResult result = service.login(new IdentityAuthService.LoginRequest(EMAIL, "secret"));

        // Assert
        assertThat(result.authResponse().permissions()).containsExactly("CODE_A");
        verify(rbacRead, times(2)).effectivePermissions(7L, 1L, null);
    }

    @Test
    void login_permissions_includePlatformGlobalAssignment() {
        // Arrange: effectivePermissions already folds in platform-global (null school/zone) grants
        // alongside the school-1 role — both codes should surface in the login response.
        AppUserEntity user = mockUser();
        when(user.getPasswordHash()).thenReturn("hashed-password");
        when(user.getBranchId()).thenReturn(1L);
        when(user.getZoneId()).thenReturn(null);
        when(users.findByEmailIgnoreCase(EMAIL)).thenReturn(Optional.of(user));
        when(passwordEncoder.matches("secret", "hashed-password")).thenReturn(true);
        stubJwtTokenGeneration();
        when(rbac.roleNames(7L)).thenReturn(List.of());
        when(rbacRead.effectivePermissions(7L, 1L, null)).thenReturn(List.of("CODE_A", "CODE_GLOBAL"));
        when(rbacRead.operatorSchoolIds(7L)).thenReturn(List.of());

        // Act
        IdentityAuthService.LoginResult result = service.login(new IdentityAuthService.LoginRequest(EMAIL, "secret"));

        // Assert
        assertThat(result.authResponse().permissions()).containsExactlyInAnyOrder("CODE_A", "CODE_GLOBAL");
    }

    @Test
    void login_operatorRegression_operationsCodesSurviveStaleBranchId() {
        // Arrange: user is an active operator at schools {2, 3} but app_users.branch_id is stale
        // (=1, no assignment there) -- effectivePermissions(userId, 1, zone) returns nothing, but
        // the OPERATIONS role's codes must still be unioned in so the operator doesn't lose access.
        AppUserEntity user = mockUser();
        when(user.getPasswordHash()).thenReturn("hashed-password");
        when(user.getBranchId()).thenReturn(1L);
        when(user.getZoneId()).thenReturn(null);
        when(users.findByEmailIgnoreCase(EMAIL)).thenReturn(Optional.of(user));
        when(passwordEncoder.matches("secret", "hashed-password")).thenReturn(true);
        stubJwtTokenGeneration();
        when(rbac.roleNames(7L)).thenReturn(List.of());
        when(rbacRead.effectivePermissions(7L, 1L, null)).thenReturn(List.of());
        when(rbacRead.operatorSchoolIds(7L)).thenReturn(List.of(2L, 3L));
        when(rbacRead.permissionCodesForRole("OPERATIONS")).thenReturn(List.of("OPS_READ", "OPS_WRITE"));

        // Act
        IdentityAuthService.LoginResult result = service.login(new IdentityAuthService.LoginRequest(EMAIL, "secret"));

        // Assert
        assertThat(result.authResponse().permissions()).containsExactlyInAnyOrder("OPS_READ", "OPS_WRITE");
        verify(rbacRead, times(2)).permissionCodesForRole("OPERATIONS");
        assertThat(result.authResponse().branchId()).as("no item scope: the stale branch is left as it was").isEqualTo(1L);
    }

    @Test
    void login_itemScopedOperator_getsTrackerAndCurrentTelegramCodesWithoutSchoolAdministration() {
        AppUserEntity user = mockUser();
        when(user.getRole()).thenReturn("OPERATIONS");
        when(user.getPasswordHash()).thenReturn("hashed-password");
        when(user.getBranchId()).thenReturn(5L);
        when(user.getBranchName()).thenReturn("School Five");
        when(user.getZoneId()).thenReturn(null);
        when(users.findByEmailIgnoreCase(EMAIL)).thenReturn(Optional.of(user));
        when(passwordEncoder.matches("secret", "hashed-password")).thenReturn(true);
        stubJwtTokenGeneration();
        when(rbac.roleNames(7L)).thenReturn(List.of("OPERATIONS"));
        when(rbacRead.effectivePermissions(7L, 5L, null)).thenReturn(List.of());
        when(rbacRead.operatorSchoolIds(7L)).thenReturn(List.of());
        when(rbacRead.operatorScopeKeys(7L)).thenReturn(List.of("5:NOTEBOOKS"));
        when(rbacRead.permissionCodesForRole("OPERATIONS")).thenReturn(List.of("telegram:read","telegram:send","telegram:manage","student:read"));

        IdentityAuthService.LoginResult result = service.login(new IdentityAuthService.LoginRequest(EMAIL, "secret"));

        assertThat(result.authResponse().permissions()).containsExactlyInAnyOrder(
                "workspace:access", "notebook-tracker:read", "notebook-tracker:act", "order:read", "order:update", "telegram:read", "telegram:send");
        assertThat(result.authResponse().branchId()).isNull();
        assertThat(result.authResponse().branchName()).isNull();
        ArgumentCaptor<AuthenticatedUserSnapshot> token = ArgumentCaptor.forClass(AuthenticatedUserSnapshot.class);
        verify(jwtService).generateAccessToken(token.capture(), any(), any(), any());
        assertThat(token.getValue().branchId()).as("the token carries no school id").isNull();
        verify(rbacRead, times(2)).permissionCodesForRole("OPERATIONS");
    }
}
