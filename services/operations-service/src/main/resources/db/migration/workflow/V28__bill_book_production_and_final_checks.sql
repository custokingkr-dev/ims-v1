-- New keys retain the old checklist meanings. No existing terminal order is reopened or rewritten.
SET LOCAL app.bypass_rls = 'on';
SET LOCAL lock_timeout = '15s';
LOCK TABLE workflow.workflow_instances, workflow.workflow_notebook_trackers, workflow.workflow_instance_steps IN ACCESS EXCLUSIVE MODE;

UPDATE workflow.workflow_instance_steps s
SET data = jsonb_set(s.data, '{billBookFollowUpChecks}',
        CASE WHEN jsonb_typeof(s.data->'followUpChecks') = 'array' AND s.data->'followUpChecks' @> '[1]'::jsonb
             THEN '[2]'::jsonb ELSE '[]'::jsonb END), version = s.version + 1
FROM workflow.workflow_instances i JOIN workflow.workflow_notebook_trackers t ON t.instance_id = i.id
WHERE s.instance_id = i.id AND i.status = 'IN_PROGRESS'
  AND t.definition_id = 'BILL_BOOK_ORDER_WORKFLOW' AND s.step_order = 7
  AND NOT s.data ? 'billBookFollowUpChecks';

UPDATE workflow.workflow_instance_steps s
SET data = jsonb_set(
        CASE WHEN s.status <> 'COMPLETED' AND s.data ? 'signOff'
             THEN jsonb_set(s.data - 'signOff', '{legacyBillBookFinalSignOff}', s.data->'signOff')
             ELSE s.data END,
        '{billBookFinalChecks}', '[]'::jsonb), version = s.version + 1
FROM workflow.workflow_instances i JOIN workflow.workflow_notebook_trackers t ON t.instance_id = i.id
WHERE s.instance_id = i.id AND i.status = 'IN_PROGRESS'
  AND t.definition_id = 'BILL_BOOK_ORDER_WORKFLOW' AND s.step_order = 8
  AND NOT s.data ? 'billBookFinalChecks';

-- Protect the rollout window as well as stale tabs: older owners cannot rewrite old meanings or finish new gates.
CREATE FUNCTION workflow.guard_bill_book_checklist_meaning() RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE old_key TEXT; new_key TEXT;
BEGIN
    old_key := CASE WHEN OLD.step_order = 7 THEN 'followUpChecks' ELSE 'finalChecks' END;
    new_key := CASE WHEN OLD.step_order = 7 THEN 'billBookFollowUpChecks' ELSE 'billBookFinalChecks' END;
    IF COALESCE(OLD.data->old_key, 'null'::jsonb) IS DISTINCT FROM COALESCE(NEW.data->old_key, 'null'::jsonb)
       OR COALESCE(OLD.data->'legacyBillBookFinalSignOff', 'null'::jsonb)
          IS DISTINCT FROM COALESCE(NEW.data->'legacyBillBookFinalSignOff', 'null'::jsonb) THEN
        RAISE EXCEPTION USING ERRCODE = '55000', MESSAGE = 'These checklist meanings changed; reload the current workflow';
    END IF;
    IF OLD.status <> 'COMPLETED' AND NEW.status = 'COMPLETED' THEN
        IF NOT COALESCE(NEW.data->new_key, '[]'::jsonb) @> '[0,1,2,3]'::jsonb
           OR (OLD.step_order = 8 AND jsonb_typeof(NEW.data->'signOff') IS DISTINCT FROM 'object') THEN
            RAISE EXCEPTION USING ERRCODE = '55000', MESSAGE = 'Complete the current bill-book checklist and approval before continuing';
        END IF;
    END IF;
    RETURN NEW;
END $$;
REVOKE ALL ON FUNCTION workflow.guard_bill_book_checklist_meaning() FROM PUBLIC;
CREATE TRIGGER guard_bill_book_checklist_meaning BEFORE UPDATE OF data,status ON workflow.workflow_instance_steps
FOR EACH ROW WHEN (OLD.definition_id = 'BILL_BOOK_ORDER_WORKFLOW' AND OLD.step_order IN (7,8))
EXECUTE FUNCTION workflow.guard_bill_book_checklist_meaning();
