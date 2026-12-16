# Medal, Trophy and Tie production

Implementation baseline: `0606cea0f7d0055df9bc4a293af698057170415b`; approved requirements are in [the design](../superpowers/specs/2026-12-16-medal-trophy-tie-design.md), with [client evidence](client-autosync-medal-trophy-tie.md). School Core implementation commits are `d1c23e52`/`6c0b7af0`, frontend `5ecedfa6`, Operations `beb3d7a4`, gateway `37759930`, with shared authorization/contracts in `41c98ef8`. Dev deployment is not yet claimed; production remains held.

## Targeted entry points

Paths below are repository-relative. Java owners retain their existing package roots under the named service's `src/main/java/com/custoking/ims/` directory.

| Feature | First source to read | Follow next |
| --- | --- | --- |
| Native Trophy awards and school-supplied hardware | `frontend/src/features/catalog/ProductFormBuilder.tsx`: `addTrophy`, `save` | School Core `catalog/domain/AwardsOrderPolicy.java`, `ProductFormRuleEngine.normalise`; catalog V47 |
| Medal quantities, colour flags, six ribbon choices, per-order component source | `frontend/src/features/catalog/awardsRules.ts`: `awardsErrors`, `sourceNeeded` | School Core `AwardsOrderPolicy.prepare/validate`; catalog V47 |
| Tie descriptions and mandatory actual length | `ProductFormBuilder`, `awardsRules` | School Core `AwardsWorkbookParser.normalize`; captured `TIE_TYPE` and `LENGTH` options |
| Explicit Excel import, row correction, embedded images | `frontend/src/features/catalog/WorkbookImport.tsx`: `WorkbookImport` | `CatalogOrderFormController`, `CatalogOrderFormService.previewAwardsWorkbook`, `AwardsWorkbookParser.parse` |
| New placement, durable handoff and old-peer refusal | School Core `CatalogOrderFormService`, `NotebookTrackerCreationQueue` | `OperationsTrackerClient.create`; Operations `api/internal/OrderWorkflowMachineController` |
| Five execution paths, stage gates, counts and approvals | `frontend/src/features/orders/production/ProductionWorkspace.tsx` | Operations `ProductionExecutionController.action`, `ProductionExecutionService.action`, `application/production/ProductionExecution.act/errors` |
| Sub Item specifications, multiple designs and original history | `frontend/src/features/orders/production/ProductionDesigns.tsx` | `DesignManagement`; School Core design receipts; Operations `reserveDesign/finishDesign/designAccess` |
| Production configuration, school timings and revision migration | `frontend/src/features/orders/production/ProductionSetup.tsx` | `ProductionExecutionService.changeProfile/migrationPreview/migrationApply`; workflow V40 |
| Worklist and legacy selection | `NotebookWorklistPanel`, `production/ProductionWorklist.tsx`; `workflow/OrderDetailEntry.tsx` | Production owner GET selects the new workspace; only an actual404 falls back to legacy |
| PDF details and image previews | `workflow/OrderDetailsActions.tsx`: `OrderPdfActions` | School Core `ProductOrderDetails.from`, `OrderDetailsExport.create`; [shared PDF trace](pdf-order-designs.md) |
| Aggregate status, dates and Telegram occurrences | Operations `ProductionExecutionService.recordStatus/automationPolicy/drainAutomation` | `TrackerStatusOutbox`, School Core `applyTrackerStatus`; [shared automation trace](design-history-telegram-automations.md) |

## Intake to persisted execution

1. Catalog V47 adds MEDALS and marks new MEDALS/TROPHIES/TIES form snapshots with `category.productionProfile=AWARDS_V1`. `ProductCatalogRepository` returns the marker. Existing snapshots remain authoritative; category name alone does not opt an old draft into the new workflow.
2. `ProductFormBuilder` saves stable Sub Item `lineKey` values, specifications and initial designs through the existing Catalogue APIs. Trophy Add preserves separate awards sharing one model. `AwardsOrderPolicy` derives Medal quantity from gold/silver/bronze, rejects invalid totals, requires explicit flags for positive colours and requires applicable ribbon/hook sources. The normalizer validates actual option identities. Quotes remain under the existing server authority.
3. `WorkbookImport` calls the read-only multipart `/catalog/orders/workbook-preview` endpoint. The selected school/order supplies identity. `AwardsWorkbookParser` bounds XLSX/ZIP input, identifies product tables, retains source row identity, rejects formulas/errors and associates pictures with their anchored Sub Item. Review/correction precedes normal draft save/upload; preview never places an order. The blank supplied Medal workbook is a specification template, not an order.
4. `CatalogOrderFormService` captures canonical facts on placement: schema version, category, saved selections and typed attributes, line membership, required date and source version. `NotebookTrackerCreationQueue` retains this durable command. The production-only internal create route prevents an old peer from silently creating a legacy execution. Failed/uncertain delivery stays under the existing retry queue.
5. `ProductionExecutionService.create` selects immutable profiles effective at original placement and creates one order group atomically. `ProductionExecutionRepository` stores it in `workflow.workflow_production_orders`; profiles are append-only rows in `workflow.workflow_production_profiles`. A repeated create must match captured composition. Awareness fences prevent new/legacy execution duplication. The new tables use forced RLS and bounded runtime grants; the create/audit role scripts preserve those grants on rerun.

