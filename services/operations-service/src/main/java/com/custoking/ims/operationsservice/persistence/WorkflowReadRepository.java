package com.custoking.ims.operationsservice.persistence;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;
import com.custoking.ims.operationsservice.security.TenantContext;
import com.custoking.ims.operationsservice.security.TenantScope;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.time.OffsetDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

@Repository
public class WorkflowReadRepository {

    /** Entity type of the notebook order trackers created before the item order workflows (design D6). */
    public static final String NOTEBOOK_TRACKER_ENTITY = "NOTEBOOK_ORDER";
    /** Entity type of every order workflow the engine creates now; see {@code OrderWorkflowRepository}. */
    public static final String ITEM_ORDER_ENTITY = "ITEM_ORDER";

    private final JdbcClient jdbc;
    private final String definitionsTable;
    private final String stepsTable;
    private final String instancesTable;
    private final String actionsTable;

    public WorkflowReadRepository(
            JdbcClient jdbc,
            @Value("${workflow.db.schema:workflow}") String schema) {
        this.jdbc = jdbc;
        this.definitionsTable = qualifiedTable(schema, "workflow_definitions");
        this.stepsTable = qualifiedTable(schema, "workflow_steps");
        this.instancesTable = qualifiedTable(schema, "workflow_instances");
        this.actionsTable = qualifiedTable(schema, "workflow_actions");
    }

    public List<WorkflowDefinitionRow> definitions(boolean activeOnly) {
        StringBuilder sql = new StringBuilder("""
                SELECT id, name, description, active, created_at
                FROM %s
                WHERE left(id,4)<>'CFG_'
                """.formatted(definitionsTable));
        if (activeOnly) sql.append(" AND active = true");
        sql.append(" ORDER BY name");
        return jdbc.sql(sql.toString()).query(WorkflowDefinitionRow.class).list();
    }

    public List<WorkflowStepRow> steps(String definitionId) {
        return jdbc.sql("""
                SELECT id, definition_id, step_order, step_name, required_permission,
                       required_role, auto_approve
                FROM %s
                WHERE definition_id = :definitionId AND left(definition_id,4)<>'CFG_'
                ORDER BY step_order
                """.formatted(stepsTable)).param("definitionId", definitionId)
                .query(WorkflowStepRow.class)
                .list();
    }

    /**
     * The generic reads never find an order workflow, old notebook tracker or new item order alike, for any caller: its
     * progress, people and notes belong to the order workflow API, which admits only superadmin and the order's operators
     * (spec v4 acceptance criterion 1, design D6 and D42). School admins hold {@code workflow:read} for their school's
     * ordinary workflows, so excluding order workflows here is what keeps them out.
     */
    private static final String ORDER_WORKFLOW_TYPES = "('" + NOTEBOOK_TRACKER_ENTITY + "', '" + ITEM_ORDER_ENTITY + "')";
    private static final String NOT_A_TRACKER = " AND UPPER(entity_type) NOT IN " + ORDER_WORKFLOW_TYPES;

    public List<WorkflowInstanceRow> instances(Long schoolId, String status, String entityType, int limit) {
        StringBuilder sql = new StringBuilder(instanceSelect()).append(" WHERE 1=1").append(NOT_A_TRACKER);
        if (schoolId != null) sql.append(" AND school_id = :schoolId");
        if (status != null && !status.isBlank()) sql.append(" AND status = :status");
        if (entityType != null && !entityType.isBlank()) sql.append(" AND entity_type = :entityType");
        sql.append(" ORDER BY initiated_at DESC LIMIT :limit");

        var spec = jdbc.sql(sql.toString()).param("limit", Math.max(1, Math.min(limit, 500)));
        if (schoolId != null) spec = spec.param("schoolId", schoolId);
        if (status != null && !status.isBlank()) spec = spec.param("status", status);
        if (entityType != null && !entityType.isBlank()) spec = spec.param("entityType", entityType);
        return spec.query(WorkflowInstanceRow.class).list();
    }

    public List<WorkflowInstanceRow> pending(Long schoolId, int limit) {
        return instances(schoolId, "PENDING", null, limit);
    }

    /** Empty for an order workflow, as for an id that does not exist. */
    public Optional<WorkflowInstanceRow> instance(Long id) {
        return jdbc.sql(instanceSelect() + " WHERE id = :id" + NOT_A_TRACKER)
                .param("id", id)
                .query(WorkflowInstanceRow.class)
                .optional();
    }

