package com.custoking.ims.schoolcoreservice.persistence;

import com.custoking.ims.schoolcoreservice.catalog.domain.InvoiceNumber;
import com.custoking.ims.schoolcoreservice.catalog.domain.InvoicePdf;
import com.custoking.ims.schoolcoreservice.catalog.domain.OrderNumbers;
import com.custoking.ims.schoolcoreservice.outbox.OutboxWriter;
import com.custoking.ims.schoolcoreservice.persistence.CatalogOrderInvoiceRepository.InvoiceRow;
import com.custoking.ims.schoolcoreservice.persistence.CatalogOrderQuotationRepository.QuotationRow;
import com.custoking.ims.schoolcoreservice.persistence.CatalogOrderQuotationRepository.SellerProfile;
import com.custoking.ims.schoolcoreservice.security.TenantContext;
import com.custoking.ims.schoolcoreservice.security.TenantScope;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;

import java.math.BigInteger;
import java.time.Clock;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * The GST tax invoice of an order whose quotation was accepted (quotation and billing PR 2): Operator Superadmin issues it,
 * which numbers it {@code CK/<financial year>/<sequence>} by the Indian date, freezes a snapshot of seller, buyer, lines and
 * totals, and marks the quotation INVOICED in the same transaction; Operator Superadmin then sets its payment status and keeps
 * Custoking's seller details. One invoice per order.
 *
 * <p>Issue, payment status and seller details need the Operator Superadmin role and {@code invoice:create}; reading the seller
 * details needs the role and {@code invoice:read}. Superadmin is refused whatever it holds: identity seeds give SUPERADMIN
 * {@code invoice:create}, so the role, not the permission, is the rule.
 */
@Service
public class CatalogOrderInvoiceService {
    static final String ISSUED_EVENT = "catalog-order.invoice-issued.v1";
    static final Set<String> PAYMENT_STATUSES = Set.of("AWAITING_PAYMENT", "PAID");
    private static final Pattern GSTIN = Pattern.compile("^[0-9]{2}[A-Z]{5}[0-9]{4}[A-Z][1-9A-Z]Z[0-9A-Z]$");
    private static final Pattern PAN = Pattern.compile("^[A-Z]{5}[0-9]{4}[A-Z]$");
    private static final Pattern IFSC = Pattern.compile("^[A-Z]{4}0[A-Z0-9]{6}$");

    private final CatalogOrderFormService forms;
    private final CatalogOrderQuotationRepository quotations;
    private final CatalogOrderInvoiceRepository invoices;
    private final OutboxWriter outbox;
    private final ObjectMapper json;
    private final Clock clock;
    private TransactionTemplate reads;

    @Autowired
    public CatalogOrderInvoiceService(CatalogOrderFormService forms, CatalogOrderQuotationRepository quotations,
                                      CatalogOrderInvoiceRepository invoices, OutboxWriter outbox, ObjectMapper json) {
        this(forms, quotations, invoices, outbox, json, Clock.systemUTC());
    }

    /** With a given clock, so tests can issue on a chosen Indian date. */
    CatalogOrderInvoiceService(CatalogOrderFormService forms, CatalogOrderQuotationRepository quotations,
                               CatalogOrderInvoiceRepository invoices, OutboxWriter outbox, ObjectMapper json, Clock clock) {
        this.forms = forms;
        this.quotations = quotations;
        this.invoices = invoices;
        this.outbox = outbox;
        this.json = json;
        this.clock = clock;
    }

