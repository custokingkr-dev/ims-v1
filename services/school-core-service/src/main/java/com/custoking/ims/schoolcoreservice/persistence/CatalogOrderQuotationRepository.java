package com.custoking.ims.schoolcoreservice.persistence;

import com.custoking.ims.schoolcoreservice.catalog.domain.QuotationDraft;
import com.custoking.ims.schoolcoreservice.catalog.domain.QuotationMath;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import org.springframework.web.server.ResponseStatusException;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;

/**
 * Storage for one quotation per catalog order (catalog V49). Every write is version-checked: a stale or missing version, or a
 * status the change does not apply to, is a 409. Callers run inside a transaction with the order's school in scope (RLS).
 */
@Repository
public class CatalogOrderQuotationRepository {
    public record QuotationRow(String orderId, long schoolId, String status, long version, String buyerName, String buyerCode,
                               String billingAddress, String buyerGstin, String gstMode, int gstRate, long discountBasisPoints,
                               long discountPaise, long shippingPaise, String notes, long subtotalPaise, long discountValuePaise,
                               long taxablePaise, long cgstPaise, long sgstPaise, long igstPaise, long gstTotalPaise,
                               long grandTotalPaise, Long sentBy, OffsetDateTime sentAt, Long acceptedBy, OffsetDateTime acceptedAt,
                               String acceptedVia, String acceptNote, Long reopenedBy, OffsetDateTime reopenedAt, Long createdBy,
                               OffsetDateTime createdAt, Long updatedBy, OffsetDateTime updatedAt) { }

    public record LineRow(String orderId, long schoolId, int lineNo, String description, long quantity, long ratePaise,
                          long amountPaise) { }

    public record SellerProfile(String name, String addressLine1, String addressLine2, String gstin, String pan, String stateName,
                                String stateCode, String contactPhone, String contactEmail, String bankName, String bankAccountNumber,
                                String bankIfsc, int defaultDueDays, String terms, long version, Long updatedBy,
                                OffsetDateTime updatedAt) { }

    private final JdbcClient jdbc;

    public CatalogOrderQuotationRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public Optional<QuotationRow> find(String orderId, boolean forUpdate) {
        return jdbc.sql("SELECT * FROM catalog.order_quotations WHERE order_id = :id" + (forUpdate ? " FOR UPDATE" : ""))
                .param("id", orderId).query((rs, n) -> new QuotationRow(rs.getString("order_id"), rs.getLong("school_id"),
                        rs.getString("status"), rs.getLong("version"), rs.getString("buyer_name"), rs.getString("buyer_code"),
                        rs.getString("billing_address"), rs.getString("buyer_gstin"), rs.getString("gst_mode"), rs.getInt("gst_rate"),
                        rs.getLong("discount_basis_points"), rs.getLong("discount_paise"), rs.getLong("shipping_paise"),
                        rs.getString("notes"), rs.getLong("subtotal_paise"), rs.getLong("discount_value_paise"),
                        rs.getLong("taxable_paise"), rs.getLong("cgst_paise"), rs.getLong("sgst_paise"), rs.getLong("igst_paise"),
                        rs.getLong("gst_total_paise"), rs.getLong("grand_total_paise"), nullableLong(rs, "sent_by"),
                        rs.getObject("sent_at", OffsetDateTime.class), nullableLong(rs, "accepted_by"),
                        rs.getObject("accepted_at", OffsetDateTime.class), rs.getString("accepted_via"), rs.getString("accept_note"),
                        nullableLong(rs, "reopened_by"), rs.getObject("reopened_at", OffsetDateTime.class),
                        nullableLong(rs, "created_by"), rs.getObject("created_at", OffsetDateTime.class),
                        nullableLong(rs, "updated_by"), rs.getObject("updated_at", OffsetDateTime.class)))
                .optional();
    }

    public List<LineRow> lines(String orderId) {
        return jdbc.sql("SELECT * FROM catalog.order_quotation_lines WHERE order_id = :id ORDER BY line_no")
                .param("id", orderId).query((rs, n) -> new LineRow(rs.getString("order_id"), rs.getLong("school_id"),
                        rs.getInt("line_no"), rs.getString("description"), rs.getLong("quantity"), rs.getLong("rate_paise"),
                        rs.getLong("amount_paise"))).list();
    }

