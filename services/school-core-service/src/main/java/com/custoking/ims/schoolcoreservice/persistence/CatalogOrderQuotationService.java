package com.custoking.ims.schoolcoreservice.persistence;

import com.custoking.ims.schoolcoreservice.catalog.domain.OrderNumbers;
import com.custoking.ims.schoolcoreservice.catalog.domain.QuotationDraft;
import com.custoking.ims.schoolcoreservice.catalog.domain.QuotationMath;
import com.custoking.ims.schoolcoreservice.catalog.domain.QuotationPdf;
import com.custoking.ims.schoolcoreservice.outbox.OutboxWriter;
import com.custoking.ims.schoolcoreservice.persistence.CatalogOrderQuotationRepository.LineRow;
import com.custoking.ims.schoolcoreservice.persistence.CatalogOrderQuotationRepository.QuotationRow;
import com.custoking.ims.schoolcoreservice.security.TenantContext;
import com.custoking.ims.schoolcoreservice.security.TenantScope;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;

import java.math.BigInteger;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * The quotation of one placed catalog order in the six quotation categories (quotation and billing PR 1): staff read a
 * one-time prefill from the order, save versioned drafts whose totals only the server computes ({@link QuotationMath}),
 * mark it sent, and reopen it; the school's admin accepts a sent quotation, or staff accept it on the school's behalf.
 * Acceptance mirrors the agreed total onto the order so its lists, approvals and reporting show it.
 *
 * <p>Staff are Superadmin and Operator Superadmin holding {@code catalog:quote}. Every read and write starts with
 * {@link CatalogOrderFormService#load}, the order checks every order access here begins with (row-level scope, the
 * item-only operator rule, the read scope and the ORDERS module); writes then lock the quotation.
 */
@Service
public class CatalogOrderQuotationService {
    static final Set<String> CATEGORIES = Set.of("NOTEBOOKS", "FLIERS", "FLEX", "BILLBOOKS", "BILL_BOOKS", "STANDEES", "CERTIFICATES");
    static final String NOT_ELIGIBLE = "Quotations apply to notebook, flier, flex, bill book, standee and certificate orders";
    static final String ACCEPTED_EVENT = "catalog-order.quotation-accepted.v1";

    private final JdbcClient jdbc;
    private final CatalogOrderFormService forms;
    private final CatalogOrderQuotationRepository quotations;
    private final CatalogOrderInvoiceRepository invoices;
    private final OutboxWriter outbox;
    private TransactionTemplate reads;

    public CatalogOrderQuotationService(JdbcClient jdbc, CatalogOrderFormService forms, CatalogOrderQuotationRepository quotations,
                                        CatalogOrderInvoiceRepository invoices, OutboxWriter outbox) {
        this.jdbc = jdbc;
        this.forms = forms;
        this.quotations = quotations;
        this.invoices = invoices;
        this.outbox = outbox;
    }

    /** Whether orders of this category are priced through a quotation (and not through the old per-line quote). */
    public static boolean eligible(String categoryCode) {
        return categoryCode != null && CATEGORIES.contains(categoryCode);
    }

