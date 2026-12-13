-- Immutable revisions are distinct from named editable drafts. No existing order or stage is migrated here.
SET LOCAL lock_timeout='15s';
SET LOCAL statement_timeout='90s';

CREATE TABLE workflow.workflow_config_drafts (
    id UUID PRIMARY KEY,
    definition_id VARCHAR(100) NOT NULL,
    category_code VARCHAR(60) NOT NULL CHECK(category_code ~ '^[A-Z][A-Z0-9_]{1,59}$'),
    notebook_variant VARCHAR(16) NOT NULL,
    protection VARCHAR(16) NOT NULL CHECK(protection IN ('FULL','MINIMUM')),
    draft_version BIGINT NOT NULL DEFAULT 0 CHECK(draft_version>=0),
    document JSONB NOT NULL CHECK(octet_length(document::text)<=600000),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT clock_timestamp(), updated_by BIGINT NOT NULL,
    CHECK ((definition_id='NOTEBOOK_ORDER_TRACKER' AND notebook_variant IN ('CUSTOMISED','NON_CUSTOMISED'))
        OR (definition_id IN ('FLIER_ORDER_WORKFLOW','FLEX_ORDER_WORKFLOW','BILL_BOOK_ORDER_WORKFLOW','GENERAL_ITEM_ORDER_WORKFLOW') AND notebook_variant='STANDARD'))
);
CREATE INDEX workflow_config_scope_idx ON workflow.workflow_config_drafts(definition_id,category_code,notebook_variant);
CREATE TABLE workflow.workflow_config_revisions (
    id UUID PRIMARY KEY, workflow_id UUID REFERENCES workflow.workflow_config_drafts(id),
    definition_id VARCHAR(100) NOT NULL, category_code VARCHAR(60) NOT NULL, notebook_variant VARCHAR(16) NOT NULL,
    protection VARCHAR(16) NOT NULL CHECK(protection IN ('FULL','MINIMUM')), revision_number INTEGER NOT NULL CHECK(revision_number>=0),
    physical_definition_id VARCHAR(100) NOT NULL REFERENCES workflow.workflow_definitions(id),
    compiled JSONB NOT NULL, content_hash VARCHAR(64) NOT NULL CHECK(length(content_hash)=64),
    published_at TIMESTAMPTZ NOT NULL, published_by BIGINT NOT NULL, builtin BOOLEAN NOT NULL DEFAULT false,
    UNIQUE(workflow_id,revision_number), CHECK(builtin=(workflow_id IS NULL))
);
CREATE TABLE workflow.workflow_config_assignments (
    id BIGSERIAL PRIMARY KEY, definition_id VARCHAR(100) NOT NULL, category_code VARCHAR(60) NOT NULL, notebook_variant VARCHAR(16) NOT NULL,
    revision_id UUID NOT NULL REFERENCES workflow.workflow_config_revisions(id), effective_at TIMESTAMPTZ NOT NULL,
    assigned_by BIGINT NOT NULL, UNIQUE(definition_id,category_code,notebook_variant,effective_at)
);
CREATE INDEX workflow_config_assignment_asof_idx ON workflow.workflow_config_assignments(definition_id,category_code,notebook_variant,effective_at DESC);
CREATE TABLE workflow.workflow_config_audit (
    id BIGSERIAL PRIMARY KEY, workflow_id UUID NOT NULL REFERENCES workflow.workflow_config_drafts(id),
    revision_id UUID REFERENCES workflow.workflow_config_revisions(id), action VARCHAR(30) NOT NULL,
    actor_id BIGINT NOT NULL, at TIMESTAMPTZ NOT NULL DEFAULT clock_timestamp(), details JSONB NOT NULL
);
CREATE TABLE workflow.workflow_migration_previews (
    id UUID PRIMARY KEY, target_revision_id UUID NOT NULL REFERENCES workflow.workflow_config_revisions(id),
    actor_id BIGINT NOT NULL, created_at TIMESTAMPTZ NOT NULL DEFAULT clock_timestamp(), expires_at TIMESTAMPTZ NOT NULL,
    preview JSONB NOT NULL, CHECK(expires_at>created_at)
);
CREATE TABLE workflow.workflow_migration_receipts (
    preview_id UUID PRIMARY KEY REFERENCES workflow.workflow_migration_previews(id),
    actor_id BIGINT NOT NULL, applied_at TIMESTAMPTZ NOT NULL DEFAULT clock_timestamp(), receipt JSONB NOT NULL
);
ALTER TABLE workflow.workflow_instances
    ADD COLUMN workflow_revision_id UUID REFERENCES workflow.workflow_config_revisions(id),
    ADD COLUMN workflow_initial_revision_id UUID REFERENCES workflow.workflow_config_revisions(id),
    ADD COLUMN workflow_configured BOOLEAN NOT NULL DEFAULT false,
    ADD CONSTRAINT configured_revision_present CHECK(NOT workflow_configured OR workflow_revision_id IS NOT NULL);

