package com.custoking.ims.identityservice.api;

import com.custoking.ims.identityservice.api.dto.AssignPlatformRoleRequest;
import com.custoking.ims.identityservice.api.dto.AssignSchoolRoleRequest;
import com.custoking.ims.identityservice.api.dto.AssignZoneRoleRequest;
import com.custoking.ims.identityservice.api.dto.CreateRoleRequest;
import com.custoking.ims.identityservice.api.dto.UpdateRoleRequest;
import com.custoking.ims.identityservice.infrastructure.TenantSchoolClient;
import com.custoking.ims.identityservice.persistence.RbacReadRepository;
import com.custoking.ims.identityservice.persistence.RbacCommandRepository;
import com.custoking.ims.identityservice.security.TenantContext;
import com.custoking.ims.identityservice.security.TenantScope;
import jakarta.validation.Valid;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.util.StringUtils;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/v1/rbac")
public class RbacReadController {

    private static final String ROLE_READ = "role:read";
    private static final String ROLE_CREATE = "role:create";
    private static final String ROLE_UPDATE = "role:update";
    private static final String ROLE_ASSIGN = "role:assign";
    private static final String ROLE_REVOKE = "role:revoke";
    private static final String PERMISSION_READ = "permission:read";
    private static final String AUDIT_READ = "audit:read";

    private final RbacReadRepository rbac;
    private final RbacCommandRepository commands;
    private final TenantSchoolClient schoolClient;
    private final String serviceToken;

    public RbacReadController(
            RbacReadRepository rbac,
            RbacCommandRepository commands,
            TenantSchoolClient schoolClient,
            @Value("${identity.introspection-token:}") String serviceToken) {
        this.rbac = rbac;
        this.commands = commands;
        this.schoolClient = schoolClient;
        this.serviceToken = serviceToken == null ? "" : serviceToken.trim();
    }

    @GetMapping("/roles")
    public Object roles(@RequestHeader(value = "X-Identity-Service-Token", required = false) String token) {
        requireToken(token, "identity:read");
        TenantScope.requirePermissionIfAuthenticated(ROLE_READ);
        return rbac.roles();
    }

    @GetMapping("/permissions")
    public Object permissions(@RequestHeader(value = "X-Identity-Service-Token", required = false) String token) {
        requireToken(token, "identity:read");
        TenantScope.requirePermissionIfAuthenticated(PERMISSION_READ);
        return rbac.permissions();
    }

    @GetMapping("/role-permissions")
    public Object rolePermissions(
            @RequestHeader(value = "X-Identity-Service-Token", required = false) String token,
            @RequestParam(required = false) Long roleId) {
        requireToken(token, "identity:read");
        TenantScope.requireAnyPermissionIfAuthenticated(ROLE_READ, PERMISSION_READ);
        return rbac.rolePermissions(roleId);
    }

    @GetMapping("/user-role-assignments")
    public Object userAssignments(
            @RequestHeader(value = "X-Identity-Service-Token", required = false) String token,
            @RequestParam(required = false) Long userId,
            @RequestParam(required = false) Boolean active,
            @RequestParam(defaultValue = "100") int limit) {
        requireToken(token, "identity:read");
        TenantScope.requirePermissionIfAuthenticated(ROLE_READ);
        TenantScope.requireOperatorSuperAdmin();
        return rbac.userAssignments(userId, active, limit);
    }

    @GetMapping("/users/{userId}/roles")
    public Object userRoles(
            @RequestHeader(value = "X-Identity-Service-Token", required = false) String token,
            @PathVariable Long userId,
            @RequestParam(required = false) Boolean active,
            @RequestParam(defaultValue = "100") int limit) {
        requireToken(token, "identity:read");
        TenantScope.requirePermissionIfAuthenticated(ROLE_READ);
        // Same unscoped cross-school assignments as GET /user-role-assignments (both call
        // rbac.userAssignments); gate identically so enumerating userIds can't reconstruct
        // another school's role assignments. Per-user permissions read below IS school-scoped.
        TenantScope.requireOperatorSuperAdmin();
        return rbac.userAssignments(userId, active, limit);
    }