    /**
     * Machine read for the order workflow engine (PR 3): whether this order's quotation is accepted, so the Quotation &amp;
     * Billing stage can hold production. There is no user, so the read is explicitly privileged for this one order, as
     * {@link CatalogOrderFormService#draftImagesForTracker} is. An order with no quotation answers a null status; only an
     * unknown order is a 404. MachineCallerFilter admits only the engine's signed service account to the route.
     */
    @Transactional(readOnly = true)
    public Map<String, Object> machineStatus(String orderId) {
        jdbc.sql("SELECT set_config('app.bypass_rls', 'on', true)").query(String.class).single();
        var row = jdbc.sql("""
                SELECT co.status, co.order_details_billing, co.invoice_sent_at, q.status AS quotation_status, co.attributes,
                    co.version, co.category, co.order_selections, co.required_by_date,
                    co.attributes->>'productionProfile' AS production_profile
                FROM catalog.catalog_orders co
                LEFT JOIN catalog.order_quotations q ON q.order_id = co.id
                WHERE co.id = :id
                """).param("id", orderId).query().listOfRows().stream().findFirst()
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Order not found"));
        String status = (String) row.get("quotation_status");
        var view = machineStatusView(orderId, status);
        view.put("orderDetailsBilling", OrderDetailsBilling.required(row));
        boolean invoiceSent = OrderDetailsBilling.required(row) && "INVOICED".equals(status)
                && row.get("invoice_sent_at") != null && !"CANCELLED".equals(row.get("status"));
        view.put("invoiceSent", invoiceSent);
        view.put("orderVersion", row.get("version"));
        view.put("categoryCode", row.get("category"));
        view.put("orderStatus", OrderDetailsBilling.inOrderDetails(row) ? "ORDER_DETAILS" : row.get("status"));
        if (invoiceSent) {
            var lines = forms.lines(orderId);
            view.put("orderedCount", lines.stream().mapToInt(line -> ((Number) line.get("bookCount")).intValue()).sum());
            if ("AWARDS_V1".equals(row.get("production_profile"))) {
                Map<String, Object> production = new LinkedHashMap<>();
                production.put("schemaVersion", 1);
                production.put("categoryCode", row.get("category"));
                production.put("orderSelections", CatalogOrderFormService.map(row.get("order_selections")));
                production.put("requiredByDate", row.get("required_by_date") == null ? null : row.get("required_by_date").toString());
                production.put("lines", lines);
                view.put("productionFacts", production);
            }
        }
        return view;
    }

    /**
     * Applies a reviewed enrolment reserved by Operations. The order version protects a changed commercial record.
     * Repeating the command after a lost response leaves the current enrolment and its actor intact.
     */
    @Transactional
    public void enrollBilling(String orderId, long expectedVersion, long actorId) {
        if (expectedVersion < 1 || actorId < 1) throw bad("Order version and administrator are required");
        jdbc.sql("SELECT set_config('app.bypass_rls', 'on', true)").query(String.class).single();
        var order = jdbc.sql("SELECT * FROM catalog.catalog_orders WHERE id = :id FOR UPDATE")
                .param("id", orderId).query().listOfRows().stream().findFirst()
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Order not found"));
        if (OrderDetailsBilling.required(order)) return;
        if (number(order.get("version")) != expectedVersion) throw conflict("Order changed after billing review");
        if (!OrderDetailsBilling.inOrderDetails(order) || !OrderDetailsBilling.supports(string(order.get("category")))
                || !Boolean.TRUE.equals(CatalogOrderFormService.map(order.get("attributes")).get("trackerManaged"))) {
            throw conflict("Only an eligible order still in Order Details can be enrolled");
        }
        var quotation = quotations.find(orderId, true);
        if (invoices.findByOrder(orderId).isPresent()
                || (quotation.isPresent() && !"DRAFT".equals(quotation.get().status()))) {
            throw conflict("Resolve the prior quotation or issued invoice before enrolling");
        }
        jdbc.sql("""
                UPDATE catalog.catalog_orders SET order_details_billing = true, subtotal = 0, gst = 0, total_amount = 0,
                    quoted_at = NULL, quoted_by = NULL, pricing_status = 'PENDING_PRICING',
                    quotation_review_required = :review, updated_by = :actor, version = version + 1 WHERE id = :id
                """).param("review", quotation.isPresent()).param("actor", Long.toString(actorId)).param("id", orderId).update();
    }

    /** The machine status body: {@code accepted} is true once the school has agreed, which an invoice keeps. */
    public static Map<String, Object> machineStatusView(String orderId, String status) {
        Map<String, Object> view = new LinkedHashMap<>();
        view.put("orderId", orderId);
        view.put("status", status);
        view.put("accepted", "ACCEPTED".equals(status) || "INVOICED".equals(status));
        return view;
    }