## Execution, designs and completion

`ProductionExecution.defaults` defines nine stages for Medal and Trophy, five for Readymade Tie and seven each for Cotton and Satin Tie. A mixed Tie order retains one commercial ID with separate READYMADE/COTTON/SATIN tracks. Each track has its own assignee, stage versions, designs and progress.

The action API locks the parent group, validates the expected stage version and request UUID, enforces scope/assignment, applies typed values/checklists and records attributable history. Required counts must match saved Sub Items and Medal colours. Approval, request-changes and reopen actions require exact Operator Superadmin. Reopening invalidates affected downstream work and prior artwork approval. Sibling tracks retain their own state. An exact request replay cannot advance a second stage; changed payload conflicts.

Design writes carry the exact member line and pinned revision. School Core retains immutable assets/receipts and delegates current eligibility to Operations. Approved work requires Operator Superadmin reopening before replacement. Pending peer resolution freezes further workflow changes rather than guessing whether an upload succeeded. Original downloads and the shared history/gallery remain available. See the [existing design protocol](design-history-telegram-automations.md#upload-replace-and-view-history) for shared storage and fourth-upload counting.

Sticker-only YES means Custoking prints and pastes onto school-provided hardware. Receipt counts, condition and evidence gate pasting; it does not remove the deliverable quantity. Ribbon/hook source is chosen per order for the applicable school-provided subset. Ordinary Custoking-supplied items retain their component procurement work. No hardware rate is inferred for school property.

Each mutation records aggregate status with the monotonic parent version. `TrackerStatusOutbox` carries a production step snapshot, so its relay does not depend on a missing legacy tracker row. School Core applies only newer versions and produces canonical lifecycle events. The parent completes after every present track completes; track completion does not create another commercial order.

## Dates, configuration and compatibility

The required order date wins. Otherwise `ProductionExecution.estimate` takes the latest full-path end among present tracks, starting from original placement in the captured time zone. All three default Tie tracks therefore use the longest198-hour path rather than summing parallel work. An uncomputable present path leaves the aggregate estimate unavailable. Planning dates do not override this rule.

Operator Superadmin publishes independent profile revisions, including school overrides. New orders capture the applicable revision; existing orders retain their captured timings and active due timestamps. A reviewed migration must bind current order version, explicit target revisions and the exact preview; it retains completed proof/history and refuses incompatible controls. Legacy orders lacking trusted composition remain blocked with reasons, rather than inferred from category alone.

Existing Scheduler/relay paths invoke production deadline evaluation and design reconciliation. Overdue occurrences use the aggregate date once per order/date, and the existing recipient eligibility, deduplication, dry-run/live policy and lateness controls remain authoritative. This feature adds no bot secret, provider activation or live rule.

## Verification and release

Observed local checks before publication:

- School Core selected Maven regressions:196 passed; after the final mandatory-policy guard, `AwardsFormRulesTest,AwardsProductionIntegrationTest`:11 passed. Client workbook read-only evidence:2 checks passed; Trophy39rows/49pieces/eight variants, blank Medal template refusal, six Medal sample pictures, Tie456pieces with explicit missing-length errors.
- Operations full Maven run:911 tests, three legacy overload mock failures. Those were fixed; final selected `ProductionExecutionIntegrationTest,ProductionExecutionTest,ProductionExecutionControllerTest,OrderWorkflowMachineControllerTest,OrderWorkflowAutomationMachineControllerTest,MachineCallerFilterTest`:56 passed, including16 real PostgreSQL cases. The full suite was not repeated locally after that targeted fix; exact-tree CI remains a release gate.
- Gateway full selected Node suite:152 passed. Route/client contract tests:32 passed. Machine-route audit mutation selection:four passed. API inventory and generated clients are current.
- Frontend production build passed; focused native/production Vitest25 passed and affected legacy158 passed. Playwright18 cases passed at390/1440px, including six new category/track cases and12 existing PDF/gallery cases; the six new cases passed again after final encoding changes. Browser responses are mocked, not hosted proof.
- `python -m unittest scripts.tests.create_app_rt_role_migrated_test.CreateAppRtRoleMigratedInvariantTests`:20 passed on real migrated PostgreSQL, including grants/callback parity and rerun invariants. Six synthetic role checks and eight narrowing-list checks also passed. Required authorization, deployment, runtime/schema/package/contract/pool/build/test/security audits and guarded-class drift checks passed.
- One independent whole-branch review reproduced a verified-reference bypass: Readymade/Cotton artwork could change after intake verification. `ProductionExecutionService.verifiedReference` now refuses both access and locked reservation until exact Operator Superadmin reopens intake. The reviewer confirmed the source/race fix; the corresponding real PostgreSQL regression passed in the final56-test selection at `beb3d7a4`.

Remaining release checks: exact-tree hosted CI, dev rollout/migration/image binding and synthetic hosted workflows/PDFs. No prototype assertion, mocked browser response or local database test is evidence of a hosted provider delivery. Refresh this note from the reviewed release commit and current working-tree diff before relying on it.
