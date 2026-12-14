package com.custoking.ims.schoolcoreservice.persistence;

import com.custoking.ims.schoolcoreservice.outbox.OutboxWriter;
import com.custoking.ims.schoolcoreservice.security.TenantContext;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

@Repository
public class CatalogReadRepository {

    private final JdbcClient jdbc;
    private final OutboxWriter outbox;
    private CatalogOrderFormService forms;
    private ProductCatalogRepository products;

    public CatalogReadRepository(JdbcClient jdbc, OutboxWriter outbox) {
        this.jdbc = jdbc;
        this.outbox = outbox;
    }

    @Autowired
    public void configureProductForms(CatalogOrderFormService forms, ProductCatalogRepository products) {
        this.forms = forms;
        this.products = products;
    }

    public List<CatalogItemRow> items() {
        return jdbc.sql("""
                SELECT id, title, subtitle, icon, order_type, sample_amount
                FROM catalog.catalog_items
                ORDER BY id
                """).query(CatalogItemRow.class).list();
    }

    public List<Map<String, Object>> categories() {
        if (products != null) return products.categories(false).stream().map(category -> {
            Map<String, Object> compatible = new LinkedHashMap<>(category);
            compatible.put("id", category.get("code"));
            return compatible;
        }).toList();
        return List.of(
                row("id", "UNIFORMS", "emoji", "\uD83D\uDC55", "label", "Uniforms", "orderType", "Recurring",
                        "description", "Full uniform sets by size and house"),
                row("id", "NOTEBOOKS", "emoji", "\uD83D\uDCD8", "label", "Notebooks", "orderType", "Recurring",
                        "description", "Ruled, unruled, graph and custom books"),
                row("id", "STATIONERY", "emoji", "\u270F\uFE0F", "label", "Stationery", "orderType", "Recurring",
                        "description", "Student stationery kits and classroom essentials"),
                row("id", "IDCARDS", "emoji", "\uD83E\uDEAA", "label", "ID Cards", "orderType", "One-time",
                        "description", "Student and staff ID cards, lanyards and holders"),
                row("id", "HOUSEKEEPING", "emoji", "\uD83E\uDDF9", "label", "Housekeeping", "orderType", "Service",
                        "description", "Cleaning consumables and support services"),
                row("id", "EVENTS", "emoji", "\uD83C\uDF89", "label", "Events", "orderType", "One-time",
                        "description", "Trophies, certificates, banners and event kits"),
                row("id", "HEALTH", "emoji", "\uD83E\uDE7A", "label", "Health", "orderType", "Service",
                        "description", "Infirmary essentials and annual health services")
        );
    }

    public List<CatalogOrderRow> orders(Long schoolId, String status, int limit) {
        StringBuilder sql = new StringBuilder(orderSelect()).append(" WHERE 1=1");
        if (schoolId != null) sql.append(" AND co.school_id = :schoolId");
        if (status != null && !status.isBlank()) sql.append(" AND co.status = :status");
        sql.append(" ORDER BY co.created_at DESC NULLS LAST LIMIT :limit");

        var spec = jdbc.sql(sql.toString()).param("limit", Math.max(1, Math.min(limit, 500)));
        if (schoolId != null) spec = spec.param("schoolId", schoolId);
        if (status != null && !status.isBlank()) spec = spec.param("status", status);
        return spec.query(CatalogOrderRow.class).list();
    }

    @Transactional(readOnly = true)
    public Map<String, Object> ordersPage(Long schoolId, String status, int page, int size) {
        return ordersPage(schoolId, status, null, page, size);
    }

    /**
     * One page of orders. {@code q} (design D14) is a case-insensitive substring of the order number, the CK id or the
     * school name; blank means no search. LIKE wildcards in it match themselves.
     */
    @Transactional(readOnly = true)
    public Map<String, Object> ordersPage(Long schoolId, String status, String q, int page, int size) {
        allowCrossSchoolReadForOperations();
        int safePage = Math.max(0, page);
        int safeSize = Math.max(1, Math.min(size, 200));
        String search = q == null || q.isBlank() ? null : "%" + likeEscaped(q.strip()) + "%";
        if (search != null && q.strip().length() > 100) throw new IllegalArgumentException("Search for at most 100 characters");

        StringBuilder filter = new StringBuilder(" WHERE 1=1");
        if (schoolId != null) filter.append(" AND co.school_id = :schoolId");
        if (status != null && !status.isBlank()) filter.append(" AND co.status = :status");
        if (search != null) {
            filter.append(" AND (co.order_number ILIKE :q ESCAPE '!' OR replace(co.order_number, '-', '') ILIKE :numberQ ESCAPE '!' OR co.id ILIKE :q ESCAPE '!' OR s.name ILIKE :q ESCAPE '!')");
        }

        var countSpec = jdbc.sql("SELECT count(*) FROM catalog.catalog_orders co LEFT JOIN tenant_school.schools s ON s.id = co.school_id" + filter);
        if (schoolId != null) countSpec = countSpec.param("schoolId", schoolId);
        if (status != null && !status.isBlank()) countSpec = countSpec.param("status", status);
        String numberSearch = q == null ? "" : q.strip().replace("-", "");
        String numberQ = "%" + likeEscaped(numberSearch.isEmpty() ? String.valueOf(q) : numberSearch) + "%";
        if (search != null) countSpec = countSpec.param("q", search).param("numberQ", numberQ);
        long totalElements = countSpec.query(Long.class).single();

        StringBuilder sql = new StringBuilder(orderSelect()).append(filter)
                .append(" ORDER BY co.created_at DESC NULLS LAST, co.id DESC LIMIT :size OFFSET :offset");
        var itemSpec = jdbc.sql(sql.toString())
                .param("size", safeSize)
                .param("offset", (long) safePage * safeSize);
        if (schoolId != null) itemSpec = itemSpec.param("schoolId", schoolId);
        if (status != null && !status.isBlank()) itemSpec = itemSpec.param("status", status);
        if (search != null) itemSpec = itemSpec.param("q", search).param("numberQ", numberQ);
        List<CatalogOrderRow> content = itemSpec.query(CatalogOrderRow.class).list();

        int totalPages = (int) Math.ceil(totalElements / (double) safeSize);
        return row(
                "content", content,
                "page", safePage,
                "size", safeSize,
                "totalElements", totalElements,
                "totalPages", totalPages);
    }

