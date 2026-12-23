-- A line retains its identity when draft editing rebuilds the physical line rows.
ALTER TABLE catalog.catalog_order_lines ADD COLUMN line_key uuid NOT NULL DEFAULT gen_random_uuid();
ALTER TABLE catalog.catalog_order_lines ADD CONSTRAINT catalog_order_line_key_unique UNIQUE (order_id, line_key);
-- Historical artwork remains shared: never guess which line an old upload belongs to.
ALTER TABLE catalog.catalog_order_assets ADD COLUMN line_key uuid;
CREATE INDEX catalog_order_asset_line_key ON catalog.catalog_order_assets(order_id, line_key) WHERE superseded_at IS NULL;
DROP INDEX catalog.idx_catalog_order_current_assets;
CREATE UNIQUE INDEX idx_catalog_order_current_assets ON catalog.catalog_order_assets(school_id,order_id,asset_kind)
    WHERE superseded_at IS NULL AND line_key IS NULL AND asset_kind NOT IN ('PRINT_REFERENCE','DESIGN_DRAFT');
CREATE UNIQUE INDEX idx_catalog_order_current_line_design ON catalog.catalog_order_assets(school_id,order_id,line_key)
    WHERE superseded_at IS NULL AND line_key IS NOT NULL;

-- Fence old application revisions during rollout: they replace every DESIGN and rebuild draft lines without keys.
CREATE FUNCTION catalog.require_line_design_writer() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF current_setting('app.line_design_write', true) IS DISTINCT FROM 'v1' THEN
        IF TG_TABLE_NAME = 'catalog_order_assets' AND OLD.line_key IS NOT NULL THEN
            RAISE EXCEPTION 'Refresh before changing line designs: line artwork protocol required';
        ELSIF TG_TABLE_NAME = 'catalog_order_lines' AND EXISTS (
            SELECT 1 FROM catalog.catalog_orders o WHERE o.id=OLD.order_id
        ) AND EXISTS (
            SELECT 1 FROM catalog.catalog_order_assets a WHERE a.order_id=OLD.order_id AND a.line_key=OLD.line_key AND a.superseded_at IS NULL
        ) THEN
            RAISE EXCEPTION 'Refresh before changing line designs: line artwork protocol required';
        END IF;
    END IF;
    IF TG_OP='DELETE' THEN RETURN OLD; END IF;
    RETURN NEW;
END $$;
CREATE TRIGGER line_design_asset_writer BEFORE UPDATE OF superseded_at ON catalog.catalog_order_assets
    FOR EACH ROW EXECUTE FUNCTION catalog.require_line_design_writer();
CREATE TRIGGER line_design_draft_writer BEFORE DELETE ON catalog.catalog_order_lines
    FOR EACH ROW EXECUTE FUNCTION catalog.require_line_design_writer();
