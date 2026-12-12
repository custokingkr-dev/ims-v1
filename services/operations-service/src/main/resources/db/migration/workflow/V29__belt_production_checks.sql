-- Generic printing/finishing indexes do not attest the five belt-specific meanings.
SET LOCAL app.bypass_rls = 'on';
SET LOCAL lock_timeout = '15s';
LOCK TABLE workflow.workflow_instances, workflow.workflow_notebook_trackers, workflow.workflow_instance_steps IN ACCESS EXCLUSIVE MODE;

UPDATE workflow.workflow_instance_steps s
SET data = jsonb_set(s.data, '{beltFollowUpChecks}', '[]'::jsonb), version = s.version + 1
FROM workflow.workflow_instances i JOIN workflow.workflow_notebook_trackers t ON t.instance_id = i.id
WHERE s.instance_id = i.id AND i.status = 'IN_PROGRESS'
  AND t.definition_id = 'GENERAL_ITEM_ORDER_WORKFLOW' AND t.category_code = 'BELTS' AND s.step_order = 7
  AND NOT s.data ? 'beltFollowUpChecks';

CREATE FUNCTION workflow.guard_belt_checklist_meaning() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF NOT EXISTS (SELECT 1 FROM workflow.workflow_notebook_trackers t
                   WHERE t.instance_id = OLD.instance_id AND t.category_code = 'BELTS') THEN
        RETURN NEW;
    END IF;
    IF COALESCE(OLD.data->'followUpChecks', 'null'::jsonb) IS DISTINCT FROM COALESCE(NEW.data->'followUpChecks', 'null'::jsonb) THEN
        RAISE EXCEPTION USING ERRCODE = '55000', MESSAGE = 'These checklist meanings changed; reload the current workflow';
    END IF;
    IF OLD.status <> 'COMPLETED' AND NEW.status = 'COMPLETED'
       AND NOT COALESCE(NEW.data->'beltFollowUpChecks', '[]'::jsonb) @> '[0,1,2,3,4]'::jsonb THEN
        RAISE EXCEPTION USING ERRCODE = '55000', MESSAGE = 'Complete the current belt production checklist before continuing';
    END IF;
    RETURN NEW;
END $$;
REVOKE ALL ON FUNCTION workflow.guard_belt_checklist_meaning() FROM PUBLIC;
CREATE TRIGGER guard_belt_checklist_meaning BEFORE UPDATE OF data,status ON workflow.workflow_instance_steps
FOR EACH ROW WHEN (OLD.definition_id = 'GENERAL_ITEM_ORDER_WORKFLOW' AND OLD.step_order = 7)
EXECUTE FUNCTION workflow.guard_belt_checklist_meaning();
