-- A separate purpose, consent policy, budget and receipt ledger. Existing guardian/broadcast guards are unchanged.
CREATE TABLE notification.order_date_alert_settings (
    singleton SMALLINT PRIMARY KEY CHECK(singleton=1),
    mode VARCHAR(12) NOT NULL DEFAULT 'DISABLED' CHECK(mode IN ('DISABLED','DRY_RUN','LIVE')),
    daily_limit INTEGER NOT NULL DEFAULT 100 CHECK(daily_limit BETWEEN 1 AND 10000),
    monthly_budget_units BIGINT NOT NULL DEFAULT 1000000 CHECK(monthly_budget_units BETWEEN 1 AND 100000000),
    version BIGINT NOT NULL DEFAULT 0,
    live_since TIMESTAMPTZ,
    activation_id UUID,
    last_provider_failure VARCHAR(64),
    CHECK(mode<>'LIVE' OR live_since IS NOT NULL AND activation_id IS NOT NULL)
);
INSERT INTO notification.order_date_alert_settings(singleton) VALUES(1);
CREATE TABLE notification.order_date_alert_settings_audit (
    id BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    actor_id BIGINT NOT NULL,
    previous_mode VARCHAR(12) NOT NULL,
    mode VARCHAR(12) NOT NULL,
    daily_limit INTEGER NOT NULL,
    monthly_budget_units BIGINT NOT NULL,
    version BIGINT NOT NULL,
    changed_at TIMESTAMPTZ NOT NULL,
    change_source VARCHAR(12) NOT NULL DEFAULT 'USER' CHECK(change_source IN ('USER','SYSTEM')),
    reason VARCHAR(64)
);
CREATE TABLE notification.order_date_alert_events (
    event_id UUID PRIMARY KEY,
    event_sequence BIGINT GENERATED ALWAYS AS IDENTITY UNIQUE,
    order_id VARCHAR(255) NOT NULL,
    school_id BIGINT NOT NULL,
    payload JSONB NOT NULL,
    payload_hash CHAR(64) NOT NULL,
    occurred_at TIMESTAMPTZ NOT NULL,
    admitted_mode VARCHAR(12) NOT NULL CHECK(admitted_mode IN ('DISABLED','DRY_RUN','LIVE')),
    live_since TIMESTAMPTZ,
    activation_id UUID,
    state VARCHAR(20) NOT NULL,
    recipients_prepared BOOLEAN NOT NULL DEFAULT false,
    policy_failures INTEGER NOT NULL DEFAULT 0 CHECK(policy_failures>=0),
    claim_token UUID,
    claim_until TIMESTAMPTZ,
    next_attempt_at TIMESTAMPTZ NOT NULL,
    reason VARCHAR(64),
    updated_at TIMESTAMPTZ NOT NULL,
    CHECK(state IN ('QUEUED','BLOCKED','DISABLED','DRY_RUN','SUBMITTING','ACCEPTED','DELIVERED','READ','DELIVERY_FAILED','UNKNOWN','SUPPRESSED','EXPIRED'))
);
CREATE INDEX order_date_alert_events_due ON notification.order_date_alert_events(next_attempt_at,occurred_at) WHERE state='QUEUED';
CREATE INDEX order_date_alert_events_order ON notification.order_date_alert_events(order_id,occurred_at);
CREATE TABLE notification.order_date_alert_recipients (
    event_id UUID NOT NULL REFERENCES notification.order_date_alert_events(event_id) ON DELETE CASCADE,
    recipient_key VARCHAR(80) NOT NULL,
    recipient_role VARCHAR(32) NOT NULL CHECK(recipient_role IN ('SCHOOL','OPERATOR','OPERATOR_SUPERADMIN')),
    user_id BIGINT,
    phone VARCHAR(16),
    contact_version BIGINT NOT NULL,
    state VARCHAR(20) NOT NULL,
    reason VARCHAR(64),
    updated_at TIMESTAMPTZ NOT NULL,
    PRIMARY KEY(event_id,recipient_key),
    CHECK(state IN ('QUEUED','BLOCKED','DISABLED','DRY_RUN','SUBMITTING','ACCEPTED','DELIVERED','READ','DELIVERY_FAILED','UNKNOWN','SUPPRESSED','EXPIRED')),
    CHECK(phone IS NULL OR phone ~ '^\+[1-9][0-9]{7,14}$')
);
CREATE TABLE notification.order_date_alert_usage (
    period_kind VARCHAR(5) NOT NULL CHECK(period_kind IN ('DAY','MONTH')),
    period_start DATE NOT NULL,
    attempts INTEGER NOT NULL DEFAULT 0 CHECK(attempts>=0),
    reserved_units BIGINT NOT NULL DEFAULT 0 CHECK(reserved_units>=0),
    PRIMARY KEY(period_kind,period_start)
);
CREATE TABLE notification.order_date_alert_attempts (
    attempt_id UUID PRIMARY KEY,
    event_id UUID NOT NULL REFERENCES notification.order_date_alert_events(event_id),
    phone VARCHAR(16) NOT NULL CHECK(phone ~ '^\+[1-9][0-9]{7,14}$'),
    attempt_number INTEGER NOT NULL CHECK(attempt_number BETWEEN 1 AND 5),
    fee_units BIGINT NOT NULL CHECK(fee_units>0),
    budget_month DATE NOT NULL,
    account_id VARCHAR(40) NOT NULL,
    sender_id VARCHAR(40) NOT NULL,
    state VARCHAR(20) NOT NULL CHECK(state IN ('SUBMITTING','ACCEPTED','DELIVERED','READ','DELIVERY_FAILED','UNKNOWN','REJECTED')),
    provider_id VARCHAR(512),
    provider_at TIMESTAMPTZ,
    reason VARCHAR(64),
    fee_released BOOLEAN NOT NULL DEFAULT false,
    started_at TIMESTAMPTZ NOT NULL,
    updated_at TIMESTAMPTZ NOT NULL,
    UNIQUE(event_id,phone,attempt_number)
);
CREATE UNIQUE INDEX order_date_alert_attempt_provider ON notification.order_date_alert_attempts(provider_id) WHERE provider_id IS NOT NULL;
DO $$ DECLARE name text; BEGIN
    FOREACH name IN ARRAY ARRAY['order_date_alert_settings','order_date_alert_settings_audit','order_date_alert_events','order_date_alert_recipients','order_date_alert_usage','order_date_alert_attempts'] LOOP
        EXECUTE format('ALTER TABLE notification.%I ENABLE ROW LEVEL SECURITY',name);
        EXECUTE format('ALTER TABLE notification.%I FORCE ROW LEVEL SECURITY',name);
        EXECUTE format('CREATE POLICY operational_owner ON notification.%I USING(current_setting(''app.bypass_rls'',true)=''on'') WITH CHECK(current_setting(''app.bypass_rls'',true)=''on'')',name);
        IF EXISTS(SELECT 1 FROM pg_roles WHERE rolname='app_rt') THEN
            EXECUTE format('REVOKE ALL ON notification.%I FROM app_rt',name);
            EXECUTE format('GRANT SELECT ON notification.%I TO app_rt',name);
        END IF;
    END LOOP;
    IF EXISTS(SELECT 1 FROM pg_roles WHERE rolname='app_rt') THEN
        GRANT UPDATE(mode,daily_limit,monthly_budget_units,version,live_since,activation_id,last_provider_failure) ON notification.order_date_alert_settings TO app_rt;
        GRANT INSERT ON notification.order_date_alert_settings_audit,notification.order_date_alert_events,notification.order_date_alert_recipients,
            notification.order_date_alert_usage,notification.order_date_alert_attempts TO app_rt;
        GRANT USAGE,SELECT ON SEQUENCE notification.order_date_alert_settings_audit_id_seq TO app_rt;
        GRANT USAGE,SELECT ON SEQUENCE notification.order_date_alert_events_event_sequence_seq TO app_rt;
        GRANT UPDATE(state,recipients_prepared,policy_failures,claim_token,claim_until,next_attempt_at,reason,updated_at) ON notification.order_date_alert_events TO app_rt;
        GRANT UPDATE(phone,contact_version,state,reason,updated_at) ON notification.order_date_alert_recipients TO app_rt;
        GRANT UPDATE(attempts,reserved_units) ON notification.order_date_alert_usage TO app_rt;
        GRANT UPDATE(state,provider_id,provider_at,reason,fee_released,updated_at) ON notification.order_date_alert_attempts TO app_rt;
    END IF;
END $$;
