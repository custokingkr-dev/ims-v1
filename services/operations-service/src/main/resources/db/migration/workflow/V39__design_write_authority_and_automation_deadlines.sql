-- Owner receipts freeze workflow evidence until Catalogue atomically confirms commit or abort.
SET LOCAL app.bypass_rls='on';
SET LOCAL app.workflow_configuration='v1';
ALTER TABLE workflow.workflow_instances ADD COLUMN design_generation BIGINT NOT NULL DEFAULT 0 CHECK(design_generation>=0);
CREATE TABLE workflow.workflow_design_writes (
    request_id UUID PRIMARY KEY,
    instance_id BIGINT NOT NULL,
    school_id BIGINT NOT NULL,
    order_id VARCHAR(255) NOT NULL,
    user_id BIGINT NOT NULL,
    actor_role VARCHAR(40) NOT NULL,
    workflow_revision UUID,
    state VARCHAR(16) NOT NULL DEFAULT 'PENDING' CHECK(state IN ('PENDING','COMMITTED','ABORTED')),
    generation BIGINT CHECK(generation>=0),
    created_at TIMESTAMPTZ NOT NULL DEFAULT clock_timestamp(),
    resolve_after TIMESTAMPTZ NOT NULL DEFAULT clock_timestamp()+interval '2 minutes',
    claim_token UUID,
    claim_until TIMESTAMPTZ,
    finished_at TIMESTAMPTZ,
    FOREIGN KEY(instance_id,school_id) REFERENCES workflow.workflow_instances(id,school_id) ON DELETE CASCADE
);
CREATE UNIQUE INDEX workflow_design_writes_pending_order ON workflow.workflow_design_writes(instance_id) WHERE state='PENDING';
CREATE INDEX workflow_design_writes_resolve ON workflow.workflow_design_writes(resolve_after) WHERE state='PENDING';

CREATE TABLE workflow.workflow_automation_deadlines (
    instance_id BIGINT PRIMARY KEY,
    school_id BIGINT NOT NULL,
    order_id VARCHAR(255) NOT NULL UNIQUE,
    revision BIGINT NOT NULL DEFAULT 0,
    catalog_source_version BIGINT NOT NULL DEFAULT -1 CHECK(catalog_source_version>=-1),
    completion_date DATE,
    time_zone VARCHAR(64),
    due_at TIMESTAMPTZ,
    initialized BOOLEAN NOT NULL DEFAULT false,
    allow_initial_overdue BOOLEAN NOT NULL DEFAULT false,
    refresh_at TIMESTAMPTZ NOT NULL DEFAULT clock_timestamp(),
    changed_at TIMESTAMPTZ NOT NULL DEFAULT clock_timestamp(),
    claim_token UUID,
    claim_until TIMESTAMPTZ,
    FOREIGN KEY(instance_id,school_id) REFERENCES workflow.workflow_instances(id,school_id) ON DELETE CASCADE
);
CREATE INDEX workflow_automation_deadlines_refresh ON workflow.workflow_automation_deadlines(refresh_at,instance_id);
CREATE TABLE workflow.workflow_automation_occurrences (
    event_id UUID PRIMARY KEY,
    source_version BIGINT GENERATED ALWAYS AS IDENTITY UNIQUE,
    instance_id BIGINT NOT NULL,
    school_id BIGINT NOT NULL,
    completion_date DATE NOT NULL,
    time_zone VARCHAR(64) NOT NULL,
    occurred_at TIMESTAMPTZ NOT NULL,
    FOREIGN KEY(instance_id,school_id) REFERENCES workflow.workflow_instances(id,school_id) ON DELETE CASCADE,
    UNIQUE(instance_id,completion_date)
);

DO $$ DECLARE name TEXT; BEGIN
    FOREACH name IN ARRAY ARRAY['workflow_design_writes','workflow_automation_deadlines','workflow_automation_occurrences'] LOOP
        EXECUTE format('ALTER TABLE workflow.%I ENABLE ROW LEVEL SECURITY',name);
        EXECUTE format('ALTER TABLE workflow.%I FORCE ROW LEVEL SECURITY',name);
        EXECUTE format('CREATE POLICY tenant_isolation ON workflow.%I USING(school_id=nullif(current_setting(''app.current_school_id'',true),'''')::bigint OR current_setting(''app.bypass_rls'',true)=''on'' OR school_id=ANY(string_to_array(nullif(current_setting(''app.operator_schools'',true),''''),'','')::bigint[])) WITH CHECK(school_id=nullif(current_setting(''app.current_school_id'',true),'''')::bigint OR current_setting(''app.bypass_rls'',true)=''on'' OR school_id=ANY(string_to_array(nullif(current_setting(''app.operator_schools'',true),''''),'','')::bigint[]))',name);
    END LOOP;
END $$;

CREATE FUNCTION workflow.freeze_pending_design_writes() RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE target BIGINT; BEGIN
    IF TG_OP='DELETE' THEN
        IF TG_TABLE_NAME='workflow_instances' THEN target=OLD.id; ELSE target=OLD.instance_id; END IF;
    ELSE
        IF TG_TABLE_NAME='workflow_instances' THEN target=NEW.id; ELSE target=NEW.instance_id; END IF;
    END IF;
    -- Legacy writers also serialize with authority grants, rather than merely observing them.
    PERFORM 1 FROM workflow.workflow_notebook_trackers WHERE instance_id=target FOR UPDATE;
    IF current_setting('app.workflow_design_finish',true) IS DISTINCT FROM 'v1'
        AND EXISTS(SELECT 1 FROM workflow.workflow_design_writes WHERE instance_id=target AND state='PENDING') THEN
        RAISE EXCEPTION 'Design write is awaiting Catalogue receipt resolution' USING ERRCODE='55000';
    END IF;
    IF TG_OP='DELETE' THEN RETURN OLD; END IF; RETURN NEW;