    /**
     * Creates the quotation ({@code expectedVersion} null) or replaces a DRAFT or SENT one (a SENT one returns to DRAFT) ({@code expectedVersion} equal to the stored
     * version). A row that exists with a null version, a version mismatch, or an ACCEPTED or INVOICED status is a 409. Version starts at 1.
     */
    public void upsert(String orderId, long schoolId, QuotationDraft draft, QuotationMath.Totals totals, long actor, Long expectedVersion) {
        Optional<QuotationRow> existing = find(orderId, true);
        if (existing.isEmpty()) {
            if (expectedVersion != null) throw staleVersion("This quotation no longer exists; reload and try again");
            try {
            jdbc.sql("""
                    INSERT INTO catalog.order_quotations (order_id, school_id, status, version, buyer_name, buyer_code, billing_address,
                        buyer_gstin, gst_mode, gst_rate, discount_basis_points, discount_paise, shipping_paise, notes,
                        subtotal_paise, discount_value_paise, taxable_paise, cgst_paise, sgst_paise, igst_paise, gst_total_paise,
                        grand_total_paise, created_by, created_at, updated_by, updated_at)
                    VALUES (:id, :school, 'DRAFT', 1, :buyerName, :buyerCode, :address, :gstin, :mode, :rate, :bps, :discount,
                        :shipping, :notes, :subtotal, :discountValue, :taxable, :cgst, :sgst, :igst, :gstTotal, :grand,
                        :actor, now(), :actor, now())""")
                    .param("id", orderId).param("school", schoolId).param("actor", actor)
                    .params(draftParams(draft, totals)).update();
            } catch (org.springframework.dao.DuplicateKeyException raced) {
                throw staleVersion("Someone else changed this quotation; reload and try again");
            }
        } else {
            QuotationRow row = existing.get();
            requireVersion(row, expectedVersion);
            if (!"DRAFT".equals(row.status()) && !"SENT".equals(row.status())) throw conflict("An accepted quotation cannot be edited; reopen it first");
            int changed = jdbc.sql("""
                    UPDATE catalog.order_quotations SET version = version + 1, buyer_name = :buyerName, buyer_code = :buyerCode,
                        billing_address = :address, buyer_gstin = :gstin, gst_mode = :mode, gst_rate = :rate,
                        discount_basis_points = :bps, discount_paise = :discount, shipping_paise = :shipping, notes = :notes,
                        subtotal_paise = :subtotal, discount_value_paise = :discountValue, taxable_paise = :taxable,
                        cgst_paise = :cgst, sgst_paise = :sgst, igst_paise = :igst, gst_total_paise = :gstTotal,
                        grand_total_paise = :grand, status = 'DRAFT', sent_by = NULL, sent_at = NULL, updated_by = :actor, updated_at = now()
                    WHERE order_id = :id AND version = :version AND status IN ('DRAFT','SENT')""")
                    .param("id", orderId).param("actor", actor).param("version", row.version())
                    .params(draftParams(draft, totals)).update();
            if (changed != 1) throw staleVersion("This quotation changed; reload and try again");
            jdbc.sql("DELETE FROM catalog.order_quotation_lines WHERE order_id = :id").param("id", orderId).update();
        }
        int lineNo = 0;
        for (QuotationDraft.DraftLine line : draft.lines()) {
            jdbc.sql("""
                    INSERT INTO catalog.order_quotation_lines (order_id, school_id, line_no, description, quantity, rate_paise, amount_paise)
                    VALUES (:id, :school, :no, :description, :quantity, :rate, :amount)""")
                    .param("id", orderId).param("school", schoolId).param("no", ++lineNo).param("description", line.description())
                    .param("quantity", line.quantity()).param("rate", line.ratePaise())
                    .param("amount", Math.multiplyExact(line.quantity(), line.ratePaise())).update();
        }
    }

    /** DRAFT or SENT to SENT (a re-send refreshes the sent fields). */
    public void markSent(String orderId, long actor, long expectedVersion) {
        transition(orderId, expectedVersion, java.util.Set.of("DRAFT", "SENT"), """
                status = 'SENT', sent_by = :actor, sent_at = now(), accepted_by = NULL, accepted_at = NULL, accepted_via = NULL,
                accept_note = NULL""", actor, null, null);
    }

    /** SENT (school) or DRAFT or SENT (staff, ON_BEHALF) to ACCEPTED; {@code via} is SCHOOL or ON_BEHALF, {@code note} at most 300 characters or null. */
    public void markAccepted(String orderId, long actor, long expectedVersion, String via, String note) {
        if (!"SCHOOL".equals(via) && !"ON_BEHALF".equals(via)) throw new IllegalArgumentException("via must be SCHOOL or ON_BEHALF");
        String trimmed = note == null || note.isBlank() ? null : note.trim();
        if (trimmed != null && trimmed.length() > 300) throw new IllegalArgumentException("note can be at most 300 characters");
        transition(orderId, expectedVersion, "ON_BEHALF".equals(via) ? java.util.Set.of("DRAFT", "SENT") : java.util.Set.of("SENT"),
                "status = 'ACCEPTED', accepted_by = :actor, accepted_at = now(), accepted_via = :via, accept_note = :note",
                actor, via, trimmed);
    }

    /** SENT or ACCEPTED back to DRAFT (an invoiced quotation cannot be reopened). */
    public void reopen(String orderId, long actor, long expectedVersion) {
        transition(orderId, expectedVersion, java.util.Set.of("SENT", "ACCEPTED"), """
                status = 'DRAFT', reopened_by = :actor, reopened_at = now(), sent_by = NULL, sent_at = NULL, accepted_by = NULL,
                accepted_at = NULL, accepted_via = NULL, accept_note = NULL""", actor, null, null);
    }

