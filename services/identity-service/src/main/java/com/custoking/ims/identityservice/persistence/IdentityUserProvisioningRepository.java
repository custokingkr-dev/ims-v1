package com.custoking.ims.identityservice.persistence;

import com.custoking.ims.identityservice.infrastructure.TenantSchoolClient;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

@Repository
public class IdentityUserProvisioningRepository {

    private static final int TEMPORARY_PASSWORD_MIN_LENGTH = 12;
    private static final Set<String> DISALLOWED_TEMPORARY_PASSWORDS = Set.of(
            "password",
            "password123",
            "welcome@123",
            "admin@123",
            "custoking@123");

    private final JdbcClient jdbc;
    private final PasswordEncoder passwordEncoder;
    private final TenantSchoolClient tenantSchool;

    public IdentityUserProvisioningRepository(JdbcClient jdbc, PasswordEncoder passwordEncoder, TenantSchoolClient tenantSchool) {
        this.jdbc = jdbc;
        this.passwordEncoder = passwordEncoder;
        this.tenantSchool = tenantSchool;
    }

    @Transactional
    public Map<String, Object> provisionSchoolUser(Long schoolId, String role, Map<String, Object> body) {
        String normalizedRole = normalizeSchoolRole(role);
        String fullName = requiredString(body, "fullName");
        String email = requiredString(body, "email").toLowerCase(Locale.ROOT);
        String temporaryPassword = validatedTemporaryPassword(body);
        Long assignedBy = optionalLong(body.get("assignedBy"));
        // An operator may be scoped to one catalogue item at this school; only operators can carry that scope.
        String catalogCategory = com.custoking.ims.identityservice.application.CatalogScope.normalize(
                body.get("catalogCategory") == null ? null : String.valueOf(body.get("catalogCategory")));
        if (catalogCategory != null && !"OPERATIONS".equals(normalizedRole)) {
            throw new IllegalArgumentException("catalogCategory applies to operators only");
        }
        String branchName = tenantSchool.school(schoolId).name();

        ExistingUser existing = activeUserByEmail(email);
        Long userId;
        if (existing != null) {
            if (!"OPERATIONS".equals(normalizedRole) || !"OPERATIONS".equalsIgnoreCase(existing.role())) {
                throw new ResponseStatusException(HttpStatus.CONFLICT, "email is already used by an active account");
            }
            userId = existing.id();
        } else {
            userId = createSchoolUser(fullName, email, temporaryPassword, normalizedRole, schoolId, branchName);
            // Staff logins are created by School Admins, so who created which account is recorded.
            jdbc.sql("""
                    INSERT INTO identity.rbac_audit_log
                        (event_type, actor_user_id, actor_email, target_user_id, role_name, school_id, created_at)
                    VALUES ('SCHOOL_USER_PROVISIONED', :actor, :actorEmail, :user, :role, :schoolId, now())
                    """)
                    .param("actor", assignedBy)
                    .param("actorEmail", body.get("assignedByEmail") == null ? null : String.valueOf(body.get("assignedByEmail")))
                    .param("user", userId)
                    .param("role", normalizedRole)
                    .param("schoolId", schoolId)
                    .update();
        }
        assignScopedRole(userId, normalizedRole, schoolId, null, assignedBy, catalogCategory);

        Map<String, Object> created = new java.util.LinkedHashMap<>();
        created.put("userId", userId);
        created.put("fullName", fullName);
        created.put("email", email);
        created.put("branchId", schoolId);
        created.put("branchName", branchName);
        if (catalogCategory != null) created.put("catalogCategory", catalogCategory);
        return created;
    }

    @Transactional
    public Map<String, Object> provisionZoneAdmin(Long zoneId, Map<String, Object> body) {
        String fullName = requiredString(body, "fullName");
        String email = requiredString(body, "email").toLowerCase(Locale.ROOT);
        String temporaryPassword = validatedTemporaryPassword(body);
        Long assignedBy = optionalLong(body.get("assignedBy"));
        String zoneName = tenantSchool.zone(zoneId).name();

        retireZoneAdmins(zoneId, assignedBy);
        Long userId = createZoneUser(fullName, email, temporaryPassword, zoneId, zoneName);
        assignScopedRole(userId, "ZONE_ADMIN", null, zoneId, assignedBy);
        tenantSchool.assignZoneAdmin(zoneId, userId, assignedBy);

        return Map.of(
                "userId", userId,
                "fullName", fullName,
                "email", email,
                "zoneId", zoneId,
                "zoneName", zoneName
        );
    }