    /** Empty for an order workflow, as for an id that does not exist. */
    public List<WorkflowActionRow> actions(Long instanceId) {
        return jdbc.sql("""
                SELECT id, instance_id, step_order, action, actor_id, actor_email, notes, acted_at
                FROM %s
                WHERE instance_id = :instanceId
                  AND NOT EXISTS (SELECT 1 FROM %s i WHERE i.id = :instanceId AND UPPER(i.entity_type) IN %s)
                ORDER BY acted_at ASC, id ASC
                """.formatted(actionsTable, instancesTable, ORDER_WORKFLOW_TYPES)).param("instanceId", instanceId)
                .query(WorkflowActionRow.class)
                .list();
    }

    @Transactional
    public Map<String, Object> createOrGetInstance(Map<String, Object> request) {
        requireActor();
        String entityType = requireText(request.get("entityType"), "entityType is required");
        rejectTrackerEntity(entityType);
        requireCreationAuthority(entityType);
        String entityId = requireText(request.get("entityId"), "entityId is required");
        Long schoolId = TenantScope.resolveSchoolId(longValue(request.get("schoolId"), null));
        if (schoolId == null || schoolId <= 0) throw new IllegalArgumentException("A positive schoolId is required for workflows");
        String entityLock = schoolId + ":" + entityType.length() + ":" + entityType + ":" + entityId;
        jdbc.sql("SELECT pg_advisory_xact_lock(hashtextextended(:key, 0))").param("key", entityLock).query((rs,n) -> 0).single();
        Optional<Map<String, Object>> existing = instanceMapByEntity(entityType, entityId, schoolId);
        if (existing.isPresent()) { requireTenant(existing.get()); return existing.get(); }

        String definitionId = requireText(request.get("definitionId"), "definitionId is required");
        long activeDefinition = jdbc.sql("SELECT COUNT(*) FROM " + definitionsTable + " WHERE id = :id AND active = true AND left(id,4)<>'CFG_'")
                .param("id", definitionId)
                .query(Long.class)
                .single();
        if (activeDefinition == 0) {
            throw new IllegalArgumentException("Workflow definition not found: " + definitionId);
        }
        Long id = jdbc.sql("""
                INSERT INTO %s(definition_id, entity_type, entity_id, school_id,
                                               current_step, status, initiated_by)
                VALUES (:definitionId, :entityType, :entityId, :schoolId, 0, 'PENDING', :initiatedBy)
                RETURNING id
                """.formatted(instancesTable))
                .param("definitionId", definitionId)
                .param("entityType", entityType)
                .param("entityId", entityId)
                .param("schoolId", schoolId)
                .param("initiatedBy", TenantContext.get().userId())
                .query(Long.class)
                .single();
        return instanceMap(id);
    }

    @Transactional
    public Map<String, Object> submit(Long instanceId, Map<String, Object> request) {
        Map<String, Object> instance = lockedInstance(instanceId);
        if (!"PENDING".equals(instance.get("status"))) {
            throw new IllegalArgumentException("Workflow is not in PENDING state");
        }
        requireInitiatorOrSuperAdmin(instance);
        int firstStep = jdbc.sql("SELECT MIN(step_order) FROM " + stepsTable + " WHERE definition_id = :definitionId")
                .param("definitionId", instance.get("definitionId")).query(Integer.class).optional().orElse(0);
        if (firstStep <= 0) throw new IllegalArgumentException("Workflow has no approval steps");
        recordAction(instanceId, 0, "SUBMIT", request, longValue(instance.get("schoolId"), null));
        jdbc.sql("UPDATE " + instancesTable + " SET current_step = :firstStep, status = 'IN_PROGRESS', version = version + 1 WHERE id = :id")
                .param("firstStep", firstStep)
                .param("id", instanceId)
                .update();
        return instanceMap(instanceId);
    }

