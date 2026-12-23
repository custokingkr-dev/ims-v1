SET LOCAL lock_timeout='15s';
CREATE TABLE workflow.workflow_revision_timing_profiles (
    revision_id UUID NOT NULL REFERENCES workflow.workflow_config_revisions(id),category_code VARCHAR(60) NOT NULL,
    definition_id VARCHAR(100) NOT NULL,notebook_variant VARCHAR(16) NOT NULL,
    version BIGINT NOT NULL DEFAULT 0 CHECK(version>=0),source_revision_id UUID REFERENCES workflow.workflow_config_revisions(id),
    updated_by BIGINT NOT NULL,updated_at TIMESTAMPTZ NOT NULL DEFAULT clock_timestamp(),
    PRIMARY KEY(revision_id,category_code),
    CHECK(category_code ~ '^[A-Z][A-Z0-9_]{1,59}$'),
    CHECK((definition_id='NOTEBOOK_ORDER_TRACKER' AND notebook_variant IN('CUSTOMISED','NON_CUSTOMISED'))
        OR(definition_id IN('GENERAL_ITEM_ORDER_WORKFLOW','FLIER_ORDER_WORKFLOW','FLEX_ORDER_WORKFLOW','BILL_BOOK_ORDER_WORKFLOW') AND notebook_variant='STANDARD'))
);
CREATE INDEX workflow_revision_timing_scope_idx ON workflow.workflow_revision_timing_profiles(definition_id,category_code,notebook_variant);
CREATE TABLE workflow.workflow_revision_step_sla (
    revision_id UUID NOT NULL,category_code VARCHAR(60) NOT NULL,stage_key VARCHAR(150) NOT NULL,
    step_order INTEGER NOT NULL CHECK(step_order BETWEEN 1 AND 30),sla_value INTEGER,sla_unit VARCHAR(16),
    updated_by BIGINT NOT NULL,updated_at TIMESTAMPTZ NOT NULL DEFAULT clock_timestamp(),
    PRIMARY KEY(revision_id,category_code,stage_key),UNIQUE(revision_id,category_code,step_order),
    FOREIGN KEY(revision_id,category_code) REFERENCES workflow.workflow_revision_timing_profiles(revision_id,category_code),
    CHECK((sla_value IS NULL)=(sla_unit IS NULL) AND(sla_value IS NULL OR(sla_value BETWEEN 1 AND 10000 AND sla_unit IN('HOURS','WORKING_DAYS'))))
);
CREATE TABLE workflow.workflow_revision_school_sla (
    revision_id UUID NOT NULL,category_code VARCHAR(60) NOT NULL,stage_key VARCHAR(150) NOT NULL,
    school_id BIGINT NOT NULL CHECK(school_id>0),sla_value INTEGER,sla_unit VARCHAR(16),
    updated_by BIGINT NOT NULL,updated_at TIMESTAMPTZ NOT NULL DEFAULT clock_timestamp(),
    PRIMARY KEY(revision_id,category_code,stage_key,school_id),
    FOREIGN KEY(revision_id,category_code,stage_key) REFERENCES workflow.workflow_revision_step_sla(revision_id,category_code,stage_key),
    CHECK((sla_value IS NULL)=(sla_unit IS NULL) AND(sla_value IS NULL OR(sla_value BETWEEN 1 AND 10000 AND sla_unit IN('HOURS','WORKING_DAYS'))))
);
CREATE INDEX workflow_revision_school_sla_school_idx ON workflow.workflow_revision_school_sla(school_id);
DO $$ DECLARE name TEXT;BEGIN
    FOREACH name IN ARRAY ARRAY['workflow_revision_timing_profiles','workflow_revision_step_sla','workflow_revision_school_sla'] LOOP
        EXECUTE format('ALTER TABLE workflow.%I ENABLE ROW LEVEL SECURITY',name);
        EXECUTE format('ALTER TABLE workflow.%I FORCE ROW LEVEL SECURITY',name);
        IF name='workflow_revision_school_sla' THEN
            EXECUTE format($p$ CREATE POLICY revision_timing_read ON workflow.%I FOR SELECT USING (
                current_setting('app.workflow_revision_timings',true)='v1' AND(current_setting('app.bypass_rls',true)='on'
                OR school_id=nullif(current_setting('app.current_school_id',true),'')::bigint
                OR school_id=ANY(string_to_array(nullif(current_setting('app.operator_schools',true),''),',')::bigint[]))) $p$,name);
        ELSE
            -- Header metadata is visible to old SQL triggers so old writers can be fenced; it has no tenant work data.
            EXECUTE format('CREATE POLICY revision_timing_read ON workflow.%I FOR SELECT USING(true)',name);
        END IF;
        EXECUTE format($p$ CREATE POLICY revision_timing_insert ON workflow.%I FOR INSERT WITH CHECK (
            current_setting('app.workflow_revision_timings',true)='v1' AND current_setting('app.bypass_rls',true)='on') $p$,name);
        EXECUTE format($p$ CREATE POLICY revision_timing_update ON workflow.%I FOR UPDATE USING (
            current_setting('app.workflow_revision_timings',true)='v1' AND current_setting('app.bypass_rls',true)='on')
            WITH CHECK(current_setting('app.workflow_revision_timings',true)='v1' AND current_setting('app.bypass_rls',true)='on') $p$,name);
        IF name='workflow_revision_school_sla' THEN
            EXECUTE format($p$ CREATE POLICY revision_timing_reset ON workflow.%I FOR DELETE USING (
                current_setting('app.workflow_revision_timings',true)='v1' AND current_setting('app.bypass_rls',true)='on') $p$,name);
        END IF;
        IF EXISTS(SELECT 1 FROM pg_roles WHERE rolname='app_rt') THEN EXECUTE format('GRANT SELECT,INSERT,UPDATE,DELETE ON workflow.%I TO app_rt',name);END IF;
    END LOOP;
