package com.custoking.ims.identityservice.persistence;

import com.custoking.ims.identityservice.infrastructure.TenantSchoolClient;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.*;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.web.server.ResponseStatusException;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.nio.file.Files;
import java.nio.file.Path;
import org.testcontainers.utility.MountableFile;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.mock;

@Testcontainers(disabledWithoutDocker = true)
class PlatformRoleIntegrationTest {
    @Container static final PostgreSQLContainer<?> PG = new PostgreSQLContainer<>("postgres:16");
    static JdbcClient jdbc;
    static RbacCommandRepository commands;
    static RbacReadRepository reads;
    static IdentityUserProvisioningRepository provisioning;
    static long initialPlatformUsers;
    static long legacySuperadmin;

    @BeforeAll static void setup() {
        Flyway.configure().dataSource(PG.getJdbcUrl(), PG.getUsername(), PG.getPassword())
                .schemas("identity").defaultSchema("identity").locations("classpath:db/migration").target("12").load().migrate();
        jdbc = JdbcClient.create(new DriverManagerDataSource(PG.getJdbcUrl(), PG.getUsername(), PG.getPassword()));
        legacySuperadmin = jdbc.sql("INSERT INTO identity.app_users (full_name,email,password_hash,role,created_at) VALUES ('Legacy','legacy@example.com','hash','SUPERADMIN',now()) RETURNING id")
                .query(Long.class).single();
        jdbc.sql("INSERT INTO identity.user_role_assignments (user_id,role_id) SELECT :user,id FROM identity.roles WHERE name='SUPERADMIN'")
                .param("user", legacySuperadmin).update();
        Flyway.configure().dataSource(PG.getJdbcUrl(), PG.getUsername(), PG.getPassword())
                .schemas("identity").defaultSchema("identity").locations("classpath:db/migration").load().migrate();
        commands = new RbacCommandRepository(jdbc);
        reads = new RbacReadRepository(jdbc);
        initialPlatformUsers = jdbc.sql("SELECT count(*) FROM identity.app_users WHERE role='OPERATOR_SUPERADMIN'").query(Long.class).single();
        provisioning = new IdentityUserProvisioningRepository(jdbc, new BCryptPasswordEncoder(), mock(TenantSchoolClient.class));
    }

    @Test void forwardMigrationDefinesExactBoundedGrantsWithoutPromotingAccounts() {
        assertThat(reads.permissionCodesForRole("SUPERADMIN")).containsExactlyInAnyOrder(
                "workspace:access", "school:read", "operator:read", "order:read", "order:update", "order:approve",
                "order:fulfill", "order:reject", "catalog:quote", "notebook-tracker:read", "notebook-tracker:act", "operator-superadmin:create", "vendor-category:manage");
        assertThat(reads.permissionCodesForRole("OPERATOR_SUPERADMIN")).contains(
                "workflow:setup", "student:photo-import", "student:export", "catalog:manage", "role:assign", "invoice:create")
                .doesNotContain("platform:admin");
        assertThat(reads.permissionCodesForRole("OPERATIONS")).doesNotContain("student:photo-import", "student:export", "workflow:setup");
        assertThat(reads.permissionCodesForRole("ADMIN")).contains("student:import");
        assertThat(initialPlatformUsers).isZero();
        assertThat(jdbc.sql("SELECT role FROM identity.app_users WHERE id=:id").param("id", legacySuperadmin).query(String.class).single())
                .isEqualTo("SUPERADMIN");
        assertThat(reads.userAssignments(legacySuperadmin, true, 20)).singleElement()
                .satisfies(a -> assertThat(a.roleName()).isEqualTo("SUPERADMIN"));
    }

    @Test void categoryManagementMigrationGrantsBothPlatformRolesWithoutGeneralSetupForSuperadmin() {
        assertThat(reads.permissionCodesForRole("SUPERADMIN")).contains("vendor-category:manage").doesNotContain("workflow:setup");
        assertThat(reads.permissionCodesForRole("OPERATOR_SUPERADMIN")).contains("vendor-category:manage");
        assertThat(reads.permissionCodesForRole("OPERATIONS")).doesNotContain("vendor-category:manage");
        assertThat(reads.permissionCodesForRole("ADMIN")).doesNotContain("vendor-category:manage");
    }