    @Transactional(readOnly = true)
    public Optional<CatalogOrderRow> order(String id) {
        TenantContext ctx = TenantContext.get();
        if (ctx.isOperations() && !ctx.scopedSchools().isEmpty()) {
            // An operator scoped to a catalogue item reads exactly that item at its school: row-level security admits the
            // school, and the item is checked here once the order is read. Owner decision D2: through an item scope alone,
            // only the item's orders on the tracker; an order placed before it, or not placed yet, is not found. School-wide
            // operators are unaffected.
            java.util.Set<Long> admitted = new java.util.LinkedHashSet<>(ctx.operatorSchools());
            admitted.addAll(ctx.scopedSchools());
            jdbc.sql("SELECT set_config('app.operator_schools', :csv, true)")
                    .param("csv", String.join(",", admitted.stream().map(String::valueOf).toList())).query(String.class).single();
            return orderQuery(id).filter(row -> ctx.operatesItem(row.schoolId(), row.category())
                    && (ctx.operatorSchools().contains(row.schoolId()) || Boolean.TRUE.equals(row.trackerManaged())));
        }
        allowCrossSchoolReadForOperations();
        return orderQuery(id);
    }

    /**
     * Non-bypassing order lookup for internal/write flows. RLS stays enforced here, so an
     * OPERATIONS user (who gets a cross-school read bypass only via {@link #order(String)},
     * {@link #ordersPage}, {@link #orderStats}) cannot resolve — and then mutate — another
     * school's order through a write path that begins with a lookup.
     */
    private Optional<CatalogOrderRow> orderQuery(String id) {
        return jdbc.sql(orderSelect() + " WHERE co.id = :id")
                .param("id", id)
                .query(CatalogOrderRow.class)
                .optional();
    }

    public List<PendingCatalogOrderRow> pendingApprovalOrders(int limit) {
        return jdbc.sql("""
                SELECT co.id, co.category, co.order_data, co.subtotal, co.gst, co.total_amount, co.status,
                       co.class_group, co.logo_on_uniform, co.notebook_cover_logo, co.notebook_delivery_mode,
                       co.notebook_spine_name, co.stationery_pack_type, co.event_name, co.event_date,
                       co.design_status, co.superadmin_approval_status, co.required_by_date,
                       co.estimated_delivery, co.placed_by, co.placed_at, co.notes, co.created_at, co.school_id,
                       co.version, co.created_by, co.updated_by, co.vendor_paid_at, co.vendor_paid_by,
                       co.vendor_payment_notes, s.name AS school_name, co.form_version, co.pricing_status, co.order_number
                FROM catalog.catalog_orders co
                LEFT JOIN tenant_school.schools s ON s.id = co.school_id
                WHERE UPPER(co.status) IN ('DESIGN_APPROVED_PROCESSING', 'PROCESSING')
                  AND UPPER(co.superadmin_approval_status) = 'PENDING'
                  AND NOT co.attributes @> jsonb_build_object('trackerManaged', true)
                ORDER BY co.created_at DESC NULLS LAST
                LIMIT :limit
                """)
                .param("limit", Math.max(1, Math.min(limit, 500)))
                .query(PendingCatalogOrderRow.class)
                .list();
    }

    @Transactional(readOnly = true)
    public Map<String, Object> orderStats(Long schoolId) {
        allowCrossSchoolReadForOperations();
        // "active" = placed and still in-flight: not a draft, not rejected/returned, and not yet
        // DELIVERED (APPROVED is now active/awaiting-delivery; DELIVERED is the real fulfilled
        // state). termSpend = value of everything placed (non-draft), in paise.
        // A completed notebook tracker is the notebook equivalent of DELIVERED.
        String activePred = "UPPER(status) NOT IN ('DRAFT','REJECTED','RETURNED','DELIVERED','COMPLETED')";
        if (schoolId == null) {
            Map<String, Object> stats = new LinkedHashMap<>();
            stats.put("totalOrders", count("SELECT count(*) FROM catalog.catalog_orders"));
            stats.put("pendingApproval", count("SELECT count(*) FROM catalog.catalog_orders WHERE superadmin_approval_status = 'PENDING' OR status IN ('Pending', 'Pending approval')"));
            stats.put("approved", count("SELECT count(*) FROM catalog.catalog_orders WHERE superadmin_approval_status = 'APPROVED' OR status = 'Approved'"));
            stats.put("rejected", count("SELECT count(*) FROM catalog.catalog_orders WHERE superadmin_approval_status = 'REJECTED' OR status = 'Rejected'"));
            stats.put("gmv", sum("SELECT COALESCE(SUM(total_amount), 0) FROM catalog.catalog_orders"));
            stats.put("activeOrders", count("SELECT count(*) FROM catalog.catalog_orders WHERE " + activePred));
            stats.put("termSpend", sum("SELECT COALESCE(SUM(total_amount), 0) FROM catalog.catalog_orders WHERE UPPER(status) <> 'DRAFT'"));
            stats.put("activeServices", count("SELECT count(*) FROM catalog.catalog_orders WHERE UPPER(category) IN ('HOUSEKEEPING','HEALTH') AND " + activePred));
            stats.put("deliveredCount", count("SELECT count(*) FROM catalog.catalog_orders WHERE UPPER(status) IN ('DELIVERED','COMPLETED')"));
            return stats;
        }
        Map<String, Object> stats = new LinkedHashMap<>();
        stats.put("totalOrders", count("SELECT count(*) FROM catalog.catalog_orders WHERE school_id = :schoolId", schoolId));
        stats.put("pendingApproval", count("SELECT count(*) FROM catalog.catalog_orders WHERE school_id = :schoolId AND (superadmin_approval_status = 'PENDING' OR status IN ('Pending', 'Pending approval'))", schoolId));
        stats.put("approved", count("SELECT count(*) FROM catalog.catalog_orders WHERE school_id = :schoolId AND (superadmin_approval_status = 'APPROVED' OR status = 'Approved')", schoolId));
        stats.put("rejected", count("SELECT count(*) FROM catalog.catalog_orders WHERE school_id = :schoolId AND (superadmin_approval_status = 'REJECTED' OR status = 'Rejected')", schoolId));
        stats.put("gmv", sum("SELECT COALESCE(SUM(total_amount), 0) FROM catalog.catalog_orders WHERE school_id = :schoolId", schoolId));
        stats.put("activeOrders", count("SELECT count(*) FROM catalog.catalog_orders WHERE school_id = :schoolId AND " + activePred, schoolId));
        stats.put("termSpend", sum("SELECT COALESCE(SUM(total_amount), 0) FROM catalog.catalog_orders WHERE school_id = :schoolId AND UPPER(status) <> 'DRAFT'", schoolId));
        stats.put("activeServices", count("SELECT count(*) FROM catalog.catalog_orders WHERE school_id = :schoolId AND UPPER(category) IN ('HOUSEKEEPING','HEALTH') AND " + activePred, schoolId));
        stats.put("deliveredCount", count("SELECT count(*) FROM catalog.catalog_orders WHERE school_id = :schoolId AND UPPER(status) IN ('DELIVERED','COMPLETED')", schoolId));
        return stats;
    }

