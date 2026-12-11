-- Bill-book QC expands from three checks to eight under a distinct checklist key. Keep original qcChecks untouched;
-- stale clients submitting that old key are refused by the new template rather than changing new check meanings.
-- Map only checks whose meanings match:
-- old size 0 -> new size 0, old books/copies 1 -> new copies 1, old design 2 -> new design 7.
-- New paper/print color, numbering, slips and perforation requirements remain unchecked. Imported unknown values are
-- retained verbatim in qcChecks but cannot silently assert a new requirement. Completed stages are not reopened.
UPDATE workflow.workflow_instance_steps s
SET data = jsonb_set(
        s.data, '{billBookQcChecks}',
        COALESCE((
            SELECT jsonb_agg(mapped.idx ORDER BY mapped.idx)
            FROM (
                SELECT DISTINCT CASE
                    WHEN value = '0'::jsonb THEN 0
                    WHEN value = '1'::jsonb THEN 1
                    WHEN value = '2'::jsonb THEN 7
                END AS idx
                FROM jsonb_array_elements(s.data -> 'qcChecks')
            ) mapped
            WHERE mapped.idx IS NOT NULL
        ), '[]'::jsonb), true),
    version = s.version + 1
FROM workflow.workflow_steps definition
WHERE s.definition_id = 'BILL_BOOK_ORDER_WORKFLOW'
  AND definition.definition_id = s.definition_id
  AND definition.step_order = s.step_order
  AND definition.step_code = 'PRE_PRINT_QUALITY_CHECK'
  AND jsonb_typeof(s.data -> 'qcChecks') = 'array'
  AND NOT (s.data ? 'billBookQcChecks');
