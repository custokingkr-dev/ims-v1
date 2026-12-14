ALTER TABLE catalog.catalog_orders
    ADD COLUMN design_generation bigint NOT NULL DEFAULT 0,
    ADD COLUMN operations_image_uploads bigint NOT NULL DEFAULT 0,
    ADD COLUMN operations_admin_image_uploads bigint NOT NULL DEFAULT 0,
    ADD COLUMN automation_refresh_pending boolean NOT NULL DEFAULT false,
    ADD COLUMN automation_refresh_at timestamptz,
    ADD COLUMN automation_refresh_next_attempt_at timestamptz NOT NULL DEFAULT clock_timestamp(),
    ADD COLUMN automation_refresh_attempts integer NOT NULL DEFAULT 0,
    ADD COLUMN automation_placement_recorded boolean NOT NULL DEFAULT false,
    ADD COLUMN automation_completion_recorded boolean NOT NULL DEFAULT false;
-- Suppression markers use only existing explicit lifecycle facts. They create no event or historical send.
UPDATE catalog.catalog_orders SET automation_placement_recorded=true WHERE placed_at IS NOT NULL;
UPDATE catalog.catalog_orders SET automation_completion_recorded=true WHERE status IN ('COMPLETED','DELIVERED','FULFILLED') OR delivered_at IS NOT NULL;
CREATE INDEX catalog_automation_refresh_pending ON catalog.catalog_orders(automation_refresh_next_attempt_at,id) WHERE automation_refresh_pending;
ALTER TABLE catalog.catalog_order_assets
    ADD COLUMN design_root_id bigint,
    ADD COLUMN revision_number integer,
    ADD COLUMN replaces_asset_id bigint REFERENCES catalog.catalog_order_assets(id),
    ADD COLUMN change_reason varchar(500),
    ADD COLUMN uploaded_role varchar(60),
    ADD COLUMN item_label_at_upload varchar(255),
    ADD COLUMN sub_item_at_upload varchar(255),
    ADD COLUMN category_at_upload varchar(100),
    ADD COLUMN workflow_revision uuid,
    ADD COLUMN retirement_reason varchar(500);
-- Legacy history is deliberately left unknown. Its bytes and existing facts are retained.
DROP INDEX catalog.idx_catalog_order_current_assets;
DROP INDEX catalog.idx_catalog_order_current_line_design;
CREATE UNIQUE INDEX catalog_current_design_root ON catalog.catalog_order_assets(order_id,design_root_id)
    WHERE superseded_at IS NULL AND design_root_id IS NOT NULL;