    public List<SupplyOrderRow> supplyOrders(int limit) {
        return jdbc.sql("""
                SELECT code, title, category, items, amount, status, order_date, action_label
                FROM catalog.supply_orders
                ORDER BY order_date DESC NULLS LAST, code
                LIMIT :limit
                """).param("limit", Math.max(1, Math.min(limit, 500)))
                .query(SupplyOrderRow.class)
                .list();
    }

    public List<AnnualPlanItemRow> annualPlanItems(Long schoolId, String academicYearId, int limit) {
        StringBuilder sql = new StringBuilder("""
                SELECT id, term_name, category, description, quantity, estimated_amount,
                       status, linked_order_id, created_at, school_id, academic_year_id
                FROM catalog.annual_plan_items
                WHERE 1=1
                """);
        if (schoolId != null) sql.append(" AND school_id = :schoolId");
        if (academicYearId != null && !academicYearId.isBlank()) sql.append(" AND academic_year_id = :academicYearId");
        sql.append(" ORDER BY created_at DESC NULLS LAST LIMIT :limit");

        var spec = jdbc.sql(sql.toString()).param("limit", Math.max(1, Math.min(limit, 500)));
        if (schoolId != null) spec = spec.param("schoolId", schoolId);
        if (academicYearId != null && !academicYearId.isBlank()) spec = spec.param("academicYearId", academicYearId);
        return spec.query(AnnualPlanItemRow.class).list();
    }

    public Map<String, Object> annualPlan(Long schoolId) {
        String yearLabel = AcademicCalendar.currentAcademicYear(jdbc, schoolId).label();
        List<AnnualPlanItemRow> items = jdbc.sql("""
                SELECT id, term_name, category, description, quantity, estimated_amount,
                       status, linked_order_id, created_at, school_id, academic_year_id
                FROM catalog.annual_plan_items
                WHERE school_id = :schoolId
                ORDER BY term_name ASC NULLS LAST, created_at ASC NULLS LAST
                """)
                .param("schoolId", schoolId)
                .query(AnnualPlanItemRow.class)
                .list();
        long studentCount = count("""
                SELECT count(*)
                FROM student.students
                WHERE school_id = :schoolId
                  AND deleted_at IS NULL
                """, schoolId);
        long total = items.stream().mapToLong(item -> item.estimatedAmount() == null ? 0 : item.estimatedAmount()).sum();
        long ordered = items.stream().filter(item -> "ORDERED".equals(item.status())).count();
        int completion = items.isEmpty() ? 0 : (int) Math.round((ordered * 100.0) / items.size());
        long pending = items.stream().filter(item -> !"ORDERED".equals(item.status())).count();

        return row("completionPercent", completion,
                "academicYears", List.of(yearLabel),
                "terms", items.stream().map(this::annualPlanItemMap).toList(),
                "summary", row("total", total,
                        "pendingCount", pending,
                        "perStudentCost", total / Math.max(1, studentCount),
                        "vsLastYearPercent", 12));
    }

    public List<AnnualPlanEntryRow> annualPlanEntries() {
        return jdbc.sql("""
                SELECT id, term_name, category, status, quantity, amount
                FROM catalog.annual_plan_entries
                ORDER BY id
                """).query(AnnualPlanEntryRow.class).list();
    }

    @Transactional
    public CatalogOrderRow createOrder(Map<String, Object> request) {
        String category = normalize(str(request.get("category"), "STATIONERY"), "STATIONERY");
        if ("TROPHIES".equals(category) && (forms == null || !forms.handlesCreation(category))) {
            throw new org.springframework.web.server.ResponseStatusException(
                    org.springframework.http.HttpStatus.SERVICE_UNAVAILABLE, "Trophy ordering is currently unavailable");
        }
        if (forms != null && forms.handlesCreation(category)) {
            CatalogOrderRow created = requiredOrder(forms.create(request));
            emitOrderUpserted(created);
            return created;
        }
        Long schoolId = longObj(request.get("schoolId"));
        if (schoolId != null && schoolId > 0) {
            requireSchool(schoolId);
        } else {
            schoolId = null;
        }
        Map<String, Object> orderData = mapValue(request.get("orderData"));
        if (orderData.isEmpty()) {
            orderData = row("title", str(request.get("category"), "Order"), "items", str(request.get("items"), "1 unit"));
        }
        long subtotal = longNum(request.get("subtotal"), longNum(request.get("amount"), 0));
        long gst = longNum(request.get("gst"), 0);
        long totalAmount = longNum(request.get("totalAmount"), subtotal + gst);
        String status = str(request.get("status"), "DRAFT").toUpperCase(Locale.ROOT);
        boolean designRequired = requiresDesignApproval(category);
        boolean superadminRequired = requiresSuperadminApproval(category);
        OffsetDateTime now = OffsetDateTime.now();
        String id = trimToNull(str(firstPresent(request, "id", "orderId"), ""));
        if (id == null) id = nextCatalogOrderId();

        jdbc.sql("""
                INSERT INTO catalog.catalog_orders (
                    id, school_id, category, order_data, subtotal, gst, total_amount, status,
                    required_by_date, notes, estimated_delivery, placed_by, placed_at,
                    design_status, superadmin_approval_status, class_group, logo_on_uniform,
                    notebook_cover_logo, notebook_delivery_mode, notebook_spine_name,
                    stationery_pack_type, event_name, event_date, created_at, version
                ) VALUES (
                    :id, :schoolId, :category, CAST(:orderData AS text), :subtotal, :gst, :totalAmount, :status,
                    :requiredByDate, :notes, :estimatedDelivery, :placedBy, :placedAt,
                    :designStatus, :superadminApprovalStatus, :classGroup, :logoOnUniform,
                    :notebookCoverLogo, :notebookDeliveryMode, :notebookSpineName,
                    :stationeryPackType, :eventName, :eventDate, :createdAt, 0
                )
                """)
                .param("id", id)
                .param("schoolId", schoolId)
                .param("category", category)
                .param("orderData", Json.write(orderData))
                .param("subtotal", subtotal)
                .param("gst", gst)
                .param("totalAmount", totalAmount)
                .param("status", status)
                .param("requiredByDate", localDate(request.get("requiredByDate")))
                .param("notes", trimToNull(str(request.get("notes"), "")))
                .param("estimatedDelivery", defaultEstimatedDelivery(category))
                .param("placedBy", longObj(request.get("actorId")))
                .param("placedAt", "DRAFT".equalsIgnoreCase(status) ? null : now)
                .param("designStatus", designRequired ? "PENDING" : "NOT_REQUIRED")
                .param("superadminApprovalStatus", superadminRequired ? "NOT_SUBMITTED" : "NOT_REQUIRED")
                .param("classGroup", trimToNull(str(firstPresent(orderData, "classGroup", "class_group"), "")))
                .param("logoOnUniform", trimToNull(str(firstPresent(orderData, "logoOnUniform", "logo_on_uniform"), "")))
                .param("notebookCoverLogo", trimToNull(str(firstPresent(orderData, "coverLogo", "notebookCoverLogo"), "")))
                .param("notebookDeliveryMode", trimToNull(str(firstPresent(orderData, "delivery", "notebookDeliveryMode"), "")))
                .param("notebookSpineName", trimToNull(str(firstPresent(orderData, "schoolNameOnSpine", "notebookSpineName"), "")))
                .param("stationeryPackType", trimToNull(str(firstPresent(orderData, "packType", "stationeryPackType"), "")))
                .param("eventName", trimToNull(str(firstPresent(orderData, "eventName", "title"), "")))
                .param("eventDate", localDate(firstPresent(orderData, "eventDate")))
                .param("createdAt", now)
                .update();
        // The controllers always create drafts, but this method accepts any status: an order created already placed is
        // numbered now, as a placement is (catalog V38's commit-time trigger only sees an update out of DRAFT). A draft is not.
        OrderNumberAllocator.mint(jdbc, id);
        CatalogOrderRow created = orderQuery(id).orElseThrow();
        emitOrderUpserted(created);
        return created;
    }