-- Global configuration has no school data. Drafts require setup bypass; runtime revisions require an aware owner.
DO $$ DECLARE name TEXT; BEGIN
    FOREACH name IN ARRAY ARRAY['workflow_config_drafts','workflow_config_revisions','workflow_config_assignments',
        'workflow_config_audit','workflow_migration_previews','workflow_migration_receipts'] LOOP
        EXECUTE format('ALTER TABLE workflow.%I ENABLE ROW LEVEL SECURITY',name);
        EXECUTE format('ALTER TABLE workflow.%I FORCE ROW LEVEL SECURITY',name);
        EXECUTE format($p$ CREATE POLICY configuration_read ON workflow.%I FOR SELECT USING (
            current_setting('app.workflow_configuration',true)='v1' AND
            (%L NOT IN ('workflow_config_drafts','workflow_config_audit','workflow_migration_previews','workflow_migration_receipts')
                OR current_setting('app.bypass_rls',true)='on')) $p$,name,name);
        EXECUTE format($p$ CREATE POLICY configuration_insert ON workflow.%I FOR INSERT WITH CHECK (
            current_setting('app.workflow_configuration',true)='v1' AND current_setting('app.bypass_rls',true)='on') $p$,name);
        IF name='workflow_config_drafts' THEN
            EXECUTE format($p$ CREATE POLICY configuration_update ON workflow.%I FOR UPDATE USING (
                current_setting('app.workflow_configuration',true)='v1' AND current_setting('app.bypass_rls',true)='on')
                WITH CHECK(current_setting('app.workflow_configuration',true)='v1' AND current_setting('app.bypass_rls',true)='on') $p$,name);
        END IF;
        IF EXISTS(SELECT 1 FROM pg_roles WHERE rolname='app_rt') THEN
            EXECUTE format('GRANT SELECT,INSERT,UPDATE,DELETE ON workflow.%I TO app_rt',name);
        END IF;
    END LOOP;
    IF EXISTS(SELECT 1 FROM pg_roles WHERE rolname='app_rt') THEN
        GRANT USAGE,SELECT ON SEQUENCE workflow.workflow_config_assignments_id_seq,workflow.workflow_config_audit_id_seq TO app_rt;
    END IF;
END $$;

-- Restrictive policies supplement, rather than replace, the normal school/operator policy.
CREATE POLICY configured_owner ON workflow.workflow_instances AS RESTRICTIVE
    USING(NOT workflow_configured OR current_setting('app.workflow_configuration',true)='v1')
    WITH CHECK(NOT workflow_configured OR current_setting('app.workflow_configuration',true)='v1');
DO $$ DECLARE name TEXT; BEGIN
    FOREACH name IN ARRAY ARRAY['workflow_notebook_trackers','workflow_instance_steps','workflow_internal_notes',
        'workflow_follow_ups','workflow_actions','workflow_call_logs'] LOOP
        EXECUTE format($p$ CREATE POLICY configured_owner ON workflow.%I AS RESTRICTIVE
            USING(EXISTS(SELECT 1 FROM workflow.workflow_instances i WHERE i.id=instance_id))
            WITH CHECK(EXISTS(SELECT 1 FROM workflow.workflow_instances i WHERE i.id=instance_id)) $p$,name);
    END LOOP;
END $$;

-- Scope/identity of a draft cannot be edited after creation. Immutable revision tables have no UPDATE/DELETE policy.
CREATE FUNCTION workflow.preserve_configuration_identity() RETURNS trigger LANGUAGE plpgsql AS $$ BEGIN
    IF (NEW.id,NEW.definition_id,NEW.category_code,NEW.notebook_variant,NEW.protection)
        IS DISTINCT FROM (OLD.id,OLD.definition_id,OLD.category_code,OLD.notebook_variant,OLD.protection) THEN
        RAISE EXCEPTION 'Workflow configuration identity is immutable' USING ERRCODE='55000';
    END IF; RETURN NEW;
