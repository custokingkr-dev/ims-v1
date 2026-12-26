-- Quotation and billing, step 2: one frozen GST tax invoice per catalog order, and the per-year number counter.
-- New objects, and one narrower runtime privilege on V49's quotations (no DELETE); no table or column already applied changes.

CREATE TABLE catalog.order_invoices (
    id UUID PRIMARY KEY,
    order_id VARCHAR(255) NOT NULL UNIQUE,
    school_id BIGINT NOT NULL,
    invoice_number VARCHAR(40) NOT NULL UNIQUE,
    financial_year VARCHAR(7) NOT NULL CHECK (financial_year ~ '^[0-9]{4}-[0-9]{2}$'),
    sequence_no BIGINT NOT NULL CHECK (sequence_no > 0),
    issued_on DATE NOT NULL,
    due_on DATE NOT NULL,
    snapshot JSONB NOT NULL,
    gst_total_paise BIGINT NOT NULL CHECK (gst_total_paise >= 0),
    grand_total_paise BIGINT NOT NULL CHECK (grand_total_paise >= 0),
    payment_status VARCHAR(20) NOT NULL DEFAULT 'AWAITING_PAYMENT' CHECK (payment_status IN ('AWAITING_PAYMENT','PAID')),
    paid_at TIMESTAMPTZ,
    paid_by BIGINT,
    created_by BIGINT,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    CONSTRAINT uq_order_invoices_year_sequence UNIQUE (financial_year, sequence_no),
    -- No ON DELETE CASCADE: a tax invoice must outlive any attempt to delete its order.
    FOREIGN KEY (order_id, school_id) REFERENCES catalog.catalog_orders(id, school_id)
);
CREATE INDEX idx_order_invoices_school ON catalog.order_invoices(school_id, payment_status);

-- Global to Custoking (no school_id, no RLS). Taken with one upsert inside the issuing transaction,
-- so a rolled-back issue never burns a number.
CREATE TABLE catalog.invoice_number_counters (
    financial_year VARCHAR(7) PRIMARY KEY CHECK (financial_year ~ '^[0-9]{4}-[0-9]{2}$'),
    last_sequence BIGINT NOT NULL CHECK (last_sequence > 0)
);

-- An issued invoice is immutable apart from its payment fields; it is never deleted.
CREATE FUNCTION catalog.order_invoices_freeze() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF TG_OP = 'DELETE' THEN
        RAISE EXCEPTION 'order invoices are frozen: delete is not allowed';
    END IF;
    IF (to_jsonb(NEW) - 'payment_status' - 'paid_at' - 'paid_by') IS DISTINCT FROM (to_jsonb(OLD) - 'payment_status' - 'paid_at' - 'paid_by') THEN
        RAISE EXCEPTION 'order invoices are frozen: only payment_status, paid_at and paid_by may change';
    END IF;
    RETURN NEW;
END $$;

CREATE TRIGGER order_invoices_freeze BEFORE UPDATE OR DELETE ON catalog.order_invoices
    FOR EACH ROW EXECUTE FUNCTION catalog.order_invoices_freeze();

DO $$
BEGIN
    ALTER TABLE catalog.order_invoices ENABLE ROW LEVEL SECURITY;
    ALTER TABLE catalog.order_invoices FORCE ROW LEVEL SECURITY;
    CREATE POLICY tenant_isolation ON catalog.order_invoices
        USING (school_id = nullif(current_setting('app.current_school_id', true), '')::bigint
            OR current_setting('app.bypass_rls', true) = 'on'
            OR school_id = ANY(string_to_array(nullif(current_setting('app.operator_schools', true), ''), ',')::bigint[]))
        WITH CHECK (school_id = nullif(current_setting('app.current_school_id', true), '')::bigint
            OR current_setting('app.bypass_rls', true) = 'on'
            OR school_id = ANY(string_to_array(nullif(current_setting('app.operator_schools', true), ''), ',')::bigint[]));

    IF EXISTS (SELECT 1 FROM pg_roles WHERE rolname = 'app_rt') THEN
        GRANT SELECT, INSERT, UPDATE ON catalog.order_invoices TO app_rt;
        GRANT SELECT, INSERT, UPDATE ON catalog.invoice_number_counters TO app_rt;
        -- The default privileges of scripts/create-app-rt-role.sql also hand app_rt DELETE on a new table: take it back.
        -- An invoice is never deleted, and a deleted counter row would restart a year's numbers.
        REVOKE DELETE, TRUNCATE ON catalog.order_invoices, catalog.invoice_number_counters FROM app_rt;
        -- V49 granted DELETE on quotations; an invoiced quotation is its invoice's source and is never deleted. Its lines keep
        -- DELETE: saving a draft replaces them.
        REVOKE DELETE, TRUNCATE ON catalog.order_quotations FROM app_rt;
    END IF;
END $$;
