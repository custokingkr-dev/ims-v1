-- Quotation and billing, step 1: one quotation per catalog order, its lines, and the single seller-profile row.
-- Money is integer paise. New tables only; nothing already applied is changed.

CREATE TABLE catalog.order_quotations (
    order_id VARCHAR(255) PRIMARY KEY,
    school_id BIGINT NOT NULL,
    status VARCHAR(20) NOT NULL DEFAULT 'DRAFT' CHECK (status IN ('DRAFT','SENT','ACCEPTED','INVOICED')),
    version BIGINT NOT NULL DEFAULT 1,
    buyer_name VARCHAR(200) NOT NULL,
    buyer_code VARCHAR(50) NOT NULL DEFAULT '',
    billing_address VARCHAR(500) NOT NULL DEFAULT '',
    buyer_gstin VARCHAR(15) NOT NULL DEFAULT '',
    gst_mode VARCHAR(20) NOT NULL CHECK (gst_mode IN ('NONE','CGST_SGST','IGST')),
    gst_rate INT NOT NULL CHECK (gst_rate IN (0,5,12,18,28)),
    discount_basis_points INT NOT NULL DEFAULT 0 CHECK (discount_basis_points BETWEEN 0 AND 10000),
    discount_paise BIGINT NOT NULL DEFAULT 0 CHECK (discount_paise BETWEEN 0 AND 1000000000),
    shipping_paise BIGINT NOT NULL DEFAULT 0 CHECK (shipping_paise BETWEEN 0 AND 1000000000),
    notes VARCHAR(1000) NOT NULL DEFAULT '',
    subtotal_paise BIGINT NOT NULL CHECK (subtotal_paise >= 0),
    discount_value_paise BIGINT NOT NULL CHECK (discount_value_paise >= 0),
    taxable_paise BIGINT NOT NULL CHECK (taxable_paise >= 0),
    cgst_paise BIGINT NOT NULL CHECK (cgst_paise >= 0),
    sgst_paise BIGINT NOT NULL CHECK (sgst_paise >= 0),
    igst_paise BIGINT NOT NULL CHECK (igst_paise >= 0),
    gst_total_paise BIGINT NOT NULL CHECK (gst_total_paise >= 0),
    grand_total_paise BIGINT NOT NULL CHECK (grand_total_paise >= 0),
    sent_by BIGINT,
    sent_at TIMESTAMPTZ,
    accepted_by BIGINT,
    accepted_at TIMESTAMPTZ,
    accepted_via VARCHAR(20) CHECK (accepted_via IN ('SCHOOL','ON_BEHALF')),
    accept_note VARCHAR(300),
    reopened_by BIGINT,
    reopened_at TIMESTAMPTZ,
    created_by BIGINT,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_by BIGINT,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    CONSTRAINT ck_quotation_none_rate CHECK (gst_mode <> 'NONE' OR gst_rate = 0),
    FOREIGN KEY (order_id, school_id) REFERENCES catalog.catalog_orders(id, school_id) ON DELETE CASCADE
);
CREATE INDEX idx_order_quotations_school ON catalog.order_quotations(school_id, status);

CREATE TABLE catalog.order_quotation_lines (
    order_id VARCHAR(255) NOT NULL REFERENCES catalog.order_quotations(order_id) ON DELETE CASCADE,
    school_id BIGINT NOT NULL,
    line_no INT NOT NULL CHECK (line_no BETWEEN 1 AND 200),
    description VARCHAR(300) NOT NULL CHECK (length(btrim(description)) > 0),
    quantity BIGINT NOT NULL CHECK (quantity BETWEEN 1 AND 1000000),
    rate_paise BIGINT NOT NULL CHECK (rate_paise BETWEEN 0 AND 1000000000),
    amount_paise BIGINT NOT NULL CHECK (amount_paise >= 0),
    PRIMARY KEY (order_id, line_no)
);