    /**
     * For the placing controllers, once {@link #placeOrder} has returned (its transaction committed and its connection back
     * in the pool): one attempt at a newly placed notebook order's tracker, with no transaction open (spec §3.3). Does
     * nothing for any other order. Never throws; the relay trigger retries whatever the attempt leaves.
     */
    public void attemptTrackerAfterPlacement(CatalogOrderRow placed) {
        if (forms != null && placed != null && Boolean.TRUE.equals(placed.trackerManaged())) forms.attemptTracker(placed.id());
    }

    @Transactional
    public CatalogOrderRow placeOrder(String id, Long actorId) {
        if (forms != null && forms.isStructured(id)) {
            forms.transition(id, "PLACE", actorId);
            CatalogOrderRow placed = requiredOrder(id);
            emitOrderUpserted(placed);
            return placed;
        }
        // A legacy order is placed once, from DRAFT, as the structured path requires. Placing it again would rewind an
        // approved or delivered order and reset its approval state.
        CatalogOrderRow current = requiredOrder(id);
        if (!DRAFT.equals(current.status())) throw notPlaceable(current.status());
        String category = normalize(current.category(), "");
        String newStatus;
        String designStatus;
        String superadminStatus;
        if (requiresDesignApproval(category)) {
            newStatus = "DESIGN_APPROVAL";
            designStatus = "PENDING";
            superadminStatus = "NOT_SUBMITTED";
        } else if (requiresSuperadminApproval(category)) {
            newStatus = "PROCESSING";
            designStatus = "NOT_REQUIRED";
            superadminStatus = "PENDING";
        } else {
            newStatus = "AWAITING_APPROVAL";
            designStatus = current.designStatus();
            superadminStatus = current.superadminApprovalStatus();
        }
        // The read above takes no lock, so the write re-checks DRAFT itself: of two concurrent placements, the second waits
        // for the first's row lock, then finds the order no longer a draft and changes nothing.
        int changed = jdbc.sql("""
                UPDATE catalog.catalog_orders
                SET status = :status, design_status = :designStatus,
                    superadmin_approval_status = :superadminStatus,
                    placed_at = :placedAt, placed_by = :placedBy, version = version + 1
                WHERE id = :id AND status = :draft
                """)
                .param("id", id)
                .param("draft", DRAFT)
                .param("status", newStatus)
                .param("designStatus", designStatus)
                .param("superadminStatus", superadminStatus)
                .param("placedAt", OffsetDateTime.now())
                .param("placedBy", actorId)
                .update();
        if (changed == 0) throw notPlaceable(requiredOrder(id).status());
        OrderNumberAllocator.mint(jdbc, id);
        CatalogOrderRow placed = requiredOrder(id);
        emitOrderUpserted(placed);
        new CatalogAutomationOccurrences(jdbc,outbox).lifecycle(id,"ORDER_PLACED");
        return placed;
    }

    private static final String DRAFT = "DRAFT";

    /** The structured path's refusal for the same request (CatalogOrderFormService.requireStatus), so both form versions answer alike. */
    private static org.springframework.web.server.ResponseStatusException notPlaceable(String status) {
        return new org.springframework.web.server.ResponseStatusException(
                org.springframework.http.HttpStatus.BAD_REQUEST, "This action is unavailable while the order is " + status);
    }

    /**
     * Superadmin's direct status write. On an order of the older form, taking a draft out of DRAFT places it: the write then
     * records the placement as {@link #placeOrder} does (when, and by whom, unless one is recorded already) and mints the
     * order's number in this transaction (design D11), so the event below carries it and catalog V38's commit-time trigger
     * has nothing to repair. A category without an order code gets no number. Any other override changes the status only
     * and numbers nothing: an order that left DRAFT earlier without a number keeps none here (one placed before its category
     * had an order code stays unnumbered, as D8 and D11 have it; one the previous revision placed is numbered by its repair).
     */
    @Transactional
    public CatalogOrderRow updateOrderStatus(String id, String status) {
        if (forms != null && forms.isStructured(id)) {
            forms.updateStatus(id, status);
            CatalogOrderRow updated = requiredOrder(id);
            emitOrderUpserted(updated);
            return updated;
        }
        requiredOrder(id);
        String newStatus = normalize(status, "");
        // Read under the order's row lock, so of two concurrent overrides only the first finds the draft and places it.
        String before = jdbc.sql("SELECT status FROM catalog.catalog_orders WHERE id = :id FOR UPDATE")
                .param("id", id)
                .query(String.class)
                .single();
        if (DRAFT.equals(before) && !DRAFT.equals(newStatus)) {
            jdbc.sql("""
                    UPDATE catalog.catalog_orders
                    SET status = :status, version = version + 1,
                        placed_at = COALESCE(placed_at, :placedAt), placed_by = COALESCE(placed_by, CAST(:placedBy AS BIGINT))
                    WHERE id = :id
                    """)
                    .param("id", id)
                    .param("status", newStatus)
                    .param("placedAt", OffsetDateTime.now())
                    .param("placedBy", TenantContext.get().userId())
                    .update();
            OrderNumberAllocator.mint(jdbc, id);
        } else {
            jdbc.sql("UPDATE catalog.catalog_orders SET status = :status, version = version + 1 WHERE id = :id")
                    .param("id", id)
                    .param("status", newStatus)
                    .update();
        }
        CatalogOrderRow updated = requiredOrder(id);
        emitOrderUpserted(updated);
        if(DRAFT.equals(before)&&!DRAFT.equals(newStatus))new CatalogAutomationOccurrences(jdbc,outbox).lifecycle(id,"ORDER_PLACED");
        if(Set.of("DELIVERED","FULFILLED","COMPLETED").contains(newStatus)&&!newStatus.equals(before))new CatalogAutomationOccurrences(jdbc,outbox).lifecycle(id,"ORDER_COMPLETED");
        return updated;
    }

