-- First-stage billing state belongs to the order. An issued invoice keeps its immutable snapshot.
ALTER TABLE catalog.catalog_orders
    ADD COLUMN order_details_billing BOOLEAN NOT NULL DEFAULT false,
    ADD COLUMN quotation_review_required BOOLEAN NOT NULL DEFAULT false,
    ADD COLUMN invoice_sent_at TIMESTAMPTZ,
    ADD COLUMN invoice_sent_by BIGINT,
    ADD CONSTRAINT order_details_invoice_receipt_complete CHECK (
        (invoice_sent_at IS NULL AND invoice_sent_by IS NULL) OR
        (order_details_billing AND invoice_sent_at IS NOT NULL AND invoice_sent_by IS NOT NULL)
    );
