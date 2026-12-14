SET LOCAL lock_timeout='15s';
-- A rolling old writer must not place a structured workflow order without the publication ordering lock.
CREATE FUNCTION catalog.require_workflow_placement_protocol() RETURNS trigger LANGUAGE plpgsql AS $$ BEGIN
    IF NEW.form_version<>2 OR NEW.placed_at IS NULL THEN RETURN NEW; END IF;
    IF TG_OP='UPDATE' THEN IF OLD.placed_at IS NOT NULL THEN RETURN NEW; END IF; END IF;
    IF current_setting('app.workflow_placement_protocol',true)='v1' THEN RETURN NEW; END IF;
    IF EXISTS(SELECT 1 FROM catalog.product_categories c WHERE c.code=NEW.category AND c.workflow_definition IS NOT NULL) THEN
        RAISE EXCEPTION 'Workflow placement protocol changed; reload the current order service' USING ERRCODE='55000';
    END IF;
    RETURN NEW;
END $$;
CREATE TRIGGER require_workflow_placement_protocol BEFORE INSERT OR UPDATE OF placed_at ON catalog.catalog_orders
    FOR EACH ROW EXECUTE FUNCTION catalog.require_workflow_placement_protocol();