    /**
     * The quotation as the caller may see it. Staff see it at any status, and the one-time prefill while none is saved;
     * school users see it once it is no longer a draft, and never the prefill. {@code invoice} is the order's invoice summary
     * once one is issued (see {@link CatalogOrderInvoiceService}), else null. {@code capabilities} says what the caller may do next.
     */
    @Transactional(readOnly = true)
    public Map<String, Object> view(String orderId) {
        TenantScope.requirePermissionIfAuthenticated("order:read");
        Map<String, Object> order = forms.load(orderId, false);
        requireEligible(order);
        boolean intake = OrderDetailsBilling.required(order);
        boolean coordinator = intake && OrderDetailsBilling.canCoordinate();
        boolean staff = staff() || coordinator;
        Optional<QuotationRow> found = quotations.find(orderId, false);
        QuotationRow row = found.orElse(null);
        List<LineRow> lines = row == null ? List.of() : quotations.lines(orderId);
        boolean visible = row != null && (staff || !"DRAFT".equals(row.status()));
        boolean writable = writable(order) && (!intake || OrderDetailsBilling.isOpen(order));
        String status = row == null ? null : row.status();
        boolean open = "DRAFT".equals(status) || "SENT".equals(status);
        boolean priced = row != null && !lines.isEmpty() && row.grandTotalPaise() > 0;
        Optional<CatalogOrderInvoiceRepository.InvoiceRow> invoice = visible ? invoices.findByOrder(orderId) : Optional.empty();

        Map<String, Object> capabilities = new LinkedHashMap<>();
        capabilities.put("edit", staff && TenantContext.get().isOperatorSuperAdmin() && writable && (row == null || open));
        boolean review = Boolean.TRUE.equals(order.get("quotation_review_required"));
        capabilities.put("send", (intake ? coordinator && !review : staff) && writable && open && priced);
        if (intake) capabilities.put("editOrderDetails", coordinator && writable && invoice.isEmpty()
                && !Boolean.TRUE.equals(CatalogOrderFormService.map(order.get("attributes")).get("trackerPending")));
        capabilities.put("accept", !staff && schoolAcceptor() && writable && "SENT".equals(status));
        capabilities.put("acceptOnBehalf", writable && priced && (intake
                ? coordinator && "SENT".equals(status) : staff && permitted("order:approve") && open));
        capabilities.put("reopen", (intake ? coordinator : staff) && writable && ("SENT".equals(status) || "ACCEPTED".equals(status)));
        capabilities.put("download", visible);
        capabilities.put("issueInvoice", (intake ? coordinator : CatalogOrderInvoiceService.mayIssue()) && writable && "ACCEPTED".equals(status) && invoice.isEmpty());
        capabilities.put("downloadInvoice", invoice.isPresent() && CatalogOrderInvoiceService.mayDownload(order));
        capabilities.put("markPaid", invoice.isPresent() && CatalogOrderInvoiceService.mayIssue());
        if (intake) {
            capabilities.put("markInvoiceSent", coordinator && writable && invoice.isPresent() && order.get("invoice_sent_at") == null);
        }

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("orderId", orderId);
        result.put("orderNumber", order.get("order_number") == null ? null : OrderNumbers.compact(string(order.get("order_number"))));
        result.put("categoryCode", string(order.get("category")));
        result.put("applicable", true);
        if (intake) {
            result.put("orderDetailsBilling", true);
            result.put("quotationReviewRequired", review);
            Object sent = order.get("invoice_sent_at");
            result.put("invoiceSentAt", sent == null ? null : sent.toString());
        }
        result.put("quotation", visible ? quotationView(row, lines) : null);
        result.put("prefill", staff && row == null ? prefill(order) : null);
        result.put("invoice", invoice.map(CatalogOrderInvoiceService::summary).orElse(null));
        result.put("capabilities", capabilities);
        return result;
    }

