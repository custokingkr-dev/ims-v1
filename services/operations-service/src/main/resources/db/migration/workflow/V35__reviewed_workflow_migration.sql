SET LOCAL lock_timeout='15s';
CREATE TABLE workflow.workflow_migration_history (
    preview_id UUID NOT NULL REFERENCES workflow.workflow_migration_previews(id),
    instance_id BIGINT NOT NULL,school_id BIGINT NOT NULL,
    source_revision_id UUID NOT NULL REFERENCES workflow.workflow_config_revisions(id),
    target_revision_id UUID NOT NULL REFERENCES workflow.workflow_config_revisions(id),
    actor_id BIGINT NOT NULL,at TIMESTAMPTZ NOT NULL DEFAULT clock_timestamp(),snapshot JSONB NOT NULL,plan JSONB NOT NULL,
    PRIMARY KEY(preview_id,instance_id),FOREIGN KEY(instance_id,school_id) REFERENCES workflow.workflow_instances(id,school_id)
);
ALTER TABLE workflow.workflow_migration_history ENABLE ROW LEVEL SECURITY;
ALTER TABLE workflow.workflow_migration_history FORCE ROW LEVEL SECURITY;
CREATE POLICY migration_history_read ON workflow.workflow_migration_history FOR SELECT USING (
    current_setting('app.workflow_configuration',true)='v1'
    AND EXISTS(SELECT 1 FROM workflow.workflow_instances i WHERE i.id=workflow_migration_history.instance_id AND i.school_id=workflow_migration_history.school_id));
CREATE POLICY migration_history_insert ON workflow.workflow_migration_history FOR INSERT WITH CHECK (
    current_setting('app.workflow_configuration',true)='v1' AND current_setting('app.bypass_rls',true)='on'
    AND EXISTS(SELECT 1 FROM workflow.workflow_instances i WHERE i.id=workflow_migration_history.instance_id AND i.school_id=workflow_migration_history.school_id));
DO $$ BEGIN IF EXISTS(SELECT 1 FROM pg_roles WHERE rolname='app_rt') THEN
    GRANT SELECT,INSERT,UPDATE,DELETE ON workflow.workflow_migration_history TO app_rt;
END IF;END $$;

-- Retired evidence remains write-protected. Only its exact, already archived row can leave live storage during apply.
CREATE OR REPLACE FUNCTION workflow.guard_retired_notebook_step() RETURNS trigger LANGUAGE plpgsql AS $$ BEGIN
    IF TG_OP='DELETE' AND current_setting('app.workflow_configuration',true)='v1'
        AND current_setting('app.bypass_rls',true)='on'
        AND EXISTS(SELECT 1 FROM workflow.workflow_migration_history h WHERE h.instance_id=OLD.instance_id
            AND h.school_id=OLD.school_id AND h.preview_id::text=current_setting('app.workflow_migration_preview',true)
            AND h.snapshot->'steps' @> jsonb_build_array(to_jsonb(OLD))) THEN RETURN OLD;END IF;
    RAISE EXCEPTION USING ERRCODE='55000',MESSAGE='This notebook stage is retired; reload the current workflow';
END $$;

-- Resolve immutable provenance to the current stable stage, while keeping the original label/position.
-- Invoker security retains the normal instance/tenant RLS; missing/removed stages have no current_step.
CREATE FUNCTION workflow.stage_history(p_instance BIGINT,p_revision UUID,p_stage TEXT,p_position INTEGER,p_followup BOOLEAN DEFAULT false)
RETURNS TABLE(current_step INTEGER,origin_revision_id UUID,origin_stage_key TEXT,origin_step INTEGER,origin_title TEXT)
LANGUAGE SQL STABLE AS $$
WITH context AS (
    SELECT i.workflow_revision_id,present.compiled AS current_compiled,
        coalesce(p_revision,i.workflow_initial_revision_id,i.workflow_revision_id) AS origin_revision,original.compiled AS original_compiled
    FROM workflow.workflow_instances i
    LEFT JOIN workflow.workflow_config_revisions original ON original.id=coalesce(p_revision,i.workflow_initial_revision_id,i.workflow_revision_id)
    LEFT JOIN workflow.workflow_config_revisions present ON present.id=i.workflow_revision_id WHERE i.id=p_instance
), origin AS (
    SELECT *,CASE WHEN p_followup THEN coalesce((SELECT (s->>'order')::integer FROM jsonb_array_elements(original_compiled->'template'->'steps') s WHERE s->>'code'='PRODUCTION_FOLLOW_UP'),p_position) ELSE p_position END AS original_position FROM context
), keyed AS (
    SELECT *,coalesce(p_stage,original_compiled->'stageKeys'->>original_position::text) AS stable_key FROM origin
)
SELECT CASE WHEN workflow_revision_id IS NULL THEN original_position ELSE
        (SELECT k::integer FROM jsonb_each_text(current_compiled->'stageKeys') e(k,v) WHERE v=stable_key) END,
    origin_revision,stable_key,original_position,
    (SELECT s->>'title' FROM jsonb_array_elements(original_compiled->'template'->'steps') s WHERE(s->>'order')::integer=original_position)
FROM keyed
$$;