END $$;
CREATE TRIGGER preserve_configuration_identity BEFORE UPDATE ON workflow.workflow_config_drafts
    FOR EACH ROW EXECUTE FUNCTION workflow.preserve_configuration_identity();

-- Old generic readers have no capability marker, including privileged users. Preserve ordinary metadata access.
ALTER TABLE workflow.workflow_definitions ENABLE ROW LEVEL SECURITY;
ALTER TABLE workflow.workflow_definitions FORCE ROW LEVEL SECURITY;
CREATE POLICY ordinary_metadata ON workflow.workflow_definitions USING(true) WITH CHECK(true);
CREATE POLICY compiled_metadata ON workflow.workflow_definitions AS RESTRICTIVE
    USING(left(id,4)<>'CFG_' OR current_setting('app.workflow_configuration',true)='v1')
    WITH CHECK(left(id,4)<>'CFG_' OR current_setting('app.workflow_configuration',true)='v1');
ALTER TABLE workflow.workflow_steps ENABLE ROW LEVEL SECURITY;
ALTER TABLE workflow.workflow_steps FORCE ROW LEVEL SECURITY;
CREATE POLICY ordinary_metadata ON workflow.workflow_steps USING(true) WITH CHECK(true);
CREATE POLICY compiled_metadata ON workflow.workflow_steps AS RESTRICTIVE
    USING(left(definition_id,4)<>'CFG_' OR current_setting('app.workflow_configuration',true)='v1')
    WITH CHECK(left(definition_id,4)<>'CFG_' OR current_setting('app.workflow_configuration',true)='v1');

CREATE FUNCTION workflow.require_compiled_instance_owner() RETURNS trigger LANGUAGE plpgsql AS $$ BEGIN
    IF left(NEW.definition_id,4)='CFG_' THEN
        IF current_setting('app.workflow_configuration',true) IS DISTINCT FROM 'v1'
            OR NEW.entity_type<>'ITEM_ORDER' OR NOT NEW.workflow_configured
            OR NOT EXISTS(SELECT 1 FROM workflow.workflow_config_revisions r
                WHERE r.id=NEW.workflow_revision_id AND r.physical_definition_id=NEW.definition_id) THEN
            RAISE EXCEPTION 'Compiled workflow requires the current item workflow owner' USING ERRCODE='55000';
        END IF;
    END IF; RETURN NEW;
END $$;
CREATE TRIGGER require_compiled_instance_owner BEFORE INSERT OR UPDATE ON workflow.workflow_instances
    FOR EACH ROW EXECUTE FUNCTION workflow.require_compiled_instance_owner();

CREATE FUNCTION workflow.protect_compiled_definition() RETURNS trigger LANGUAGE plpgsql AS $$ DECLARE definition TEXT; old_definition TEXT; BEGIN
    IF TG_TABLE_NAME='workflow_definitions' THEN definition:=CASE WHEN TG_OP='DELETE' THEN OLD.id ELSE NEW.id END;
    ELSE definition:=CASE WHEN TG_OP='DELETE' THEN OLD.definition_id ELSE NEW.definition_id END; END IF;
    IF TG_OP='UPDATE' THEN
        IF TG_TABLE_NAME='workflow_definitions' THEN old_definition:=OLD.id; ELSE old_definition:=OLD.definition_id; END IF;
    END IF;
    IF left(definition,4)='CFG_' OR left(old_definition,4)='CFG_' THEN
        IF TG_OP<>'INSERT' OR current_setting('app.workflow_configuration',true) IS DISTINCT FROM 'v1' THEN
            RAISE EXCEPTION 'Compiled workflow definitions are immutable private runtime data' USING ERRCODE='55000';
        END IF;
    END IF;
    IF TG_OP='DELETE' THEN RETURN OLD; END IF; RETURN NEW;
END $$;
CREATE TRIGGER protect_compiled_definition BEFORE INSERT OR UPDATE OR DELETE ON workflow.workflow_definitions
    FOR EACH ROW EXECUTE FUNCTION workflow.protect_compiled_definition();
CREATE TRIGGER protect_compiled_steps BEFORE INSERT OR UPDATE OR DELETE ON workflow.workflow_steps
    FOR EACH ROW EXECUTE FUNCTION workflow.protect_compiled_definition();