CREATE TABLE catalog.design_write_receipts (
    order_id varchar(255) NOT NULL,
    request_id uuid NOT NULL, school_id bigint NOT NULL, fingerprint text,
    actor_id bigint, actor_role varchar(60), state varchar(20) NOT NULL DEFAULT 'PENDING'
        CHECK(state IN ('PENDING','COMMITTED','ABORTED')),
    asset_id bigint, generation bigint NOT NULL DEFAULT 0,
    peer_required boolean NOT NULL DEFAULT false, peer_finished boolean NOT NULL DEFAULT false,
    peer_attempted boolean NOT NULL DEFAULT false,
    peer_next_attempt_at timestamptz NOT NULL DEFAULT clock_timestamp(),peer_attempts integer NOT NULL DEFAULT 0,
    created_at timestamptz NOT NULL DEFAULT clock_timestamp(), finished_at timestamptz,
    PRIMARY KEY(order_id,request_id),
    FOREIGN KEY(order_id,school_id) REFERENCES catalog.catalog_orders(id,school_id) ON DELETE CASCADE,
    FOREIGN KEY(asset_id,order_id,school_id) REFERENCES catalog.catalog_order_assets(id,order_id,school_id)
);
CREATE INDEX catalog_design_receipt_pending ON catalog.design_write_receipts(peer_next_attempt_at,created_at) WHERE NOT peer_finished AND state<>'PENDING';
CREATE TABLE catalog.order_automation_occurrences (
    event_id uuid PRIMARY KEY, order_id varchar(255) NOT NULL,
    school_id bigint NOT NULL, occurrence_key text NOT NULL, event_type varchar(60) NOT NULL,
    occurred_at timestamptz NOT NULL DEFAULT clock_timestamp(), payload jsonb NOT NULL,
    UNIQUE(order_id,occurrence_key),
    FOREIGN KEY(order_id,school_id) REFERENCES catalog.catalog_orders(id,school_id) ON DELETE CASCADE
);
DO $$ DECLARE t text; BEGIN
    FOREACH t IN ARRAY ARRAY['design_write_receipts','order_automation_occurrences'] LOOP
        EXECUTE format('ALTER TABLE catalog.%I ENABLE ROW LEVEL SECURITY',t);
        EXECUTE format('ALTER TABLE catalog.%I FORCE ROW LEVEL SECURITY',t);
        EXECUTE format($p$CREATE POLICY tenant_isolation ON catalog.%I USING (
            school_id=nullif(current_setting('app.current_school_id',true),'')::bigint
            OR current_setting('app.bypass_rls',true)='on'
            OR school_id=ANY(string_to_array(nullif(current_setting('app.operator_schools',true),''),',')::bigint[]))
            WITH CHECK (school_id=nullif(current_setting('app.current_school_id',true),'')::bigint
            OR current_setting('app.bypass_rls',true)='on'
            OR school_id=ANY(string_to_array(nullif(current_setting('app.operator_schools',true),''),',')::bigint[]))$p$,t);
    END LOOP;
    IF EXISTS(SELECT 1 FROM pg_roles WHERE rolname='app_rt') THEN
        REVOKE ALL ON catalog.design_write_receipts,catalog.order_automation_occurrences FROM app_rt;
        GRANT SELECT,INSERT ON catalog.design_write_receipts,catalog.order_automation_occurrences TO app_rt;
        GRANT UPDATE(state,asset_id,generation,peer_finished,finished_at,peer_attempted,peer_next_attempt_at,peer_attempts) ON catalog.design_write_receipts TO app_rt;
        REVOKE UPDATE ON catalog.catalog_order_assets FROM app_rt;
        GRANT UPDATE(superseded_at,superseded_by,retirement_reason) ON catalog.catalog_order_assets TO app_rt;
    END IF;
END $$;
CREATE FUNCTION catalog.require_design_revision_writer() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF TG_OP='DELETE' AND NOT EXISTS(SELECT 1 FROM catalog.catalog_orders WHERE id=OLD.order_id) THEN RETURN OLD; END IF;
    IF current_setting('app.design_revision_write',true) IS DISTINCT FROM 'v1' THEN
        RAISE EXCEPTION 'Design revision protocol required; refresh before changing artwork';
    END IF;
    IF TG_OP='DELETE' THEN
        -- Cascading order erasure remains possible, but individual originals are immutable.
        IF EXISTS(SELECT 1 FROM catalog.catalog_orders WHERE id=OLD.order_id) THEN
            RAISE EXCEPTION 'Original design files cannot be deleted';
        END IF;
        RETURN OLD;
    END IF;
    IF TG_OP='UPDATE' AND (to_jsonb(NEW)-ARRAY['superseded_at','superseded_by','retirement_reason'])
        IS DISTINCT FROM (to_jsonb(OLD)-ARRAY['superseded_at','superseded_by','retirement_reason']) THEN
        RAISE EXCEPTION 'Design revision originals and association facts are immutable';
    END IF;
    IF TG_OP='UPDATE' AND OLD.superseded_at IS NOT NULL AND ROW(NEW.superseded_at,NEW.superseded_by,NEW.retirement_reason)
        IS DISTINCT FROM ROW(OLD.superseded_at,OLD.superseded_by,OLD.retirement_reason) THEN
        RAISE EXCEPTION 'A retired design revision cannot be restored or changed';
    END IF;
    RETURN NEW;
END $$;
CREATE TRIGGER design_revision_writer BEFORE INSERT OR UPDATE OR DELETE ON catalog.catalog_order_assets
    FOR EACH ROW EXECUTE FUNCTION catalog.require_design_revision_writer();
