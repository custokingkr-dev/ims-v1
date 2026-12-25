# Configure workflows

[Index](INDEX.md) ? [Approved design](../superpowers/specs/2026-12-14-workflow-configurator-design.md) ? [Execution plan](../superpowers/plans/2026-12-14-workflow-configurator.md) ? [Dev release evidence](deployment-evidence.md#configurable-workflows-in-dev)

Reviewed from `75402db6ecaa28244332aa59ae5ad24e20010622` through `02a6231cdcf204ae68eb4795c5977af22fd572f6`; released to dev as **4820bc3c8b5d540bb83e4a09c373a671b7b433b8** ([PR449](https://github.com/custokingkr-dev/ims-v1/pull/449)). Refresh affected notes from that application commit, subsequent documentation commits and the working tree. Primary `.vscode/settings.json` is unrelated and excluded. Production application code was not promoted. Both messaging channels remain DISABLED.

## Entry points and authority

- Portal: `frontend/src/pages/workspace/panels/NotebookAdminPanel.tsx`, Configure workflows after Designers; `frontend/src/features/orders/configuration/WorkflowConfigurator.tsx`. Requires primary **Operator Superadmin** and `workflow:setup`. Superadmin and Operator cannot configure workflows; the owner checks this independently in `OrderWorkflowAccess.requireSetup`.
- Lifecycle: `services/operations-service/src/main/java/com/custoking/ims/operationsservice/api/WorkflowConfigurationController.java`. Prefix `/api/v1/workflows/configurations`: list/create, `/{id}` read/save, `/{id}/preview`, `/{id}/publish`, `/{id}/versions`, `/revisions/{id}`, `/palette`.
- Timings: same controller, `/timing-revisions`, `/timing-profiles/{revisionId}`, defaults, school overrides and school reset. `WorkflowTimings.tsx` is the portal editor.
- Migration: `api/WorkflowMigrationController.java` under the same Operations prefix: `/migrations/candidates`, `/migrations/previews`, `/migrations/previews/{id}/apply` and `/receipt`. Normal authorized order readers use `/item-orders/{orderId}/revision-history`.
- Catalogue mapping: `services/school-core-service/src/main/java/com/custoking/ims/schoolcoreservice/api/CatalogProductFormController.java`, `PUT /api/v1/supply/product-catalog/categories/{code}/workflow-assignment`.
- Runtime: `api/OrderWorkflowController.java`, `/item-orders/{orderId}/runtime`; ordinary stage approval/change-request routes are `/steps/{step}/approval` and `/request-changes`. Managed assets and calls carry the captured revision too.

The guide abbreviates Operations files beneath `services/operations-service/src/main/java/com/custoking/ims/operationsservice/`. Configuration/compiler types live in `application/orderworkflow/configuration/`. Catalogue files below are beneath `services/school-core-service/src/main/java/com/custoking/ims/schoolcoreservice/`.

`contracts/openapi/workflowConfigurationClient.v1.openapi.json` contains 19 canonical configuration operations. `frontend/src/generated/workflowConfigurationClient.ts` is generated, not hand edited. Existing workflow/catalogue clients supply runtime, approval, assets and category mapping. `scripts/generate-api-route-inventory.js` reconciles all 572 registered endpoints; `scripts/generate-openapi-typescript-client.js` checks 21 client domains/219 canonical operations.

## Families, protection and compiler

`WorkflowConfigurationModel.Scope` identifies logical family + category + explicit notebook variant. Public families remain NOTEBOOK_ORDER_TRACKER, FLIER_ORDER_WORKFLOW, FLEX_ORDER_WORKFLOW, BILL_BOOK_ORDER_WORKFLOW and GENERAL_ITEM_ORDER_WORKFLOW. Compiled physical `CFG_?` definitions stay private. Instance/step rows use the physical definition; trackers retain the logical family. Do not substitute the physical ID into public category/type contracts.

`WorkflowConfigurationPolicy.builtin` reads 11 frozen effective templates in `services/operations-service/src/main/resources/workflow-configuration/bootstrap-v1/`. `SHA256SUMS` and LF checkout rules preserve those historical bytes. Future shipped template changes need a new bootstrap version. Known category-family anchors are checked in owner Scope and catalogue validation; a new category may choose a family. Notebook-family categories use their actual CUSTOMIZATION selection even when their category code is not NOTEBOOKS.

`WorkflowConfigurationCompiler.seed/compile` validates typed stages, stable identities, fields, checklists, role rules and domain prerequisites, then generates contiguous runtime positions. Stable stage and checklist item IDs survive reordering. Limits: 30 stages, 50 fields/stage, 100 checklist items/stage and 512 KiB draft JSON. Generated manual keys contain no underscores. Removing/editing ordinary production steps does not remove required domain controls:

| Policy | Protected milestones |
| --- | --- |
| Customised notebook | Intake, designing, CDR, head approval, planning, pre-print QC, final count/QC and delivery; final notebook QC remains Operator Superadmin only |
| Non-customised notebook | Intake, planning, final count/QC and delivery; Binder-only planning; retired board-to-handover stages cannot return |
| Established non-notebook family | Intake, design/CDR/head approval, planning, final checks and delivery |
| MINIMUM new generic category | Intake/delivery; adding any design milestone requires the full design approval chain |

MINIMUM is unavailable to the seven established general-item categories BELTS, TIES, FLUTE_BOARDS, STANDEES, CERTIFICATES, REPORT_CARDS and BROCHURES. An approved MINIMUM revision can be copied within its own activated scope or to an eligible unconfigured category; it cannot weaken another activated category. `WorkflowConfigurationService.create` enforces this along with family compatibility.

`checkProtected` compares specialized cards/gates exactly on system stages. Ordinary stages cannot acquire design, vendor, head-approval, count or send-back authority. Reserved system fields cannot move between stages; the retired school PDF field cannot return. Manual controls compile through the closed `WorkflowTemplateLoader.parse` format. Invalid input returns400 before draft/publication mutation.

`WorkflowChecklistBindings.comments` binds comment field keys to stable checklist item IDs and wording. Editor `model.ts` moves the association with each item, creates typed fields for new commented items and detaches removed items without reassigning original fields. The compiler rejects reassignment. Migration blocks reinterpretation of nonblank saved comments and selected CHOICE labels; compatible checklist reorder maps ticks/comments by identity.

## Create, edit, preview and publish

1. `WorkflowConfigurator` discovers admin categories, selects family/variant, and reads the owner palette. `WorkflowStageEditor` edits permitted stages, sequence, typed fields, checklists and approval rules; original system metadata locks protected controls.
2. Creation saves an actor/scope-bound pending operation in session storage before POST. `WorkflowConfigurationService.create` checks peer capability outside SQL, compiles the seed/copied revision and enters the owner transaction. `WorkflowConfigurationRepository.createOnce` locks the operation UUID and uses the immutable V37 actor/request-hash receipt. A retry returns the same draft; changed payload/actor returns409. An unknown HTTP response is reconciled by draft ID or explicitly retried with the original payload/ID.
3. Save uses `draftVersion`; stale edits return409 and remain available to compare. `WorkspaceDraftProvider` preserves authenticated in-memory draft edits and their original optimistic token across workspace navigation. Selection changes require explicit discard while dirty; busy transitions are locked.
4. Preview compiles the current document. `WorkflowDraftPreview` uses the production `StagePanel` renderer with synthetic data, all mutation capabilities false and a transport that refuses calls. Saving invalidates the compiled preview. Publish requires a saved, previewed draft plus the assignment ID it read. An unknown publication result disables another publish until explicit reload.
5. `WorkflowConfigurationService.publish` reads signed catalogue capability outside SQL and checks protocol1 plus matching database identity. `WorkflowConfigurationRepository.publish` locks draft + scope, checks draft/assignment versions, compiles and atomically appends immutable revision/assignment/audit rows. Peer unavailability/mismatch returns503; stale draft/assignment returns409 with no publication.
6. Category activation rereads the catalogue, then performs conditional mapping against its actual previous definition/order code. Unknown response triggers another read, without automatic replay. Known family anchors cannot be reclassified. Category ordering still requires its normal active/form settings.

`WorkflowBootstrapSeeder` inserts deterministic original revisions in its own startup transaction; it never republishes resources or repins orders. Workflow V32 enforces forced RLS and restrictive configured-owner policies. Old readers cannot see compiled metadata, configured instances/children or perform generic creation/execution against them. Revisions, assignments and audit rows have no UPDATE/DELETE policy. V37 creation receipts are append-only.

## Placement, queue and pinned execution

`persistence/CatalogWorkflowPlacementProtocol.placementTime` takes the shared advisory scope lock `workflow-configuration|family|category|variant`, then samples database time. Publication holds the exclusive equivalent. `CatalogOrderFormService.transition` keeps the category mapping share-locked and stores logical family plus trusted placement facts when queueing creation. Catalogue V44 refuses an unaware first placement of a mapped structured order.

`NotebookTrackerCreationQueue.facts/drain` follows that producer after commit/retry. It forwards the saved family/category, actual notebook-family variant, school, ordered count and placement time. `OperationsTrackerClient` uses the existing signed machine channel. `OrderWorkflowService.create`/`WorkflowRuntimeResolver` select assignment history **as of placement time**, even after delayed delivery. Idempotent creation retries never repin an existing order. Existing original orders pin an appropriate original snapshot lazily; current plain notebook stages are 1/5/10/11/12 and retained historical paths remain readable.

The runtime endpoint returns view, template, revision and stable keys in one owner snapshot. Configured mutations require `X-Workflow-Revision`: missing428 or stale409 is checked under the same order lock as the edit. Frontend order context binds every mutation/call/managed asset to the revision displayed. Request epochs stop old success/read responses replacing a newer runtime. Conflict refresh never automatically replays a mutation.

`TrackerStatusOutbox.record` queues status/version in the owner edit transaction; `claim/deliver` resolve the pinned revision before the downstream catalogue call, outside SQL. The catalogue accepts monotonic versions and explicit title/order/total metadata. V36 carries a sticky configured flag on the queue row; restrictive RLS prevents a legacy relay claiming, leasing or deleting it after its tracker becomes invisible. Current claim/acknowledgement use the aware marker. Existing retry/backoff/dead-letter behavior is in [background flows](background.md).

## Ordinary approvals and history

A configurable approval declares one exact primary role: assigned Operator, Operator Superadmin or Superadmin, plus an optional required comment (100 words/1,000 characters). It never completes a stage automatically. `OrderWorkflowService.recordSignOff/approvalValid` verifies role, required content, expected stage version and relevant external evidence. Ordinary field saves cannot forge server-owned sign-off/review metadata. Content changes require another decision; requests for changes retain a reason and return work to its worker.

`WorkflowApprovalFingerprint.facts` binds this stage?s relevant content: its saved data and order identity/count; vendors for vendor gates, designer/assets for design-file gates, and design/CDR decisions for head-approval gates. It does not bind unrelated later planning choices to an earlier manual approval. `ConfiguredApprovalProof` stores captured evidence inside the server-owned sign-off; `WorkflowApprovalRepository` also appends immutable audit evidence. Active approval checks use fresh relevant evidence. Completed approvals use `historical` captured facts plus current row identity/content. Rebinding after compatible migration updates revision/mapped content while preserving original external facts, signer/time and origin references; it creates no new APPROVED decision.

Notes, calls and activity retain revision/stable-stage provenance. `WorkflowHistory` lazily displays archived source names/labels/data/approvals without mutation actions or internal proof hashes. Removed-stage notes cannot become ordinary internal notes. Historical call rows are not renumbered; `stage_history` resolves their current placement.

## Independent timings

`persistence/WorkflowRevisionTimingRepository` (V34) keys profiles by category/variant/revision and stable stage. Original revisions inherit the appropriate prior category/variant timings. `WorkflowConfigurationService.timingProfileInTransaction` returns defaults, school overrides/effective values, template and one global profile version from a consistent transaction. Published/assigned/original/older-open revisions are selectable independently.

`WorkflowTimings` supports default hours/working days, school overrides, explicit No timer and Use default. Each dirty row captures its original profile version and saved baseline. Following this screen?s own successful version+1 save, another dirty row is rebased only if its saved baseline is unchanged; no reread, unrelated writer or workspace restore silently retokens an edit. Stale writes return409. Changed defaults affect later stage activations; active start/due times remain fixed. Normal notebook/non-notebook timing rules are traced in [category timings](workflow-timings-design.md).

## Reviewed migration

1. `WorkflowMigrationService.candidates/preview` bounds selection to 25 explicit open orders, binds actor + immutable target/content hash, and sets a 15-minute database TTL. Catalogue operational state/date and design assets are obtained before SQL. Closed/missing upstream orders block; unavailable evidence returns503. Plain notebooks also receive this closure check.
2. In an owner transaction, lock canonical scope then sorted orders. `WorkflowMigrationPlanner.plan` maps stable stages, saved fields, checklist ticks/comments, valid approvals and callbacks. Removing/rewriting completed meaning, active-stage removal, capability changes and unknown callback paths block. Newly required active fields/checks are explicitly shown as unmet. Preserve current start/due/assignee and commercial/order identity.
3. Fingerprint owner snapshot/action epoch, assets, callbacks, source/target timings and peer operational evidence. Preview exposes old/new callback stage and unchanged due time, resulting title/position/total/completed status, field/checklist/rule changes, approval preservation/invalidation and blockers. `WorkflowMigrationReview` requires source definitions, complete preview details and explicit review before Apply.
4. Apply reacquires the locks, rechecks fingerprints/blockers/target and database expiry **after** all possible lock waits. Any changed/expired order refuses the entire batch. Archive every row including retired history, install replacement rows with versions above every old row, update pinned/initial revision metadata, record migration action + status outbox and actor receipt atomically. V35 allows retired-row deletion only for the exact archived migration marker. No order date-alert event is created.
5. Durable actor-keyed browser recovery information is saved before apply. An interrupted response checks the receipt first. An explicit retry uses the same preview ID; applied receipts return the original result. Expired/stale previews require a new review. No automatic selection migration, mutation replay or new approval is implied.

Peer state can still change after the preflight: this is not a distributed transaction. The preview states owner-local guarantees; unavailable evidence is never treated as approval.

## Quotation & Billing stage

A configured stage, not a hard-coded gate, holds production on six item categories until the school accepts the quotation (rules: [quotation and billing](../product/quotation-billing.md)). Nothing here claims a deployed environment.

- Stage: `system-stages/QUOTATION_BILLING.json` under `services/operations-service/src/main/resources/workflow-configuration/`, read by `WorkflowConfigurationPolicy.quotationStage`. It is separate from the immutable `bootstrap-v1` snapshots. Gate and block: `GateType.QUOTATION_ACCEPTED`, `BlockType.QUOTATION`; fact: `GateFacts.quotationAccepted`; see [operations](operations.md#quotation--billing-gate).
- Eligibility: `WorkflowConfigurationPolicy.quotationStageAllowed(scope)` is true for NOTEBOOKS (notebook family), FLIERS, FLEX, BILLBOOKS and BILL_BOOKS (bill-book family), STANDEES and CERTIFICATES (general family).
- Seeds: `seedSteps` inserts the stage after DESIGNING_ACTIVITY, or after ORDER_DETAILS for a non-customised (wholesale) notebook (`quotationAnchor`). The compiler refuses the stage for an ineligible category ("Quotation & Billing is not available for this category"); copying a revision into an ineligible category drops the stage and keeps the rest (`WorkflowConfigurationService.create`).
- Migration: `WorkflowMigrationPlanner` does not treat the gate or card as external, so an Operator Superadmin can move an order still at Order Details or Designing Activity onto a revision that adds the stage with the existing reviewed migration. Orders already past the insertion point stay refused. Existing open orders otherwise keep their pinned workflows.
- Frontend: `frontend/src/features/orders/workflow/blocks/QuotationBlock.tsx` renders `QuotationPanel` inside the stage card and calls the workflow `reload` after a change, so the gate is re-read. The layout preview shows a description instead of reading a quotation.

### Shipped revisions

`ShippedWorkflowRevisionSeeder` (an `ApplicationRunner` ordered right after `WorkflowBootstrapSeeder`; property `workflow.shipped-revisions.enabled`, default true) publishes a configured revision containing the stage for each of eight scopes that has no assignment yet: NOTEBOOK customised, NOTEBOOK standard, FLIER/FLIERS, FLEX/FLEX, BILL_BOOK/BILLBOOKS, BILL_BOOK/BILL_BOOKS, GENERAL/STANDEES and GENERAL/CERTIFICATES. All eight go in one startup transaction as actor 0 through `createOnce` and `publish`, with a deterministic draft id per scope (`draftId`) so every instance is idempotent. A scope that already has an operator-published workflow is left alone and logged. A failure fails startup and leaves nothing published.

Operational notes:

1. **Shipped assignments are append-only.** Rolling operations-service back below this change would leave those eight scopes assigned to revisions that contain the QUOTATION block and QUOTATION_ACCEPTED gate, which older code cannot read. The forward fix is to publish a revision without the stage in the configurator, not a rollback.
2. **Rollout window.** While the previous operations revision still serves after the seeder commits (seconds on a successful deploy), its tracker creation for these categories fails and is retried by school-core's tracker-creation queue. After a deploy, check that the backlog drains and there are no dead letters.
3. **Startup lock.** The first start holds all eight scope publication locks for about a second; configurator publications for those scopes queue behind it.

## Verification and refresh

One fresh whole-branch review completed; the single consolidated fix pass reproduced its material findings and added targeted regression checks. Local full cut: Operations 825; catalogue 1319 (one Windows symlink-capability skip); frontend 1114/142 files; production build; browser 187. Last minimum-copy correction: 39 affected lifecycle/compiler/SQL checks. Final browser rerun and isolated frontend process both exited0. Exact-head Linux CI passed Operations 827, catalogue 1319 with zero skips, frontend 1114/build/187 browser cases and all required static/security/ACL gates. Digest-bound automatic deployment and hosted evidence are linked in the release note; do not infer results beyond their observed scope.

Primary checks: `WorkflowConfigurationCompilerTest`, `WorkflowConfigurationServiceTest`, `WorkflowConfigurationIntegrationTest`, `WorkflowPinnedRuntimeIntegrationTest`, `WorkflowMigrationPlannerTest`, `WorkflowMigrationIntegrationTest`, `ProductOrderWorkflowIntegrationTest`, `CatalogOrderFormIntegrationTest`; frontend `features/orders/configuration/*.test.tsx` and `e2e/workflow-configurator.spec.ts`. Commands are defined in each service `pom.xml`, root `mvnw.cmd`, frontend `package.json` and `playwright.config.ts`. Generated contracts and architecture/security audits use the existing scripts cited above.

Hosted owned-fixture acceptance records actual create/publish/copy, as-of old/new pinning, revision428/409 refusals, stale preview conflict, reviewed migration/receipt retry/history, original approval and active deadline preservation, portal desktop/mobile and two dirty timing-row saves. Cleanup completes owned orders, disables ordering/category and fixture account, and logs out all sessions; immutable versions and completed audit records remain intentionally. Fixture IDs and observed release/serving tuples are in the linked evidence note. No live provider test or production rollout is claimed.
