-- Preserve retired stages verbatim. They are historical evidence, outside the current path/active uniqueness.
SET LOCAL app.bypass_rls = 'on';
SET LOCAL lock_timeout = '15s';
SET LOCAL statement_timeout = '90s';
LOCK TABLE workflow.workflow_instances, workflow.workflow_notebook_trackers, workflow.workflow_instance_steps,
    workflow.workflow_tracker_status_outbox IN ACCESS EXCLUSIVE MODE;

ALTER TABLE workflow.workflow_instance_steps ADD COLUMN IF NOT EXISTS retired_at TIMESTAMPTZ;
ALTER TABLE workflow.workflow_instance_steps ADD COLUMN IF NOT EXISTS retired_reason TEXT;
DROP INDEX workflow.uk_wis_one_active;
CREATE UNIQUE INDEX uk_wis_one_active ON workflow.workflow_instance_steps(instance_id)
    WHERE status = 'ACTIVE' AND retired_at IS NULL;

UPDATE workflow.workflow_steps SET customised_only = true
WHERE definition_id = 'NOTEBOOK_ORDER_TRACKER' AND step_order BETWEEN 6 AND 9;

DO $$
DECLARE
    item RECORD;
    visible_path INTEGER[];
    clock_now TIMESTAMPTZ := transaction_timestamp();
    clock_zone TEXT;
    local_due TIMESTAMP;
    deadline TIMESTAMPTZ;
    slot_value INTEGER;
    slot_unit TEXT;
    remaining INTEGER;
    updated_version BIGINT;
    next_step INTEGER;