    @Transactional
    public CatalogOrderRow markVendorPaid(String id, Long schoolId, Long actorId, String notes) {
        CatalogOrderRow current = requiredOrder(id);
        if (schoolId != null && current.schoolId() != null && !schoolId.equals(current.schoolId())) {
            throw new SecurityException("Cross-school access denied");
        }
        if (current.vendorPaidAt() != null) {
            throw new IllegalStateException("Order already marked as vendor-paid");
        }
        jdbc.sql("""
                UPDATE catalog.catalog_orders
                SET vendor_paid_at = :paidAt, vendor_paid_by = :paidBy,
                    vendor_payment_notes = :notes, version = version + 1
                WHERE id = :id
                """)
                .param("id", id)
                .param("paidAt", OffsetDateTime.now())
                .param("paidBy", actorId)
                .param("notes", notes)
                .update();
        CatalogOrderRow paid = requiredOrder(id);
        emitOrderUpserted(paid);
        return paid;
    }

    @Transactional
    public CatalogOrderRow markDesignApproved(String id) {
        if (forms != null && forms.isStructured(id)) {
            forms.transition(id, "DESIGN_APPROVED", TenantContext.get().userId());
            CatalogOrderRow updated = requiredOrder(id);
            emitOrderUpserted(updated);
            return updated;
        }
        CatalogOrderRow current = requiredOrder(id);
        if (!requiresDesignApproval(current.category())) {
            throw new IllegalStateException("Design approval is only supported for uniform and notebook orders.");
        }
        if (!"DESIGN_APPROVAL".equalsIgnoreCase(current.status())) {
            throw new IllegalStateException("Only orders in DESIGN_APPROVAL status can be marked design approved. Current status: " + current.status());
        }
        jdbc.sql("""
                UPDATE catalog.catalog_orders
                SET design_status = 'APPROVED', superadmin_approval_status = 'PENDING',
                    status = 'DESIGN_APPROVED_PROCESSING', version = version + 1
                WHERE id = :id
                """).param("id", id).update();
        CatalogOrderRow approved = requiredOrder(id);
        emitOrderUpserted(approved);
        return approved;
    }

    @Transactional
    public CatalogOrderRow approveBySuperadmin(String id) {
        if (forms != null && forms.isStructured(id)) {
            forms.transition(id, "APPROVED", TenantContext.get().userId());
            CatalogOrderRow updated = requiredOrder(id);
            emitOrderUpserted(updated);
            return updated;
        }
        CatalogOrderRow current = requiredOrder(id);
        requireSuperadminReviewStatus(current.status(), "approved");
        jdbc.sql("""
                UPDATE catalog.catalog_orders
                SET superadmin_approval_status = 'APPROVED', status = 'APPROVED', version = version + 1
                WHERE id = :id
                """).param("id", id).update();
        CatalogOrderRow updated = requiredOrder(id);
        emitOrderUpserted(updated);
        return updated;
    }

    @Transactional
    public CatalogOrderRow markDelivered(String id, Long actorId) {
        if (forms != null && forms.isStructured(id)) {
            forms.transition(id, "DELIVERED", actorId);
            CatalogOrderRow updated = requiredOrder(id);
            emitOrderUpserted(updated);
            return updated;
        }
        // Operations users have no home school; set the transaction-local operator-school scope
        // (the same GUC used for the orders read) so RLS bounds this write to the operator's
        // assigned schools (superadmin still bypasses session-wide). The controller additionally
        // 403s an out-of-set order before reaching here (belt-and-suspenders with the WITH CHECK).
        allowCrossSchoolReadForOperations();
        CatalogOrderRow current = requiredOrder(id);
        if (!"APPROVED".equalsIgnoreCase(current.status())) {
            throw new IllegalStateException("Only approved orders can be marked delivered. Current status: " + current.status());
        }
        jdbc.sql("""
                UPDATE catalog.catalog_orders
                SET status = 'DELIVERED', delivered_at = now(), delivered_by = :actorId, version = version + 1
                WHERE id = :id
                """)
                .param("id", id)
                .param("actorId", actorId)
                .update();
        CatalogOrderRow updated = requiredOrder(id);
        emitOrderUpserted(updated);
        new CatalogAutomationOccurrences(jdbc,outbox).lifecycle(id,"ORDER_COMPLETED");
        return updated;
    }

    @Transactional
    public CatalogOrderRow returnBySuperadmin(String id, String reason) {
        if (forms != null && forms.isStructured(id)) {
            forms.returnOrder(id, reason);
            CatalogOrderRow updated = requiredOrder(id);
            emitOrderUpserted(updated);
            return updated;
        }
        CatalogOrderRow current = requiredOrder(id);
        requireSuperadminReviewStatus(current.status(), "rejected");
        String newStatus = requiresDesignApproval(current.category()) ? "DESIGN_APPROVAL" : "PROCESSING";
        String designStatus = requiresDesignApproval(current.category()) ? "PENDING" : "NOT_REQUIRED";
        jdbc.sql("""
                UPDATE catalog.catalog_orders
                SET superadmin_approval_status = 'RETURNED', status = :status,
                    design_status = :designStatus, notes = :notes, version = version + 1
                WHERE id = :id
                """)
                .param("id", id)
                .param("status", newStatus)
                .param("designStatus", designStatus)
                .param("notes", reason == null || reason.isBlank() ? "Returned by Superadmin" : reason.trim())
                .update();
        CatalogOrderRow returned = requiredOrder(id);
        emitOrderUpserted(returned);
        return returned;
    }

