-- Current form choices change; saved form_snapshot/option_selections remain historical evidence.
SET LOCAL lock_timeout = '15s';

INSERT INTO catalog.product_options (group_id, code, label, sort_order)
SELECT g.id, choice.code, choice.label, choice.sort_order
FROM catalog.product_option_groups g
CROSS JOIN (VALUES ('S6', '6', 4), ('CUSTOM', 'Custom', 99)) choice(code, label, sort_order)
WHERE g.category_code = 'BILLBOOKS' AND g.code = 'SLIPS_PER_PAGE'
ON CONFLICT (group_id, code) DO NOTHING;

UPDATE catalog.product_options o SET sort_order = 5
FROM catalog.product_option_groups g
WHERE g.id = o.group_id AND g.category_code = 'BILLBOOKS' AND g.code = 'SLIPS_PER_PAGE'
  AND o.code = 'S8' AND o.sort_order = 4;

INSERT INTO catalog.product_option_groups
    (category_code, code, label, level, scope, input_type, unit, render, required)
VALUES ('BILLBOOKS', 'SLIPS_PER_PAGE_CUSTOM', 'Custom slips per page', 16, 'LINE', 'INTEGER', '', 'FIELD', false)
ON CONFLICT (category_code, code) DO NOTHING;

UPDATE catalog.product_options o SET active = false
FROM catalog.product_option_groups g
WHERE g.id = o.group_id AND g.category_code = 'BILLBOOKS' AND g.code = 'NUMBERING_BASED_ON'
  AND o.code = 'SLIPS_AND_PAGES' AND o.active;

INSERT INTO catalog.product_options (group_id, code, label, sort_order)
SELECT g.id, 'PC', 'PC', 3
FROM catalog.product_option_groups g
WHERE g.category_code = 'BELTS' AND g.code = 'BUCKLE_TYPE'
ON CONFLICT (group_id, code) DO NOTHING;

-- Retain explicit category choices (and an intentionally absent order code); standard TIES adopts GENERAL.
UPDATE catalog.product_categories
SET workflow_definition = 'GENERAL_ITEM_ORDER_WORKFLOW'
WHERE code = 'TIES' AND workflow_definition IS NULL AND order_code IS NOT NULL;

DO $$
BEGIN
    PERFORM set_config('app.bypass_rls', 'on', true);

    -- V38's open placed v2 predicate. A per-order definition or managed instance is explicit configuration:
    -- leave it intact rather than restart or reinterpret it. No statuses, numbers, snapshots or signatures change.
    WITH enrolled AS (
        UPDATE catalog.catalog_orders co
        SET attributes = co.attributes || jsonb_build_object(
                'trackerManaged', true, 'trackerPending', true, 'workflowDefinition', pc.workflow_definition)
        FROM catalog.product_categories pc
        WHERE pc.code = co.category AND co.category = 'TIES' AND pc.workflow_definition IS NOT NULL
          AND co.form_version = 2
          AND co.status NOT IN ('DRAFT', 'CANCELLED', 'DELIVERED', 'FULFILLED', 'REJECTED', 'RETURNED', 'COMPLETED')
          AND NOT co.attributes @> '{"trackerManaged": true}'::jsonb
          AND NOT co.attributes ? 'workflowDefinition'
        RETURNING co.id, co.school_id
    )
    INSERT INTO catalog.order_workflow_creation_queue (order_id, school_id)
    SELECT id, school_id FROM enrolled
    ON CONFLICT (order_id) DO NOTHING;
END $$;
