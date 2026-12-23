-- operations:<outbox id> preserves snapshot order even when Pub/Sub delivery is reordered.
-- Existing facts retain timestamp ordering until their next sequenced snapshot arrives.
ALTER TABLE reporting.fact_firefighting_request
    ADD COLUMN source_event_sequence BIGINT;

-- A rolling deployment can leave an old projector running briefly. Its UPDATE omits
-- the new column, so an application-only guard would let it corrupt a sequenced fact.
-- Raise instead of silently skipping: the old processor must retain the event for retry
-- by a compatible consumer. A rollback must retain a sequence-aware projector.
CREATE FUNCTION reporting.guard_firefighting_projection_sequence() RETURNS trigger
LANGUAGE plpgsql AS $$
BEGIN
    IF OLD.source_event_sequence IS NOT NULL
       AND (NEW.source_event_sequence IS NULL OR NEW.source_event_sequence <= OLD.source_event_sequence) THEN
        RAISE EXCEPTION 'firefighting projection requires a newer source event sequence'
            USING ERRCODE = '40001';
    END IF;
    RETURN NEW;
END;
$$;

CREATE TRIGGER guard_firefighting_projection_sequence
    BEFORE UPDATE ON reporting.fact_firefighting_request
    FOR EACH ROW EXECUTE FUNCTION reporting.guard_firefighting_projection_sequence();
