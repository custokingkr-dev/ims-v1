# Medal, Trophy and Tie workflows in the portal

Status: **IMPLEMENTED, TESTED AND RELEASED TO DEV**, source `671a19a03aef7bc73624bf712c687e1dae2911b9`. [Current trace and verification](../../codebase/awards-production.md) and [release evidence](../../codebase/deployment-evidence.md#medal-trophy-and-tie-production-in-dev) supersede the preparation status below. The user's instruction approved implementation/testing/dev deployment after the supply decisions and waived extra optional checkpoints. Production remains held.

Baseline: `0606cea0f7d0055df9bc4a293af698057170415b`, branch `dev`. Preserve unrelated `.vscode/settings.json`, the uncommitted audit/index paragraph and `docs/audits/`. The local client review and its index entry are independent documentation work, not application changes.

[Client source and workbook evidence](../../codebase/client-autosync-medal-trophy-tie.md) · [Existing workflow configuration](../../codebase/workflow-configurator.md) · [Design history and Telegram](../../codebase/design-history-telegram-automations.md) · [Current date policy](../../codebase/workflow-display-telegram-setup.md)

## Intent and scope

Implement the client's Medal, Trophy and three-type Tie production flows inside the existing authenticated portal. Schools/authorized order creators enter the specifications and designs; Operations executes assigned work; Operator Superadmin configures timings, vendors and workflows and makes operational approval decisions. The result must preserve complete order identity, per-Sub-Item specifications and designs, server-side progress and history across devices.

The user's request authorizes implementation, not production promotion. Existing release authorization remains **dev only; production held**. Release only after the approved design has been implemented and relevant checks pass. Do not enable new live Telegram rules or send messages without their existing audience/scope authorization.

Included: native forms, explicit Excel import with preview, saved order/PDF details, Medal/Trophy workflows, separate Tie-type execution, approvals, quantities, timings, existing automation event integration, compatible historical reads and reviewed migration where safe. An unattended Windows-folder watcher, automatic workbook edits, CSV school identity, browser-local business state, new messaging provider, Excel export and automatic financial rate assumptions are excluded by the portal architecture and prior user instructions.

## Approach

Builder's proposed choice: extend School Core's catalogue/forms and Operations' workflow engine; use their current authenticated gateway, storage, outboxes, row-level security and React renderers. Reuse the current Java POI dependency for workbook input. No new service or Python runtime is proposed.

For mixed Tie orders, keep one canonical commercial order and give each present type an independent workflow execution. Splitting into separate commercial orders would introduce separate numbers/quotes/invoices and differ from the client's single-order dashboard. A single sequential workflow cannot represent the client's independent type progress. The chosen design therefore introduces explicit execution identity under the same order.

The portal continues to own school/order IDs and required dates. Workbook rows provide specifications, quantities and attachments only. Import is a deliberate user action with a preview for the selected order; it cannot silently select a different order because another file was modified.

## Confirmed sticker-only supply mode and per-order component sourcing

**User decision:** The user selected option **2**: print and paste stickers onto trophies/medals supplied by the school. Apply this to a Trophy Sub Item or Medal colour whose ONLY STICKERS NEEDED selection is YES.

For YES items, exclude Custoking trophy/medal hardware purchasing but retain design, approval, printing, pasting, count validation, packing and delivery. Keep ordered/finished quantities; do not interpret school-supplied hardware as zero deliverables. Store explicit typed YES/NO values; the literal workbook YES/NO prompt or blank is not an answer. A mixed order derives hardware procurement only from its NO items/colours and processes school-provided items separately.

Proposed operational safeguard for design approval: record receipt of school-provided items, counts by Sub Item/colour, condition and receipt evidence before allowing the corresponding pasting check. Shortages/wrong types block pasting/finished-count approval; receipt does not itself approve the artwork. Printing may proceed after its own approved artwork/QC requirements without falsely recording an unreceived medal as available. Receipt/return history must be attributable to an authenticated user. This is a builder proposal, not an additional user answer.

Rates remain manually quoted through existing pricing authority; do not apply the full trophy catalogue price to school-provided hardware or infer a sticker/pasting rate. Receipt of school property is not a purchase invoice or revenue event.

**User decision:** Ribbon and hook ownership is **chosen per order**. Builder's proposed UI: separate required “Ribbons supplied by” and “Hooks supplied by” selectors, each offering School or Custoking, for the applicable school-provided Medal quantities. Require the hook source only when hooks are requested. This allows the two components to have different sources without another order; it does not infer a source from the sticker-only flag.

Custoking-selected components appear in procurement/vendor availability checks. School-selected components appear in receipt/count/condition checks. Components with no applicable required quantity create neither procurement nor receipt work. Save the selected sources in the order snapshot, show them in Operations and the PDF, and retain them in history. For mixed supply modes, identify the school-provided subset so the source selection cannot silently exclude components on ordinary Custoking-supplied medals.

## Order entry and saved data

### Trophy

Keep the current model/size catalogue and valid backend variant IDs. Add per-Sub-Item award/category text and sticker-only YES/NO. Each Sub Item has a stable `lineKey`, quantity and independent design attachment/history. Preserve two different awards using the same model/size as different Sub Items; the current `ProductFormBuilder.addTrophy` merge-by-variant must not erase their award text, flags or artwork.

The native editor shows the model/size picker followed by editable Sub Items. Add creates a distinct Sub Item. No implicit merge after edits/import. A future explicit merge, if ever added, must require equal saved meaning and attachment handling; it is not part of this change. Existing catalogue reference prices are informational and the actual quote remains server-owned.

The supplied 39-row/49-piece order and eight known model/size combinations must import without losing ONLY STICKER NEEDED. Normalize code whitespace and the TOPHY header, preserve multiline award wording and original source row identity, and resolve against actual current catalogue options. Unknown variants fail the affected preview rows rather than disappearing.

### Medal

Add an actual MEDALS product category/form and number code after checking uniqueness in current category data; do not confuse this with the existing TROPHIES_MEDALS vendor category.

Each Sub Item represents an award/design and captures:

- Award/category description and optional initial sample/design attachment, with existing upload locations, stable Sub Item association and retained originals.
- Gold, Silver and Bronze quantities: nonnegative whole numbers, at least one positive. Derive the Sub Item total on the server; reject client totals, fractions and overflow. Do not persist blank input as an invented quantity.
- Separate sticker-only YES/NO selections for each positive-quantity colour; irrelevant zero-quantity choices do not create procurement work.
- One ribbon choice from the supplied six options: SARTIN 0.5/1/2 INCH; MULTICOLOR 12/16/20 MM. Keep an explicit canonical code distinct from editable display spelling.
- Ribbon hook needed YES/NO. For school-provided medals, save the per-order ribbon/hook sources and state their applicability in the UI as described above.

For mixed award rows, totals and ribbon/vendor procurement requirements are derived from their actual supply mode. Preserve colour-level quantities/flags in the order, workflow summary and PDF. Do not manufacture placeholder designs or attribute the earlier demonstration's 54 medals to an empty form.

### Tie

Keep saved type/length specifications and Sub Item designs. New form groups rows into Readymade, Cotton Stitched and Satin. Proposed catalogue mapping requiring design approval: existing CLOTH means Cotton Stitched; SATIN_WITH_LOGO and SATIN share the Satin execution while retaining the saved logo distinction. Preserve all existing type option identities and lengths, including Long Tie 48 inch, in historical records. Do not rename/reinterpret saved snapshots in place.

Create only tracks with positive ordered quantities. A mixed order can have all three. Every track's membership is a captured set of stable Sub Item keys, not array positions or the active browser tab. Track quantities are sums of their actual member rows.

Builder's explicit import choice: preserve the client's class/gender/house-colour `CATEGORY` text as a separate description; it is not a length. The Tie preview requires the user to select an existing inch-based length for any row without one before confirmation/placement. It must never infer Small/Medium/Large or a length from a class range or colour. This retains the existing product specification contract while exposing the missing input instead of guessing it.

### Explicit Excel import

The import control is in these category order forms and requires the same create/update scope as manually entering them. Use the installed `poi-ooxml` **5.5.1** in School Core; verify its resolved APIs/types during implementation. Preserve original workbook bytes privately if retained as import evidence; do not expose unauthenticated static files.

Preview reports source worksheet/row, normalized fields, quantities, detected pictures and all row errors. It requires an explicit school/order context and category. Preview is bound to file hash, current actor/context and draft version. Confirm uses the existing server normalization and optimistic draft save; stale context/version refuses without replay. Reimport requires a deliberate replacement/addition choice and must never erase existing artwork/progress silently.

Support the client Trophy and Tie tabular layouts and the demonstration Medal horizontal layout. Scan all admitted rows/sheets, skip recognized repeated headers, and reject ambiguous totals/unknown types or show explicit exclusions with reasons. Bound compressed input, expanded XML, rows, pictures and processing time using the existing upload infrastructure; initial proposed user limits: 10 MiB XLSX, 1,000 data rows and 100 supported images. Return actionable validation before writes.

The image count is a parser budget, not permission to bypass existing per-kind/per-category byte/type/current-file limits. Initial Sub Item DESIGN images and operations DESIGN_DRAFT proof files are different existing kinds; retain the current four-proof/25 MiB order budget unless an explicit requirement changes it. Validate the actual attachment destination before confirming an import.

MEDALS FORM.xlsx is recognized as a blank specification, not a completed order: preview explains which native fields need entry and does not create zero-quantity rows. Do not pretend its option list selects a ribbon. A filled vertical form requires explicit, unambiguous selected values before it can be supported as an order input.

Workbook pictures map to their exact source rows and subsequent stable Sub Items. Retain their association after sorting. Confirm draft data first, then use existing authenticated asset APIs; partial attachment failure leaves a recoverable draft and blocks placement when a required attachment is missing. Never place on partial import or invent school/order metadata from filenames.

## Workflow definitions and enforced behavior

The client stage sequences and SLA defaults below are proposed as the new domain defaults. Every displayed mandatory checklist, required document, reviewer and count rule must also be enforced in the owner API. Workflow configuration remains editable by Operator Superadmin within the new domain's protected milestones. Existing immutable bootstrap-v1 snapshots must not be edited.

### Medal and Trophy: nine stages

| Stage | Default | Owner and required outcome |
| --- | --- | --- |
| Order Details | 2h | Assigned Operations verifies saved specs, initial designs and current school/order context. |
| Production Planning | 24h | Assigned Operations selects the applicable vendors and verifies availability by Trophy code or Medal award/colour/ribbon. Separate school-supplied hardware/components from Custoking procurement according to the saved per-order sources. |
| Designing | 72h | Assigned Operations prepares/revises the relevant design through existing history and access rules. |
| Design Submission for Approval | 4h | Submit an actual current design/version and production reference; missing artwork/reference blocks. Reuse CDR/submission primitives with category-appropriate display wording. |
| Head Approval | 2h | Exact Operator Superadmin decides against the current submission; rejection records a reason and returns the design work. |
| Pre-Print QC | 24h | Assigned Operations completes the category-specific checks and evidence; proposed exact Operator Superadmin reviewer sign-off is required before production. |
| Production Followup | 48h | Assigned Operations completes applicable printing, school-item receipt/hardware, pasting and packing checks. YES means paste onto school-provided items; purchase checks apply only to Custoking-supplied components. |
| Final Approval | 4h | Proposed exact Operator Superadmin approves the finished quantity/specification checks and required evidence. |
| Delivery & Invoicing | 4h | Assigned Operations records transporter/date, delivery proof, actual delivered status and sign-off. Existing invoice data/status remains distinct from creating or paying an invoice. |

Total default 184h. Category-specific QC preserves the client's medal quantity/type/sticker checks and Trophy quantity/sticker-count checks. Actual produced/packed quantities must reconcile with the applicable ordered outputs; mismatches block and require correction rather than a warning-only completion.

### Tie: independent type paths

| Type | Ordered stages and default hours | Total |
| --- | --- | --- |
| Readymade | Details 2 → Planning 24 → Procurement 72 → Count Validation 24 → Delivery/Invoicing 4 | 126h |
| Cotton Stitched | Details 2 → Planning 24 → Fabric Procurement 48 → Embroidery/Cutting 48 → Production Followup 48 → Count Validation 24 → Delivery/Invoicing 4 | 198h |
| Satin | Details 2 → Planning 24 → Designing 72 → Sample Verification 24 → Production Followup 48 → Count Validation 24 → Delivery/Invoicing 4 | 198h |

Require all applicable procurement/fabric/cutting/production checks. Satin sample verification requires actual evidence, all four supplied sample checks and a proposed exact Operator Superadmin approval. Count validation for every type requires whole-number counts by saved size/Sub Item, total equality, packing checks and a proposed exact Operator Superadmin sign-off. The three paths cannot advance by filling only a status dropdown.

Readymade/Cotton reference-only tracks do not gain unnecessary artwork approval stages. Uploaded reference changes are allowed only in the permitted intake/planning phase; after verification, an Operator Superadmin must reopen the relevant work with a reason and invalidate affected confirmations. For approved design work, retain the existing OSA-reopen-before-replacement rule and exact version-bound approval invalidation.

Delivery can be recorded separately for each type, while commercial order/quote/invoice identity stays shared. The whole order completes only after all required tracks finish. A single track finishing must never emit whole-order completion or mark the school order Delivered.

## Execution identity, persistence and transactions

Current `workflow_notebook_trackers.order_id` is unique and `OrderWorkflowRepository.findByOrder` assumes one row. The change must introduce canonical **order + execution/track** identity across storage and every affected reader/writer. Never encode a fake catalogue order ID by appending a subtype suffix.

Proposed data contract:

- An order execution group holds the canonical order/school/category, immutable composition/placement facts, aggregate version and overall status. Existing single workflows retain their single-track behavior and identity.
- Each present track has a unique `(order_id, track_key)` membership, its own instance, captured Sub Item keys/counts, assignee/stages/timers, pinned workflow revision and complete activity/approval history. Recognized keys are explicit domain values, not arbitrary user SQL/definition identifiers.
- Parent/group version increments transactionally when any track changes. Catalogue status/outbox uses that order version rather than independently comparing sibling instance versions. Lock group then tracks in canonical order for aggregate-sensitive mutations; no peer HTTP under SQL locks.
- Queries and writes must always resolve the exact track and verify it belongs to the requested order, category and school. An omitted track on a multi-track mutation fails with an actionable response; it must never choose the first row. Legacy single-track routes remain compatible.
- New APIs expose track summaries and track-scoped runtime/actions/history. The existing runtime's stage revision and optimistic versions remain required. Delayed frontend responses cannot change the selected order/track or replay an edit after conflict.
- Preserve forced RLS and operator school/category boundaries for new group/membership/execution tables. Add explicit feature-awareness fencing so older service revisions cannot partially create or advance a multi-track group. Migration/grant/privacy/recovery registries must include every new table and private peer contract.

The implementation may choose the exact compatible relational adapter after focused tests, but cannot drop any of these identity, locking or visibility guarantees. New tables/migrations must leave old completed and legacy workflows readable; no mutable rewrite of historical bootstrap resources or audit proof.

### Placement and downstream status

School Core normalizes a new draft, uploads designs and places it through current authority. At placement it commits a canonical workflow composition, subtype membership/counts, trusted placement time and protocol version with the existing creation queue. Operations idempotently creates the complete group and all tracks using revisions effective at placement, not delivery time. Partial creation rolls back; a lost response/retry finds the original composition. A changed composition on retry conflicts.

`TrackerStatusOutbox` reports one monotonic aggregate status and total completed/required steps. A mixed Tie order can show each type's stage in Operations and a coarse Processing/Delivered status in school views. Quote/PDF/reporting consumers must not count three tracks as three commercial orders or duplicate amount/quantity totals.

## Designs, permissions and shared features

Reuse existing stable Sub Item uploads at placement, authenticated preview/download, immutable retained revisions, Add/Replace/History and OSA reopen protection. Assets are stored once against the canonical order and Sub Item; a track sees/changes only its member designs plus explicitly shared references. Approval proof binds the actual relevant asset revisions and fields; changing one track must not leave a stale approval valid or revoke unrelated sibling approvals.

The asset owner and Operations peer must resolve exact execution membership from the canonical order and line key. Add execution identity alongside the captured workflow revision where the current design-write contract has only a revision. A user-supplied track/revision cannot authorize another track's asset. Explicitly shared references must identify and authorize all affected tracks; their approvals are rechecked as applicable. An order-wide generation can remain a concurrency/event fence, but it must not serve as a substitute for relevant per-track approval evidence.

School/Operations order-entry permissions and module/school/category scope remain enforced. Operations executes assigned permitted stages. Operator Superadmin with existing setup grants manages configurations/timings/vendor assignments; primary Superadmin remains a distinct account/role and does not acquire OSA-only approvals implicitly. Historical notebook final QC remains OSA-only. New domain approval-role proposals above are part of the requested design approval, not claimed existing user decisions.

Vendor selections use the current editable directory and actual category IDs, not prototype names/invite URLs. Determine missing vendor types from current records and add only stable required defaults without replacing custom categories or selections. Delivery/invoice actions must respect existing owner authority and school/order linkage.

Extend Order Details PDF export with award text, model/size or medal quantities, flags, ribbons/hooks, all applicable Sub Items and current image previews/original links. Keep PDF-only export and the current manual Drive shortcut behavior. Explicit Excel **import** does not reinstate removed Excel **export** or school-order PDF-link inputs.

## Dates, timings, reporting and Telegram

Keep the order's required date as Estimated Completion whenever provided. Otherwise calculate from original placement using effective full-path SLAs. Proposed rule for concurrent Tie paths: compute each present track's full-path end and take the latest, rather than sum concurrent paths serially. Example: all three default paths mean **198h**, not 522h. This extension to the prior sequential date rule requires design approval.

If any required present track has no computable path estimate, show aggregate estimate unavailable unless the order has a required date. Do not treat an entirely untimed track as zero duration. No overdue occurrence is inferred from a missing estimate.

Operator Superadmin can edit timings independently for Medal, Trophy and each Tie type/revision, with school overrides and current optimistic version behavior. Active step due timestamps remain fixed unless an explicit supported action changes them. Owner date/history/outbox logic must use the same aggregate date function.

Reuse current Telegram occurrences and delivery queues. Emit order placement/completion once per canonical order, retain the fourth successful Operations image-upload count across that order (including replacements), and evaluate overdue/date-change alerts once against the aggregate estimate. A sibling finishing, duplicate queue delivery or unchanged aggregate estimate must not duplicate messages. Recipient eligibility, deduplication, dry run/live admission, scheduling lateness and costs remain under existing OSA configuration. No provider activation, Scheduler job or bot secret is added by this feature.

Reporting and worklists distinguish order, track and Sub Item counts. Commercial order/amount counts remain once per order; execution progress can expand to track details. Source event versions and projection retries must remain monotonic and idempotent when siblings update concurrently.

## Existing data and rollout

Builder's proposal: new draft/schema generation opts into the new forms/workflows; existing drafts and placed orders keep captured schema and pinned execution until an explicit reviewed upgrade. Do not silently start a Trophy workflow on an old placed order or remap open Tie work based only on its current category setting.

Operator Superadmin may preview an upgrade of eligible open orders. Show exact type/line membership, counts, stage/field/approval mapping and date effect. Missing legacy type/supply/specification facts or completed meaning that cannot map are blockers. Require explicit correction/review rather than guessing. Keep completed/cancelled orders, assets, commercial IDs and prior history intact. Apply only an approved preview with current versions and rollback-safe owner transactions.

Roll out migrations before aware application revisions with old-writer fences. Stage activation so incomplete/old peers cannot accept the new shape. Reuse repository selective CI/build/release tooling, dev synthetic acceptance and existing Scheduler/worker jobs. Production remains held.

## Verified source anchors for the implementation plan

| Concern | Existing file/symbol to verify and extend |
| --- | --- |
| Native forms, Trophy merging and intake uploads | `frontend/src/features/catalog/ProductFormBuilder.tsx`: `ProductFormBuilder`, `addTrophy`, `save`; `trophies/TrophyCatalogue.tsx`; `types.ts` |
| Authoritative form normalization | `services/school-core-service/src/main/java/com/custoking/ims/schoolcoreservice/catalog/domain/ProductFormRuleEngine.java`: `normalise`, `typedValues` |
| Draft/placement/assets/summary | School Core `persistence/CatalogOrderFormService.java`: `create`, `updateDraft`, `transition`, `store`, `trackerSummary`; `catalog/domain/ProductOrderDetails.java` |
| Current type/catalogue identity | Catalog `V20__tie_order_form.sql`, `V25__trophy_catalogue.sql`, `V37__order_numbers.sql`, `V42__print_order_details_and_tie_workflows.sql` |
| Queued placement peer | School Core `persistence/NotebookTrackerCreationQueue.java`; `infrastructure/TrackerGateway.java`: `NewTracker`; `OperationsTrackerClient.body/create` |
| Single-track assumptions | Operations `persistence/OrderWorkflowRepository.java`: `TrackerRow`, `findByOrder`; `application/OrderWorkflowService.java`: `createInTransaction`, `mutate`, `assemble`; workflow V8/V32/V39 |
| Current pinned configuration/protected order | Operations `application/orderworkflow/configuration/WorkflowConfigurationModel.java`: `Scope`; `WorkflowConfigurationPolicy.required/checkSequence`; `WorkflowRuntimeResolver`; frontend `features/orders/configuration/WorkflowConfigurator.tsx` |
| Exact scope/approval authority | Operations `application/OrderWorkflowAccess.java`: `clear`, `requireScope`, `requireSetup`; `OrderWorkflowService.openHeadApproval/maySignOff` |
| Design ownership | Operations `application/WorkflowDesignWrites.java`, `persistence/WorkflowDesignWriteRepository.java`; School Core `CatalogOrderFormService`; frontend `features/orders/workflow/DesignManagement.tsx` |
| Aggregate downstream versioning | Operations `persistence/TrackerStatusOutbox.java`: `record/drain`; catalogue status consumer; current reporting projectors |
| Completion dates and automations | Operations `application/orderworkflow/rules/WorkflowCompletionEstimate.java`: `date`; `OrderAutomationPolicy`, `WorkflowSlaDateAlertResolver`; `WorkflowAutomationDeadlines`; existing Catalogue/Platform occurrence producers/consumers |
| PDF | School Core `catalog/domain/OrderDetailsExport.java`: `create`; `OrderDetailsPdf`; frontend order actions |

Existing API/DB assumptions identified by those reads are material dependencies, not permission to patch only the UI. Exact new routes/schema names and generated contracts belong in the implementation plan after design approval.

## Required verification

1. Catalogue tests for whole/zero/overflow Medal quantities, flags/ribbons/hooks, duplicate-model separate Trophy awards, current model/size validation and preserved old snapshots. Actual supplied Trophy rows/49-piece total and explicit rejection of the blank Medal form as a placed order.
2. Import tests for all three formats, pictures/row identity, unknown rows, totals/repeated headers, multiple sheets/bounded limits, missing school identity, stale previews, partial upload failures and no automatic placement/replay.
3. Real PostgreSQL tests for group/track atomic creation and retries, two concurrent sibling changes with monotonic aggregate versions, forced RLS/cross-school denial, exact OSA approval, every mandatory gate, count mismatches, stale revisions and approved-design reopen/invalidation without sibling contamination.
4. Date/event tests for required-date priority, max-of-track SLA estimates, independent timings/school overrides, one aggregate completion/overdue event and retained fourth-upload semantics; retries must not multiply events or deliveries.
5. Frontend tests and browser scenarios for native intake, Sub Item designs/history, import errors, all five execution paths, type switching with unsaved edits/request races, read-only/role denials, desktop/mobile layouts and PDF fields/images.
6. Old configured/nonconfigured workflow regressions, migration preview/application preservation, gateway routing/primary-role policies, generated route/client parity and actual dependency/build checks affected by the change.
7. Dev acceptance on owned synthetic orders only: Medal/Trophy plus mixed three-type Tie, upload/approve/reopen/count/delivery and one canonical completion. Keep Telegram dry-run or disabled for new rules; no real school/vendor/provider action. Verify production serving records unchanged.

No implementation tests are claimed run for this draft. Earlier review assertions describe the supplied prototypes, not an implemented portal feature. Following design approval, invoke the writing-plans skill, make the execution plan concrete and carry implementation/checks through the authorized dev scope.

## Design review record

A fresh software-engineering builder review completed on 16 December 2026. It raised two material questions: mapping Tie workbook category descriptions to existing inch-based lengths, and ribbon/hook ownership/receipt if sticker-only work uses school-provided hardware. The first is resolved as an explicit builder proposal requiring missing lengths to be selected, with original descriptions preserved. The user subsequently confirmed school-provided trophies/medals with sticker printing and pasting, and ribbon/hook ownership chosen per order. A receipt-before-pasting safeguard and explicit sourcing selectors are proposed above. The design is ready for overall approval. No product implementation, new dependency installation, hosted write or deployment occurred during design preparation.