    @Transactional
    public AnnualPlanItemRow saveAnnualPlanItem(Long schoolId, Map<String, Object> request) {
        requireSchool(schoolId);
        // Confirmation and item changes serialize on the same school, across application replicas.
        jdbc.sql("SELECT pg_advisory_xact_lock(hashtextextended(:key, 0))")
                .param("key", "annual-plan:" + schoolId).query().singleRow();
        String id = trimToNull(str(request.get("id"), ""));
        if (id == null) id = UUID.randomUUID().toString();
        String academicYearId = currentAcademicYearId(schoolId);
        String category = str(request.get("category"), "STATIONERY");
        boolean exists = jdbc.sql("SELECT count(*) FROM catalog.annual_plan_items WHERE id = :id AND school_id = :schoolId AND academic_year_id = :academicYearId")
                .param("id", id).param("schoolId", schoolId).param("academicYearId", academicYearId).query(Long.class).single() > 0;
        if (exists) {
            jdbc.sql("""
                    UPDATE catalog.annual_plan_items
                    SET term_name = :termName,
                        category = :category, description = :description, quantity = :quantity,
                        estimated_amount = :estimatedAmount, status = :status
                    WHERE id = :id AND school_id = :schoolId AND academic_year_id = :academicYearId
                    """)
                    .param("id", id)
                    .param("schoolId", schoolId)
                    .param("academicYearId", academicYearId)
                    .param("termName", str(firstPresent(request, "termName", "term"), "Term 1"))
                    .param("category", category)
                    .param("description", str(request.get("description"), category))
                    .param("quantity", str(request.get("quantity"), "100 units"))
                    .param("estimatedAmount", longNum(firstPresent(request, "estimatedAmount", "amount"), 0))
                    .param("status", str(request.get("status"), "PLANNED").toUpperCase(Locale.ROOT))
                    .update();
        } else {
            int inserted = jdbc.sql("""
                    INSERT INTO catalog.annual_plan_items (
                        id, school_id, academic_year_id, term_name, category, description,
                        quantity, estimated_amount, status, created_at
                    ) VALUES (
                        :id, :schoolId, :academicYearId, :termName, :category, :description,
                        :quantity, :estimatedAmount, :status, :createdAt
                    )
                    ON CONFLICT (id) DO NOTHING
                    """)
                    .param("id", id)
                    .param("schoolId", schoolId)
                    .param("academicYearId", academicYearId)
                    .param("termName", str(firstPresent(request, "termName", "term"), "Term 1"))
                    .param("category", category)
                    .param("description", str(request.get("description"), category))
                    .param("quantity", str(request.get("quantity"), "100 units"))
                    .param("estimatedAmount", longNum(firstPresent(request, "estimatedAmount", "amount"), 0))
                    .param("status", str(request.get("status"), "PLANNED").toUpperCase(Locale.ROOT))
                    .param("createdAt", OffsetDateTime.now())
                    .update();
            if (inserted != 1) throw new IllegalArgumentException("The plan item reference is not available in this school and academic year");
        }
        return annualPlanItem(id).orElseThrow();
    }

    public Optional<AnnualPlanItemRow> annualPlanItem(String id) {
        return jdbc.sql("""
                SELECT id, term_name, category, description, quantity, estimated_amount,
                       status, linked_order_id, created_at, school_id, academic_year_id
                FROM catalog.annual_plan_items
                WHERE id = :id
                """).param("id", id).query(AnnualPlanItemRow.class).optional();
    }

    private Map<String, Object> annualPlanItemMap(AnnualPlanItemRow item) {
        return row("id", item.id(),
                "term", item.termName(),
                "termName", item.termName(),
                "category", item.category(),
                "description", item.description(),
                "status", item.status(),
                "quantity", item.quantity(),
                "amount", item.estimatedAmount(),
                "estimatedAmount", item.estimatedAmount(),
                "linkedOrderId", item.linkedOrderId());
    }

    private String orderSelect() {
        return """
                SELECT co.id, co.category, co.order_data, co.subtotal, co.gst, co.total_amount, co.status,
                       co.class_group, co.logo_on_uniform, co.notebook_cover_logo, co.notebook_delivery_mode,
                       co.notebook_spine_name, co.stationery_pack_type, co.event_name, co.event_date,
                       co.design_status, co.superadmin_approval_status, co.required_by_date,
                       co.estimated_delivery, co.placed_by, co.placed_at, co.notes, co.created_at, co.school_id,
                       co.version, co.created_by, co.updated_by, co.vendor_paid_at, co.vendor_paid_by,
                       co.vendor_payment_notes, s.name AS school_name, co.form_version, co.pricing_status,
                       co.attributes @> jsonb_build_object('trackerManaged', true) AS tracker_managed,
                       co.order_number, pc.order_code AS item_code, (co.attributes -> 'workflowStep')::text AS workflow_step
                FROM catalog.catalog_orders co
                LEFT JOIN tenant_school.schools s ON s.id = co.school_id
                LEFT JOIN catalog.product_categories pc ON pc.code = co.category
                """;
    }

    /** {@code value} for a LIKE pattern with ESCAPE '!', in which %, _ and ! match themselves. */
    static String likeEscaped(String value) {
        return value.replace("!", "!!").replace("%", "!%").replace("_", "!_");
    }

    /**
     * Operations users have no home school, so their read scope is the superadmin-assigned
     * operator school set rather than a full RLS bypass (superadmin already bypasses
     * session-level via app.bypass_rls). Sets app.operator_schools transaction-locally so the
     * catalog RLS policies' third disjunct admits exactly that set — an empty set resolves to an
     * empty string, which the policy's nullif(...,'') guard turns into ANY(NULL) (false), so an
     * operator with no assigned schools sees nothing (fail closed). MUST be called inside a
     * @Transactional read.
     */
    private void allowCrossSchoolReadForOperations() {
        TenantContext ctx = TenantContext.get();
        if (ctx.isOperations()) {
            String csv = String.join(",", ctx.operatorSchools().stream().map(String::valueOf).toList());
            jdbc.sql("SELECT set_config('app.operator_schools', :csv, true)").param("csv", csv)
                    .query(String.class).single();
        }
    }

    /**
     * Resolves an order's actual school_id regardless of the caller's tenant/operator scope, for
     * use as an explicit authorization check (belt-and-suspenders alongside the RLS WITH CHECK on
     * the write itself) — e.g. so an operations caller marking an out-of-scope order delivered
     * gets an explicit 403 rather than a bare "not found". Read-only; does not return any other
     * order data cross-school.
     */
    @Transactional(readOnly = true)
    public Optional<Long> orderSchoolId(String id) {
        jdbc.sql("SELECT set_config('app.bypass_rls', 'on', true)").query(String.class).single();
        return jdbc.sql("SELECT school_id FROM catalog.catalog_orders WHERE id = :id")
                .param("id", id)
                .query(Long.class)
                .optional();
    }

    /**
     * The order a write here acts on, or has just written. An operator writes only at a school they are assigned
     * school-wide: an item scope admits a school to row-level security for that item's tracker orders alone (owner
     * decision D2), so through one, an order on the older, unstructured form is not found.
     */
    private CatalogOrderRow requiredOrder(String id) {
        TenantContext ctx = TenantContext.get();
        return orderQuery(id).filter(row -> !ctx.isOperations() || ctx.operatorSchools().contains(row.schoolId()))
                .orElseThrow(() -> new IllegalArgumentException("Order not found"));
    }

