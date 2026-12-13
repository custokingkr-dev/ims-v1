# Flex, flute boards, standees and non-notebook intake: 13 December 13:26

[Index](INDEX.md) · [Design](../superpowers/specs/2026-12-13-print-workflows-1326-design.md) · [Execution plan](../superpowers/plans/2026-12-13-print-workflows-1326.md)

**In progress, unreleased.** Reviewed baseline `f27e531c5f7c2bc2557ccfb2eb2c49b92d43fb45`; dev still serves `d094b694`. The linked [proposal](https://docs.google.com/document/d/1x_x71765zkNGhFNrlfXSmb6uNSOVRilBy_tYwW9ALg0/edit?usp=sharing) section13-12-26 13:26 adds ten requests. Text SHA-256 `b530a690af4b9e4be16e5dd6a880daec5944070120c2ea5fd52124d7808bdaf8`; ten added screenshots inspected, earlier41 image pixel hashes unchanged. Primary settings remain excluded.

| Requirement | Source entry and current finding |
| --- | --- |
| Flex CDR dimensions/fonts/CorelDraw, added ribits QC, follow-up ribits | [FLEX template](../../services/operations-service/src/main/resources/workflow-templates/FLEX_ORDER_WORKFLOW.json): current old checks need replacement under separate keys. |
| All non-notebook intake tables/PDF removal; flute-board save error/planning | [EffectiveWorkflowTemplate.resolve](../../services/operations-service/src/main/java/com/custoking/ims/operationsservice/application/orderworkflow/template/EffectiveWorkflowTemplate.java): flute already has its variant; other GENERAL categories and FLIERS retain PDF. [ProductOrderDetails.from](../../services/school-core-service/src/main/java/com/custoking/ims/schoolcoreservice/catalog/domain/ProductOrderDetails.java) currently projects only five categories. |
| Flute-board cutting and standee pasting follow-up | Same effective-template resolver: both currently retain the four generic follow-up meanings. Belts already has its distinct five-check policy and must remain unchanged. |
| Flute-board invalid PDF field / current browser refresh | [OrderWorkflowPage.refresh/reload](../../frontend/src/features/orders/workflow/OrderWorkflowPage.tsx) reloads the view but not cached templates. [workflowApi.template](../../frontend/src/features/orders/workflow/api.ts) caches by saved category/customization/path for the page lifetime. [OrderDetailEntry](../../frontend/src/features/orders/workflow/OrderDetailEntry.tsx) serves All orders too. Exact screenshot-session cause is not yet verified. |

Remaining: trace and implement the owner/migration, remaining saved table projections and cache recovery; run focused/full/review/CI/dev/hosted checks and save final evidence. Private progress: `.superpowers/sdd/2026-12-13-print-workflows-1326/`; logs: `artifacts/dec13-print-workflows-1326/`.