    @Test void platformAssignmentChangesPrimaryRoleClearsTenantAndInvalidatesSessions() {
        long user = insertUser("SUPERADMIN");
        jdbc.sql("INSERT INTO identity.auth_sessions (id,access_token_hash,refresh_token_hash,created_at,expires_at,user_id,family_id,status) VALUES (:id,:id,:id,now(),now()+interval '1 day',:user,:id,'ACTIVE')")
                .param("id", UUID.randomUUID().toString()).param("user", user).update();
        commands.assignPlatformRole(user, Map.of("role", "OPERATOR_SUPERADMIN", "assignedBy", 77L));
        assertThat(jdbc.sql("SELECT role FROM identity.app_users WHERE id=:id").param("id", user).query(String.class).single())
                .isEqualTo("OPERATOR_SUPERADMIN");
        assertThat(jdbc.sql("SELECT count(*) FROM identity.auth_sessions WHERE user_id=:id").param("id", user).query(Long.class).single()).isZero();
        assertThat(jdbc.sql("SELECT credential_version FROM identity.app_users WHERE id=:id").param("id", user).query(Long.class).single()).isEqualTo(1L);
        assertThat(reads.userAssignments(user, true, 20)).singleElement().satisfies(a -> {
            assertThat(a.roleName()).isEqualTo("OPERATOR_SUPERADMIN");
            assertThat(a.schoolId()).isNull();
            assertThat(a.zoneId()).isNull();
        });
        assertThat(reads.audit(77L, user, 20)).extracting(RbacReadRepository.RbacAuditRow::eventType).contains("PRIMARY_ROLE_CHANGED");
    }

    @Test void platformRolesCannotBeGrantedAtSchoolOrZoneScope() {
        long user = insertUser("ADMIN");
        for (String role : List.of("SUPERADMIN", "OPERATOR_SUPERADMIN")) {
            assertThatThrownBy(() -> commands.assignSchoolRole(user, Map.of("role", role, "schoolId", 4L)))
                    .isInstanceOf(ResponseStatusException.class).hasMessageContaining("platform");
            assertThatThrownBy(() -> commands.assignZoneRole(user, Map.of("role", role, "zoneId", 2L)))
                    .isInstanceOf(ResponseStatusException.class).hasMessageContaining("platform");
        }
        assertThat(reads.userAssignments(user, null, 20)).isEmpty();
    }

    @Test void newPlatformRoleNamesAreAvailableForExistingWorkflowAuthors() {
        long id = insertUser("OPERATOR_SUPERADMIN");
        commands.assignPlatformRole(id, Map.of("role", "OPERATOR_SUPERADMIN", "assignedBy", 77L));
        assertThat(new OperatorDirectoryRepository(jdbc).staffNames(List.of(id)))
                .containsExactly(new OperatorDirectoryRepository.StaffName(id, "Test"));
    }

    @Test void revokingThePrimaryPlatformAssignmentCannotLeaveAnUnbackedPlatformRole() {
        long id = insertUser("OPERATOR_SUPERADMIN");
        var assignment = commands.assignPlatformRole(id, Map.of("role", "OPERATOR_SUPERADMIN", "assignedBy", 77L));
        assertThatThrownBy(() -> commands.revokeAssignment(id, ((Number) assignment.get("id")).longValue(), Map.of("revokedBy", 77L)))
                .isInstanceOf(ResponseStatusException.class).hasMessageContaining("primary platform role");
        assertThat(reads.userAssignments(id, true, 20)).hasSize(1);
    }

    @Test void newPlatformAccountIsNormalizedAuditedAndHasNoTenantBinding() {
        String email = "Platform-" + UUID.randomUUID() + "@Example.com";
        Map<String, Object> created = provisioning.provisionOperatorSuperAdmin(Map.of("fullName", "Platform Operator",
                "email", " " + email + " ", "temporaryPassword", "Str0ng!Passw0rd#2026", "assignedBy", 77L, "reason", "test account"));
        long id = ((Number) created.get("userId")).longValue();
        assertThat(created.get("email")).isEqualTo(email.toLowerCase(java.util.Locale.ROOT));
        assertThat(reads.userAssignments(id, true, 20)).singleElement().satisfies(a -> {
            assertThat(a.roleName()).isEqualTo("OPERATOR_SUPERADMIN");
            assertThat(a.schoolId()).isNull(); assertThat(a.zoneId()).isNull();
        });
        assertThat(reads.audit(77L, id, 20)).extracting(RbacReadRepository.RbacAuditRow::eventType).contains("PLATFORM_USER_PROVISIONED");
        assertThatThrownBy(() -> provisioning.provisionOperatorSuperAdmin(Map.of("fullName", "Duplicate", "email", email.toUpperCase(java.util.Locale.ROOT),
                "temporaryPassword", "Str0ng!Passw0rd#2026", "assignedBy", 77L, "reason", "test")))
                .isInstanceOf(ResponseStatusException.class).hasMessageContaining("already used");
    }

