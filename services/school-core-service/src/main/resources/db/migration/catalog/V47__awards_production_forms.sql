SET LOCAL lock_timeout='15s';
-- Only new form snapshots opt in. Historical snapshots and placed orders are deliberately untouched.
ALTER TABLE catalog.product_categories ADD COLUMN production_profile VARCHAR(40)
    CHECK (production_profile IS NULL OR production_profile = 'AWARDS_V1');
INSERT INTO catalog.product_categories(code,label,description,order_type,form_enabled,paged,notes_enabled,sort_order,order_code,item_noun,workflow_definition,production_profile)
VALUES('MEDALS','Medals','Medals by award, colour, ribbon and supply source','One-time',true,false,true,16,'MDL','medal','GENERAL_ITEM_ORDER_WORKFLOW','AWARDS_V1');
UPDATE catalog.product_categories SET production_profile='AWARDS_V1',workflow_definition='GENERAL_ITEM_ORDER_WORKFLOW'
WHERE code IN ('TROPHIES','TIES');

INSERT INTO catalog.product_option_groups(category_code,code,label,level,scope,input_type,render,required) VALUES
('TROPHIES','AWARD_TEXT','Award / category wording',2,'LINE','TEXT','FIELD',true),
('TROPHIES','STICKER_ONLY','Only stickers needed (school supplies trophy)',3,'LINE','SELECT','SEGMENTED',true),
('TIES','CATEGORY_TEXT','Category / class wording',3,'LINE','TEXT','FIELD',false),
('MEDALS','AWARD_TEXT','Award / category wording',1,'LINE','TEXT','FIELD',true),
('MEDALS','GOLD_QTY','Gold quantity',2,'LINE','INTEGER','FIELD',true),
('MEDALS','SILVER_QTY','Silver quantity',3,'LINE','INTEGER','FIELD',true),
('MEDALS','BRONZE_QTY','Bronze quantity',4,'LINE','INTEGER','FIELD',true),
('MEDALS','GOLD_STICKER_ONLY','Gold: only stickers needed',5,'LINE','SELECT','SEGMENTED',false),
('MEDALS','SILVER_STICKER_ONLY','Silver: only stickers needed',6,'LINE','SELECT','SEGMENTED',false),
('MEDALS','BRONZE_STICKER_ONLY','Bronze: only stickers needed',7,'LINE','SELECT','SEGMENTED',false),
('MEDALS','RIBBON_TYPE','Ribbon type',8,'LINE','SELECT','SELECT',true),
('MEDALS','HOOK_NEEDED','Ribbon hook needed',9,'LINE','SELECT','SEGMENTED',true),
('MEDALS','RIBBON_SOURCE','Ribbons supplied by',10,'ORDER','SELECT','SEGMENTED',false),
('MEDALS','HOOK_SOURCE','Hooks supplied by',11,'ORDER','SELECT','SEGMENTED',false);
INSERT INTO catalog.product_options(group_id,code,label,sort_order)
SELECT g.id,v.code,v.label,v.position FROM catalog.product_option_groups g CROSS JOIN
    (VALUES('YES','Yes',1),('NO','No',2)) v(code,label,position)
WHERE (g.category_code='TROPHIES' AND g.code='STICKER_ONLY') OR
    (g.category_code='MEDALS' AND g.code IN ('GOLD_STICKER_ONLY','SILVER_STICKER_ONLY','BRONZE_STICKER_ONLY','HOOK_NEEDED'));
INSERT INTO catalog.product_options(group_id,code,label,sort_order)
SELECT g.id,v.code,v.label,v.position FROM catalog.product_option_groups g CROSS JOIN
    (VALUES('SCHOOL','School',1),('CUSTOKING','Custoking',2)) v(code,label,position)
