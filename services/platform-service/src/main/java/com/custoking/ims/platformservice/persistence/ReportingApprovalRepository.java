package com.custoking.ims.platformservice.persistence;

import com.custoking.ims.platformservice.application.OrderNumberPresentation;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import org.springframework.web.server.ResponseStatusException;

import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

@Repository
public class ReportingApprovalRepository {

    private final JdbcClient jdbc;

    public ReportingApprovalRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public List<Map<String, Object>> approvals(int limit) {
        int boundedLimit = Math.max(1, Math.min(limit, 500));
        List<Map<String, Object>> items = new ArrayList<>();
        items.addAll(catalogApprovals(boundedLimit));
        items.addAll(firefightingApprovals(boundedLimit));
        items.sort((left, right) -> {
            OffsetDateTime leftAt = (OffsetDateTime) left.get("createdAt");
            OffsetDateTime rightAt = (OffsetDateTime) right.get("createdAt");
            if (leftAt == null && rightAt == null) return 0;
            if (leftAt == null) return 1;
            if (rightAt == null) return -1;
            return rightAt.compareTo(leftAt);
        });
        return items.stream().limit(boundedLimit).toList();
    }

    /** The bounded Superadmin queue never reads procurement facts. */
    public List<Map<String, Object>> catalogOnlyApprovals(int limit) {
        return catalogApprovals(Math.max(1, Math.min(limit, 500)));
    }

    public Map<String, Object> decide(String id, String action, Map<String, Object> request) {
        String normalizedAction = normalize(action);
        if (!List.of("APPROVE", "REJECT").contains(normalizedAction)) {
            throw new IllegalArgumentException("Unsupported approval action: " + action);
        }
        if (id == null || !id.contains(":")) {
            throw new IllegalArgumentException("Approval id must include source prefix");
        }
        int separator = id.indexOf(':');
        String source = normalize(id.substring(0, separator));
        String sourceId = id.substring(separator + 1);
        if (sourceId.isBlank()) {
            throw new IllegalArgumentException("Approval source id is required");
        }
        return switch (source) {
            case "CATALOG" -> catalogCommand(normalizedAction, decisionNote(request));
            case "FIREFIGHTING" -> firefightingCommand(sourceId, normalizedAction, request);
            default -> throw new IllegalArgumentException("Unsupported approval source: " + source);
        };
    }

    private List<Map<String, Object>> catalogApprovals(int limit) {
        return jdbc.sql("""
                SELECT co.id, co.category, co.total_amount, co.status, co.notes, co.created_at,
                       co.school_id, s.name AS school_name, co.form_version, co.pricing_status, co.order_number
                FROM reporting.fact_catalog_order co
                LEFT JOIN reporting.dim_school s ON s.id = co.school_id
                WHERE UPPER(co.status) IN ('DESIGN_APPROVED_PROCESSING', 'PROCESSING')
                  AND UPPER(co.superadmin_approval_status) = 'PENDING'
                ORDER BY co.created_at DESC NULLS LAST
                LIMIT :limit
                """)
                .param("limit", limit)
                .query((rs, rowNum) -> row(
                        "id", "catalog:" + rs.getString("id"),
                        "sourceType", "CATALOG",
                        "sourceId", rs.getString("id"),
                        // People know an order by its number (design D14); an order without one shows its CK id.
                        "invoiceNo", rs.getString("order_number") == null ? rs.getString("id") : OrderNumberPresentation.compact(rs.getString("order_number")),
                        "orderNumber", OrderNumberPresentation.compact(rs.getString("order_number")),
                        "requestType", "Supply order",
                        "status", "PENDING",
                        "reason", "Supply order approval for " + nullSafe(rs.getString("category")),
                        "schoolId", rs.getObject("school_id") == null ? null : rs.getLong("school_id"),
                        "schoolName", rs.getString("school_name"),
                        "amount", rs.getLong("total_amount"),
                        "formVersion", rs.getInt("form_version"),
                        "pricingStatus", rs.getString("pricing_status"),
                        "createdAt", rs.getObject("created_at", OffsetDateTime.class),
                        "notes", rs.getString("notes")))
                .list();
    }

