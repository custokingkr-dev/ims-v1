package com.custoking.ims.identityservice.persistence;

import com.custoking.ims.identityservice.application.IdentityAuthService;
import com.custoking.ims.identityservice.infrastructure.TenantSchoolClient;
import com.custoking.ims.identityservice.security.TenantContext;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.core.io.ClassPathResource;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.web.server.ResponseStatusException;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.when;

/** School Admins and their staff logins, against the real migrations (V18 clean-up, V19 grants). */
@SpringBootTest(properties = {
        "app.jwt-secret=integration-test-jwt-secret-AAAABBBBCCCC1234", "identity.introspection-token=it-token",
        "identity.tenant-school.base-url=http://localhost:19999", "identity.tenant-school.token=it-ts-token"
})
@org.springframework.test.annotation.DirtiesContext(classMode = org.springframework.test.annotation.DirtiesContext.ClassMode.AFTER_CLASS)
@Testcontainers(disabledWithoutDocker = true)
class SchoolAdminStaffLoginsIntegrationTest {
    @Container static final PostgreSQLContainer<?> PG = new PostgreSQLContainer<>("postgres:16");
    @DynamicPropertySource static void database(DynamicPropertyRegistry r) {
        r.add("spring.datasource.url", PG::getJdbcUrl); r.add("spring.datasource.username", PG::getUsername);
        r.add("spring.datasource.password", PG::getPassword); r.add("spring.flyway.url", PG::getJdbcUrl);
        r.add("spring.flyway.user", PG::getUsername); r.add("spring.flyway.password", PG::getPassword);
    }

    private static final String PASSWORD = "Staff!Login2026x";
    private static final List<String> DEAD = List.of("fee:reverse", "invoice:cancel", "payment:reconcile", "permission:assign",
            "permission:revoke", "report:export", "role:disable", "school:admin_manage", "school:settings:update",
            "school:suspend", "system:actuator", "user:manage");

    @Autowired JdbcClient jdbc;
    @Autowired javax.sql.DataSource dataSource;
    @Autowired PasswordEncoder encoder;
    @Autowired IdentityAuthService auth;
    @Autowired IdentityUserProvisioningRepository provisioner;
    @Autowired UserDirectoryReadRepository directory;
    @Autowired RbacReadRepository rbac;
    @MockitoBean TenantSchoolClient tenantSchool;

    @BeforeEach void schools() {
        when(tenantSchool.school(anyLong())).thenAnswer(call -> new TenantSchoolClient.TenantSchoolRef(call.getArgument(0), "School " + call.getArgument(0)));
    }
    @AfterEach void clearPrincipal() { TenantContext.clear(); }

    private long account(String role, Long schoolId) {
        long id = jdbc.sql("""
                        INSERT INTO identity.app_users (full_name, email, password_hash, role, branch_id, branch_name, created_at)
                        VALUES ('Test account', :email, :hash, :role, :school, :schoolName, now()) RETURNING id""")
                .param("email", "staff-" + UUID.randomUUID() + "@example.invalid").param("hash", encoder.encode(PASSWORD))
                .param("role", role).param("school", schoolId).param("schoolName", schoolId == null ? null : "School " + schoolId)
                .query(Long.class).single();
        jdbc.sql("INSERT INTO identity.user_role_assignments (user_id, role_id, school_id) SELECT :id, id, :school FROM identity.roles WHERE name = :role")
                .param("id", id).param("school", schoolId).param("role", role).update();
        return id;
    }

    private void asSchoolAdmin(long id, long schoolId) {
        TenantContext.set(new TenantContext(id, "admin@school.example", "ADMIN", schoolId, null,
                Set.of("user:read", "user:create", "user:update", "user:disable", "user:reset_password")));
    }

    private void refused(HttpStatus expected, org.assertj.core.api.ThrowableAssert.ThrowingCallable action) {
        assertThatThrownBy(action).isInstanceOf(ResponseStatusException.class)
                .satisfies(error -> assertThat(((ResponseStatusException) error).getStatusCode()).isEqualTo(expected));
    }

    @Test void schoolAdminsHoldTheAccountPermissionsAndEveryWorkspaceRoleHoldsReportRead() {
        for (String admin : List.of("ADMIN", "SCHOOL_ADMIN")) {
            assertThat(rbac.permissionCodesForRole(admin))
                    .contains("user:read", "user:create", "user:update", "user:disable", "user:reset_password")
                    .doesNotContain("permission:read", "role:assign", "role:create", "role:update", "role:revoke");
        }
        for (String role : List.of("OPERATIONS", "ACCOUNTANT", "TEACHER", "VIEWER")) {
            assertThat(rbac.permissionCodesForRole(role)).as(role).contains("report:read");
        }
        assertThat(jdbc.sql("SELECT count(*) FROM identity.permissions WHERE code IN (:dead)").param("dead", DEAD)
                .query(Long.class).single()).isZero();
    }

