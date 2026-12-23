SET LOCAL lock_timeout='15s';
CREATE TABLE workflow.workflow_stage_approvals (
    id BIGSERIAL PRIMARY KEY,instance_id BIGINT NOT NULL,school_id BIGINT NOT NULL,
    revision_id UUID NOT NULL REFERENCES workflow.workflow_config_revisions(id),stage_key VARCHAR(150) NOT NULL,
    step_order INTEGER NOT NULL CHECK(step_order BETWEEN 1 AND 30),
    decision VARCHAR(24) NOT NULL CHECK(decision IN ('APPROVED','CHANGES_REQUESTED','REVIEW_REQUESTED')),
    actor_id BIGINT NOT NULL CHECK(actor_id>0),actor_role VARCHAR(30) NOT NULL,at TIMESTAMPTZ NOT NULL,
    comment VARCHAR(1000),proof JSONB NOT NULL,
    FOREIGN KEY(instance_id,school_id) REFERENCES workflow.workflow_instances(id,school_id)
);
CREATE INDEX workflow_stage_approval_history_idx ON workflow.workflow_stage_approvals(instance_id,id);
ALTER TABLE workflow.workflow_stage_approvals ENABLE ROW LEVEL SECURITY;
ALTER TABLE workflow.workflow_stage_approvals FORCE ROW LEVEL SECURITY;
CREATE POLICY approval_read ON workflow.workflow_stage_approvals FOR SELECT USING (
    EXISTS(SELECT 1 FROM workflow.workflow_instances i WHERE i.id=workflow_stage_approvals.instance_id AND i.school_id=workflow_stage_approvals.school_id));
CREATE POLICY approval_insert ON workflow.workflow_stage_approvals FOR INSERT WITH CHECK (
    current_setting('app.workflow_configuration',true)='v1'
    AND EXISTS(SELECT 1 FROM workflow.workflow_instances i WHERE i.id=workflow_stage_approvals.instance_id AND i.school_id=workflow_stage_approvals.school_id));
-- No UPDATE or DELETE policy, including after broad ACL repair.
DO $$ BEGIN IF EXISTS(SELECT 1 FROM pg_roles WHERE rolname='app_rt') THEN
    GRANT SELECT,INSERT,UPDATE,DELETE ON workflow.workflow_stage_approvals TO app_rt;
    GRANT USAGE,SELECT ON SEQUENCE workflow.workflow_stage_approvals_id_seq TO app_rt;
END IF;END $$;

-- Untagged historical records resolve against initial_revision_id; never rewrite their old stage numbers.
ALTER TABLE workflow.workflow_actions ADD COLUMN workflow_revision_id UUID REFERENCES workflow.workflow_config_revisions(id),ADD COLUMN workflow_stage_key VARCHAR(150);
ALTER TABLE workflow.workflow_internal_notes ADD COLUMN workflow_revision_id UUID REFERENCES workflow.workflow_config_revisions(id),ADD COLUMN workflow_stage_key VARCHAR(150);
ALTER TABLE workflow.workflow_call_logs ADD COLUMN workflow_revision_id UUID REFERENCES workflow.workflow_config_revisions(id),ADD COLUMN workflow_stage_key VARCHAR(150);
ALTER TABLE workflow.workflow_follow_ups ADD COLUMN workflow_revision_id UUID REFERENCES workflow.workflow_config_revisions(id),ADD COLUMN workflow_stage_key VARCHAR(150);
CREATE FUNCTION workflow.tag_stage_provenance() RETURNS trigger LANGUAGE plpgsql AS $$ DECLARE revision UUID;compiled JSONB;position INTEGER;BEGIN
    SELECT i.workflow_revision_id INTO revision FROM workflow.workflow_instances i WHERE i.id=NEW.instance_id AND i.school_id=NEW.school_id;
    NEW.workflow_revision_id:=revision;
    IF revision IS NULL THEN RETURN NEW;END IF;
    SELECT r.compiled INTO compiled FROM workflow.workflow_config_revisions r WHERE r.id=revision;
    IF TG_TABLE_NAME='workflow_follow_ups' THEN
        SELECT (s->>'order')::integer INTO position FROM jsonb_array_elements(compiled->'template'->'steps') s WHERE s->>'code'='PRODUCTION_FOLLOW_UP';
    ELSE position:=NEW.step_order;END IF;
    NEW.workflow_stage_key:=compiled->'stageKeys'->>position::text;
    RETURN NEW;
END $$;
DO $$ DECLARE name TEXT;BEGIN
    FOREACH name IN ARRAY ARRAY['workflow_actions','workflow_internal_notes','workflow_call_logs','workflow_follow_ups'] LOOP
        EXECUTE format('CREATE TRIGGER tag_stage_provenance BEFORE INSERT ON workflow.%I FOR EACH ROW EXECUTE FUNCTION workflow.tag_stage_provenance()',name);
    END LOOP;
END $$;
