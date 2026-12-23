package com.custoking.ims.identityservice.persistence;

import com.custoking.ims.identityservice.application.IdentityAuthService;
import com.custoking.ims.identityservice.security.PrimaryRolePolicy;
import com.custoking.ims.identityservice.security.TenantContext;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import static org.assertj.core.api.Assertions.*;

@SpringBootTest(properties = {
        "app.jwt-secret=integration-test-jwt-secret-AAAABBBBCCCC1234", "identity.introspection-token=it-token",
        "identity.tenant-school.base-url=http://localhost:19999", "identity.tenant-school.token=it-ts-token"
})
@org.springframework.test.annotation.DirtiesContext(classMode = org.springframework.test.annotation.DirtiesContext.ClassMode.AFTER_CLASS)
@Testcontainers(disabledWithoutDocker = true)
class SeparatePlatformAccountsIntegrationTest {
    @Container static final PostgreSQLContainer<?> PG = new PostgreSQLContainer<>("postgres:16");
    @DynamicPropertySource static void database(DynamicPropertyRegistry r) {
        r.add("spring.datasource.url", PG::getJdbcUrl); r.add("spring.datasource.username", PG::getUsername);
        r.add("spring.datasource.password", PG::getPassword); r.add("spring.flyway.url", PG::getJdbcUrl);
        r.add("spring.flyway.user", PG::getUsername); r.add("spring.flyway.password", PG::getPassword);
    }
    @Autowired JdbcClient jdbc;
    @Autowired PasswordEncoder encoder;
    @Autowired IdentityAuthService auth;
    @Autowired IdentityUserProvisioningRepository provisioner;
    @Autowired UserDirectoryReadRepository directory;
    @Autowired RbacCommandRepository commands;
    @Autowired RbacReadRepository rbac;
    private static final String PARENT_PASSWORD = "Parent!Super2026";
    private static final String OPERATOR_PASSWORD = "Child!Operator2026";
    private record Account(long id, String email) { }
    @AfterEach void clearPrincipal() { TenantContext.clear(); }

    private Account user(String role) {
        String email = "separate-" + UUID.randomUUID() + "@example.invalid";
        long id = jdbc.sql("INSERT INTO identity.app_users (full_name,email,password_hash,role,created_at) VALUES ('Test account',:email,:hash,:role,now()) RETURNING id")
                .param("email", email).param("hash", encoder.encode(PARENT_PASSWORD)).param("role", role).query(Long.class).single();
        jdbc.sql("INSERT INTO identity.user_role_assignments (user_id,role_id) SELECT :id,id FROM identity.roles WHERE name=:role")
                .param("id", id).param("role", role).update();
        return new Account(id, email);
    }
    private void asOperator(Account actor) {
        TenantContext.set(new TenantContext(actor.id(), actor.email(), "OPERATOR_SUPERADMIN", null, null,
                Set.of("user:create", "user:update", "user:reset_password", "user:disable", "role:assign", "role:update", "operator-superadmin:create")));
    }
    private void forbidden(org.assertj.core.api.ThrowableAssert.ThrowingCallable action) {
        assertThatThrownBy(action).isInstanceOf(ResponseStatusException.class)
                .satisfies(error -> assertThat(((ResponseStatusException) error).getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN));
    }

    @Test void onlySuperadminReceivesTheNarrowCreationPermission() {
        assertThat(rbac.permissionCodesForRole("SUPERADMIN")).contains("operator-superadmin:create").doesNotContain("user:create");
        assertThat(rbac.permissionCodesForRole("OPERATOR_SUPERADMIN")).doesNotContain("operator-superadmin:create");
        assertThat(PrimaryRolePolicy.allows("OPERATOR_SUPERADMIN", "operator-superadmin:create")).isFalse();
    }