    @Test void theCleanUpRemovesLegacyLeaksAndDeadPermissionsFromAnExistingDatabase() {
        // Recreate what the legacy RBAC copy left in dev and production, then re-run V18 itself.
        jdbc.sql("INSERT INTO identity.permissions (code, description, created_at) VALUES ('user:manage', 'Manage users', now()) ON CONFLICT DO NOTHING").update();
        jdbc.sql("""
                INSERT INTO identity.role_permissions (role_id, permission_id)
                SELECT r.id, p.id FROM identity.roles r CROSS JOIN identity.permissions p
                WHERE (r.name = 'VIEWER' AND p.code IN ('staff:read', 'user:read', 'audit:read', 'permission:read', 'role:read', 'customer:read'))
                   OR (r.name = 'OPERATIONS' AND p.code IN ('staff:read', 'student:import', 'workflow:act'))
                   OR (r.name = 'ADMIN' AND p.code IN ('permission:read', 'role:assign', 'role:read', 'audit:read', 'user:manage'))
                ON CONFLICT DO NOTHING""").update();
        new org.springframework.jdbc.datasource.init.ResourceDatabasePopulator(
                new ClassPathResource("db/migration/V18__permission_cleanup.sql")).execute(dataSource);

        assertThat(rbac.permissionCodesForRole("VIEWER"))
                .doesNotContain("staff:read", "user:read", "audit:read", "permission:read", "role:read")
                .contains("customer:read", "report:read");
        assertThat(rbac.permissionCodesForRole("OPERATIONS")).doesNotContain("staff:read").contains("student:import", "workflow:act");
        assertThat(rbac.permissionCodesForRole("ADMIN")).doesNotContain("permission:read", "role:assign", "user:manage")
                .contains("role:read", "audit:read", "user:create");
        assertThat(jdbc.sql("SELECT count(*) FROM identity.permissions WHERE code = 'user:manage'").query(Long.class).single()).isZero();
    }

    @Test void aSchoolAdminCreatesAStaffLoginThatSignsInAndIsAudited() {
        long admin = account("ADMIN", 41L);
        asSchoolAdmin(admin, 41L);
        String email = "teacher-" + UUID.randomUUID() + "@example.invalid";
        var created = provisioner.provisionSchoolUser(41L, "TEACHER", Map.of("fullName", "Teacher One", "email", email,
                "temporaryPassword", PASSWORD, "assignedBy", admin, "assignedByEmail", "admin@school.example"));
        long teacher = ((Number) created.get("userId")).longValue();
        TenantContext.clear();

        var login = auth.login(new IdentityAuthService.LoginRequest(email, PASSWORD));
        assertThat(login.authResponse().role()).isEqualTo("TEACHER");
        assertThat(login.authResponse().permissions()).contains("report:read", "attendance:manage").doesNotContain("fee:read");
        assertThat(directory.user(teacher).branchId()).isEqualTo(41L);
        assertThat(jdbc.sql("""
                        SELECT count(*) FROM identity.rbac_audit_log
                        WHERE event_type = 'SCHOOL_USER_PROVISIONED' AND actor_user_id = :admin AND target_user_id = :teacher
                          AND role_name = 'TEACHER' AND school_id = 41 AND actor_email = 'admin@school.example'""")
                .param("admin", admin).param("teacher", teacher).query(Long.class).single()).isOne();
    }

    @Test void aSchoolAdminManagesOnlyTheirOwnSchoolsStaffLogins() {
        long admin = account("ADMIN", 41L);
        long accountant = account("ACCOUNTANT", 41L);
        long viewer = account("VIEWER", 41L);
        long operator = account("OPERATIONS", 41L);
        long otherAdmin = account("ADMIN", 41L);
        long foreignTeacher = account("TEACHER", 42L);
        long platform = account("OPERATOR_SUPERADMIN", null);
        asSchoolAdmin(admin, 41L);

        assertThat(directory.updateProfile(accountant, "Accountant Renamed", null, admin, "admin@school.example").fullName())
                .isEqualTo("Accountant Renamed");
        directory.resetPassword(viewer, "Another!Pass2026", admin, "admin@school.example");
        directory.disableUser(viewer, admin, "admin@school.example");
        assertThat(directory.user(viewer).active()).isFalse();
        directory.enableUser(viewer, admin, "admin@school.example");
        assertThat(directory.user(viewer).active()).isTrue();

        refused(HttpStatus.FORBIDDEN, () -> directory.updateProfile(operator, "Hijacked", null, admin, "a"));
        refused(HttpStatus.FORBIDDEN, () -> directory.disableUser(otherAdmin, admin, "a"));
        refused(HttpStatus.FORBIDDEN, () -> directory.resetPassword(admin, "Another!Pass2026", admin, "a"));
        refused(HttpStatus.NOT_FOUND, () -> directory.resetPassword(foreignTeacher, "Another!Pass2026", admin, "a"));
        refused(HttpStatus.NOT_FOUND, () -> directory.disableUser(platform, admin, "a"));
        assertThat(directory.user(operator).fullName()).isEqualTo("Test account");
        assertThat(directory.user(otherAdmin).active()).isTrue();
        assertThat(directory.user(foreignTeacher).active()).isTrue();

        assertThat(rbac.userBelongsToSchool(accountant, 41L)).isTrue();
        assertThat(rbac.userBelongsToSchool(foreignTeacher, 41L)).isFalse();
        assertThat(rbac.userBelongsToSchool(platform, 41L)).isFalse();
    }
}