END $$;

CREATE FUNCTION workflow.preserve_revision_timing_identity() RETURNS trigger LANGUAGE plpgsql AS $$ BEGIN
    IF TG_TABLE_NAME='workflow_revision_timing_profiles' THEN
        IF(NEW.revision_id,NEW.category_code,NEW.definition_id,NEW.notebook_variant,NEW.source_revision_id)
            IS DISTINCT FROM(OLD.revision_id,OLD.category_code,OLD.definition_id,OLD.notebook_variant,OLD.source_revision_id) THEN
            RAISE EXCEPTION 'Timing profile identity is immutable' USING ERRCODE='55000';END IF;
    ELSIF TG_TABLE_NAME='workflow_revision_step_sla' THEN
        IF(NEW.revision_id,NEW.category_code,NEW.stage_key,NEW.step_order)IS DISTINCT FROM(OLD.revision_id,OLD.category_code,OLD.stage_key,OLD.step_order)THEN
            RAISE EXCEPTION 'Timing stage identity is immutable' USING ERRCODE='55000';END IF;
    ELSE
        IF(NEW.revision_id,NEW.category_code,NEW.stage_key,NEW.school_id)IS DISTINCT FROM(OLD.revision_id,OLD.category_code,OLD.stage_key,OLD.school_id)THEN
            RAISE EXCEPTION 'School timing identity is immutable' USING ERRCODE='55000';END IF;
    END IF;RETURN NEW;
END $$;
CREATE TRIGGER preserve_revision_timing_identity BEFORE UPDATE ON workflow.workflow_revision_timing_profiles FOR EACH ROW EXECUTE FUNCTION workflow.preserve_revision_timing_identity();
CREATE TRIGGER preserve_revision_step_timing_identity BEFORE UPDATE ON workflow.workflow_revision_step_sla FOR EACH ROW EXECUTE FUNCTION workflow.preserve_revision_timing_identity();
CREATE TRIGGER preserve_revision_school_timing_identity BEFORE UPDATE ON workflow.workflow_revision_school_sla FOR EACH ROW EXECUTE FUNCTION workflow.preserve_revision_timing_identity();