    /**
     * Emits {@code catalog-order.upserted.v1} for the reporting service's catalog-fact
     * projection (Reporting Decoupling SP4), inside the caller's existing transaction so the
     * outbox row commits (or rolls back) atomically with the order mutation.
     */
    private void emitOrderUpserted(CatalogOrderRow order) {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("id", order.id());
        payload.put("schoolId", order.schoolId());
        payload.put("category", order.category());
        payload.put("status", order.status());
        payload.put("totalAmount", order.totalAmount());
        payload.put("superadminApprovalStatus", order.superadminApprovalStatus());
        payload.put("vendorPaidAt", order.vendorPaidAt());
        payload.put("createdAt", order.createdAt());
        payload.put("requiredByDate", order.requiredByDate());
        payload.put("designStatus", order.designStatus());
        payload.put("notes", order.notes());
        payload.put("formVersion", order.formVersion());
        payload.put("pricingStatus", order.pricingStatus());
        payload.put("version", order.version());
        payload.put("orderNumber", order.orderNumber());
        payload.put("itemCode", order.itemCode());
        outbox.append("catalog-order.upserted.v1", "CatalogOrderUpserted:" + order.id(), "CatalogOrder",
                order.id(), order.schoolId(), payload);
    }

    private void requireSchool(Long schoolId) {
        if (schoolId == null || jdbc.sql("SELECT count(*) FROM tenant_school.schools WHERE id = :schoolId")
                .param("schoolId", schoolId).query(Long.class).single() == 0) {
            throw new IllegalArgumentException("School not found");
        }
    }

    private String currentAcademicYearId() {
        return AcademicCalendar.activeOrCurrentAcademicYearId(jdbc);
    }

    private String currentAcademicYearId(Long schoolId) {
        return schoolId == null ? currentAcademicYearId() : AcademicCalendar.currentAcademicYearId(jdbc, schoolId);
    }

    private String nextCatalogOrderId() {
        // Use a global sequence (nextval ignores RLS) rather than MAX(id)+1, which ran under
        // RLS scoped to the caller's own school and collided with other schools' global PKs.
        Long next = jdbc.sql("SELECT nextval('catalog.seq_catalog_order_id')")
                .query(Long.class).single();
        return "CK-" + next;
    }

    private boolean requiresDesignApproval(String category) {
        return List.of("UNIFORMS", "NOTEBOOKS").contains(normalize(category, ""));
    }

    private boolean requiresSuperadminApproval(String category) {
        return List.of("UNIFORMS", "NOTEBOOKS", "STATIONERY", "EVENTS").contains(normalize(category, ""));
    }

    private void requireSuperadminReviewStatus(String status, String action) {
        if (!List.of("DESIGN_APPROVED_PROCESSING", "PROCESSING").contains(normalize(status, ""))) {
            throw new IllegalStateException("Only orders in DESIGN_APPROVED_PROCESSING or PROCESSING status can be "
                    + action + ". Current status: " + status);
        }
    }

    private String defaultEstimatedDelivery(String category) {
        return switch (normalize(category, "")) {
            case "UNIFORMS" -> "3-4 weeks";
            case "NOTEBOOKS", "STATIONERY" -> "1-2 weeks";
            case "IDCARDS" -> "10 days";
            default -> "2-3 weeks";
        };
    }

    private String normalize(String value, String fallback) {
        return value == null || value.isBlank() ? fallback : value.trim().toUpperCase(Locale.ROOT);
    }

    private LocalDate localDate(Object input) {
        if (input == null || String.valueOf(input).isBlank()) return null;
        return LocalDate.parse(String.valueOf(input));
    }

    private Object firstPresent(Map<String, Object> request, String... keys) {
        for (String key : keys) {
            if (request.containsKey(key) && request.get(key) != null) return request.get(key);
        }
        return null;
    }

    private String trimToNull(String value) {
        if (value == null) return null;
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }

    private String str(Object value, String fallback) {
        return value == null ? fallback : String.valueOf(value);
    }

    private long longNum(Object value, long fallback) {
        if (value == null) return fallback;
        if (value instanceof Number number) return number.longValue();
        try {
            return Long.parseLong(String.valueOf(value).replace(",", "").trim());
        } catch (Exception e) {
            return fallback;
        }
    }