    @Transactional
    public Map<String, Object> approve(Long instanceId, Map<String, Object> request) {
        Map<String, Object> instance = lockedInstance(instanceId);
        requireExpectedVersion(instance, request);
        if (!"IN_PROGRESS".equals(instance.get("status"))) {
            throw new IllegalArgumentException("Workflow is not IN_PROGRESS");
        }
        int currentStep = intValue(instance.get("currentStep"), 0);
        requireStepAuthority(instance);
        recordAction(instanceId, currentStep, "APPROVE", request, longValue(instance.get("schoolId"), null));
        int maxStep = jdbc.sql("SELECT COALESCE(MAX(step_order), 0) FROM " + stepsTable + " WHERE definition_id = :definitionId")
                .param("definitionId", instance.get("definitionId"))
                .query(Integer.class)
                .single();
        if (currentStep >= maxStep) {
            jdbc.sql("UPDATE " + instancesTable + " SET status = 'APPROVED', completed_at = :completedAt, version = version + 1 WHERE id = :id")
                    .param("id", instanceId)
                    .param("completedAt", OffsetDateTime.now())
                    .update();
        } else {
            int nextStep = jdbc.sql("SELECT MIN(step_order) FROM " + stepsTable + " WHERE definition_id = :definitionId AND step_order > :step")
                    .param("definitionId", instance.get("definitionId")).param("step", currentStep).query(Integer.class).single();
            jdbc.sql("UPDATE " + instancesTable + " SET current_step = :currentStep, version = version + 1 WHERE id = :id")
                    .param("id", instanceId)
                    .param("currentStep", nextStep)
                    .update();
        }
        return instanceMap(instanceId);
    }

    @Transactional
    public Map<String, Object> reject(Long instanceId, Map<String, Object> request) {
        Map<String, Object> instance = lockedInstance(instanceId);
        requireExpectedVersion(instance, request);
        if (!"IN_PROGRESS".equals(instance.get("status"))) {
            throw new IllegalArgumentException("Workflow is not IN_PROGRESS");
        }
        requireStepAuthority(instance);
        recordAction(instanceId, intValue(instance.get("currentStep"), 0), "REJECT", request, longValue(instance.get("schoolId"), null));
        return finish(instanceId, "REJECTED");
    }

    @Transactional
    public Map<String, Object> cancel(Long instanceId, Map<String, Object> request) {
        Map<String, Object> instance = lockedInstance(instanceId);
        if (!List.of("PENDING", "IN_PROGRESS").contains(instance.get("status")))
            throw new IllegalArgumentException("Only pending or in-progress workflows can be cancelled");
        requireInitiatorOrSuperAdmin(instance);
        recordAction(instanceId, intValue(instance.get("currentStep"), 0), "CANCEL", request, longValue(instance.get("schoolId"), null));
        return finish(instanceId, "CANCELLED");
    }

    @Transactional
    public Map<String, Object> complete(Long instanceId, Map<String, Object> request) {
        Map<String, Object> instance = lockedInstance(instanceId);
        if (!"APPROVED".equals(instance.get("status"))) throw new IllegalArgumentException("Only approved workflows can be completed");
        requireEntityPermission(String.valueOf(instance.get("entityType")), true);
        recordAction(instanceId, intValue(instance.get("currentStep"), 0), "COMPLETE", request, longValue(instance.get("schoolId"), null));
        return finish(instanceId, "COMPLETED");
    }

    private String instanceSelect() {
        return """
                SELECT id, definition_id, entity_type, entity_id, school_id, current_step,
                       status, initiated_by, initiated_at, completed_at, version
                FROM %s
                """.formatted(instancesTable);
    }

    private Optional<Map<String, Object>> instanceMapByEntity(String entityType, String entityId, Long schoolId) {
        return jdbc.sql(instanceSelect() + " WHERE entity_type = :entityType AND entity_id = :entityId AND school_id = :schoolId ORDER BY id LIMIT 1")
                .param("entityType", entityType)
                .param("entityId", entityId)
                .param("schoolId", schoolId)
                .query((rs, rowNum) -> instanceRowMap(rs))
                .optional();
    }

    private Map<String, Object> instanceMap(Long id) {
        return jdbc.sql(instanceSelect() + " WHERE id = :id")
                .param("id", id)
                .query((rs, rowNum) -> instanceRowMap(rs))
                .optional()
                .orElseThrow(() -> new IllegalArgumentException("Workflow instance not found"));
    }

    private Map<String, Object> instanceRowMap(java.sql.ResultSet rs) throws java.sql.SQLException {
        return row(
                "id", rs.getLong("id"),
                "definitionId", rs.getString("definition_id"),
                "entityType", rs.getString("entity_type"),
                "entityId", rs.getString("entity_id"),
                "schoolId", rs.getObject("school_id") == null ? null : rs.getLong("school_id"),
                "currentStep", rs.getInt("current_step"),
                "status", rs.getString("status"),
                "initiatedBy", rs.getObject("initiated_by") == null ? null : rs.getLong("initiated_by"),
                "initiatedAt", rs.getObject("initiated_at", OffsetDateTime.class),
                "completedAt", rs.getObject("completed_at", OffsetDateTime.class),
                "version", rs.getLong("version"));
    }