    private List<Map<String, Object>> firefightingApprovals(int limit) {
        return jdbc.sql("""
                SELECT ff.code, ff.title, ff.category, ff.status, ff.estimated_budget, ff.created_at,
                       ff.school_id, s.name AS school_name
                FROM reporting.fact_firefighting_request ff
                LEFT JOIN reporting.dim_school s ON s.id = ff.school_id
                WHERE ff.status IN ('AWAITING_BURSAR', 'AWAITING_PRINCIPAL', 'APPROVED')
                ORDER BY ff.created_at DESC NULLS LAST
                LIMIT :limit
                """)
                .param("limit", limit)
                .query((rs, rowNum) -> row(
                        "id", "firefighting:" + rs.getString("code"),
                        "sourceType", "FIREFIGHTING",
                        "sourceId", rs.getString("code"),
                        "invoiceNo", rs.getString("code"),
                        "requestType", firefightingRequestType(rs.getString("status")),
                        "status", "PENDING",
                        "expectedStatus", rs.getString("status"),
                        "reason", nullSafe(rs.getString("title")),
                        "schoolId", rs.getObject("school_id") == null ? null : rs.getLong("school_id"),
                        "schoolName", rs.getString("school_name"),
                        "amount", rs.getLong("estimated_budget"),
                        "createdAt", rs.getObject("created_at", OffsetDateTime.class),
                        "category", rs.getString("category")))
                .list();
    }

    private Map<String, Object> catalogCommand(String action, String note) {
        if ("APPROVE".equals(action)) return Map.of("command", "CATALOG_APPROVE");
        return Map.of("command", "CATALOG_REJECT", "note", note.isBlank() ? "Returned by Superadmin" : note);
    }

    private Map<String, Object> firefightingCommand(String code, String action, Map<String, Object> request) {
        Object expected = request == null ? null : request.get("expectedStatus");
        if (expected == null) {
            throw new ResponseStatusException(HttpStatus.PRECONDITION_REQUIRED, "Read the approval and send its expectedStatus");
        }
        if (!(expected instanceof String stage) || !List.of("AWAITING_BURSAR", "AWAITING_PRINCIPAL", "APPROVED").contains(stage)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid procurement approval expectedStatus");
        }
        String current = jdbc.sql("""
                SELECT status
                FROM reporting.fact_firefighting_request
                WHERE code = :code
                """)
                .param("code", code)
                .query(String.class)
                .optional()
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Approval not found"));
        String status = normalize(current);
        if (!stage.equals(status)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Procurement stage changed. Read the approval again.");
        }
        if ("REJECT".equals(action)) {
            return Map.of("command", "FIREFIGHTING_REJECT", "expectedStatus", status,
                    "note", text(request, "decisionNote", text(request, "reason", "")));
        }
        return switch (status) {
            case "AWAITING_BURSAR" -> Map.of("command", "BURSAR_APPROVE", "note", decisionNote(request));
            case "AWAITING_PRINCIPAL" -> Map.of("command", "PRINCIPAL_APPROVE", "note", decisionNote(request));
            case "APPROVED" -> Map.of("command", "CUSTOKING_APPROVE");
            default -> throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Approval not found");
        };
    }

    private String firefightingRequestType(String status) {
        return switch (normalize(status)) {
            case "AWAITING_BURSAR" -> "Urgent procurement - bursar approval";
            case "AWAITING_PRINCIPAL" -> "Urgent procurement - principal approval";
            case "APPROVED" -> "Urgent procurement - Custoking approval";
            default -> "Urgent procurement";
        };
    }

    private String decisionNote(Map<String, Object> request) {
        return text(request, "decisionNote", text(request, "note", ""));
    }

    private String text(Map<String, Object> request, String key, String fallback) {
        if (request == null || request.get(key) == null) return fallback;
        return String.valueOf(request.get(key));
    }

    private String normalize(String value) {
        return value == null ? "" : value.trim().toUpperCase(Locale.ROOT);
    }

    private String nullSafe(String value) {
        return value == null ? "" : value;
    }

    private Map<String, Object> row(Object... kv) {
        LinkedHashMap<String, Object> map = new LinkedHashMap<>();
        for (int i = 0; i < kv.length; i += 2) {
            map.put(String.valueOf(kv[i]), kv[i + 1]);
        }
        return map;
    }
}
