SET LOCAL lock_timeout='15s';
SET LOCAL statement_timeout='90s';
SET LOCAL app.bypass_rls='on';
SET LOCAL app.workflow_configuration='v1';
LOCK TABLE workflow.workflow_tracker_status_outbox IN ACCESS EXCLUSIVE MODE;
ALTER TABLE workflow.workflow_tracker_status_outbox ADD COLUMN workflow_configured BOOLEAN NOT NULL DEFAULT false;
UPDATE workflow.workflow_tracker_status_outbox o SET workflow_configured=true
FROM workflow.workflow_notebook_trackers t JOIN workflow.workflow_instances i ON i.id=t.instance_id
WHERE t.order_id=o.order_id AND i.workflow_configured;
-- The marker is carried on the queue row itself: an unaware relay cannot left-join an invisible tracker and lose metadata.
CREATE POLICY configured_relay ON workflow.workflow_tracker_status_outbox AS RESTRICTIVE
    USING(NOT workflow_configured OR current_setting('app.workflow_configuration',true)='v1')
    WITH CHECK(NOT workflow_configured OR current_setting('app.workflow_configuration',true)='v1');
CREATE FUNCTION workflow.preserve_configured_status_fence() RETURNS trigger LANGUAGE plpgsql AS $$ BEGIN
    IF OLD.workflow_configured AND NOT NEW.workflow_configured THEN
        RAISE EXCEPTION 'A configured workflow status requires an aware relay' USING ERRCODE='55000';
    END IF; RETURN NEW;
END $$;
REVOKE ALL ON FUNCTION workflow.preserve_configured_status_fence() FROM PUBLIC;
CREATE TRIGGER preserve_configured_status_fence BEFORE UPDATE ON workflow.workflow_tracker_status_outbox
    FOR EACH ROW EXECUTE FUNCTION workflow.preserve_configured_status_fence();