    private void recordAction(Long instanceId, int stepOrder, String action, Map<String, Object> request, Long schoolId) {
        jdbc.sql("""
                INSERT INTO %s(instance_id, step_order, action, actor_id, actor_email, notes, school_id, request_correlation_id, authority)
                VALUES (:instanceId, :stepOrder, :action, :actorId, :actorEmail, :notes, :schoolId, :requestId, 'SERVER')
                """.formatted(actionsTable))
                .param("instanceId", instanceId)
                .param("stepOrder", stepOrder)
                .param("action", action)
                .param("actorId", TenantContext.get().userId())
                .param("actorEmail", TenantContext.get().email())
                .param("notes", textOrNull(request.get("notes")))
                .param("schoolId", schoolId)
                .param("requestId", correlationId())
                .update();
    }

    private Map<String, Object> finish(Long instanceId, String status) {
        jdbc.sql("UPDATE " + instancesTable + " SET status = :status, completed_at = :completedAt, version = version + 1 WHERE id = :id")
                .param("id", instanceId)
                .param("status", status)
                .param("completedAt", OffsetDateTime.now())
                .update();
        return instanceMap(instanceId);
    }

    private void requireActor() {
        if (TenantContext.get().userId() == null) deny("Authenticated workflow actor required");
        TenantScope.requirePermission("workflow:act");
    }

    private void requireExpectedVersion(Map<String, Object> instance, Map<String, Object> request) {
        Long expected = longValue(request.get("expectedVersion"), null);
        if (expected == null || expected < 0) throw new IllegalArgumentException("expectedVersion is required for workflow decisions");
        if (!expected.equals(instance.get("version")))
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Workflow changed; reload before deciding");
    }

    /**
     * The instance a generic decision acts on, locked. An order workflow is not found here, exactly like an id that
     * does not exist: the same 404 and message, for every caller including superadmin, so the generic mutations neither
     * touch a tracker nor reveal that one exists (the generic reads hide trackers the same way).
     */
    private Map<String, Object> lockedInstance(Long id) {
        requireActor();
        Map<String, Object> instance = jdbc.sql(instanceSelect() + " WHERE id = :id" + NOT_A_TRACKER + " FOR UPDATE")
                .param("id", id).query((rs, rowNum) -> instanceRowMap(rs)).optional()
                .orElseThrow(WorkflowReadRepository::instanceNotFound);
        requireTenant(instance);
        rejectTrackerEntity(String.valueOf(instance.get("entityType")));
        return instance;
    }

    private static ResponseStatusException instanceNotFound() {
        return new ResponseStatusException(HttpStatus.NOT_FOUND, "Workflow instance not found");
    }

    /**
     * Order workflows move only through the order workflow API, which enforces step order, roles and gates. The generic
     * create/submit/approve/reject/cancel/complete endpoints never touch them, even for superadmin, and answer as if there
     * were none: 404.
     */
    private void rejectTrackerEntity(String entityType) {
        if (NOTEBOOK_TRACKER_ENTITY.equalsIgnoreCase(entityType) || ITEM_ORDER_ENTITY.equalsIgnoreCase(entityType)) throw instanceNotFound();
    }

    private void requireTenant(Map<String, Object> instance) {
        TenantScope.resolveSchoolId(longValue(instance.get("schoolId"), null));
    }

    private void requireInitiatorOrSuperAdmin(Map<String, Object> instance) {
        if (!TenantContext.get().isOperatorSuperAdmin() && !TenantContext.get().userId().equals(instance.get("initiatedBy")))
            deny("Only the initiator or SUPERADMIN can submit or cancel this workflow");
    }

    private void requireStepAuthority(Map<String, Object> instance) {
        TenantContext actor = TenantContext.get();
        // Separation of duties is unconditional, including privileged administrators.
        if (actor.userId().equals(instance.get("initiatedBy"))) deny("Initiators cannot decide their own workflow");
        WorkflowStepRow step = steps(String.valueOf(instance.get("definitionId"))).stream()
                .filter(s -> s.stepOrder().equals(intValue(instance.get("currentStep"), 0))).findFirst()
                .orElseThrow(() -> new IllegalArgumentException("Active workflow step not found"));
        if (step.requiredPermission() != null && !step.requiredPermission().isBlank())
            TenantScope.requirePermission(step.requiredPermission());
        if (step.requiredRole() != null && !step.requiredRole().isBlank() && !actor.isOperatorSuperAdmin()
                && !step.requiredRole().equalsIgnoreCase(actor.role())) deny("Active step role required");
        requireEntityPermission(String.valueOf(instance.get("entityType")),
                step.requiredPermission() != null && step.requiredPermission().endsWith(":fulfill"));
    }

