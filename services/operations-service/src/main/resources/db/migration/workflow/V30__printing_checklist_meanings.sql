-- Preserve old meanings; only equivalent numeric ticks are copied into the new keys.
SET LOCAL app.bypass_rls = 'on';
SET LOCAL lock_timeout = '15s';
SET LOCAL statement_timeout = '90s';
LOCK TABLE workflow.workflow_instances, workflow.workflow_notebook_trackers, workflow.workflow_instance_steps IN ACCESS EXCLUSIVE MODE;

WITH policies(definition_id,category_code,step_order,old_key,new_key) AS (VALUES
    ('FLEX_ORDER_WORKFLOW',NULL::text,3,'cdrChecks','flexCdrChecks'),
    ('FLEX_ORDER_WORKFLOW',NULL::text,6,'qcChecks','flexQcChecks'),
    ('FLEX_ORDER_WORKFLOW',NULL::text,7,'followUpChecks','flexFollowUpChecks'),
    ('GENERAL_ITEM_ORDER_WORKFLOW','FLUTE_BOARDS',7,'followUpChecks','fluteBoardFollowUpChecks'),
    ('GENERAL_ITEM_ORDER_WORKFLOW','STANDEES',7,'followUpChecks','standeeFollowUpChecks')
)
UPDATE workflow.workflow_instance_steps s
SET data=jsonb_set(s.data,ARRAY[p.new_key],
        CASE WHEN p.old_key='cdrChecks' THEN '[]'::jsonb ELSE
            COALESCE((SELECT jsonb_agg(tick.value ORDER BY tick.value) FROM (
                SELECT DISTINCT value FROM jsonb_array_elements(
                    CASE WHEN jsonb_typeof(s.data->p.old_key)='array' THEN s.data->p.old_key ELSE '[]'::jsonb END)
                WHERE value IN ('0'::jsonb,'1'::jsonb)
                   OR (p.old_key='qcChecks' AND value='2'::jsonb)
                   OR (p.old_key='followUpChecks' AND value='3'::jsonb)
            ) tick),'[]'::jsonb) END), version=s.version+1
FROM workflow.workflow_instances i
JOIN workflow.workflow_notebook_trackers t ON t.instance_id=i.id
JOIN policies p ON p.definition_id=t.definition_id AND (p.category_code IS NULL OR p.category_code=t.category_code)
WHERE s.instance_id=i.id AND i.status='IN_PROGRESS' AND s.step_order=p.step_order
  AND NOT s.data ? p.new_key;

-- Older owners must fail before they can rewrite legacy evidence or bypass new completion requirements.
CREATE FUNCTION workflow.guard_printing_checklist_meaning() RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE old_key TEXT; new_key TEXT; category TEXT; required JSONB;
BEGIN
    IF OLD.definition_id='FLEX_ORDER_WORKFLOW' THEN
        old_key:=CASE OLD.step_order WHEN 3 THEN 'cdrChecks' WHEN 6 THEN 'qcChecks' ELSE 'followUpChecks' END;
        new_key:=CASE OLD.step_order WHEN 3 THEN 'flexCdrChecks' WHEN 6 THEN 'flexQcChecks' ELSE 'flexFollowUpChecks' END;
    ELSE
        SELECT category_code INTO category FROM workflow.workflow_notebook_trackers WHERE instance_id=OLD.instance_id;
        IF category IS NULL OR category NOT IN ('FLUTE_BOARDS','STANDEES') THEN RETURN NEW; END IF;
        old_key:='followUpChecks';
        new_key:=CASE category WHEN 'FLUTE_BOARDS' THEN 'fluteBoardFollowUpChecks' ELSE 'standeeFollowUpChecks' END;
    END IF;
    required:=CASE WHEN OLD.definition_id='FLEX_ORDER_WORKFLOW' AND OLD.step_order=3
                   THEN '[0,1,2]'::jsonb ELSE '[0,1,2,3]'::jsonb END;
    IF COALESCE(OLD.data->old_key,'null'::jsonb) IS DISTINCT FROM COALESCE(NEW.data->old_key,'null'::jsonb) THEN
        RAISE EXCEPTION USING ERRCODE='55000', MESSAGE='These checklist meanings changed; reload the current workflow';
    END IF;
    IF OLD.status<>'COMPLETED' AND NEW.status='COMPLETED'
       AND NOT COALESCE(NEW.data->new_key,'[]'::jsonb) @> required THEN
        RAISE EXCEPTION USING ERRCODE='55000', MESSAGE='Complete the current printing checklist before continuing';
    END IF;
    RETURN NEW;
END $$;
REVOKE ALL ON FUNCTION workflow.guard_printing_checklist_meaning() FROM PUBLIC;
CREATE TRIGGER guard_printing_checklist_meaning BEFORE UPDATE OF data,status ON workflow.workflow_instance_steps
FOR EACH ROW WHEN ((OLD.definition_id='FLEX_ORDER_WORKFLOW' AND OLD.step_order IN (3,6,7))
    OR (OLD.definition_id='GENERAL_ITEM_ORDER_WORKFLOW' AND OLD.step_order=7))
EXECUTE FUNCTION workflow.guard_printing_checklist_meaning();