    /** The rendered quotation and the order number (or id) its file name is made from. */
    public record PdfFile(byte[] bytes, String name) { }

    /** Configured by Spring; {@link #pdf} refuses to run without it (as {@code CatalogOrderFormService.exportDetails} does), so the read can never silently lose its read-only transaction. */
    @Autowired(required = false)
    public void configureTransactions(PlatformTransactionManager manager) {
        this.reads = new TransactionTemplate(manager);
        this.reads.setReadOnly(true);
    }

    /**
     * The quotation PDF: staff at any status, school users of the order only once it is no longer a draft, and nobody when none
     * exists (404). The data is read in a read-only transaction that closes before the document is rendered.
     */
    public PdfFile pdf(String orderId) {
        if (reads == null || TransactionSynchronizationManager.isActualTransactionActive()) {
            throw new IllegalStateException("The quotation PDF must start outside a transaction with transaction support configured");
        }
        QuotationPdf.QuotationDocument document = reads.execute(status -> snapshot(orderId));
        String name = document.orderNumber() == null || document.orderNumber().isBlank() ? document.orderId() : document.orderNumber();
        try {
            return new PdfFile(QuotationPdf.render(document), name);
        } catch (IllegalArgumentException unrenderable) {
            throw bad(unrenderable.getMessage());
        }
    }