    /**
     * Issues the invoice of an accepted quotation ({@code version} the quotation's current version): issue date today in
     * India, due date that plus the seller's default due days. The order and then the quotation are locked first, so two
     * simultaneous issues run one after the other and the second finds the quotation INVOICED (409). Returns the summary.
     */
    @Transactional
    public Map<String, Object> issue(String orderId, long version) {
        Map<String, Object> order = forms.load(orderId, true);
        boolean intake = OrderDetailsBilling.required(order);
        if (intake) {
            OrderDetailsBilling.requireCoordinator();
            if (!OrderDetailsBilling.isOpen(order)) throw conflict("The invoice must be issued in Order Details");
        } else {
            requireIssuer();
        }
        if (!CatalogOrderQuotationService.eligibleOrder(order)) throw conflict(CatalogOrderQuotationService.NOT_ELIGIBLE);
        if (!CatalogOrderQuotationService.writable(order)) {
            throw conflict("An invoice cannot be issued while the order is " + string(order.get("status")));
        }
        QuotationRow row = quotations.find(orderId, true)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "No quotation for this order"));
        if ("INVOICED".equals(row.status()) || invoices.findByOrder(orderId).isPresent()) throw conflict("This order already has an invoice");
        CatalogOrderQuotationRepository.requireVersion(row, version);
        if (!"ACCEPTED".equals(row.status())) throw conflict("Only an accepted quotation can be invoiced; this one is " + row.status());
        if (intake && row.sentAt() == null) throw conflict("The school's confirmation must follow a sent quotation");

        SellerProfile seller = quotations.sellerProfile();
        LocalDate issuedOn = InvoiceNumber.indianDate(clock.instant());
        LocalDate dueOn = issuedOn.plusDays(seller.defaultDueDays());
        String financialYear = InvoiceNumber.financialYear(issuedOn);
        UUID id = UUID.randomUUID();
        long actor = actor();
        String orderNumber = order.get("order_number") == null ? null : OrderNumbers.compact(string(order.get("order_number")));

        Map<String, Object> quotation = CatalogOrderQuotationService.quotationView(row, quotations.lines(orderId));
        Map<String, Object> snapshot = new LinkedHashMap<>();
        snapshot.put("invoiceNumber", null);   // taken below, once the invoice is known to print
        snapshot.put("financialYear", financialYear);
        snapshot.put("issuedOn", issuedOn.toString());
        snapshot.put("dueOn", dueOn.toString());
        snapshot.put("orderId", orderId);
        snapshot.put("orderNumber", orderNumber);
        snapshot.put("schoolId", row.schoolId());
        snapshot.put("quotationVersion", row.version());
        snapshot.put("seller", sellerView(seller));
        snapshot.put("buyer", quotation.get("buyer"));
        snapshot.put("lines", quotation.get("lines"));
        snapshot.put("discountBasisPoints", row.discountBasisPoints());
        snapshot.put("discountPaise", row.discountPaise());
        snapshot.put("gstMode", row.gstMode());
        snapshot.put("gstRate", row.gstRate());
        snapshot.put("notes", row.notes());
        snapshot.put("totals", quotation.get("totals"));
        requirePrintable(snapshot, financialYear);
        long sequence = invoices.nextSequence(financialYear);
        String number = InvoiceNumber.format(financialYear, sequence);
        snapshot.put("invoiceNumber", number);

        InvoiceRow invoice = new InvoiceRow(id, orderId, row.schoolId(), number, financialYear, sequence, issuedOn, dueOn,
                json.writeValueAsString(snapshot), row.gstTotalPaise(), row.grandTotalPaise(), "AWAITING_PAYMENT", null, null, actor, null);
        try {
            invoices.insert(invoice);
        } catch (DuplicateKeyException raced) {
            throw conflict("This order's invoice was issued meanwhile; reload and try again");
        }
        quotations.markInvoiced(orderId, actor, version);

        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("orderId", orderId);
        payload.put("schoolId", row.schoolId());
        payload.put("invoiceId", id.toString());
        payload.put("invoiceNumber", number);
        payload.put("grandTotalPaise", row.grandTotalPaise());
        payload.put("gstTotalPaise", row.gstTotalPaise());
        payload.put("actorId", actor);
        outbox.append(ISSUED_EVENT, "CatalogOrderInvoiceIssued:" + orderId, "CatalogOrder", orderId, row.schoolId(), payload);
        return summary(invoice);
    }

    /** Records a manual WhatsApp share of the exact immutable PDF the Operator downloaded. */
    @Transactional
    public void markSent(String orderId, String expectedInvoiceId) {
        OrderDetailsBilling.requireCoordinator();
        UUID expected = invoiceId(expectedInvoiceId);
        Map<String, Object> order = forms.load(orderId, true);
        if (!OrderDetailsBilling.required(order)) throw conflict("This order does not use first-stage billing");
        InvoiceRow invoice = invoices.findByOrder(orderId)
                .orElseThrow(() -> conflict("Lock the order and generate the invoice before recording that it was sent"));
        if (!expected.equals(invoice.id())) throw conflict("The invoice changed; reload and download the current invoice");
        if (order.get("invoice_sent_at") != null) return;
        if (!OrderDetailsBilling.isOpen(order)) throw conflict("The invoice must be marked sent in Order Details");
        forms.markInvoiceSent(orderId, actor());
    }

    /**
     * Sets the invoice's payment status, AWAITING_PAYMENT or PAID: PAID records now and the caller, AWAITING_PAYMENT clears
     * both. Setting the current status again changes nothing and returns the invoice as it is.
     */
    @Transactional
    public Map<String, Object> setPaymentStatus(String invoiceId, String paymentStatus) {
        requireIssuer();
        String status = paymentStatus == null ? "" : paymentStatus.trim().toUpperCase(Locale.ROOT);
        if (!PAYMENT_STATUSES.contains(status)) throw bad("paymentStatus must be AWAITING_PAYMENT or PAID");
        UUID id = invoiceId(invoiceId);
        InvoiceRow row = invoices.find(id, true).orElseThrow(CatalogOrderInvoiceService::invoiceNotFound);
        if (!status.equals(row.paymentStatus())) {
            boolean paid = "PAID".equals(status);
            invoices.updatePaymentStatus(id, status, paid ? OffsetDateTime.ofInstant(clock.instant(), ZoneOffset.UTC) : null,
                    paid ? actor() : null);
            row = invoices.find(id, false).orElseThrow(CatalogOrderInvoiceService::invoiceNotFound);
        }
        Map<String, Object> view = summary(row);
        view.put("orderId", row.orderId());
        view.put("paidAt", row.paidAt() == null ? null : row.paidAt().toInstant().toString());
        view.put("paidBy", row.paidBy());
        return view;
    }

    /** Configured by Spring; {@link #pdf} refuses to run without it, as {@code CatalogOrderQuotationService.pdf} does. */
    @Autowired(required = false)
    public void configureTransactions(PlatformTransactionManager manager) {
        this.reads = new TransactionTemplate(manager);
        this.reads.setReadOnly(true);
    }

    /**
     * The invoice PDF of an order, printed only from the snapshot frozen at issue: Operator Superadmin, or the order's own
     * school's users who read orders (see {@link #mayDownload}); 404 while the order has none. The snapshot is read in a
     * read-only transaction that closes before the document is rendered. The file name is the invoice number.
     */
    public CatalogOrderQuotationService.PdfFile pdf(String orderId) {
        if (reads == null || TransactionSynchronizationManager.isActualTransactionActive()) {
            throw new IllegalStateException("The invoice PDF must start outside a transaction with transaction support configured");
        }
        InvoicePdf.InvoiceDocument document = reads.execute(status -> document(orderId));
        try {
            return new CatalogOrderQuotationService.PdfFile(InvoicePdf.render(document), document.invoiceNumber());
        } catch (IllegalArgumentException unrenderable) {
            throw bad(unrenderable.getMessage());
        }
    }

    private InvoicePdf.InvoiceDocument document(String orderId) {
        TenantScope.requirePermissionIfAuthenticated("order:read");
        Map<String, Object> order = forms.load(orderId, false);
        if (!mayDownload(order)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "You do not have access to this order's invoice PDF");
        }
        InvoiceRow invoice = invoices.findByOrder(orderId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "No invoice for this order"));
        return InvoicePdf.fromSnapshot(json.readValue(invoice.snapshot(), new TypeReference<Map<String, Object>>() { }));
    }

    /**
     * The newest invoices first, at most {@code limit} (1 to 500, as the billing invoice list), each with its order, school, dates,
     * totals and payment status, for the Invoices screen. Operator Superadmin with {@code invoice:read}.
     */
    @Transactional(readOnly = true)
    public List<Map<String, Object>> list(int limit) {
        requireReader();
        return invoices.list(Math.max(1, Math.min(limit, 500)));
    }

    /**
     * {@code count}, {@code totalPaise}, {@code paidPaise}, {@code awaitingPaise} over every invoice, and {@code issuedThisMonth},
     * the invoices issued in the current calendar month in India (by this service's clock). Operator Superadmin with
     * {@code invoice:read}.
     */
    @Transactional(readOnly = true)
    public Map<String, Object> stats() {
        requireReader();
        LocalDate monthStart = InvoiceNumber.indianDate(clock.instant()).withDayOfMonth(1);
        return invoices.stats(monthStart, monthStart.plusMonths(1));
    }

    /** Custoking's seller details as stored, with the version an update must carry. */
    @Transactional(readOnly = true)
    public Map<String, Object> sellerProfile() {
        requireReader();
        return sellerView(quotations.sellerProfile());
    }

    /**
     * Replaces the seller details ({@code version} the stored one; stale is a 409). Text is trimmed and kept as given: an empty
     * field stays empty, nothing is filled in. GSTIN, PAN and IFSC are upper-cased and must be valid when given. Details an invoice
     * could not print, a character its fonts cannot draw or terms too tall for its page, are refused before anything is saved.
     */
    @Transactional
    public Map<String, Object> updateSellerProfile(Map<String, Object> body) {
        requireIssuer();
        if (body == null) throw bad("Seller details are required");
        long version = requiredVersion(body.get("version"));
        SellerProfile values;
        try {
            values = parseSeller(body);
        } catch (IllegalArgumentException invalid) {
            throw bad(invalid.getMessage());
        }
        requireSellerFits(values);
        return sellerView(quotations.updateSellerProfile(values, actor(), version));
    }

    /**
     * Refuses (400, before a number is taken) an invoice whose PDF could not be laid out. The snapshot is frozen once issued, so one
     * undrawable character (an emoji in the notes, say) or one field taller than a page (seller terms or notes of more than about
     * 59 lines) would otherwise leave an invoice nobody can ever download. The fonts are checked first, so the field can be named;
     * then the invoice is rendered, and the seller's terms or the notes are named when leaving that one out makes it fit.
     */
    private static void requirePrintable(Map<String, Object> snapshot, String financialYear) {
        Map<String, Object> probe = new LinkedHashMap<>(snapshot);
        probe.put("invoiceNumber", InvoiceNumber.format(financialYear, 1));   // the number itself is always printable
        InvoicePdf.InvoiceDocument document = InvoicePdf.fromSnapshot(probe);
        InvoicePdf.UnprintableField field = InvoicePdf.unprintableField(document);
        if (field != null) {
            throw bad("The invoice cannot print a character in " + field.label() + ". " + (field.seller()
                    ? "Correct the seller details, then issue the invoice again."
                    : "Reopen and edit the quotation, then accept and issue again."));
        }
        if (InvoicePdf.fits(document)) return;
        if (InvoicePdf.fits(InvoicePdf.withTerms(document, ""))) {
            throw bad("The invoice would not fit a field on the PDF page (the seller's terms). "
                    + "Shorten the seller's terms, then issue the invoice again.");
        }
        if (InvoicePdf.fits(InvoicePdf.withNotes(document, ""))) {
            throw bad("The invoice would not fit a field on the PDF page (the notes). "
                    + "Reopen and edit the quotation, then accept and issue again.");
        }
        throw bad("The invoice would not fit a field on the PDF page (notes or terms). "
                + "Reopen and edit the quotation, or shorten the seller's terms, then issue again.");
    }

    /**
     * Refuses (400, before anything is saved) seller details too tall for an invoice's PDF page, checked on a stand-in invoice: every
     * invoice issued afterwards prints them, and an issued invoice is frozen. Terms of more than about 59 lines are the usual cause.
     */
    private static void requireSellerFits(SellerProfile seller) {
        InvoicePdf.InvoiceDocument sample = InvoicePdf.sample(seller);
        if (InvoicePdf.fits(sample)) return;
        throw bad(InvoicePdf.fits(InvoicePdf.withTerms(sample, ""))
                ? "terms do not fit on the invoice PDF page; use fewer or shorter lines"
                : "The seller details do not fit on the invoice PDF page; use fewer or shorter lines");
    }

    /** Operator Superadmin holding {@code invoice:create}: issue, payment status and seller details. */
    public static boolean mayIssue() {
        TenantContext ctx = TenantContext.get();
        return ctx.isOperatorSuperAdmin() && ctx.hasPermission("invoice:create");
    }

    /**
     * Who may download an order's invoice, for an order the caller has already loaded through {@link CatalogOrderFormService}:
     * Operator Superadmin, or a user of the order's own school who reads orders. Other staff (Superadmin, Operations) may not.
     */
    public static boolean mayDownload(Map<String, Object> order) {
        TenantContext ctx = TenantContext.get();
        if (ctx.isOperatorSuperAdmin() || (OrderDetailsBilling.required(order) && OrderDetailsBilling.canCoordinate())) return true;
        return !ctx.isPlatformOrderAdmin() && !ctx.isOperations() && ctx.schoolId() != null && order.get("school_id") != null
                && ctx.schoolId() == number(order.get("school_id")) && ctx.hasPermission("order:read");
    }

    /** {@code {id, invoiceNumber, issuedOn, dueOn, grandTotalPaise, paymentStatus}}, as the quotation view shows it. */
    static Map<String, Object> summary(InvoiceRow row) {
        Map<String, Object> view = new LinkedHashMap<>();
        view.put("id", row.id().toString());
        view.put("invoiceNumber", row.invoiceNumber());
        view.put("issuedOn", row.issuedOn().toString());
        view.put("dueOn", row.dueOn().toString());
        view.put("grandTotalPaise", row.grandTotalPaise());
        view.put("paymentStatus", row.paymentStatus());
        return view;
    }

    static Map<String, Object> sellerView(SellerProfile seller) {
        Map<String, Object> view = new LinkedHashMap<>();
        view.put("name", seller.name());
        view.put("addressLine1", seller.addressLine1());
        view.put("addressLine2", seller.addressLine2());
        view.put("gstin", seller.gstin());
        view.put("pan", seller.pan());
        view.put("stateName", seller.stateName());
        view.put("stateCode", seller.stateCode());
        view.put("contactPhone", seller.contactPhone());
        view.put("contactEmail", seller.contactEmail());
        view.put("bankName", seller.bankName());
        view.put("bankAccountNumber", seller.bankAccountNumber());
        view.put("bankIfsc", seller.bankIfsc());
        view.put("defaultDueDays", seller.defaultDueDays());
        view.put("terms", seller.terms());
        view.put("version", seller.version());
        view.put("updatedBy", seller.updatedBy());
        view.put("updatedAt", seller.updatedAt() == null ? null : seller.updatedAt().toInstant().toString());
        return view;
    }

    /** The seller details in the body, within the V49 column sizes; throws {@link IllegalArgumentException} naming the field. */
    private static SellerProfile parseSeller(Map<String, Object> body) {
        String name = text(body, "name", 200);
        if (name.isEmpty()) throw new IllegalArgumentException("name is required");
        String gstin = text(body, "gstin", 15).toUpperCase(Locale.ROOT);
        if (!gstin.isEmpty() && !GSTIN.matcher(gstin).matches()) throw new IllegalArgumentException("gstin is not a valid GSTIN");
        String pan = text(body, "pan", 10).toUpperCase(Locale.ROOT);
        if (!pan.isEmpty() && !PAN.matcher(pan).matches()) throw new IllegalArgumentException("pan is not a valid PAN");
        String ifsc = text(body, "bankIfsc", 20).toUpperCase(Locale.ROOT);
        if (!ifsc.isEmpty() && !IFSC.matcher(ifsc).matches()) throw new IllegalArgumentException("bankIfsc is not a valid IFSC");
        // The column's CHECK is 1 to 365: an invoice is never due on the day it is issued by default.
        int dueDays = (int) integer(body.get("defaultDueDays"), "defaultDueDays", 1, 365);
        return new SellerProfile(name, text(body, "addressLine1", 200), text(body, "addressLine2", 200), gstin, pan,
                text(body, "stateName", 100), text(body, "stateCode", 2), text(body, "contactPhone", 30), text(body, "contactEmail", 200),
                text(body, "bankName", 100), text(body, "bankAccountNumber", 40), ifsc, dueDays, text(body, "terms", 2000), 0, null, null);
    }

    private static String text(Map<String, Object> body, String field, int max) {
        Object value = body.get(field);
        if (value != null && !(value instanceof String)) throw new IllegalArgumentException(field + " must be text");
        String text = value == null ? "" : ((String) value).strip();
        if (text.length() > max) throw new IllegalArgumentException(field + " can be at most " + max + " characters");
        // Every invoice issued afterwards prints these details: refuse what its fonts cannot draw.
        if (!InvoicePdf.printable(text)) throw new IllegalArgumentException(field + " has a character the invoice cannot print");
        return text;
    }

    private static long integer(Object value, String field, long min, long max) {
        if (value == null) throw new IllegalArgumentException(field + " is required");
        long number;
        if (value instanceof Integer || value instanceof Long || value instanceof Short || value instanceof Byte) {
            number = ((Number) value).longValue();
        } else if (value instanceof BigInteger big && big.bitLength() <= 62) {
            number = big.longValue();
        } else {
            throw new IllegalArgumentException(field + " must be a whole number");
        }
        if (number < min || number > max) throw new IllegalArgumentException(field + " must be between " + min + " and " + max);
        return number;
    }

    private static long requiredVersion(Object value) {
        try {
            return integer(value, "version", 0, Long.MAX_VALUE);
        } catch (IllegalArgumentException invalid) {
            throw bad(invalid.getMessage());
        }
    }

    /** A malformed id names no invoice: 404, as an unknown one. */
    private static UUID invoiceId(String value) {
        try {
            return UUID.fromString(value == null ? "" : value.trim());
        } catch (IllegalArgumentException malformed) {
            throw invoiceNotFound();
        }
    }

    private static void requireIssuer() {
        if (!mayIssue()) throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Only Operator Superadmin with invoice:create can do this");
    }

    private static void requireReader() {
        TenantContext ctx = TenantContext.get();
        if (!ctx.isOperatorSuperAdmin() || !ctx.hasPermission("invoice:read")) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Only Operator Superadmin with invoice:read can do this");
        }
    }

    private static long actor() {
        Long user = TenantContext.get().userId();
        if (user == null) throw new ResponseStatusException(HttpStatus.FORBIDDEN, "authenticated user required");
        return user;
    }

    private static ResponseStatusException invoiceNotFound() { return new ResponseStatusException(HttpStatus.NOT_FOUND, "Invoice not found"); }
    private static long number(Object value) { return ((Number) value).longValue(); }
    private static String string(Object value) { return value == null ? "" : String.valueOf(value); }
    private static ResponseStatusException bad(String message) { return new ResponseStatusException(HttpStatus.BAD_REQUEST, message); }
    private static ResponseStatusException conflict(String message) { return new ResponseStatusException(HttpStatus.CONFLICT, message); }
}