CREATE FUNCTION workflow.guard_legacy_category_timing_write() RETURNS trigger LANGUAGE plpgsql AS $$ DECLARE def TEXT;category TEXT;variant TEXT;BEGIN
    IF TG_OP='DELETE' THEN def:=OLD.definition_id;category:=OLD.category_code;variant:=OLD.notebook_variant;
    ELSE def:=NEW.definition_id;category:=NEW.category_code;variant:=NEW.notebook_variant;END IF;
    IF EXISTS(SELECT 1 FROM workflow.workflow_revision_timing_profiles p WHERE p.definition_id=def AND p.category_code=category AND p.notebook_variant=variant)THEN
        RAISE EXCEPTION 'Choose a workflow revision before editing timings' USING ERRCODE='55000';END IF;
    IF TG_OP='DELETE' THEN RETURN OLD;END IF;RETURN NEW;
END $$;
CREATE TRIGGER guard_legacy_category_timing_write BEFORE INSERT OR UPDATE OR DELETE ON workflow.workflow_category_step_sla FOR EACH ROW EXECUTE FUNCTION workflow.guard_legacy_category_timing_write();
CREATE TRIGGER guard_legacy_category_school_timing_write BEFORE INSERT OR UPDATE OR DELETE ON workflow.workflow_category_school_sla FOR EACH ROW EXECUTE FUNCTION workflow.guard_legacy_category_timing_write();

CREATE FUNCTION workflow.guard_legacy_shared_timing_write() RETURNS trigger LANGUAGE plpgsql AS $$ DECLARE def TEXT;BEGIN
    def:=CASE WHEN TG_OP='DELETE' THEN OLD.definition_id ELSE NEW.definition_id END;
    PERFORM pg_advisory_xact_lock(hashtextextended('workflow-timing-shared|'||def,0));
    IF EXISTS(SELECT 1 FROM workflow.workflow_revision_timing_profiles p WHERE p.definition_id=def)THEN
        RAISE EXCEPTION 'Choose a category and workflow revision before editing timings' USING ERRCODE='55000';END IF;
    IF TG_OP='DELETE' THEN RETURN OLD;END IF;RETURN NEW;
END $$;
CREATE TRIGGER guard_legacy_shared_default_timing_write BEFORE UPDATE OF default_sla_value,default_sla_unit ON workflow.workflow_steps FOR EACH ROW EXECUTE FUNCTION workflow.guard_legacy_shared_timing_write();
CREATE TRIGGER guard_legacy_shared_school_timing_write BEFORE INSERT OR UPDATE OR DELETE ON workflow.workflow_school_step_sla FOR EACH ROW EXECUTE FUNCTION workflow.guard_legacy_shared_timing_write();

CREATE FUNCTION workflow.require_revision_timing_owner() RETURNS trigger LANGUAGE plpgsql AS $$ BEGIN
    IF NEW.status<>'ACTIVE' OR current_setting('app.workflow_revision_timings',true)='v1' THEN RETURN NEW;END IF;
    IF TG_OP='UPDATE' THEN IF OLD.status='ACTIVE' AND OLD.started_at IS NOT DISTINCT FROM NEW.started_at THEN RETURN NEW;END IF;END IF;
    IF EXISTS(SELECT 1 FROM workflow.workflow_instances i JOIN workflow.workflow_notebook_trackers t ON t.instance_id=i.id
        JOIN workflow.workflow_revision_timing_profiles p ON p.definition_id=t.definition_id AND p.category_code=t.category_code
            AND p.notebook_variant=CASE WHEN t.definition_id='NOTEBOOK_ORDER_TRACKER'
                THEN CASE WHEN t.customised THEN 'CUSTOMISED' ELSE 'NON_CUSTOMISED' END ELSE 'STANDARD' END
            AND(i.workflow_revision_id IS NULL OR p.revision_id=i.workflow_revision_id) WHERE i.id=NEW.instance_id)THEN
        RAISE EXCEPTION 'Workflow revision timings changed; reload the current workflow' USING ERRCODE='55000';END IF;
    RETURN NEW;
END $$;
CREATE TRIGGER require_revision_timing_owner BEFORE INSERT OR UPDATE ON workflow.workflow_instance_steps FOR EACH ROW EXECUTE FUNCTION workflow.require_revision_timing_owner();
