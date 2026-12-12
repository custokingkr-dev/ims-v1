CREATE TABLE identity.staff_whatsapp_contacts (
    user_id BIGINT PRIMARY KEY REFERENCES identity.app_users(id) ON DELETE CASCADE,
    phone VARCHAR(16),
    enabled BOOLEAN NOT NULL DEFAULT false,
    version BIGINT NOT NULL CHECK (version > 0),
    consented_at TIMESTAMPTZ,
    consented_by BIGINT,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_by BIGINT NOT NULL,
    CHECK (phone IS NULL OR phone ~ '^\+[1-9][0-9]{7,14}$'),
    CHECK (NOT enabled OR (phone IS NOT NULL AND consented_at IS NOT NULL AND consented_by IS NOT NULL))
);
DO $$ BEGIN
    IF EXISTS (SELECT 1 FROM pg_roles WHERE rolname='app_rt') THEN
        GRANT SELECT, INSERT, UPDATE, DELETE ON identity.staff_whatsapp_contacts TO app_rt;
    END IF;
END $$;
