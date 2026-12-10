package com.custoking.ims.platformservice.persistence;

import com.custoking.ims.platformservice.security.ProjectorRls;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import java.time.OffsetDateTime;

/**
 * Read model projected from {@code firefighting-request.upserted.v1} events (SP6 reporting-outbox
 * decoupling). Rows are upserted idempotently by {@code code} (the firefighting_requests primary
 * key) so replaying the same or a later event for the same request never duplicates state.
 */
@Repository
public class FirefightingFactReadRepository {

    private final JdbcClient jdbc;

    public FirefightingFactReadRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Transactional
    public void upsert(String code, String title, String category, String urgency, String status,
                        Long estimatedBudget, Long schoolId, String winnerVendor, Long winnerAmount,
                        OffsetDateTime createdAt, OffsetDateTime bursarApprovedAt, OffsetDateTime principalApprovedAt,
                        String rejectedReason, OffsetDateTime vendorPaidAt, Long vendorPaidBy,
                        String vendorPaymentNotes, OffsetDateTime occurredAt) {
        upsert(code, title, category, urgency, status, estimatedBudget, schoolId, winnerVendor, winnerAmount,
                createdAt, bursarApprovedAt, principalApprovedAt, rejectedReason, vendorPaidAt, vendorPaidBy,
                vendorPaymentNotes, occurredAt, null);
    }

    @Transactional
    public void upsert(String code, String title, String category, String urgency, String status,
                        Long estimatedBudget, Long schoolId, String winnerVendor, Long winnerAmount,
                        OffsetDateTime createdAt, OffsetDateTime bursarApprovedAt, OffsetDateTime principalApprovedAt,
                        String rejectedReason, OffsetDateTime vendorPaidAt, Long vendorPaidBy,
                        String vendorPaymentNotes, OffsetDateTime occurredAt, Long sourceEventSequence) {
        ProjectorRls.allow(jdbc);
        jdbc.sql("""
                        INSERT INTO reporting.fact_firefighting_request (
                            code, title, category, urgency, status, estimated_budget, school_id,
                            winner_vendor, winner_amount, created_at, bursar_approved_at,
                            principal_approved_at, rejected_reason, vendor_paid_at, vendor_paid_by,
                            vendor_payment_notes, occurred_at, source_event_sequence, updated_at
                        ) VALUES (
                            :code, :title, :category, :urgency, :status, :estimatedBudget, :schoolId,
                            :winnerVendor, :winnerAmount, :createdAt, :bursarApprovedAt,
                            :principalApprovedAt, :rejectedReason, :vendorPaidAt, :vendorPaidBy,
                            :vendorPaymentNotes, :occurredAt, :sourceEventSequence, now()
                        )
                        ON CONFLICT (code) DO UPDATE SET
                            title = EXCLUDED.title,
                            category = EXCLUDED.category,
                            urgency = EXCLUDED.urgency,
                            status = EXCLUDED.status,
                            estimated_budget = EXCLUDED.estimated_budget,
                            school_id = EXCLUDED.school_id,
                            winner_vendor = EXCLUDED.winner_vendor,
                            winner_amount = EXCLUDED.winner_amount,
                            created_at = EXCLUDED.created_at,
                            bursar_approved_at = EXCLUDED.bursar_approved_at,
                            principal_approved_at = EXCLUDED.principal_approved_at,
                            rejected_reason = EXCLUDED.rejected_reason,
                            -- Settlement is recorded once; a delayed pre-payment snapshot has no payment to apply.
                            vendor_paid_at = COALESCE(EXCLUDED.vendor_paid_at, fact_firefighting_request.vendor_paid_at),
                            vendor_paid_by = CASE WHEN EXCLUDED.vendor_paid_at IS NULL THEN fact_firefighting_request.vendor_paid_by
                                                  ELSE EXCLUDED.vendor_paid_by END,
                            vendor_payment_notes = CASE WHEN EXCLUDED.vendor_paid_at IS NULL THEN fact_firefighting_request.vendor_payment_notes
                                                        ELSE EXCLUDED.vendor_payment_notes END,
                            occurred_at = EXCLUDED.occurred_at,
                            source_event_sequence = EXCLUDED.source_event_sequence,
                            updated_at = now()
                        WHERE (fact_firefighting_request.source_event_sequence IS NULL
                               AND (fact_firefighting_request.occurred_at IS NULL
                                    OR EXCLUDED.occurred_at >= fact_firefighting_request.occurred_at))
                           OR EXCLUDED.source_event_sequence > fact_firefighting_request.source_event_sequence
                        """)
                .param("code", code)
                .param("title", title)
                .param("category", category)
                .param("urgency", urgency)
                .param("status", status)
                .param("estimatedBudget", estimatedBudget)
                .param("schoolId", schoolId)
                .param("winnerVendor", winnerVendor)
                .param("winnerAmount", winnerAmount)
                .param("createdAt", createdAt)
                .param("bursarApprovedAt", bursarApprovedAt)
                .param("principalApprovedAt", principalApprovedAt)
                .param("rejectedReason", rejectedReason)
                .param("vendorPaidAt", vendorPaidAt)
                .param("vendorPaidBy", vendorPaidBy)
                .param("vendorPaymentNotes", vendorPaymentNotes)
                .param("occurredAt", occurredAt)
                .param("sourceEventSequence", sourceEventSequence)
                .update();
    }
}
