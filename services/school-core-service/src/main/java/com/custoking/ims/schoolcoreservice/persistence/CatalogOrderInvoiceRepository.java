package com.custoking.ims.schoolcoreservice.persistence;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.Optional;
import java.util.UUID;

/**
 * Storage for the one frozen tax invoice of a catalog order (catalog V50) and the per-financial-year number counter. The table's
 * trigger refuses DELETE and every UPDATE but the payment fields. Callers run inside a transaction with the order's school in
 * scope (RLS); the counter is global and takes its number in the caller's transaction, so a rolled-back issue burns none.
 */
@Repository
public class CatalogOrderInvoiceRepository {
    public record InvoiceRow(UUID id, String orderId, long schoolId, String invoiceNumber, String financialYear, long sequenceNo,
                             LocalDate issuedOn, LocalDate dueOn, String snapshot, long gstTotalPaise, long grandTotalPaise,
                             String paymentStatus, OffsetDateTime paidAt, Long paidBy, Long createdBy, OffsetDateTime createdAt) { }

    private final JdbcClient jdbc;

    public CatalogOrderInvoiceRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /** The next sequence of this financial year (1 for the first invoice of the year), taken in the caller's transaction. */
    public long nextSequence(String financialYear) {
        return jdbc.sql("""
                INSERT INTO catalog.invoice_number_counters (financial_year, last_sequence) VALUES (:fy, 1)
                ON CONFLICT (financial_year) DO UPDATE SET last_sequence = catalog.invoice_number_counters.last_sequence + 1
                RETURNING last_sequence""").param("fy", financialYear).query(Long.class).single();
    }

    /** Inserts an issued invoice; a second invoice for the order (or a reused number) is a {@code DuplicateKeyException}. */
    public void insert(InvoiceRow row) {
        jdbc.sql("""
                INSERT INTO catalog.order_invoices (id, order_id, school_id, invoice_number, financial_year, sequence_no, issued_on, due_on,
                    snapshot, gst_total_paise, grand_total_paise, payment_status, created_by)
                VALUES (:id, :orderId, :schoolId, :number, :fy, :sequence, :issuedOn, :dueOn, CAST(:snapshot AS jsonb), :gst, :grand,
                    'AWAITING_PAYMENT', :createdBy)""")
                .param("id", row.id()).param("orderId", row.orderId()).param("schoolId", row.schoolId())
                .param("number", row.invoiceNumber()).param("fy", row.financialYear()).param("sequence", row.sequenceNo())
                .param("issuedOn", row.issuedOn()).param("dueOn", row.dueOn()).param("snapshot", row.snapshot())
                .param("gst", row.gstTotalPaise()).param("grand", row.grandTotalPaise()).param("createdBy", row.createdBy())
                .update();
    }

    public Optional<InvoiceRow> findByOrder(String orderId) {
        return jdbc.sql("SELECT * FROM catalog.order_invoices WHERE order_id = :id").param("id", orderId).query(this::map).optional();
    }

    public Optional<InvoiceRow> find(UUID id, boolean forUpdate) {
        return jdbc.sql("SELECT * FROM catalog.order_invoices WHERE id = :id" + (forUpdate ? " FOR UPDATE" : ""))
                .param("id", id).query(this::map).optional();
    }

    /** The only change an issued invoice takes: its payment status, with who and when for PAID (both null otherwise). */
    public void updatePaymentStatus(UUID id, String paymentStatus, OffsetDateTime paidAt, Long paidBy) {
        jdbc.sql("UPDATE catalog.order_invoices SET payment_status = :status, paid_at = :paidAt, paid_by = :paidBy WHERE id = :id")
                .param("id", id).param("status", paymentStatus).param("paidAt", paidAt).param("paidBy", paidBy).update();
    }

    private InvoiceRow map(java.sql.ResultSet rs, int n) throws java.sql.SQLException {
        return new InvoiceRow(rs.getObject("id", UUID.class), rs.getString("order_id"), rs.getLong("school_id"),
                rs.getString("invoice_number"), rs.getString("financial_year"), rs.getLong("sequence_no"),
                rs.getObject("issued_on", LocalDate.class), rs.getObject("due_on", LocalDate.class), rs.getString("snapshot"),
                rs.getLong("gst_total_paise"), rs.getLong("grand_total_paise"), rs.getString("payment_status"),
                rs.getObject("paid_at", OffsetDateTime.class), nullableLong(rs, "paid_by"), nullableLong(rs, "created_by"),
                rs.getObject("created_at", OffsetDateTime.class));
    }

    private static Long nullableLong(java.sql.ResultSet rs, String column) throws java.sql.SQLException {
        long value = rs.getLong(column);
        return rs.wasNull() ? null : value;
    }
}
