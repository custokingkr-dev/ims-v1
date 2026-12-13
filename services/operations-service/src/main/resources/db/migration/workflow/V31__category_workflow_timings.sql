-- Definitions/stage identities and active deadlines stay unchanged. Profiles are copied on their first scoped write.
SET LOCAL lock_timeout = '15s';
SET LOCAL statement_timeout = '90s';

CREATE TABLE workflow.workflow_category_step_sla (
    definition_id VARCHAR(100) NOT NULL,
    category_code VARCHAR(60) NOT NULL CHECK (category_code ~ '^[A-Z][A-Z0-9_]{1,59}$'),
    notebook_variant VARCHAR(16) NOT NULL,
    step_order INTEGER NOT NULL,
    sla_value INTEGER,
    sla_unit VARCHAR(16),
    updated_by BIGINT,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    PRIMARY KEY (definition_id,category_code,notebook_variant,step_order),
    FOREIGN KEY (definition_id,step_order) REFERENCES workflow.workflow_steps(definition_id,step_order),
    CHECK ((definition_id='NOTEBOOK_ORDER_TRACKER' AND notebook_variant IN ('CUSTOMISED','NON_CUSTOMISED'))
        OR (definition_id<>'NOTEBOOK_ORDER_TRACKER' AND notebook_variant='STANDARD')),
    CHECK ((sla_value IS NULL)=(sla_unit IS NULL) AND (sla_value IS NULL OR
        (sla_value BETWEEN 1 AND 10000 AND sla_unit IN ('HOURS','WORKING_DAYS'))))
);
CREATE TABLE workflow.workflow_category_school_sla (
    definition_id VARCHAR(100) NOT NULL,
    category_code VARCHAR(60) NOT NULL,
    notebook_variant VARCHAR(16) NOT NULL,
    step_order INTEGER NOT NULL,
    school_id BIGINT NOT NULL CHECK (school_id>0),
    sla_value INTEGER,
    sla_unit VARCHAR(16),
    updated_by BIGINT,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    PRIMARY KEY (definition_id,category_code,notebook_variant,step_order,school_id),
    FOREIGN KEY (definition_id,category_code,notebook_variant,step_order)
        REFERENCES workflow.workflow_category_step_sla(definition_id,category_code,notebook_variant,step_order),
    CHECK ((sla_value IS NULL)=(sla_unit IS NULL) AND (sla_value IS NULL OR
        (sla_value BETWEEN 1 AND 10000 AND sla_unit IN ('HOURS','WORKING_DAYS'))))
);
CREATE INDEX workflow_category_school_sla_school_idx ON workflow.workflow_category_school_sla(school_id);

ALTER TABLE workflow.workflow_category_step_sla ENABLE ROW LEVEL SECURITY;
ALTER TABLE workflow.workflow_category_step_sla FORCE ROW LEVEL SECURITY;
CREATE POLICY timing_defaults_read ON workflow.workflow_category_step_sla FOR SELECT USING (true);
CREATE POLICY timing_defaults_insert ON workflow.workflow_category_step_sla FOR INSERT
    WITH CHECK (current_setting('app.bypass_rls',true)='on');
CREATE POLICY timing_defaults_update ON workflow.workflow_category_step_sla FOR UPDATE
    USING (current_setting('app.bypass_rls',true)='on') WITH CHECK (current_setting('app.bypass_rls',true)='on');
ALTER TABLE workflow.workflow_category_school_sla ENABLE ROW LEVEL SECURITY;
ALTER TABLE workflow.workflow_category_school_sla FORCE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON workflow.workflow_category_school_sla
    USING (school_id=nullif(current_setting('app.current_school_id',true),'')::bigint
        OR current_setting('app.bypass_rls',true)='on'
        OR school_id=ANY(string_to_array(nullif(current_setting('app.operator_schools',true),''),',')::bigint[]))
    WITH CHECK (school_id=nullif(current_setting('app.current_school_id',true),'')::bigint
        OR current_setting('app.bypass_rls',true)='on'
        OR school_id=ANY(string_to_array(nullif(current_setting('app.operator_schools',true),''),',')::bigint[]));
DO $$ BEGIN
    IF EXISTS (SELECT 1 FROM pg_roles WHERE rolname='app_rt') THEN
        -- No DELETE RLS policy: an initialized profile cannot be reset to shared values.
        GRANT SELECT,INSERT,UPDATE,DELETE ON workflow.workflow_category_step_sla TO app_rt;
        GRANT SELECT,INSERT,UPDATE,DELETE ON workflow.workflow_category_school_sla TO app_rt;
    END IF;
END $$;

-- Old revisions cannot start a configured stage with shared timings during a rolling release.
-- Existing active rows and historical saves are unaffected; the owner marks timing-aware transactions locally.
CREATE FUNCTION workflow.require_category_timing_owner() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF NEW.status <> 'ACTIVE' THEN RETURN NEW; END IF;
    IF TG_OP='UPDATE' THEN
        IF OLD.status='ACTIVE' AND OLD.started_at IS NOT DISTINCT FROM NEW.started_at THEN RETURN NEW; END IF;
    END IF;
    IF current_setting('app.workflow_timing_profiles',true)='on' THEN RETURN NEW; END IF;
    IF EXISTS (
        SELECT 1 FROM workflow.workflow_notebook_trackers t
        JOIN workflow.workflow_category_step_sla d ON d.definition_id=t.definition_id AND d.category_code=t.category_code
            AND d.notebook_variant=CASE WHEN t.definition_id='NOTEBOOK_ORDER_TRACKER'
                THEN CASE WHEN t.customised THEN 'CUSTOMISED' ELSE 'NON_CUSTOMISED' END ELSE 'STANDARD' END
            AND d.step_order=NEW.step_order
        WHERE t.instance_id=NEW.instance_id
    ) THEN
        RAISE EXCEPTION 'Workflow timings changed; reload the current workflow' USING ERRCODE='55000';
    END IF;
    RETURN NEW;
END $$;
CREATE TRIGGER require_category_timing_owner BEFORE INSERT OR UPDATE ON workflow.workflow_instance_steps
    FOR EACH ROW EXECUTE FUNCTION workflow.require_category_timing_owner();
