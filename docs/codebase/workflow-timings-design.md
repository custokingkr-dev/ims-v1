# Category time slots and latest uploaded designs

[Index](INDEX.md) · [Design](../superpowers/specs/2026-12-13-workflow-timings-design.md) · [Plan](../superpowers/plans/2026-12-13-workflow-timings-design.md)

In progress and unreleased from `b2f7beff90cabe189a0fae86af596e246b22a907` on `feat/workflow-timings-design`. User explicitly confirmed independent timings per catalogue category and customised/non-customised notebook variant. Primary `.vscode/settings.json` is excluded. Dev-only release scope and both disabled messaging channels remain.

## School PDF retirement and latest uploaded design

All five `services/operations-service/src/main/resources/workflow-templates/*.json` templates now declare `LATEST_DESIGN` at Order Details. Notebook planning's derived `ORDER_FOLDER` is replaced too. Notebook intake no longer declares `orderPdfLink` or its fields-present gate. Stage identities, uploads, CDR/head approval and other gates remain. `StepDataRules.merge` keeps historical undeclared fields but refuses attempts to edit the retired key; no database deletion/migration is needed for this presentation/gate change.

`frontend/src/features/orders/workflow/blocks/Block.tsx` dispatches `LATEST_DESIGN` to `LatestDesignBlock`. Legacy cached `ORDER_PDF_LINK`/`ORDER_FOLDER` blocks dispatch to the same read-only card, with no PDF input. The dead folder renderer is removed. `Sidebar` no longer mounts Current Design Preview.

`workflowApi.designFiles` reads the existing authenticated catalogue asset list, filters DESIGN_DRAFT and sorts by upload timestamp/id. `designFiles.latestDesignFile` independently picks the newest non-superseded upload with the same deterministic tie rule. `LatestDesignBlock` distinguishes loading, no active upload and list failure (with Retry). It uses existing authenticated raster blobs and file open/download handling; PDF/CDR design uploads remain supported. The displayed artwork is an upload, not an approval claim or a new intake requirement. A child keyed by order/file prevents an old image from appearing after scope changes; object URLs are revoked.

`context.useDesignFiles` now versions read requests and order-scope identities. The prior implementation accepted an older same-order refresh, an old A response after A→B→A, and a reload captured by a previous order. All three were reproduced by failing tests, then passed after scope/request guards. Newly displayed order scopes start empty/loading rather than borrowing old files.

Observed Task1: owner baseline4/frontend baseline122 passed. New owner tests failed twice (PDF still required/editable); new component suite failed on the absent implementation; all three request-race tests failed with stale results/extra reads. New component/race selection9 passed. Updated obsolete sidebar/PDF assertions while preserving generic stale-field recovery; final affected frontend selection129 and owner policy6 passed. No full-suite, browser, hosted or release result is claimed at this checkpoint.

## Independent category and notebook-variant timing profiles

Confirmed requirement; implementation remains to trace. Current shared definition-only persistence is in `OrderWorkflowRepository.definitionSteps/schoolSla/updateDefaultSla/upsertSchoolSla/deleteSchoolSla`; activation and rendering callers are `OrderWorkflowService.effectiveSla/slaOf/assemble`. `NotebookAdminPanel.TimeSlotsTab` currently offers five internal definitions. The next task introduces independent owner-local profiles, scoped optional contract parameters and catalogue-derived choices without renumbering stages or changing active deadlines.

Remaining: timing persistence/API/UI/contract work; relevant full checks and one whole-branch review; dev CI/CD, hosted synthetic evidence/cleanup, final guide refresh and workspace handoff. Actual bot activation remains outside this task.
