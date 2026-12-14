-- Owner-local snapshots preserve every timing edit while catalogue truth is resolved outside SQL.
CREATE TABLE workflow.workflow_sla_date_changes (
    id BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    event_id UUID NOT NULL UNIQUE DEFAULT gen_random_uuid(),
    batch_id UUID NOT NULL,
    instance_id BIGINT NOT NULL,
    school_id BIGINT NOT NULL,
    order_id VARCHAR(255) NOT NULL,
    category_code VARCHAR(60) NOT NULL,
    step_order INTEGER NOT NULL,
    step_title VARCHAR(200) NOT NULL,
    placed_at TIMESTAMPTZ NOT NULL,
    time_zone VARCHAR(64) NOT NULL,
    before_slas JSONB NOT NULL,
    after_slas JSONB,
    actor_id BIGINT NOT NULL,
    occurred_at TIMESTAMPTZ NOT NULL DEFAULT clock_timestamp(),
    capture_xid xid8 NOT NULL DEFAULT pg_current_xact_id(),
    status VARCHAR(16) NOT NULL DEFAULT 'CAPTURING' CHECK(status IN ('CAPTURING','PENDING','RESOLVED','SKIPPED','EXPIRED')),
    attempts INTEGER NOT NULL DEFAULT 0,
    next_attempt_at TIMESTAMPTZ NOT NULL DEFAULT clock_timestamp(),
    claim_token UUID,
    claim_until TIMESTAMPTZ,
    reason VARCHAR(64),
    FOREIGN KEY(instance_id,school_id) REFERENCES workflow.workflow_instances(id,school_id) ON DELETE CASCADE,
    UNIQUE(batch_id,instance_id),
    CHECK(status='CAPTURING' OR after_slas IS NOT NULL)
);
CREATE INDEX workflow_sla_date_changes_due ON workflow.workflow_sla_date_changes(next_attempt_at,id) WHERE status='PENDING';
CREATE INDEX workflow_sla_date_changes_order ON workflow.workflow_sla_date_changes(instance_id,id) WHERE status='PENDING';
ALTER TABLE workflow.workflow_sla_date_changes ENABLE ROW LEVEL SECURITY;
ALTER TABLE workflow.workflow_sla_date_changes FORCE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON workflow.workflow_sla_date_changes
    USING(school_id=nullif(current_setting('app.current_school_id',true),'')::bigint OR current_setting('app.bypass_rls',true)='on'
        OR school_id=ANY(string_to_array(nullif(current_setting('app.operator_schools',true),''),',')::bigint[]))
    WITH CHECK(school_id=nullif(current_setting('app.current_school_id',true),'')::bigint OR current_setting('app.bypass_rls',true)='on'
        OR school_id=ANY(string_to_array(nullif(current_setting('app.operator_schools',true),''),',')::bigint[]));

-- The second snapshot can only be filled once, by the transaction that captured the first.
CREATE FUNCTION workflow.freeze_sla_date_snapshot() RETURNS trigger LANGUAGE plpgsql AS $$ BEGIN
    IF NEW.after_slas IS DISTINCT FROM OLD.after_slas AND NOT(
        OLD.status='CAPTURING' AND OLD.after_slas IS NULL AND NEW.after_slas IS NOT NULL
        AND OLD.capture_xid=pg_current_xact_id()) THEN
        RAISE EXCEPTION 'SLA date snapshots are immutable' USING ERRCODE='55000';
    END IF;
    RETURN NEW;
END $$;
CREATE TRIGGER freeze_sla_date_snapshot BEFORE UPDATE ON workflow.workflow_sla_date_changes
    FOR EACH ROW EXECUTE FUNCTION workflow.freeze_sla_date_snapshot();
CREATE FUNCTION workflow.require_complete_sla_date_snapshot() RETURNS trigger LANGUAGE plpgsql AS $$ BEGIN
    IF EXISTS(SELECT 1 FROM workflow.workflow_sla_date_changes WHERE id=NEW.id AND after_slas IS NULL) THEN
        RAISE EXCEPTION 'SLA date snapshots must share the timing transaction' USING ERRCODE='55000';
    END IF;
    RETURN NULL;
END $$;
CREATE CONSTRAINT TRIGGER complete_sla_date_snapshot AFTER INSERT ON workflow.workflow_sla_date_changes
    DEFERRABLE INITIALLY DEFERRED FOR EACH ROW EXECUTE FUNCTION workflow.require_complete_sla_date_snapshot();

-- Stage-data history retains its original identity. SLA changes have an independent monotonic version.
-- Migration runs before rollout. Reject an old runtime writer instead of silently losing its date event.
-- Dedicated hosted role is ims_operations_rt; app_rt remains the supported local compatibility role.
-- Migrators/admin owners may seed immutable definitions; their SQL is outside application-write semantics.
CREATE FUNCTION workflow.require_sla_date_capture_owner() RETURNS trigger LANGUAGE plpgsql AS $$ BEGIN
    IF current_user IN ('app_rt','ims_operations_rt')
        AND current_setting('app.workflow_sla_date_capture',true) IS DISTINCT FROM 'v1' THEN
        RAISE EXCEPTION 'SLA alert capture owner required; reload after rollout' USING ERRCODE='55000';
    END IF;
    IF TG_OP='DELETE' THEN RETURN OLD;END IF;RETURN NEW;
END $$;
CREATE TRIGGER enforce_sla_capture_owner BEFORE UPDATE OF default_sla_value,default_sla_unit
    ON workflow.workflow_steps FOR EACH ROW EXECUTE FUNCTION workflow.require_sla_date_capture_owner();
DO $$ DECLARE name TEXT;BEGIN
    FOREACH name IN ARRAY ARRAY['workflow_school_step_sla','workflow_category_step_sla','workflow_category_school_sla',
        'workflow_revision_step_sla','workflow_revision_school_sla'] LOOP
        EXECUTE format('CREATE TRIGGER enforce_sla_capture_owner BEFORE INSERT OR UPDATE OR DELETE ON workflow.%I FOR EACH ROW EXECUTE FUNCTION workflow.require_sla_date_capture_owner()',name);
    END LOOP;
END $$;

ALTER TABLE workflow.order_date_alerts ADD COLUMN source VARCHAR(16) NOT NULL DEFAULT 'STAGE_DATA'
    CHECK(source IN ('STAGE_DATA','SLA_TIMING'));
ALTER TABLE workflow.order_date_alerts DROP CONSTRAINT order_date_alerts_instance_id_step_order_step_version_key;
ALTER TABLE workflow.order_date_alerts ADD UNIQUE(instance_id,step_order,step_version,source);
DO $$ BEGIN
    IF EXISTS(SELECT 1 FROM pg_roles WHERE rolname='app_rt') THEN
        REVOKE ALL ON workflow.workflow_sla_date_changes FROM app_rt;
        GRANT SELECT,INSERT ON workflow.workflow_sla_date_changes TO app_rt;
        GRANT UPDATE(after_slas,status,attempts,next_attempt_at,claim_token,claim_until,reason) ON workflow.workflow_sla_date_changes TO app_rt;
        GRANT USAGE,SELECT ON SEQUENCE workflow.workflow_sla_date_changes_id_seq TO app_rt;
    END IF;
END $$;