CREATE TABLE catalog.invoice_seller_profile (
    id INT PRIMARY KEY CHECK (id = 1),
    name VARCHAR(200) NOT NULL DEFAULT 'Custoking',
    address_line1 VARCHAR(200) NOT NULL DEFAULT '',
    address_line2 VARCHAR(200) NOT NULL DEFAULT '',
    gstin VARCHAR(15) NOT NULL DEFAULT '',
    pan VARCHAR(10) NOT NULL DEFAULT '',
    state_name VARCHAR(100) NOT NULL DEFAULT '',
    state_code VARCHAR(2) NOT NULL DEFAULT '',
    contact_phone VARCHAR(30) NOT NULL DEFAULT '',
    contact_email VARCHAR(200) NOT NULL DEFAULT '',
    bank_name VARCHAR(100) NOT NULL DEFAULT '',
    bank_account_number VARCHAR(40) NOT NULL DEFAULT '',
    bank_ifsc VARCHAR(20) NOT NULL DEFAULT '',
    default_due_days INT NOT NULL DEFAULT 15 CHECK (default_due_days BETWEEN 1 AND 365),
    terms VARCHAR(2000) NOT NULL DEFAULT E'1. Payment due within the stated due date.\n2. Goods once dispatched are not returnable except for manufacturing defects.\n3. Subject to local jurisdiction.',
    version BIGINT NOT NULL DEFAULT 1,
    updated_by BIGINT,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT now()
);

DO $$
DECLARE table_name TEXT;
BEGIN
    FOREACH table_name IN ARRAY ARRAY['order_quotations','order_quotation_lines'] LOOP
        EXECUTE format('ALTER TABLE catalog.%I ENABLE ROW LEVEL SECURITY', table_name);
        EXECUTE format('ALTER TABLE catalog.%I FORCE ROW LEVEL SECURITY', table_name);
        EXECUTE format($policy$
            CREATE POLICY tenant_isolation ON catalog.%I
            USING (school_id = nullif(current_setting('app.current_school_id', true), '')::bigint
                OR current_setting('app.bypass_rls', true) = 'on'
                OR school_id = ANY(string_to_array(nullif(current_setting('app.operator_schools', true), ''), ',')::bigint[]))
            WITH CHECK (school_id = nullif(current_setting('app.current_school_id', true), '')::bigint
                OR current_setting('app.bypass_rls', true) = 'on'
                OR school_id = ANY(string_to_array(nullif(current_setting('app.operator_schools', true), ''), ',')::bigint[]))
        $policy$, table_name);
    END LOOP;

    -- Readable by everyone; written only with platform bypass.
    ALTER TABLE catalog.invoice_seller_profile ENABLE ROW LEVEL SECURITY;
    ALTER TABLE catalog.invoice_seller_profile FORCE ROW LEVEL SECURITY;
    CREATE POLICY seller_profile_read ON catalog.invoice_seller_profile FOR SELECT USING (true);
    CREATE POLICY seller_profile_insert ON catalog.invoice_seller_profile FOR INSERT
        WITH CHECK (current_setting('app.bypass_rls', true) = 'on');
    CREATE POLICY seller_profile_update ON catalog.invoice_seller_profile FOR UPDATE
        USING (current_setting('app.bypass_rls', true) = 'on')
        WITH CHECK (current_setting('app.bypass_rls', true) = 'on');

    -- The owner is subject to FORCE too, so the seed row is written under bypass (transaction-local).
    PERFORM set_config('app.bypass_rls', 'on', true);
    INSERT INTO catalog.invoice_seller_profile (id) VALUES (1);
    PERFORM set_config('app.bypass_rls', 'off', true);

    IF EXISTS (SELECT 1 FROM pg_roles WHERE rolname = 'app_rt') THEN
        GRANT SELECT, INSERT, UPDATE, DELETE ON catalog.order_quotations, catalog.order_quotation_lines TO app_rt;
        GRANT SELECT, INSERT, UPDATE ON catalog.invoice_seller_profile TO app_rt;
        REVOKE DELETE, TRUNCATE ON catalog.invoice_seller_profile FROM app_rt;
    END IF;
END $$;