END $$;
CREATE TRIGGER freeze_pending_design_writes BEFORE UPDATE OR DELETE ON workflow.workflow_instances FOR EACH ROW EXECUTE FUNCTION workflow.freeze_pending_design_writes();
CREATE TRIGGER freeze_pending_design_writes BEFORE UPDATE OR DELETE ON workflow.workflow_instance_steps FOR EACH ROW EXECUTE FUNCTION workflow.freeze_pending_design_writes();
CREATE TRIGGER freeze_pending_design_writes BEFORE UPDATE OR DELETE ON workflow.workflow_notebook_trackers FOR EACH ROW EXECUTE FUNCTION workflow.freeze_pending_design_writes();

CREATE FUNCTION workflow.capture_automation_deadline() RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE target BIGINT; BEGIN
    IF TG_TABLE_NAME='workflow_instances' THEN target=NEW.id;
    ELSE target=NEW.instance_id; END IF;
    INSERT INTO workflow.workflow_automation_deadlines(instance_id,school_id,order_id)
        SELECT instance_id,school_id,order_id FROM workflow.workflow_notebook_trackers WHERE instance_id=target
    ON CONFLICT(instance_id) DO UPDATE SET revision=workflow.workflow_automation_deadlines.revision+1,
        refresh_at=clock_timestamp(),changed_at=clock_timestamp();
    IF TG_TABLE_NAME='workflow_instances' THEN
        IF OLD.status IS DISTINCT FROM NEW.status OR (OLD.workflow_revision_id IS NOT NULL AND OLD.workflow_revision_id IS DISTINCT FROM NEW.workflow_revision_id) THEN
            UPDATE workflow.workflow_automation_deadlines SET allow_initial_overdue=true WHERE instance_id=target;
        END IF;
    END IF;
    RETURN NEW;
END $$;
CREATE TRIGGER capture_automation_deadline AFTER INSERT OR UPDATE ON workflow.workflow_notebook_trackers FOR EACH ROW EXECUTE FUNCTION workflow.capture_automation_deadline();
CREATE TRIGGER capture_automation_deadline AFTER UPDATE OF status,workflow_revision_id ON workflow.workflow_instances FOR EACH ROW EXECUTE FUNCTION workflow.capture_automation_deadline();
-- The first resolution marks already-overdue legacy estimates as observed, without emitting a backlog.
INSERT INTO workflow.workflow_automation_deadlines(instance_id,school_id,order_id)
    SELECT t.instance_id,t.school_id,t.order_id FROM workflow.workflow_notebook_trackers t JOIN workflow.workflow_instances i ON i.id=t.instance_id WHERE i.status='IN_PROGRESS';

DO $$ DECLARE role_name TEXT; BEGIN
    FOREACH role_name IN ARRAY ARRAY['app_rt','ims_operations_rt'] LOOP
        IF EXISTS(SELECT 1 FROM pg_roles WHERE rolname=role_name) THEN
            EXECUTE format('REVOKE ALL ON workflow.workflow_design_writes,workflow.workflow_automation_deadlines,workflow.workflow_automation_occurrences FROM %I',role_name);
            EXECUTE format('GRANT SELECT,INSERT ON workflow.workflow_design_writes,workflow.workflow_automation_deadlines,workflow.workflow_automation_occurrences TO %I',role_name);
            EXECUTE format('GRANT UPDATE(state,generation,resolve_after,claim_token,claim_until,finished_at) ON workflow.workflow_design_writes TO %I',role_name);
            EXECUTE format('GRANT UPDATE(revision,catalog_source_version,completion_date,time_zone,due_at,initialized,allow_initial_overdue,refresh_at,changed_at,claim_token,claim_until) ON workflow.workflow_automation_deadlines TO %I',role_name);
            EXECUTE format('GRANT UPDATE(design_generation) ON workflow.workflow_instances TO %I',role_name);
            EXECUTE format('GRANT USAGE,SELECT ON SEQUENCE workflow.workflow_automation_occurrences_source_version_seq TO %I',role_name);
        END IF;
    END LOOP;
END $$;

CREATE FUNCTION workflow.freeze_design_write_receipt() RETURNS trigger LANGUAGE plpgsql AS $$ BEGIN
    IF (NEW.request_id,NEW.instance_id,NEW.school_id,NEW.order_id,NEW.user_id,NEW.actor_role,NEW.workflow_revision,NEW.created_at)
       IS DISTINCT FROM (OLD.request_id,OLD.instance_id,OLD.school_id,OLD.order_id,OLD.user_id,OLD.actor_role,OLD.workflow_revision,OLD.created_at)
       OR (OLD.state<>'PENDING' AND (NEW.state,NEW.generation) IS DISTINCT FROM (OLD.state,OLD.generation)) THEN
        RAISE EXCEPTION 'Design write receipt facts are immutable' USING ERRCODE='55000';
    END IF; RETURN NEW;
END $$;
CREATE TRIGGER freeze_design_write_receipt BEFORE UPDATE ON workflow.workflow_design_writes FOR EACH ROW EXECUTE FUNCTION workflow.freeze_design_write_receipt();