    /** A new named platform account; existing accounts are never silently promoted. */
    @Transactional
    public Map<String, Object> provisionOperatorSuperAdmin(Map<String, Object> body) {
        String name = requiredString(body, "fullName");
        String email = requiredString(body, "email").toLowerCase(Locale.ROOT);
        try (var factory = jakarta.validation.Validation.buildDefaultValidatorFactory()) {
            if (name.length() > 255 || email.length() > 254 || !factory.getValidator().validate(new PlatformEmail(email)).isEmpty()) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "valid fullName and email are required");
            }
        }
        String password = validatedTemporaryPassword(body);
        if (password.getBytes(java.nio.charset.StandardCharsets.UTF_8).length > 72) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "temporaryPassword must be at most 72 bytes");
        }
        String reason = requiredString(body, "reason");
        if (reason.length() > 1000) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "reason must be at most 1000 characters");
        Long actor = optionalLong(body.get("assignedBy"));
        if (actor == null || actor <= 0) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "assignedBy is required");
        for (String field : List.of("branchId", "schoolId", "zoneId", "catalogCategory")) {
            if (body.get(field) != null) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "platform account cannot have " + field);
        }
        // Serializes case-insensitive email creation with other platform provisioning requests.
        jdbc.sql("SELECT pg_advisory_xact_lock(hashtextextended(:email, 0))").param("email", email).query().singleRow();
        if (Boolean.TRUE.equals(jdbc.sql("SELECT EXISTS (SELECT 1 FROM identity.app_users WHERE lower(email)=:email)")
                .param("email", email).query(Boolean.class).single())) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "email is already used by an active account");
        }
        Long id = createSchoolUser(name, email, password, "OPERATOR_SUPERADMIN", null, null);
        assignScopedRole(id, "OPERATOR_SUPERADMIN", null, null, actor);
        jdbc.sql("""
                INSERT INTO identity.rbac_audit_log (event_type, actor_user_id, target_user_id, role_name, new_value, created_at)
                VALUES ('PLATFORM_USER_PROVISIONED', :actor, :user, 'OPERATOR_SUPERADMIN', :reason, now())
                """).param("actor", actor).param("user", id).param("reason", reason).update();
        return Map.of("userId", id, "fullName", name, "email", email, "role", "OPERATOR_SUPERADMIN");
    }

    private record PlatformEmail(@jakarta.validation.constraints.Email @jakarta.validation.constraints.NotBlank String email) { }

    private void retireZoneAdmins(Long zoneId, Long assignedBy) {
        List<Long> userIds = jdbc.sql("""
                        SELECT id
                        FROM identity.app_users
                        WHERE zone_id = :zoneId
                          AND UPPER(role) = 'ZONE_ADMIN'
                          AND deleted_at IS NULL
                        """)
                .param("zoneId", zoneId)
                .query(Long.class)
                .list();
        if (!userIds.isEmpty()) {
            tenantSchool.retireZoneAdmins(zoneId, userIds);
        }
        retireUsers(userIds, assignedBy);
    }

    private void retireUsers(List<Long> userIds, Long assignedBy) {
        for (Long userId : userIds) {
            jdbc.sql("DELETE FROM identity.auth_sessions WHERE user_id = :userId")
                    .param("userId", userId)
                    .update();
            jdbc.sql("""
                            UPDATE identity.user_role_assignments
                            SET active = false, revoked_at = now(), revoked_by = :assignedBy
                            WHERE user_id = :userId
                              AND active = true
                            """)
                    .param("userId", userId)
                    .param("assignedBy", assignedBy)
                    .update();
            jdbc.sql("""
                            UPDATE identity.app_users
                            SET deleted_at = now(),
                                deleted_by = 'identity-service',
                                email = CONCAT('deleted+', id, '+', email)
                            WHERE id = :userId
                              AND deleted_at IS NULL
                            """)
                    .param("userId", userId)
                    .update();
        }
    }

    private Long createSchoolUser(String fullName, String email, String temporaryPassword,
                                  String role, Long schoolId, String schoolName) {
        try {
            return jdbc.sql("""
                            INSERT INTO identity.app_users (full_name, email, password_hash, role, branch_id, branch_name, created_at)
                            VALUES (:fullName, :email, :passwordHash, :role, :schoolId, :schoolName, now())
                            RETURNING id
                            """)
                    .param("fullName", fullName)
                    .param("email", email)
                    .param("passwordHash", passwordEncoder.encode(temporaryPassword))
                    .param("role", role)
                    .param("schoolId", schoolId)
                    .param("schoolName", schoolName)
                    .query(Long.class)
                    .single();
        } catch (DuplicateKeyException ex) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "email is already used by an active account", ex);
        }
    }

    private Long createZoneUser(String fullName, String email, String temporaryPassword,
                                Long zoneId, String zoneName) {
        return jdbc.sql("""
                        INSERT INTO identity.app_users (full_name, email, password_hash, role, zone_id, zone_name, created_at)
                        VALUES (:fullName, :email, :passwordHash, 'ZONE_ADMIN', :zoneId, :zoneName, now())
                        RETURNING id
                        """)
                .param("fullName", fullName)
                .param("email", email)
                .param("passwordHash", passwordEncoder.encode(temporaryPassword))
                .param("zoneId", zoneId)
                .param("zoneName", zoneName)
                .query(Long.class)
                .single();
    }

    private void assignScopedRole(Long userId, String roleName, Long schoolId, Long zoneId, Long assignedBy) {
        assignScopedRole(userId, roleName, schoolId, zoneId, assignedBy, null);
    }

    private void assignScopedRole(Long userId, String roleName, Long schoolId, Long zoneId, Long assignedBy, String catalogCategory) {
        Long roleId = jdbc.sql("SELECT id FROM identity.roles WHERE UPPER(name) = :roleName")
                .param("roleName", roleName)
                .query(Long.class)
                .optional()
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.BAD_REQUEST, "role not found"));
        if (activeAssignmentExists(userId, roleId, schoolId, zoneId, catalogCategory)) {
            return;
        }
        jdbc.sql("""
                        INSERT INTO identity.user_role_assignments
                            (user_id, role_id, school_id, zone_id, catalog_category, assigned_at, assigned_by, active, valid_from)
                        VALUES
                            (:userId, :roleId, :schoolId, :zoneId, :catalogCategory, now(), :assignedBy, true, now())
                        """)
                .param("userId", userId)
                .param("roleId", roleId)
                .param("schoolId", schoolId)
                .param("zoneId", zoneId)
                .param("catalogCategory", catalogCategory)
                .param("assignedBy", assignedBy)
                .update();
    }

    private boolean activeAssignmentExists(Long userId, Long roleId, Long schoolId, Long zoneId, String catalogCategory) {
        return Boolean.TRUE.equals(jdbc.sql("""
                        SELECT EXISTS (
                            SELECT 1
                            FROM identity.user_role_assignments
                            WHERE user_id = :userId
                              AND role_id = :roleId
                              AND active = true
                              AND revoked_at IS NULL
                              AND school_id IS NOT DISTINCT FROM :schoolId
                              AND zone_id IS NOT DISTINCT FROM :zoneId
                              AND catalog_category IS NOT DISTINCT FROM :catalogCategory
                              AND (valid_from IS NULL OR valid_from <= now())
                              AND (valid_until IS NULL OR valid_until > now())
                        )
                        """)
                .param("userId", userId)
                .param("roleId", roleId)
                .param("schoolId", schoolId)
                .param("zoneId", zoneId)
                .param("catalogCategory", catalogCategory)
                .query(Boolean.class)
                .single());
    }

    private ExistingUser activeUserByEmail(String email) {
        return jdbc.sql("""
                        SELECT id, role
                        FROM identity.app_users
                        WHERE lower(email) = :email
                          AND deleted_at IS NULL
                        ORDER BY id
                        LIMIT 1
                        """)
                .param("email", email.toLowerCase(Locale.ROOT))
                .query(ExistingUser.class)
                .optional()
                .orElse(null);
    }

    private String normalizeSchoolRole(String role) {
        String normalized = role == null ? "" : role.trim().toUpperCase(Locale.ROOT);
        // Accountant, Teacher and Viewer are staff logins (SchoolStaffAccounts); who may create
        // which role is decided by TenantScope.requireSchoolAccountCreation before this point.
        if (!normalized.equals("ADMIN") && !normalized.equals("OPERATIONS")
                && !com.custoking.ims.identityservice.security.SchoolStaffAccounts.isStaffRole(normalized)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "unsupported school role");
        }
        return normalized;
    }

    private String requiredString(Map<String, Object> body, String field) {
        Object value = body == null ? null : body.get(field);
        if (value == null || value.toString().isBlank()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, field + " is required");
        }
        return value.toString().trim();
    }

    private String validatedTemporaryPassword(Map<String, Object> body) {
        String password = requiredString(body, "temporaryPassword");
        validateTemporaryPassword(password);
        return password;
    }

    static void validateTemporaryPassword(String password) {
        String value = password == null ? "" : password.trim();
        if (value.length() < TEMPORARY_PASSWORD_MIN_LENGTH) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "temporaryPassword must be at least 12 characters");
        }
        if (DISALLOWED_TEMPORARY_PASSWORDS.contains(value.toLowerCase(Locale.ROOT))) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "temporaryPassword is too common");
        }
        boolean upper = false;
        boolean lower = false;
        boolean digit = false;
        boolean symbol = false;
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            upper |= Character.isUpperCase(c);
            lower |= Character.isLowerCase(c);
            digit |= Character.isDigit(c);
            symbol |= !Character.isLetterOrDigit(c);
        }
        if (!(upper && lower && digit && symbol)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "temporaryPassword must include uppercase, lowercase, number, and symbol");
        }
    }

    private Long optionalLong(Object value) {
        if (value == null || value.toString().isBlank()) {
            return null;
        }
        if (value instanceof Number number) {
            return number.longValue();
        }
        return Long.parseLong(value.toString());
    }

    private record ExistingUser(Long id, String role) {}
}