    @Test void bootstrapDryRunAndApplyAreBoundedToExactNamedAccount() throws Exception {
        long target = insertUser("SUPERADMIN");
        long actor = insertUser("SUPERADMIN");
        String email = jdbc.sql("SELECT email FROM identity.app_users WHERE id=:id").param("id", target).query(String.class).single();
        long assignment = jdbc.sql("INSERT INTO identity.user_role_assignments (user_id,role_id) SELECT :id,id FROM identity.roles WHERE name='SUPERADMIN' RETURNING id")
                .param("id", target).query(Long.class).single();
        jdbc.sql("INSERT INTO identity.auth_sessions (id,access_token_hash,refresh_token_hash,created_at,expires_at,user_id,family_id,status) VALUES (:id,:id,:id,now(),now()+interval '1 day',:user,:id,'ACTIVE')")
                .param("id", UUID.randomUUID().toString()).param("user", target).update();
        Path root = Path.of("").toAbsolutePath();
        while (!Files.isDirectory(root.resolve("scripts"))) root = root.getParent();
        PG.copyFileToContainer(MountableFile.forHostPath(root.resolve("scripts/bootstrap-operator-superadmin.sql")), "/tmp/bootstrap.sql");
        var dryRun = bootstrap(target, email, assignment, actor, false);
        assertThat(dryRun.getExitCode()).as(dryRun.getStderr()).isZero();
        assertThat(dryRun.getStdout()).contains("OPERATOR_SUPERADMIN", "dry-run", email, "fixture activation");
        assertThat(jdbc.sql("SELECT role FROM identity.app_users WHERE id=:id").param("id", target).query(String.class).single()).isEqualTo("SUPERADMIN");
        assertThat(jdbc.sql("SELECT count(*) FROM identity.auth_sessions WHERE user_id=:id").param("id", target).query(Long.class).single()).isEqualTo(1L);
        assertThat(reads.audit(actor, target, 20)).isEmpty();
        var wrongEmail = bootstrap(target, "different@example.com", assignment, actor, true);
        assertThat(wrongEmail.getExitCode()).isNotZero();
        assertThat(wrongEmail.getStderr()).contains("exact account preconditions");
        var apply = bootstrap(target, email, assignment, actor, true);
        assertThat(apply.getExitCode()).as(apply.getStderr()).isZero();
        assertThat(jdbc.sql("SELECT role FROM identity.app_users WHERE id=:id").param("id", target).query(String.class).single()).isEqualTo("OPERATOR_SUPERADMIN");
        assertThat(jdbc.sql("SELECT count(*) FROM identity.auth_sessions WHERE user_id=:id").param("id", target).query(Long.class).single()).isZero();
        assertThat(jdbc.sql("SELECT credential_version FROM identity.app_users WHERE id=:id").param("id", target).query(Long.class).single()).isEqualTo(1L);
        assertThat(reads.audit(actor, target, 20)).singleElement().satisfies(a -> {
            assertThat(a.eventType()).isEqualTo("OPERATOR_SUPERADMIN_BOOTSTRAPPED");
            assertThat(a.newValue()).contains("fixture activation");
        });
        assertThat(bootstrap(target, email, assignment, actor, true).getExitCode()).as("cannot silently replay activation").isNotZero();
    }

    private org.testcontainers.containers.Container.ExecResult bootstrap(long id, String email, long assignment, long actor, boolean apply) throws Exception {
        return PG.execInContainer("psql", "-U", PG.getUsername(), "-d", PG.getDatabaseName(), "-v", "ON_ERROR_STOP=1",
                "-v", "target_user_id=" + id, "-v", "target_email=" + email, "-v", "expected_role=SUPERADMIN",
                "-v", "expected_assignment_id=" + assignment, "-v", "expected_credential_version=0", "-v", "actor_user_id=" + actor,
                "-v", "reason=fixture activation", "-v", "apply=" + apply, "-f", "/tmp/bootstrap.sql");
    }

    private long insertUser(String role) {
        return jdbc.sql("INSERT INTO identity.app_users (full_name,email,password_hash,role,created_at) VALUES ('Test',:email,'hash',:role,now()) RETURNING id")
                .param("email", UUID.randomUUID() + "@example.com").param("role", role).query(Long.class).single();
    }
}