    /** ACCEPTED to INVOICED, for the invoice issue that follows. */
    public void markInvoiced(String orderId, long actor, long expectedVersion) {
        transition(orderId, expectedVersion, java.util.Set.of("ACCEPTED"), "status = 'INVOICED'", actor, null, null);
    }

    /** 409 when the caller's version is missing or is not the stored one. */
    public static void requireVersion(QuotationRow row, Long expectedVersion) {
        if (expectedVersion == null) throw staleVersion("This order already has a quotation; reload it before saving");
        if (expectedVersion != row.version()) throw staleVersion("This quotation changed; reload and try again");
    }

    public SellerProfile sellerProfile() {
        return jdbc.sql("SELECT * FROM catalog.invoice_seller_profile WHERE id = 1").query((rs, n) -> new SellerProfile(
                rs.getString("name"), rs.getString("address_line1"), rs.getString("address_line2"), rs.getString("gstin"),
                rs.getString("pan"), rs.getString("state_name"), rs.getString("state_code"), rs.getString("contact_phone"),
                rs.getString("contact_email"), rs.getString("bank_name"), rs.getString("bank_account_number"), rs.getString("bank_ifsc"),
                rs.getInt("default_due_days"), rs.getString("terms"), rs.getLong("version"), nullableLong(rs, "updated_by"),
                rs.getObject("updated_at", OffsetDateTime.class))).single();
    }

    /**
     * Replaces the seller details ({@code values}' version, updatedBy and updatedAt are ignored) when {@code expectedVersion} is
     * the stored version, and returns the stored row; otherwise 409. The row's policy admits the write only with platform bypass.
     */
    public SellerProfile updateSellerProfile(SellerProfile values, long actor, long expectedVersion) {
        int changed = jdbc.sql("""
                UPDATE catalog.invoice_seller_profile SET name = :name, address_line1 = :address1, address_line2 = :address2,
                    gstin = :gstin, pan = :pan, state_name = :stateName, state_code = :stateCode, contact_phone = :phone,
                    contact_email = :email, bank_name = :bankName, bank_account_number = :account, bank_ifsc = :ifsc,
                    default_due_days = :dueDays, terms = :terms, version = version + 1, updated_by = :actor, updated_at = now()
                WHERE id = 1 AND version = :version""")
                .param("name", values.name()).param("address1", values.addressLine1()).param("address2", values.addressLine2())
                .param("gstin", values.gstin()).param("pan", values.pan()).param("stateName", values.stateName())
                .param("stateCode", values.stateCode()).param("phone", values.contactPhone()).param("email", values.contactEmail())
                .param("bankName", values.bankName()).param("account", values.bankAccountNumber()).param("ifsc", values.bankIfsc())
                .param("dueDays", values.defaultDueDays()).param("terms", values.terms()).param("actor", actor)
                .param("version", expectedVersion).update();
        if (changed != 1) throw conflict("The seller details changed; reload and try again");
        return sellerProfile();
    }

    private void transition(String orderId, long expectedVersion, java.util.Set<String> allowedFrom, String assignments, long actor, String via, String note) {
        QuotationRow row = find(orderId, true).orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "No quotation for this order"));
        requireVersion(row, expectedVersion);
        if (!allowedFrom.contains(row.status())) throw conflict("This quotation is " + row.status() + " and cannot change that way");
        var statement = jdbc.sql("UPDATE catalog.order_quotations SET " + assignments
                + ", version = version + 1, updated_by = :actor, updated_at = now() WHERE order_id = :id AND version = :version AND status = :status")
                .param("actor", actor).param("id", orderId).param("version", row.version()).param("status", row.status());
        if (assignments.contains(":via")) statement = statement.param("via", via).param("note", note);
        if (statement.update() != 1) throw staleVersion("This quotation changed; reload and try again");
    }

    private static java.util.Map<String, Object> draftParams(QuotationDraft d, QuotationMath.Totals t) {
        var p = new java.util.HashMap<String, Object>();
        p.put("buyerName", d.buyerName()); p.put("buyerCode", d.buyerCode()); p.put("address", d.billingAddress());
        p.put("gstin", d.buyerGstin()); p.put("mode", d.gstMode()); p.put("rate", d.gstRate());
        p.put("bps", d.discountBasisPoints()); p.put("discount", d.discountPaise()); p.put("shipping", d.shippingPaise());
        p.put("notes", d.notes()); p.put("subtotal", t.subtotalPaise()); p.put("discountValue", t.discountValuePaise());
        p.put("taxable", t.taxablePaise()); p.put("cgst", t.cgstPaise()); p.put("sgst", t.sgstPaise()); p.put("igst", t.igstPaise());
        p.put("gstTotal", t.gstTotalPaise()); p.put("grand", t.grandTotalPaise());
        return p;
    }

    private static ResponseStatusException staleVersion(String message) {
        return new QuotationVersionConflictException(message);
    }

    private static ResponseStatusException conflict(String message) {
        return new ResponseStatusException(HttpStatus.CONFLICT, message);
    }

    private static Long nullableLong(java.sql.ResultSet rs, String column) throws java.sql.SQLException {
        long value = rs.getLong(column);
        return rs.wasNull() ? null : value;
    }
}