    @GetMapping("/users/{userId}/permissions")
    public Object userPermissions(
            @RequestHeader(value = "X-Identity-Service-Token", required = false) String token,
            @PathVariable Long userId,
            @RequestParam(required = false) Long schoolId,
            @RequestParam(required = false) Long zoneId) {
        requireToken(token, "identity:read");
        TenantScope.requireAnyPermissionIfAuthenticated(PERMISSION_READ, ROLE_READ);
        schoolId = TenantScope.resolveSchoolId(schoolId);
        zoneId = resolveZoneId(zoneId);
        // The query keeps the caller's school and platform-wide assignments, which on its own let a
        // school user confirm any account id and read a platform account's permissions. Outside the
        // platform roles, only users of the caller's own school are visible.
        TenantContext ctx = TenantContext.get();
        if (!ctx.isOperatorSuperAdmin() && !ctx.isSuperAdmin() && !rbac.userBelongsToSchool(userId, schoolId)) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "user not found");
        }
        return rbac.effectivePermissions(userId, schoolId, zoneId);
    }

    @GetMapping("/audit")
    public Object audit(
            @RequestHeader(value = "X-Identity-Service-Token", required = false) String token,
            @RequestParam(required = false) Long actorUserId,
            @RequestParam(required = false) Long targetUserId,
            @RequestParam(defaultValue = "100") int limit) {
        requireToken(token, "identity:read");
        TenantScope.requirePermissionIfAuthenticated(AUDIT_READ);
        TenantScope.requireOperatorSuperAdmin();
        return rbac.audit(actorUserId, targetUserId, limit);
    }

    @PostMapping("/roles")
    @ResponseStatus(HttpStatus.CREATED)
    public Object createRole(
            @RequestHeader(value = "X-Identity-Service-Token", required = false) String token,
            @Valid @RequestBody CreateRoleRequest req) {
        requireToken(token, "identity:write");
        TenantScope.requirePermissionIfAuthenticated(ROLE_CREATE);
        TenantScope.requireOperatorSuperAdmin();
        Map<String, Object> body = new HashMap<>();
        body.put("name", req.name());
        body.put("description", req.description());
        body.put("permissions", req.permissions());
        body.put("actorId", TenantContext.get().userId());
        return commands.createRole(body);
    }

    @org.springframework.web.bind.annotation.PutMapping("/roles/{roleId}")
    public Object updateRole(
            @RequestHeader(value = "X-Identity-Service-Token", required = false) String token,
            @PathVariable Long roleId,
            @Valid @RequestBody UpdateRoleRequest req) {
        requireToken(token, "identity:write");
        TenantScope.requirePermissionIfAuthenticated(ROLE_UPDATE);
        TenantScope.requireOperatorSuperAdmin();
        Map<String, Object> body = new HashMap<>();
        if (req.description() != null) body.put("description", req.description());
        if (req.permissions() != null) body.put("permissions", req.permissions());
        body.put("actorId", TenantContext.get().userId());
        return commands.updateRole(roleId, body);
    }

    @PostMapping("/users/{userId}/roles/platform")
    public Object assignPlatformRole(
            @RequestHeader(value = "X-Identity-Service-Token", required = false) String token,
            @PathVariable Long userId,
            @Valid @RequestBody AssignPlatformRoleRequest req) {
        requireToken(token, "identity:write");
        TenantScope.requirePermissionIfAuthenticated(ROLE_ASSIGN);
        TenantScope.requireOperatorSuperAdmin();
        Map<String, Object> body = new HashMap<>();
        body.put("role", req.role());
        body.put("assignedBy", TenantContext.get().userId());
        return commands.assignPlatformRole(userId, body);
    }

    @PostMapping("/users/{userId}/roles/school")
    public Object assignSchoolRole(
            @RequestHeader(value = "X-Identity-Service-Token", required = false) String token,
            @PathVariable Long userId,
            @Valid @RequestBody AssignSchoolRoleRequest req) {
        requireToken(token, "identity:write");
        TenantScope.requirePermissionIfAuthenticated(ROLE_ASSIGN);
        TenantScope.requireOperatorSuperAdmin();
        Map<String, Object> body = new HashMap<>();
        body.put("role", req.role());
        body.put("schoolId", req.schoolId());
        body.put("assignedBy", TenantContext.get().userId());
        return commands.assignSchoolRole(userId, body);
    }

    @PostMapping("/users/{userId}/roles/zone")
    public Object assignZoneRole(
            @RequestHeader(value = "X-Identity-Service-Token", required = false) String token,
            @PathVariable Long userId,
            @Valid @RequestBody AssignZoneRoleRequest req) {
        requireToken(token, "identity:write");
        TenantScope.requirePermissionIfAuthenticated(ROLE_ASSIGN);
        TenantScope.requireOperatorSuperAdmin();
        Map<String, Object> body = new HashMap<>();
        body.put("role", req.role());
        body.put("zoneId", req.zoneId());
        body.put("assignedBy", TenantContext.get().userId());
        return commands.assignZoneRole(userId, body);
    }

    @DeleteMapping("/users/{userId}/roles/{assignmentId}")
    public void revokeAssignment(
            @RequestHeader(value = "X-Identity-Service-Token", required = false) String token,
            @PathVariable Long userId,
            @PathVariable Long assignmentId,
            @RequestBody(required = false) Map<String, Object> body) {
        requireToken(token, "identity:write");
        TenantScope.requirePermissionIfAuthenticated(ROLE_REVOKE);
        TenantScope.requireOperatorSuperAdmin();
        Map<String, Object> stamped = body == null ? new HashMap<>() : new HashMap<>(body);
        stamped.put("revokedBy", TenantContext.get().userId());
        commands.revokeAssignment(userId, assignmentId, stamped);
    }

    @PostMapping("/users/{userId}/operator-schools")
    public Object syncOperatorSchools(
            @RequestHeader(value = "X-Identity-Service-Token", required = false) String token,
            @PathVariable Long userId,
            @RequestBody(required = false) Map<String, Object> body) {
        requireToken(token, "identity:write");
        TenantScope.requirePermissionIfAuthenticated(ROLE_ASSIGN);
        TenantScope.requireOperatorSuperAdmin();
        return commands.syncOperatorSchools(userId, extractSchoolIds(body), TenantContext.get().userId());
    }

    @GetMapping("/users/{userId}/operator-schools")
    public Object operatorSchools(
            @RequestHeader(value = "X-Identity-Service-Token", required = false) String token,
            @PathVariable Long userId) {
        requireToken(token, "identity:read");
        TenantScope.requirePermissionIfAuthenticated(ROLE_READ);
        TenantScope.requireOperatorSuperAdmin();
        List<Long> schoolIds = rbac.operatorSchoolIds(userId);
        List<Map<String, Object>> result = new ArrayList<>();
        for (Long schoolId : schoolIds) {
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("schoolId", schoolId);
            try {
                row.put("schoolName", schoolClient.school(schoolId).name());
            } catch (RuntimeException ex) {
                // Best-effort name resolution: the tenant-school service may be unreachable/
                // unconfigured or the school may since have been removed. The FE can hydrate
                // the display name itself from schoolId alone in that case.
            }
            result.add(row);
        }
        return result;
    }

    @SuppressWarnings("unchecked")
    private List<Long> extractSchoolIds(Map<String, Object> body) {
        Object value = body == null ? null : body.get("schoolIds");
        if (value == null) return List.of();
        if (value instanceof List<?> list) {
            List<Long> ids = new ArrayList<>();
            for (Object item : list) {
                if (item instanceof Number number) {
                    ids.add(number.longValue());
                } else if (item != null) {
                    ids.add(Long.parseLong(item.toString()));
                }
            }
            return ids;
        }
        throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "schoolIds must be a list");
    }

    private Long resolveZoneId(Long requested) {
        TenantContext ctx = TenantContext.get();
        if (ctx.isOperatorSuperAdmin()) return requested;
        if (requested == null) return null;
        if (requested.equals(ctx.zoneId())) return requested;
        throw new ResponseStatusException(HttpStatus.FORBIDDEN, "cross-zone access denied");
    }

    private void requireToken(String token, String requiredScope) {
        if (!StringUtils.hasText(requiredScope)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "missing internal route scope" );
        }
        if (!StringUtils.hasText(serviceToken) || !serviceToken.equals(token)) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "invalid identity service token");
        }
    }
}

