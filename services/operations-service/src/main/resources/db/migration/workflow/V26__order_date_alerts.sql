CREATE TABLE workflow.order_date_alerts (
    event_id UUID PRIMARY KEY,
    event_sequence BIGINT GENERATED ALWAYS AS IDENTITY UNIQUE,
    instance_id BIGINT NOT NULL,
    school_id BIGINT NOT NULL,
    order_id VARCHAR(255) NOT NULL,
    category_code VARCHAR(60) NOT NULL,
    step_order INTEGER NOT NULL,
    step_title VARCHAR(200) NOT NULL,
    step_version BIGINT NOT NULL,
    old_date VARCHAR(10),
    new_date VARCHAR(10),
    actor_id BIGINT NOT NULL,
    occurred_at TIMESTAMPTZ NOT NULL,
    status VARCHAR(16) NOT NULL DEFAULT 'PENDING' CHECK(status IN ('PENDING','RELAYED','EXPIRED')),
    attempts INTEGER NOT NULL DEFAULT 0 CHECK(attempts>=0),
    next_attempt_at TIMESTAMPTZ NOT NULL,
    claim_until TIMESTAMPTZ,
    claim_token UUID,
    relayed_at TIMESTAMPTZ,
    last_error_code VARCHAR(64),
    recipients_resolved BOOLEAN NOT NULL DEFAULT false,
    UNIQUE(instance_id,step_order,step_version),
    FOREIGN KEY(instance_id,school_id) REFERENCES workflow.workflow_instances(id,school_id) ON DELETE CASCADE,
    CHECK(old_date IS DISTINCT FROM new_date)
);
CREATE INDEX order_date_alerts_due ON workflow.order_date_alerts(next_attempt_at,occurred_at) WHERE status='PENDING';
CREATE INDEX order_date_alerts_order ON workflow.order_date_alerts(order_id,event_sequence);
ALTER TABLE workflow.order_date_alerts ENABLE ROW LEVEL SECURITY;
ALTER TABLE workflow.order_date_alerts FORCE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON workflow.order_date_alerts
    USING (school_id=nullif(current_setting('app.current_school_id',true),'')::bigint
        OR current_setting('app.bypass_rls',true)='on'
        OR school_id=ANY(string_to_array(nullif(current_setting('app.operator_schools',true),''),',')::bigint[]))
    WITH CHECK (school_id=nullif(current_setting('app.current_school_id',true),'')::bigint
        OR current_setting('app.bypass_rls',true)='on'
        OR school_id=ANY(string_to_array(nullif(current_setting('app.operator_schools',true),''),',')::bigint[]));
DO $$ BEGIN
    IF EXISTS(SELECT 1 FROM pg_roles WHERE rolname='app_rt') THEN
        REVOKE ALL ON workflow.order_date_alerts FROM app_rt;
        GRANT SELECT,INSERT ON workflow.order_date_alerts TO app_rt;
        GRANT USAGE,SELECT ON SEQUENCE workflow.order_date_alerts_event_sequence_seq TO app_rt;
        GRANT UPDATE(status,attempts,next_attempt_at,claim_until,claim_token,relayed_at,last_error_code,recipients_resolved)
            ON workflow.order_date_alerts TO app_rt;
    END IF;
END $$;

CREATE TABLE workflow.order_school_whatsapp_consent (
    instance_id BIGINT PRIMARY KEY,
    school_id BIGINT NOT NULL,
    enabled BOOLEAN NOT NULL DEFAULT false,
    phone_hash CHAR(64),
    version BIGINT NOT NULL CHECK(version>0),
    consented_by BIGINT NOT NULL,
    consented_at TIMESTAMPTZ,
    FOREIGN KEY(instance_id,school_id) REFERENCES workflow.workflow_instances(id,school_id) ON DELETE CASCADE,
    CHECK(NOT enabled OR phone_hash IS NOT NULL AND consented_at IS NOT NULL)
);
CREATE TABLE workflow.order_date_alert_identities (
    event_id UUID NOT NULL REFERENCES workflow.order_date_alerts(event_id) ON DELETE CASCADE,
    school_id BIGINT NOT NULL,
    recipient_key VARCHAR(80) NOT NULL,
    recipient_role VARCHAR(32) NOT NULL CHECK(recipient_role IN ('SCHOOL','OPERATOR','OPERATOR_SUPERADMIN')),
    user_id BIGINT,
    PRIMARY KEY(event_id,recipient_key)
);
ALTER TABLE workflow.order_school_whatsapp_consent ENABLE ROW LEVEL SECURITY;
ALTER TABLE workflow.order_school_whatsapp_consent FORCE ROW LEVEL SECURITY;
ALTER TABLE workflow.order_date_alert_identities ENABLE ROW LEVEL SECURITY;
ALTER TABLE workflow.order_date_alert_identities FORCE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON workflow.order_school_whatsapp_consent
    USING(school_id=nullif(current_setting('app.current_school_id',true),'')::bigint OR current_setting('app.bypass_rls',true)='on'
        OR school_id=ANY(string_to_array(nullif(current_setting('app.operator_schools',true),''),',')::bigint[]))
    WITH CHECK(school_id=nullif(current_setting('app.current_school_id',true),'')::bigint OR current_setting('app.bypass_rls',true)='on'
        OR school_id=ANY(string_to_array(nullif(current_setting('app.operator_schools',true),''),',')::bigint[]));
CREATE POLICY tenant_isolation ON workflow.order_date_alert_identities
    USING(school_id=nullif(current_setting('app.current_school_id',true),'')::bigint OR current_setting('app.bypass_rls',true)='on'
        OR school_id=ANY(string_to_array(nullif(current_setting('app.operator_schools',true),''),',')::bigint[]))
    WITH CHECK(school_id=nullif(current_setting('app.current_school_id',true),'')::bigint OR current_setting('app.bypass_rls',true)='on'
        OR school_id=ANY(string_to_array(nullif(current_setting('app.operator_schools',true),''),',')::bigint[]));
DO $$ BEGIN
    IF EXISTS(SELECT 1 FROM pg_roles WHERE rolname='app_rt') THEN
        REVOKE ALL ON workflow.order_school_whatsapp_consent,workflow.order_date_alert_identities FROM app_rt;
        GRANT SELECT,INSERT,UPDATE ON workflow.order_school_whatsapp_consent TO app_rt;
        GRANT SELECT,INSERT ON workflow.order_date_alert_identities TO app_rt;
    END IF;
END $$;
