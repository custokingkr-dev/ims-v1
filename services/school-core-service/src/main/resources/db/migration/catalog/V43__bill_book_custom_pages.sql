-- Extend current definitions. Saved form snapshots, selections and fixed choices remain unchanged.
SET LOCAL lock_timeout = '15s';

INSERT INTO catalog.product_options(group_id, code, label, sort_order)
SELECT id, 'CUSTOM', 'Custom', 99
FROM catalog.product_option_groups WHERE category_code = 'BILLBOOKS' AND code = 'PAGES'
ON CONFLICT (group_id, code) DO NOTHING;

INSERT INTO catalog.product_option_groups
    (category_code, code, label, level, scope, input_type, unit, render, required)
VALUES ('BILLBOOKS', 'PAGES_CUSTOM', 'Custom pages per book', 19, 'LINE', 'INTEGER', '', 'FIELD', false)
ON CONFLICT (category_code, code) DO NOTHING;