    private void requireCreationAuthority(String entityType) {
        switch (entityType.toUpperCase(java.util.Locale.ROOT)) {
            case "ORDER", "SUPPLY_ORDER", "SUPPLYORDER" -> TenantScope.requirePermission("order:create");
            case "FIREFIGHTING", "FIREFIGHTING_REQUEST", "FIREFIGHTINGREQUEST" -> TenantScope.requirePermission("firefighting:create");
            default -> TenantScope.requireOperatorSuperAdmin();
        }
    }

    private void requireEntityPermission(String entityType, boolean completion) {
        String permission = switch (entityType.toUpperCase(java.util.Locale.ROOT)) {
            case "ORDER", "SUPPLY_ORDER", "SUPPLYORDER" -> completion ? "order:fulfill" : "order:approve";
            case "FIREFIGHTING", "FIREFIGHTING_REQUEST", "FIREFIGHTINGREQUEST" -> completion ? "firefighting:fulfill" : "firefighting:approve";
            default -> null;
        };
        if (permission == null) { TenantScope.requireOperatorSuperAdmin(); return; }
        TenantScope.requirePermission(permission);
    }

    private void deny(String message) { throw new ResponseStatusException(HttpStatus.FORBIDDEN, message); }

    private String correlationId() {
        String value = org.slf4j.MDC.get("requestId");
        return value != null && value.matches("[A-Za-z0-9._:-]{1,128}") ? value : java.util.UUID.randomUUID().toString();
    }

    private String requireText(Object value, String message) {
        String text = textOrNull(value);
        if (text == null || text.isBlank()) throw new IllegalArgumentException(message);
        return text;
    }

    private String qualifiedTable(String schema, String table) {
        String normalizedSchema = identifier(schema == null || schema.isBlank() ? "public" : schema);
        return normalizedSchema + "." + identifier(table);
    }

    private String identifier(String identifier) {
        if (!identifier.matches("[A-Za-z_][A-Za-z0-9_]*")) {
            throw new IllegalArgumentException("Invalid database identifier: " + identifier);
        }
        return identifier;
    }

    private String textOrNull(Object value) {
        return value == null ? null : String.valueOf(value);
    }

    private Long longValue(Object value, Long fallback) {
        if (value == null) return fallback;
        if (value instanceof Number number) return number.longValue();
        try {
            return Long.parseLong(String.valueOf(value).replace(",", "").trim());
        } catch (NumberFormatException ex) {
            return fallback;
        }
    }

    private int intValue(Object value, int fallback) {
        if (value == null) return fallback;
        if (value instanceof Number number) return number.intValue();
        try {
            return Integer.parseInt(String.valueOf(value).replace(",", "").trim());
        } catch (NumberFormatException ex) {
            return fallback;
        }
    }

    private Map<String, Object> row(Object... kv) {
        if (kv.length % 2 != 0) throw new IllegalArgumentException("row requires key/value pairs");
        LinkedHashMap<String, Object> map = new LinkedHashMap<>();
        for (int i = 0; i < kv.length; i += 2) map.put(String.valueOf(kv[i]), kv[i + 1]);
        return map;
    }

    public record WorkflowDefinitionRow(
            String id,
            String name,
            String description,
            Boolean active,
            OffsetDateTime createdAt) {
    }

    public record WorkflowStepRow(
            Long id,
            String definitionId,
            Integer stepOrder,
            String stepName,
            String requiredPermission,
            String requiredRole,
            Boolean autoApprove) {
    }

    public record WorkflowInstanceRow(
            Long id,
            String definitionId,
            String entityType,
            String entityId,
            Long schoolId,
            Integer currentStep,
            String status,
            Long initiatedBy,
            OffsetDateTime initiatedAt,
            OffsetDateTime completedAt,
            Long version) {
    }

    public record WorkflowActionRow(
            Long id,
            Long instanceId,
            Integer stepOrder,
            String action,
            Long actorId,
            String actorEmail,
            String notes,
            OffsetDateTime actedAt) {
    }
}