WHERE g.category_code='MEDALS' AND g.code IN ('RIBBON_SOURCE','HOOK_SOURCE');
INSERT INTO catalog.product_options(group_id,code,label,sort_order)
SELECT g.id,v.code,v.label,v.position FROM catalog.product_option_groups g CROSS JOIN (VALUES
('SATIN_HALF_INCH','Satin 0.5 inch',1),('SATIN_1_INCH','Satin 1 inch',2),('SATIN_2_INCH','Satin 2 inch',3),
('MULTICOLOR_12_MM','Multicolor 12 mm',4),('MULTICOLOR_16_MM','Multicolor 16 mm',5),('MULTICOLOR_20_MM','Multicolor 20 mm',6)) v(code,label,position)
WHERE g.category_code='MEDALS' AND g.code='RIBBON_TYPE';
ALTER TABLE catalog.design_write_receipts ADD COLUMN line_key UUID;

-- Unaware structured writers must fail before creating a new form without its profile.
-- Version 1 legacy commands and owner-only consolidation retain their existing representation.
CREATE FUNCTION catalog.require_awards_form_awareness() RETURNS trigger LANGUAGE plpgsql AS $$ BEGIN
    IF NEW.form_version=2
        AND EXISTS(SELECT 1 FROM catalog.product_categories c WHERE c.code=NEW.category AND c.production_profile='AWARDS_V1')
        AND coalesce(NEW.form_snapshot #>> '{category,productionProfile}','') <> 'AWARDS_V1' THEN
        RAISE EXCEPTION 'Awards production form protocol changed; reload the current order service' USING ERRCODE='55000';
    END IF;
    RETURN NEW;
END $$;
CREATE TRIGGER require_awards_form_awareness BEFORE INSERT ON catalog.catalog_orders
    FOR EACH ROW EXECUTE FUNCTION catalog.require_awards_form_awareness();

-- Final transaction state, after startTracker captures canonical lines. A rollback-era writer cannot place marked drafts.
CREATE FUNCTION catalog.require_awards_placement_facts() RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE saved catalog.catalog_orders%ROWTYPE;
BEGIN
    SELECT * INTO saved FROM catalog.catalog_orders WHERE id=NEW.id;
    IF saved.placed_at IS NOT NULL AND saved.form_snapshot #>> '{category,productionProfile}'='AWARDS_V1' THEN
        IF coalesce(saved.attributes->>'productionProfile','')<>'AWARDS_V1'
            OR coalesce(saved.attributes #>> '{productionFacts,schemaVersion}','')<>'1'
            OR coalesce(saved.attributes #>> '{productionFacts,categoryCode}','')<>saved.category
            OR coalesce(jsonb_array_length(saved.attributes #> '{productionFacts,lines}'),0)=0 THEN
            RAISE EXCEPTION 'Awards placement requires canonical production facts; reload the current order service' USING ERRCODE='55000';
        END IF;
    END IF;
    RETURN NULL;
END $$;
CREATE CONSTRAINT TRIGGER require_awards_placement_facts AFTER INSERT OR UPDATE OF placed_at ON catalog.catalog_orders
    DEFERRABLE INITIALLY DEFERRED FOR EACH ROW EXECUTE FUNCTION catalog.require_awards_placement_facts();

-- A rolled-back queue reader must not omit captured production facts and send the legacy peer body.
CREATE FUNCTION catalog.require_awards_queue_awareness() RETURNS trigger LANGUAGE plpgsql AS $$ BEGIN
    IF coalesce(current_setting('app.awards_queue_protocol',true),'')<>'v1'
        AND EXISTS(SELECT 1 FROM catalog.catalog_orders co WHERE co.id=NEW.order_id
            AND co.attributes->>'productionProfile'='AWARDS_V1') THEN
        RAISE EXCEPTION 'Awards queue protocol changed; use the current order service' USING ERRCODE='55000';
    END IF;
    RETURN NEW;
END $$;
CREATE TRIGGER require_awards_queue_awareness BEFORE UPDATE OF attempts ON catalog.order_workflow_creation_queue
    FOR EACH ROW EXECUTE FUNCTION catalog.require_awards_queue_awareness();