    private Long longObj(Object value) {
        if (value == null || String.valueOf(value).isBlank()) return null;
        if (value instanceof Number number) return number.longValue();
        return Long.parseLong(String.valueOf(value).trim());
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> mapValue(Object value) {
        if (value instanceof Map<?, ?> map) {
            LinkedHashMap<String, Object> result = new LinkedHashMap<>();
            map.forEach((k, v) -> result.put(String.valueOf(k), v));
            return result;
        }
        if (value instanceof String text && !text.isBlank()) {
            return Json.readMap(text);
        }
        return new LinkedHashMap<>();
    }

    private Map<String, Object> row(Object... kv) {
        LinkedHashMap<String, Object> map = new LinkedHashMap<>();
        for (int i = 0; i < kv.length; i += 2) {
            map.put(String.valueOf(kv[i]), kv[i + 1]);
        }
        return map;
    }

    private long count(String sql) {
        return jdbc.sql(sql).query(Long.class).single();
    }

    private long count(String sql, Long schoolId) {
        return jdbc.sql(sql).param("schoolId", schoolId).query(Long.class).single();
    }

    private long sum(String sql) {
        return jdbc.sql(sql).query(Long.class).single();
    }

    private long sum(String sql, Long schoolId) {
        return jdbc.sql(sql).param("schoolId", schoolId).query(Long.class).single();
    }

    public record CatalogItemRow(
            Long id,
            String title,
            String subtitle,
            String icon,
            String orderType,
            Long sampleAmount) {
    }

    public record CatalogOrderRow(
            String id,
            String category,
            String orderData,
            Long subtotal,
            Long gst,
            Long totalAmount,
            String status,
            String classGroup,
            String logoOnUniform,
            String notebookCoverLogo,
            String notebookDeliveryMode,
            String notebookSpineName,
            String stationeryPackType,
            String eventName,
            LocalDate eventDate,
            String designStatus,
            String superadminApprovalStatus,
            LocalDate requiredByDate,
            String estimatedDelivery,
            Long placedBy,
            OffsetDateTime placedAt,
            String notes,
            OffsetDateTime createdAt,
            Long schoolId,
            Long version,
            String createdBy,
            String updatedBy,
            OffsetDateTime vendorPaidAt,
            Long vendorPaidBy,
            String vendorPaymentNotes,
            String schoolName,
            Integer formVersion,
            String pricingStatus,
            /* True for an order placed on its order workflow; one placed before (or of a category without one) keeps the approval flow. */
            Boolean trackerManaged,
            /* The SOP order number (design D10), null for drafts and categories without an order code. */
            String orderNumber,
            /* The category's item code in order numbers (NB, FE ...), null without one. */
            String itemCode,
            /* attributes.workflowStep as JSON, {order, title, total, completed}; null without a workflow report (design D5). */
            @com.fasterxml.jackson.annotation.JsonRawValue String workflowStep) {
        public CatalogOrderRow {
            orderNumber = com.custoking.ims.schoolcoreservice.catalog.domain.OrderNumbers.compact(orderNumber);
        }
        public CatalogOrderRow(String id, String category, String orderData, Long subtotal, Long gst,
                Long totalAmount, String status, String classGroup, String logoOnUniform, String notebookCoverLogo,
                String notebookDeliveryMode, String notebookSpineName, String stationeryPackType, String eventName,
                LocalDate eventDate, String designStatus, String superadminApprovalStatus, LocalDate requiredByDate,
                String estimatedDelivery, Long placedBy, OffsetDateTime placedAt, String notes, OffsetDateTime createdAt,
                Long schoolId, Long version, String createdBy, String updatedBy, OffsetDateTime vendorPaidAt,
                Long vendorPaidBy, String vendorPaymentNotes, String schoolName, Integer formVersion, String pricingStatus,
                Boolean trackerManaged) {
            this(id, category, orderData, subtotal, gst, totalAmount, status, classGroup, logoOnUniform, notebookCoverLogo,
                    notebookDeliveryMode, notebookSpineName, stationeryPackType, eventName, eventDate, designStatus,
                    superadminApprovalStatus, requiredByDate, estimatedDelivery, placedBy, placedAt, notes, createdAt,
                    schoolId, version, createdBy, updatedBy, vendorPaidAt, vendorPaidBy, vendorPaymentNotes, schoolName,
                    formVersion, pricingStatus, trackerManaged, null, null, null);
        }

        public CatalogOrderRow(String id, String category, String orderData, Long subtotal, Long gst,
                Long totalAmount, String status, String classGroup, String logoOnUniform, String notebookCoverLogo,
                String notebookDeliveryMode, String notebookSpineName, String stationeryPackType, String eventName,
                LocalDate eventDate, String designStatus, String superadminApprovalStatus, LocalDate requiredByDate,
                String estimatedDelivery, Long placedBy, OffsetDateTime placedAt, String notes, OffsetDateTime createdAt,
                Long schoolId, Long version, String createdBy, String updatedBy, OffsetDateTime vendorPaidAt,
                Long vendorPaidBy, String vendorPaymentNotes, String schoolName) {
            this(id, category, orderData, subtotal, gst, totalAmount, status, classGroup, logoOnUniform, notebookCoverLogo,
                    notebookDeliveryMode, notebookSpineName, stationeryPackType, eventName, eventDate, designStatus,
                    superadminApprovalStatus, requiredByDate, estimatedDelivery, placedBy, placedAt, notes, createdAt,
                    schoolId, version, createdBy, updatedBy, vendorPaidAt, vendorPaidBy, vendorPaymentNotes, schoolName,
                    1, "NOT_APPLICABLE", false);
        }
    }

    public record PendingCatalogOrderRow(
            String id,
            String category,
            String orderData,
            Long subtotal,
            Long gst,
            Long totalAmount,
            String status,
            String classGroup,
            String logoOnUniform,
            String notebookCoverLogo,
            String notebookDeliveryMode,
            String notebookSpineName,
            String stationeryPackType,
            String eventName,
            LocalDate eventDate,
            String designStatus,
            String superadminApprovalStatus,
            LocalDate requiredByDate,
            String estimatedDelivery,
            Long placedBy,
            OffsetDateTime placedAt,
            String notes,
            OffsetDateTime createdAt,
            Long schoolId,
            Long version,
            String createdBy,
            String updatedBy,
            OffsetDateTime vendorPaidAt,
            Long vendorPaidBy,
            String vendorPaymentNotes,
            String schoolName,
            Integer formVersion,
            String pricingStatus,
            String orderNumber) {
        public PendingCatalogOrderRow {
            orderNumber = com.custoking.ims.schoolcoreservice.catalog.domain.OrderNumbers.compact(orderNumber);
        }
        public PendingCatalogOrderRow(String id, String category, String orderData, Long subtotal, Long gst,
                Long totalAmount, String status, String classGroup, String logoOnUniform, String notebookCoverLogo,
                String notebookDeliveryMode, String notebookSpineName, String stationeryPackType, String eventName,
                LocalDate eventDate, String designStatus, String superadminApprovalStatus, LocalDate requiredByDate,
                String estimatedDelivery, Long placedBy, OffsetDateTime placedAt, String notes, OffsetDateTime createdAt,
                Long schoolId, Long version, String createdBy, String updatedBy, OffsetDateTime vendorPaidAt,
                Long vendorPaidBy, String vendorPaymentNotes, String schoolName, Integer formVersion, String pricingStatus) {
            this(id, category, orderData, subtotal, gst, totalAmount, status, classGroup, logoOnUniform, notebookCoverLogo,
                    notebookDeliveryMode, notebookSpineName, stationeryPackType, eventName, eventDate, designStatus,
                    superadminApprovalStatus, requiredByDate, estimatedDelivery, placedBy, placedAt, notes, createdAt,
                    schoolId, version, createdBy, updatedBy, vendorPaidAt, vendorPaidBy, vendorPaymentNotes, schoolName,
                    formVersion, pricingStatus, null);
        }

        public PendingCatalogOrderRow(String id, String category, String orderData, Long subtotal, Long gst,
                Long totalAmount, String status, String classGroup, String logoOnUniform, String notebookCoverLogo,
                String notebookDeliveryMode, String notebookSpineName, String stationeryPackType, String eventName,
                LocalDate eventDate, String designStatus, String superadminApprovalStatus, LocalDate requiredByDate,
                String estimatedDelivery, Long placedBy, OffsetDateTime placedAt, String notes, OffsetDateTime createdAt,
                Long schoolId, Long version, String createdBy, String updatedBy, OffsetDateTime vendorPaidAt,
                Long vendorPaidBy, String vendorPaymentNotes, String schoolName) {
            this(id, category, orderData, subtotal, gst, totalAmount, status, classGroup, logoOnUniform, notebookCoverLogo,
                    notebookDeliveryMode, notebookSpineName, stationeryPackType, eventName, eventDate, designStatus,
                    superadminApprovalStatus, requiredByDate, estimatedDelivery, placedBy, placedAt, notes, createdAt,
                    schoolId, version, createdBy, updatedBy, vendorPaidAt, vendorPaidBy, vendorPaymentNotes, schoolName,
                    1, "NOT_APPLICABLE");
        }
    }

    public record SupplyOrderRow(
            String code,
            String title,
            String category,
            String items,
            Long amount,
            String status,
            LocalDate orderDate,
            String actionLabel) {
    }

    public record AnnualPlanItemRow(
            String id,
            String termName,
            String category,
            String description,
            String quantity,
            Long estimatedAmount,
            String status,
            String linkedOrderId,
            OffsetDateTime createdAt,
            Long schoolId,
            String academicYearId) {
    }

    public record AnnualPlanEntryRow(
            Long id,
            String termName,
            String category,
            String status,
            String quantity,
            Long amount) {
    }
}