    @Test void separatePasswordsAndSessionsLeaveTheCreatingSuperadminUnchanged() {
        Account parent = user("SUPERADMIN");
        var parentLogin = auth.login(new IdentityAuthService.LoginRequest(parent.email(), PARENT_PASSWORD));
        assertThat(parentLogin.authResponse().permissions()).contains("operator-superadmin:create");
        String originalHash = jdbc.sql("SELECT password_hash FROM identity.app_users WHERE id=:id").param("id", parent.id()).query(String.class).single();
        String email = "operator-" + UUID.randomUUID() + "@example.invalid";
        Map<String,Object> body = Map.of("fullName", "Separate operator", "email", email, "temporaryPassword", OPERATOR_PASSWORD,
                "reason", "Operator administration", "assignedBy", parent.id());
        var created = provisioner.provisionOperatorSuperAdmin(body);
        long child = ((Number) created.get("userId")).longValue();
        assertThat(child).isNotEqualTo(parent.id());
        assertThat(directory.user(parent.id()).role()).isEqualTo("SUPERADMIN");
        assertThat(jdbc.sql("SELECT password_hash FROM identity.app_users WHERE id=:id").param("id", parent.id()).query(String.class).single()).isEqualTo(originalHash);
        assertThat(jdbc.sql("SELECT credential_version FROM identity.app_users WHERE id=:id").param("id", parent.id()).query(Long.class).single()).isZero();
        assertThat(auth.introspect(parentLogin.authResponse().accessToken()).active()).isTrue();
        var childLogin = auth.login(new IdentityAuthService.LoginRequest(email, OPERATOR_PASSWORD));
        assertThat(childLogin.authResponse().role()).isEqualTo("OPERATOR_SUPERADMIN");
        assertThat(childLogin.authResponse().permissions()).doesNotContain("operator-superadmin:create");
        assertThat(childLogin.authResponse().sessionId()).isNotEqualTo(parentLogin.authResponse().sessionId());
        assertThatThrownBy(() -> auth.login(new IdentityAuthService.LoginRequest(email, PARENT_PASSWORD))).isInstanceOf(ResponseStatusException.class);
        assertThatThrownBy(() -> auth.login(new IdentityAuthService.LoginRequest(parent.email(), OPERATOR_PASSWORD))).isInstanceOf(ResponseStatusException.class);
        auth.logout(childLogin.refreshToken());
        assertThat(auth.introspect(childLogin.authResponse().accessToken()).active()).isFalse();
        assertThat(auth.introspect(parentLogin.authResponse().accessToken()).active()).isTrue();
        assertThatThrownBy(() -> provisioner.provisionOperatorSuperAdmin(body)).isInstanceOf(ResponseStatusException.class);
        assertThat(rbac.userAssignments(child, true, 20)).singleElement().satisfies(a -> {
            assertThat(a.roleName()).isEqualTo("OPERATOR_SUPERADMIN"); assertThat(a.schoolId()).isNull(); assertThat(a.zoneId()).isNull();
        });
    }

    @Test void operationalAdministrationCannotTakeOverSuperadminCredentials() {
        Account parent = user("SUPERADMIN"), operator = user("OPERATOR_SUPERADMIN");
        String hash = jdbc.sql("SELECT password_hash FROM identity.app_users WHERE id=:id").param("id", parent.id()).query(String.class).single();
        asOperator(operator);
        forbidden(() -> directory.updateProfile(parent.id(), "Hijacked", "hijacked@example.invalid", operator.id(), operator.email()));
        forbidden(() -> directory.resetPassword(parent.id(), OPERATOR_PASSWORD, operator.id(), operator.email()));
        forbidden(() -> directory.disableUser(parent.id(), operator.id(), operator.email()));
        forbidden(() -> directory.enableUser(parent.id(), operator.id(), operator.email()));
        assertThat(directory.user(parent.id()).email()).isEqualTo(parent.email());
        assertThat(directory.user(parent.id()).active()).isTrue();
        assertThat(jdbc.sql("SELECT password_hash FROM identity.app_users WHERE id=:id").param("id", parent.id()).query(String.class).single()).isEqualTo(hash);
        assertThat(directory.updateProfile(operator.id(), "Operator renamed", null, operator.id(), operator.email()).fullName()).isEqualTo("Operator renamed");
    }

    @Test @Transactional void operationalRbacCannotCreatePlatformPrincipalsOrRewriteTheirAuthority() {
        Account operator = user("OPERATOR_SUPERADMIN");
        Account parent = user("SUPERADMIN");
        asOperator(operator);
        forbidden(() -> commands.assignPlatformRole(parent.id(), Map.of("role", "ADMIN", "assignedBy", operator.id())));
        forbidden(() -> commands.assignSchoolRole(parent.id(), Map.of("role", "ADMIN", "schoolId", 1, "assignedBy", operator.id())));
        long assignment = rbac.userAssignments(parent.id(), true, 20).getFirst().id();
        forbidden(() -> commands.revokeAssignment(parent.id(), assignment, Map.of("revokedBy", operator.id())));
        for (String role : Set.of("SUPERADMIN", "OPERATOR_SUPERADMIN")) {
            forbidden(() -> commands.assignPlatformRole(operator.id(), Map.of("role", role, "assignedBy", operator.id())));
            long roleId = jdbc.sql("SELECT id FROM identity.roles WHERE name=:role").param("role", role).query(Long.class).single();
            forbidden(() -> commands.updateRole(roleId, Map.of("permissions", java.util.List.of("operator-superadmin:create"), "actorId", operator.id())));
        }
    }
}