    private QuotationPdf.QuotationDocument snapshot(String orderId) {
        TenantScope.requirePermissionIfAuthenticated("order:read");
        Map<String, Object> order = forms.load(orderId, false);
        requireEligible(order);
        QuotationRow row = quotations.find(orderId, false)
                .filter(found -> staff() || (OrderDetailsBilling.required(order) && OrderDetailsBilling.canCoordinate())
                        || !"DRAFT".equals(found.status()))
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "No quotation for this order"));
        OffsetDateTime stamp = row.sentAt() != null ? row.sentAt() : row.updatedAt() != null ? row.updatedAt() : row.createdAt();
        return new QuotationPdf.QuotationDocument(quotations.sellerProfile(),
                order.get("order_number") == null ? null : OrderNumbers.compact(string(order.get("order_number"))), orderId, row.status(),
                stamp == null ? null : stamp.atZoneSameInstant(java.time.ZoneId.of("Asia/Kolkata")).toLocalDate(),
                new QuotationPdf.Buyer(row.buyerName(), row.buyerCode(), row.billingAddress(), row.buyerGstin()),
                quotations.lines(orderId), new QuotationMath.Totals(row.subtotalPaise(), row.discountValuePaise(), row.taxablePaise(),
                        row.cgstPaise(), row.sgstPaise(), row.igstPaise(), row.gstTotalPaise(), row.shippingPaise(), row.grandTotalPaise()),
                row.gstMode(), row.gstRate(), row.notes());
    }

    /**
     * Creates the quotation ({@code version} null) or replaces a draft or sent one ({@code version} the stored one); a sent
     * quotation returns to draft. Totals come from the server's formula; any totals in the body are ignored.
     */
    @Transactional
    public void save(String orderId, Map<String, Object> body) {
        TenantScope.requireOperatorSuperAdmin();
        TenantScope.requirePermissionIfAuthenticated("catalog:quote");
        Map<String, Object> order = writableOrder(orderId);
        if (body == null) throw bad("A quotation body is required");
        Long expected = optionalVersion(body.get("version"));
        QuotationDraft draft;
        try {
            draft = QuotationDraft.parse(body);
        } catch (IllegalArgumentException invalid) {
            throw bad(invalid.getMessage());
        }
        QuotationMath.Totals totals;
        try {
            totals = QuotationMath.compute(draft.lines().stream().map(line -> new QuotationMath.Line(line.quantity(), line.ratePaise())).toList(),
                    draft.discountBasisPoints(), draft.discountPaise(), draft.gstMode(), draft.gstRate(), draft.shippingPaise());
        } catch (ArithmeticException overflow) {
            throw bad("The quotation total exceeds the supported amount");
        }
        quotations.upsert(orderId, number(order.get("school_id")), draft, totals, actor(), expected);
        if (OrderDetailsBilling.required(order)) {
            jdbc.sql("UPDATE catalog.catalog_orders SET quotation_review_required = false WHERE id = :id")
                    .param("id", orderId).update();
        }
    }

    @Transactional
    public void editOrderDetails(String orderId, Map<String, Object> request) {
        OrderDetailsBilling.requireCoordinator();
        Map<String, Object> order = writableOrder(orderId);
        if (!OrderDetailsBilling.isOpen(order)) throw conflict("This order does not have editable first-stage billing");
        if (Boolean.TRUE.equals(CatalogOrderFormService.map(order.get("attributes")).get("trackerPending"))) {
            throw conflict("The workflow is still starting. Reload before changing the placed order.");
        }
        if (invoices.findByOrder(orderId).isPresent()) throw conflict("Order Details are locked by the issued invoice");
        quotations.find(orderId, true).ifPresent(row -> {
            if ("SENT".equals(row.status()) || "ACCEPTED".equals(row.status())) {
                quotations.reopen(orderId, actor(), row.version());
            }
        });
        forms.updateOrderDetails(order, request);
    }

    /** Records that staff sent the quotation to the school (nothing is sent from here); a priced draft or a re-send. */
    @Transactional
    public void send(String orderId, long version) {
        Map<String, Object> order = writableOrder(orderId);
        requireCoordinatorOrLegacyStaff(order);
        if (Boolean.TRUE.equals(order.get("quotation_review_required"))) {
            throw conflict("Operator Superadmin must save updated quotation pricing after the order changed");
        }
        QuotationRow row = lockedQuotation(orderId, version);
        if ("DRAFT".equals(row.status()) || "SENT".equals(row.status())) requirePriced(row);
        quotations.markSent(orderId, actor(), version);
    }

    /**
     * Accepts the quotation: staff on the school's behalf from draft or sent, or the school's admin (ADMIN or SCHOOL_ADMIN
     * with {@code order:approve}, of the order's own school) from sent. Mirrors the agreed total onto the order.
     */
    @Transactional
    public void accept(String orderId, long version, String note) {
        Map<String, Object> order = writableOrder(orderId);
        boolean intake = OrderDetailsBilling.required(order);
        boolean onBehalf = intake ? OrderDetailsBilling.canCoordinate() : staff();
        if (!onBehalf) requireSchoolAcceptor();
        if (!intake || !onBehalf) TenantScope.requirePermissionIfAuthenticated("order:approve");
        QuotationRow row = lockedQuotation(orderId, version);
        if (intake && !"SENT".equals(row.status())) {
            throw conflict("Record the quotation PDF as sent before confirming the school's approval");
        }
        if (intake && onBehalf && (note == null || note.isBlank())) {
            throw bad("Record how and when the school confirmed the order");
        }
        requirePriced(row);
        String via = onBehalf ? "ON_BEHALF" : "SCHOOL";
        try {
            quotations.markAccepted(orderId, actor(), version, via, note);
        } catch (IllegalArgumentException invalid) {
            throw bad(invalid.getMessage());
        }
        QuotationRow accepted = quotations.find(orderId, false).orElseThrow();
        long gst = accepted.gstTotalPaise();
        long grand = accepted.grandTotalPaise();
        jdbc.sql("""
                UPDATE catalog.catalog_orders SET subtotal = :subtotal, gst = :gst, total_amount = :total,
                    pricing_status = 'QUOTED', quoted_at = now(), quoted_by = :actor,
                    updated_by = :actorString, version = version + 1 WHERE id = :id
                """).param("id", orderId).param("subtotal", grand - gst).param("gst", gst).param("total", grand)
                .param("actor", actor()).param("actorString", String.valueOf(actor())).update();
        long schoolId = number(order.get("school_id"));
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("orderId", orderId);
        payload.put("schoolId", schoolId);
        payload.put("actorId", actor());
        payload.put("via", via);
        payload.put("grandTotalPaise", grand);
        payload.put("gstTotalPaise", gst);
        outbox.append(ACCEPTED_EVENT, "CatalogOrderQuotationAccepted:" + orderId + ":" + accepted.version(), "CatalogOrder",
                orderId, schoolId, payload);
        forms.emit(orderId);
    }

    /**
     * Returns a sent or accepted quotation to draft for editing (an invoiced one cannot be reopened). Reopening an accepted
     * quotation takes the agreed total off the order again, so no list or approval shows an amount nobody has agreed.
     */
    @Transactional
    public void reopen(String orderId, long version) {
        Map<String, Object> order = writableOrder(orderId);
        requireCoordinatorOrLegacyStaff(order);
        QuotationRow row = lockedQuotation(orderId, version);
        boolean wasAccepted = "ACCEPTED".equals(row.status());
        quotations.reopen(orderId, actor(), version);
        if (wasAccepted) {
            jdbc.sql("""
                    UPDATE catalog.catalog_orders SET subtotal = 0, gst = 0, total_amount = 0, pricing_status = 'PENDING_PRICING',
                        updated_by = :actorString, version = version + 1 WHERE id = :id
                    """).param("id", orderId).param("actorString", String.valueOf(actor())).update();
            forms.emit(orderId);
        }
    }

    private Map<String, Object> writableOrder(String orderId) {
        Map<String, Object> order = forms.load(orderId, true);
        requireEligible(order);
        if (!writable(order) || (OrderDetailsBilling.required(order) && !OrderDetailsBilling.isOpen(order))) {
            throw conflict("The quotation cannot change while the order is " + string(order.get("status")));
        }
        return order;
    }

    private QuotationRow lockedQuotation(String orderId, long version) {
        QuotationRow row = quotations.find(orderId, true)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "No quotation for this order"));
        CatalogOrderQuotationRepository.requireVersion(row, version);
        return row;
    }

    private Map<String, Object> prefill(Map<String, Object> order) {
        String orderId = string(order.get("id"));
        Map<String, Object> definition = CatalogOrderFormService.map(order.get("form_snapshot"));
        String categoryLabel = jdbc.sql("SELECT label FROM catalog.product_categories WHERE code = :code")
                .param("code", string(order.get("category"))).query(String.class).optional().filter(label -> !label.isBlank())
                .orElse(string(order.get("category")));
        List<Map<String, Object>> lines = new ArrayList<>();
        List<QuotationMath.Line> amounts = new ArrayList<>();
        for (Map<String, Object> line : forms.lines(orderId)) {
            String description = CatalogOrderFormService.lineLabel(inGroupOrder(line, definition), definition).strip();
            if (description.isEmpty()) description = categoryLabel;
            if (description.length() > 300) description = description.substring(0, 300).strip();
            long quantity = number(line.get("bookCount"));
            long rate = line.get("unitPricePaise") == null ? 0 : number(line.get("unitPricePaise"));
            Map<String, Object> entry = new LinkedHashMap<>();
            entry.put("lineNo", lines.size() + 1);
            entry.put("description", description);
            entry.put("quantity", quantity);
            entry.put("ratePaise", rate);
            entry.put("amountPaise", Math.multiplyExact(quantity, rate));
            lines.add(entry);
            amounts.add(new QuotationMath.Line(quantity, rate));
        }
        Map<String, Object> school = jdbc.sql("SELECT name, short_code, city, state FROM tenant_school.schools WHERE id = :id")
                .param("id", order.get("school_id")).query().listOfRows().stream().findFirst().orElse(Map.of());
        String address = String.join(", ", java.util.stream.Stream.of(string(school.get("city")).strip(), string(school.get("state")).strip())
                .filter(part -> !part.isEmpty()).toList());
        Map<String, Object> buyer = new LinkedHashMap<>();
        buyer.put("name", string(school.get("name")).strip());
        buyer.put("code", string(school.get("short_code")).strip());
        buyer.put("billingAddress", address);
        buyer.put("gstin", "");
        Map<String, Object> prefill = new LinkedHashMap<>();
        prefill.put("buyer", buyer);
        prefill.put("lines", lines);
        prefill.put("discountBasisPoints", 0L);
        prefill.put("discountPaise", 0L);
        prefill.put("shippingPaise", 0L);
        prefill.put("gstMode", "NONE");
        prefill.put("gstRate", 0);
        prefill.put("notes", "");
        prefill.put("totals", totals(QuotationMath.compute(amounts, 0, 0, "NONE", 0, 0)));
        return prefill;
    }

    /**
     * The persisted line with its selections in the form's group order, the order the line was normalised in when it was
     * saved (a jsonb column does not keep key order), so the label matches the one the order screen lists.
     */
    private static Map<String, Object> inGroupOrder(Map<String, Object> line, Map<String, Object> definition) {
        Map<String, Object> stored = CatalogOrderFormService.map(line.get("optionSelections"));
        Map<String, Object> ordered = new LinkedHashMap<>();
        if (definition.get("groups") instanceof List<?> groups) {
            for (Object group : groups) {
                String code = string(CatalogOrderFormService.map(group).get("code"));
                if (stored.containsKey(code)) ordered.put(code, stored.get(code));
            }
        }
        stored.forEach(ordered::putIfAbsent);
        Map<String, Object> copy = new LinkedHashMap<>(line);
        copy.put("optionSelections", ordered);
        return copy;
    }

    /** The quotation's view; the invoice snapshot takes its buyer, lines and totals from it, so both use the same field names. */
    static Map<String, Object> quotationView(QuotationRow row, List<LineRow> lines) {
        Map<String, Object> buyer = new LinkedHashMap<>();
        buyer.put("name", row.buyerName());
        buyer.put("code", row.buyerCode());
        buyer.put("billingAddress", row.billingAddress());
        buyer.put("gstin", row.buyerGstin());
        Map<String, Object> view = new LinkedHashMap<>();
        view.put("status", row.status());
        view.put("version", row.version());
        view.put("buyer", buyer);
        view.put("lines", lines.stream().map(line -> {
            Map<String, Object> entry = new LinkedHashMap<>();
            entry.put("lineNo", line.lineNo());
            entry.put("description", line.description());
            entry.put("quantity", line.quantity());
            entry.put("ratePaise", line.ratePaise());
            entry.put("amountPaise", line.amountPaise());
            return entry;
        }).toList());
        view.put("discountBasisPoints", row.discountBasisPoints());
        view.put("discountPaise", row.discountPaise());
        view.put("shippingPaise", row.shippingPaise());
        view.put("gstMode", row.gstMode());
        view.put("gstRate", row.gstRate());
        view.put("notes", row.notes());
        view.put("totals", totals(new QuotationMath.Totals(row.subtotalPaise(), row.discountValuePaise(), row.taxablePaise(),
                row.cgstPaise(), row.sgstPaise(), row.igstPaise(), row.gstTotalPaise(), row.shippingPaise(), row.grandTotalPaise())));
        view.put("sentAt", instant(row.sentAt()));
        view.put("sentBy", row.sentBy());
        view.put("acceptedAt", instant(row.acceptedAt()));
        view.put("acceptedBy", row.acceptedBy());
        view.put("acceptedVia", row.acceptedVia());
        view.put("acceptNote", row.acceptNote());
        view.put("updatedAt", instant(row.updatedAt()));
        return view;
    }

    private static Map<String, Object> totals(QuotationMath.Totals totals) {
        Map<String, Object> view = new LinkedHashMap<>();
        view.put("subtotalPaise", totals.subtotalPaise());
        view.put("discountValuePaise", totals.discountValuePaise());
        view.put("taxablePaise", totals.taxablePaise());
        view.put("cgstPaise", totals.cgstPaise());
        view.put("sgstPaise", totals.sgstPaise());
        view.put("igstPaise", totals.igstPaise());
        view.put("gstTotalPaise", totals.gstTotalPaise());
        view.put("shippingPaise", totals.shippingPaise());
        view.put("grandTotalPaise", totals.grandTotalPaise());
        return view;
    }

    /** Send, and staff acceptance straight from a draft, need at least one line and a total above zero. */
    private void requirePriced(QuotationRow row) {
        if (quotations.lines(row.orderId()).isEmpty() || row.grandTotalPaise() <= 0) {
            throw conflict("Add at least one line and a total above zero before the quotation is sent or accepted");
        }
    }

    private static void requireEligible(Map<String, Object> order) {
        if (!eligibleOrder(order)) throw conflict(NOT_ELIGIBLE);
    }

    static boolean eligibleOrder(Map<String, Object> order) {
        String category = string(order.get("category"));
        return eligible(category) || (OrderDetailsBilling.required(order) && OrderDetailsBilling.supports(category));
    }

    private static void requireCoordinatorOrLegacyStaff(Map<String, Object> order) {
        if (OrderDetailsBilling.required(order)) OrderDetailsBilling.requireCoordinator();
        else requireStaff();
    }

    /** A placed order that is not cancelled: a draft has nothing to quote yet and a cancelled order is closed. */
    static boolean writable(Map<String, Object> order) {
        String status = string(order.get("status"));
        return !"DRAFT".equals(status) && !"CANCELLED".equals(status);
    }

    private static void requireStaff() {
        TenantScope.requireOrderAdministrator();
        TenantScope.requirePermissionIfAuthenticated("catalog:quote");
    }

    /** Superadmin or Operator Superadmin with {@code catalog:quote} (capped by the Superadmin role policy). */
    private static boolean staff() {
        return TenantContext.get().isPlatformOrderAdmin() && permitted("catalog:quote");
    }

    /**
     * The school's own admin: role ADMIN or SCHOOL_ADMIN with {@code order:approve}. Which school is checked by
     * {@link CatalogOrderFormService#load}. ({@code TenantScope.requireSchoolAdmin} also admits Operator Superadmin, so it is
     * not used here: staff accept on the school's behalf, not as the school.)
     */
    private static boolean schoolAcceptor() {
        String role = TenantContext.get().role();
        return role != null && (role.equalsIgnoreCase("ADMIN") || role.equalsIgnoreCase("SCHOOL_ADMIN")) && permitted("order:approve");
    }

    private static void requireSchoolAcceptor() {
        if (!schoolAcceptor()) throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Only the school's admin can accept this quotation");
    }

    private static boolean permitted(String permission) {
        try {
            TenantScope.requirePermissionIfAuthenticated(permission);
            return true;
        } catch (ResponseStatusException refused) {
            return false;
        }
    }

    /** A JSON whole number, or null for a first save. */
    private static Long optionalVersion(Object value) {
        if (value == null) return null;
        if (value instanceof Integer || value instanceof Long || value instanceof Short || value instanceof Byte) return ((Number) value).longValue();
        if (value instanceof BigInteger big && big.bitLength() <= 63) return big.longValue();
        throw bad("version must be a whole number");
    }

    private static long actor() {
        Long user = TenantContext.get().userId();
        if (user == null) throw new ResponseStatusException(HttpStatus.FORBIDDEN, "authenticated user required");
        return user;
    }

    private static String instant(OffsetDateTime value) { return value == null ? null : value.toInstant().toString(); }
    private static long number(Object value) { return ((Number) value).longValue(); }
    private static String string(Object value) { return value == null ? "" : String.valueOf(value); }
    private static ResponseStatusException bad(String message) { return new ResponseStatusException(HttpStatus.BAD_REQUEST, message); }
    private static ResponseStatusException conflict(String message) { return new ResponseStatusException(HttpStatus.CONFLICT, message); }
}