BEGIN
    FOR item IN
        SELECT i.id, i.current_step, t.order_id, t.school_id, t.time_zone
        FROM workflow.workflow_instances i
        JOIN workflow.workflow_notebook_trackers t ON t.instance_id = i.id
        WHERE t.definition_id = 'NOTEBOOK_ORDER_TRACKER' AND NOT t.customised AND i.status = 'IN_PROGRESS'
        ORDER BY i.id
    LOOP
        SELECT array_agg(step_order ORDER BY step_order) INTO visible_path
        FROM workflow.workflow_instance_steps WHERE instance_id = item.id AND retired_at IS NULL;
        IF visible_path = ARRAY[1,5,10,11,12] THEN CONTINUE; END IF;
        IF visible_path IS DISTINCT FROM ARRAY[1,5,6,7,8,9,10,11,12] THEN
            RAISE EXCEPTION 'V27: non-custom notebook % has unexpected stage path %', item.order_id, visible_path;
        END IF;

        UPDATE workflow.workflow_instance_steps
        SET retired_at = clock_now, retired_reason = 'NON_CUSTOM_NOTEBOOK_PATH_V27'
        WHERE instance_id = item.id AND step_order BETWEEN 6 AND 9;

        -- Only the shared-with-binder tick keeps its meaning. The new availability checks start unchecked.
        UPDATE workflow.workflow_instance_steps
        SET data = jsonb_set(data, '{nonCustomPlanningChecks}',
                CASE WHEN jsonb_typeof(data->'planningChecks') = 'array' AND data->'planningChecks' @> '[0]'::jsonb
                     THEN '[0]'::jsonb ELSE '[]'::jsonb END), version = version + 1
        WHERE instance_id = item.id AND step_order = 5 AND NOT data ? 'nonCustomPlanningChecks';

        -- Remove only the title-receipt item. Retain and shift exact numeric old indexes 1..7; keep originals intact.
        UPDATE workflow.workflow_instance_steps s
        SET data = jsonb_set(data, '{nonCustomProductionChecks}', COALESCE((
                SELECT jsonb_agg(mapped.idx ORDER BY mapped.idx) FROM (
                    SELECT DISTINCT (value #>> '{}')::integer - 1 AS idx
                    FROM jsonb_array_elements(CASE WHEN jsonb_typeof(s.data->'productionChecks') = 'array'
                                                  THEN s.data->'productionChecks' ELSE '[]'::jsonb END)
                    WHERE value IN ('1'::jsonb,'2'::jsonb,'3'::jsonb,'4'::jsonb,'5'::jsonb,'6'::jsonb,'7'::jsonb)
                ) mapped), '[]'::jsonb)), version = version + 1
        WHERE instance_id = item.id AND step_order = 10 AND NOT data ? 'nonCustomProductionChecks';

        next_step := item.current_step;
        IF item.current_step BETWEEN 6 AND 9 THEN
            IF NOT EXISTS (SELECT 1 FROM workflow.workflow_instance_steps
                           WHERE instance_id = item.id AND step_order = 10 AND status = 'LOCKED') THEN
                RAISE EXCEPTION 'V27: non-custom notebook % cannot activate its existing follow-up', item.order_id;
            END IF;
            SELECT CASE WHEN o.school_id IS NOT NULL THEN o.sla_value ELSE d.default_sla_value END,
                   CASE WHEN o.school_id IS NOT NULL THEN o.sla_unit ELSE d.default_sla_unit END
            INTO slot_value, slot_unit
            FROM workflow.workflow_steps d
            LEFT JOIN workflow.workflow_school_step_sla o
              ON o.school_id = item.school_id AND o.definition_id = d.definition_id AND o.step_order = d.step_order
            WHERE d.definition_id = 'NOTEBOOK_ORDER_TRACKER' AND d.step_order = 10;
            deadline := NULL;
            IF slot_value IS NOT NULL AND slot_unit = 'HOURS' THEN
                deadline := clock_now + make_interval(hours => slot_value);
            ELSIF slot_value IS NOT NULL AND slot_unit = 'WORKING_DAYS' THEN
                -- Match Sla.deadline: school-local Mon-Fri; a weekend start advances to Monday midnight first.
                SELECT COALESCE((SELECT name FROM pg_timezone_names WHERE name = item.time_zone), 'UTC') INTO clock_zone;
                local_due := clock_now AT TIME ZONE clock_zone;
                WHILE extract(isodow FROM local_due) IN (6,7) LOOP
                    local_due := date_trunc('day', local_due) + interval '1 day';
                END LOOP;
                remaining := slot_value;
                WHILE remaining > 0 LOOP
                    local_due := local_due + interval '1 day';
                    IF extract(isodow FROM local_due) NOT IN (6,7) THEN remaining := remaining - 1; END IF;
                END LOOP;
                deadline := local_due AT TIME ZONE clock_zone;
            END IF;
            UPDATE workflow.workflow_instance_steps
            SET status = 'ACTIVE', started_at = clock_now, due_at = deadline, version = version + 1
            WHERE instance_id = item.id AND step_order = 10;
            next_step := 10;
        END IF;

        -- Even unchanged stage codes need a newer owner report because the visible path now contains five stages.
        UPDATE workflow.workflow_instances SET current_step = next_step, version = version + 1
        WHERE id = item.id RETURNING version INTO updated_version;
        INSERT INTO workflow.workflow_actions(instance_id, school_id, step_order, action, actor_id, notes, authority)
        VALUES (item.id, item.school_id, next_step, 'NONCUSTOM_PATH_UPGRADED', 0,
                'V27: non-custom notebook path 1/5/10/11/12; stages 6-9 retained as read-only history; new checklist meanings separated.', 'SERVER');
        INSERT INTO workflow.workflow_tracker_status_outbox AS queued(order_id, school_id, status, tracker_version)
        SELECT item.order_id, item.school_id, d.step_code, updated_version FROM workflow.workflow_steps d
        WHERE d.definition_id = 'NOTEBOOK_ORDER_TRACKER' AND d.step_order = next_step
        ON CONFLICT (order_id) DO UPDATE SET status = EXCLUDED.status, tracker_version = EXCLUDED.tracker_version,
            attempts = 0, next_attempt_at = clock_now, last_error = NULL, dead_lettered_at = NULL, updated_at = clock_now
        WHERE EXCLUDED.tracker_version > queued.tracker_version;
    END LOOP;
END $$;

-- During rollout an old revision must fail visibly rather than overwrite or complete a retired stage.
CREATE FUNCTION workflow.guard_retired_notebook_step() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    RAISE EXCEPTION USING ERRCODE = '55000', MESSAGE = 'This notebook stage is retired; reload the current workflow';
END $$;
REVOKE ALL ON FUNCTION workflow.guard_retired_notebook_step() FROM PUBLIC;
CREATE TRIGGER guard_retired_notebook_step BEFORE UPDATE OR DELETE ON workflow.workflow_instance_steps
FOR EACH ROW WHEN (OLD.retired_at IS NOT NULL) EXECUTE FUNCTION workflow.guard_retired_notebook_step();

-- An old creator starting after this migration must roll back, rather than create another historical-looking path.
-- A creator committed before the table locks was included in the backfill. Closed imported history stays admissible.
CREATE FUNCTION workflow.guard_compact_notebook_creation() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF EXISTS (SELECT 1 FROM workflow.workflow_notebook_trackers t JOIN workflow.workflow_instances i ON i.id=t.instance_id
               WHERE t.instance_id=NEW.instance_id AND NOT t.customised AND i.status='IN_PROGRESS') THEN
        RAISE EXCEPTION USING ERRCODE='55000', MESSAGE='This non-custom notebook uses the compact path; retry on the current owner';
    END IF;
    RETURN NEW;
END $$;
REVOKE ALL ON FUNCTION workflow.guard_compact_notebook_creation() FROM PUBLIC;
CREATE TRIGGER guard_compact_notebook_creation BEFORE INSERT ON workflow.workflow_instance_steps
FOR EACH ROW WHEN (NEW.definition_id='NOTEBOOK_ORDER_TRACKER' AND NEW.step_order BETWEEN 6 AND 9 AND NEW.retired_at IS NULL)
EXECUTE FUNCTION workflow.guard_compact_notebook_creation();

-- The old relay leases a row before its HTTP call. Reject that lease before it can publish the new version as 6/9.
-- Pre-lock in-flight claims have older versions: their acknowledgement cannot remove the replacement row above.
CREATE FUNCTION workflow.guard_notebook_status_relay_version() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF current_setting('app.workflow_path_version',true) IS DISTINCT FROM '27'
       AND EXISTS (SELECT 1 FROM workflow.workflow_notebook_trackers t WHERE t.order_id=OLD.order_id
                   AND t.definition_id='NOTEBOOK_ORDER_TRACKER' AND NOT t.customised) THEN
        RAISE EXCEPTION USING ERRCODE='55000', MESSAGE='This notebook status requires a path-aware relay';
    END IF;
    RETURN NEW;
END $$;
REVOKE ALL ON FUNCTION workflow.guard_notebook_status_relay_version() FROM PUBLIC;
CREATE TRIGGER guard_notebook_status_relay_version BEFORE UPDATE OF attempts ON workflow.workflow_tracker_status_outbox
FOR EACH ROW WHEN (NEW.attempts>OLD.attempts) EXECUTE FUNCTION workflow.guard_notebook_status_relay_version();

-- Current compact paths require current checklist meanings even while an older owner is still serving requests.
CREATE FUNCTION workflow.guard_compact_notebook_checks() RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE old_key TEXT; new_key TEXT; required JSONB;
BEGIN
    IF NOT EXISTS (SELECT 1 FROM workflow.workflow_notebook_trackers t WHERE t.instance_id=OLD.instance_id AND NOT t.customised)
       OR EXISTS (SELECT 1 FROM workflow.workflow_instance_steps s WHERE s.instance_id=OLD.instance_id
                  AND s.step_order BETWEEN 6 AND 9 AND s.retired_at IS NULL) THEN RETURN NEW; END IF;
    old_key:=CASE WHEN OLD.step_order=5 THEN 'planningChecks' ELSE 'productionChecks' END;
    new_key:=CASE WHEN OLD.step_order=5 THEN 'nonCustomPlanningChecks' ELSE 'nonCustomProductionChecks' END;
    required:=CASE WHEN OLD.step_order=5 THEN '[0,1,2]'::jsonb ELSE '[0,1,2,3,4,5,6]'::jsonb END;
    IF COALESCE(OLD.data->old_key,'null'::jsonb) IS DISTINCT FROM COALESCE(NEW.data->old_key,'null'::jsonb) THEN
        RAISE EXCEPTION USING ERRCODE='55000', MESSAGE='These notebook checklist meanings changed; reload the current workflow';
    END IF;
    IF OLD.status<>'COMPLETED' AND NEW.status='COMPLETED' AND NOT COALESCE(NEW.data->new_key,'[]'::jsonb) @> required THEN
        RAISE EXCEPTION USING ERRCODE='55000', MESSAGE='Complete the current notebook checklist before continuing';
    END IF;
    RETURN NEW;
END $$;
REVOKE ALL ON FUNCTION workflow.guard_compact_notebook_checks() FROM PUBLIC;
CREATE TRIGGER guard_compact_notebook_checks BEFORE UPDATE OF data,status ON workflow.workflow_instance_steps
FOR EACH ROW WHEN (OLD.definition_id='NOTEBOOK_ORDER_TRACKER' AND OLD.step_order IN (5,10) AND OLD.retired_at IS NULL)
EXECUTE FUNCTION workflow.guard_compact_notebook_checks();
