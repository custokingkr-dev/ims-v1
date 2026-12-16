# Medal, Trophy and Tie Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox syntax for tracking.

**Goal:** Implement and test all three production flows and deploy to dev; hold production.

**Architecture:** School Core owns native catalogue specifications, imports, assets, placement and commercial order identity. Operations owns immutable production profiles and atomically saved execution groups with separate Tie tracks; shared status/events remain once per canonical order. Frontend uses the existing portal and owner APIs.

**Tech Stack:** Existing Java/Spring/PostgreSQL, POI 5.5.1, React/TypeScript, current gateway and delivery queues.

**Spec:** `docs/superpowers/specs/2026-12-16-medal-trophy-tie-design.md`, approved by the user's instruction to complete implementation/testing/dev deployment and skip optional steps after supply decisions.

## Global Constraints

- Dev only, production held; no new live Telegram activation or real messages.
- Sticker-only YES: school supplies trophies/medals; Custoking prints and pastes. Ribbon/hook sources chosen per order.
- Keep existing ordering/upload locations, Sub Item history, exact OSA approvals, PDF-only exports, required-date-first estimates, scoped roles and original school/order identity.
- Separate Readymade/Cotton/Satin tracks under one order; aggregate completion only when all present tracks finish; fallback estimate is latest track end.
- Preserve existing drafts/placed workflow snapshots; no automatic migration or historical proof rewrite.
- Existing uncommitted editor/audit files stay outside this worktree/release.
- User waived optional approval/checkpoint loops; use independent implementation tasks and one whole-branch review, with targeted fixes and required CI/release checks.

## Review Focus

- Two awards with one trophy variant retain separate text, flags and images (Task 1/3).
- A sibling track update cannot overwrite another track, duplicate an event or complete the order (Task 2/4).
- A foreign lineKey/track cannot authorize an upload or preserve stale approval (Task 1/2/4).
- Importing the blank Medal form or unknown Tie length cannot place an invented order (Task 1/3).
- Old drafts and old workflows remain on captured behavior after new definitions are seeded (Task 1/2/4).

## Shared interfaces and decisions

### Catalogue fields and activation

New definitions expose optional `category.productionProfile = "AWARDS_V1"` and snapshot this in new drafts. Existing snapshots without it retain old behavior. At placement the profile/facts are captured in attributes and the trusted creation queue. Keep the logical family GENERAL for category mapping; the new execution group owns the production path.

Canonical form fields, carried in `FormLine.selections` and normalized to optionSelections/attributes as usual:

- TROPHIES: `VARIANT`, `AWARD_TEXT`, `STICKER_ONLY` (YES/NO), positive `bookCount`.
- MEDALS: `AWARD_TEXT`, `GOLD_QTY`, `SILVER_QTY`, `BRONZE_QTY`, `GOLD_STICKER_ONLY`, `SILVER_STICKER_ONLY`, `BRONZE_STICKER_ONLY`, `RIBBON_TYPE`, `HOOK_NEEDED`. Derived `bookCount` is the colour sum. Order fields `RIBBON_SOURCE`, `HOOK_SOURCE`: SCHOOL/CUSTOKING as applicable.
- TIES: existing `TIE_TYPE`, `LENGTH`, plus `CATEGORY_TEXT`; existing codes CLOTH, SATIN_WITH_LOGO, SATIN, READYMADE stay valid.
- Ribbon codes `SATIN_HALF_INCH`, `SATIN_1_INCH`, `SATIN_2_INCH`, `MULTICOLOR_12_MM`, `MULTICOLOR_16_MM`, `MULTICOLOR_20_MM`.

`TrackerGateway.NewTracker` gains optional `productionProfile:String` and `productionFacts:Map<String,Object>` with compatibility constructors. Facts contain schemaVersion 1, categoryCode, orderSelections and normalized lines (lineKey, lineNo, bookCount, optionSelections, attributes). Creation queue derives them from the saved canonical order, never browser metadata. Operations' existing CreateWorkflow body accepts corresponding fields and delegates AWARDS_V1 to production execution instead of creating a legacy tracker. Retry checks composition identity and creates all tracks atomically.

### Production owner wire contract

Public prefixes below are under `/api/v1` in Operations and normal gateway `/workflows` paths in the browser. JSON is camelCase. A focused module inside Operations can use new group/track/profile tables rather than weakening legacy unique tracker semantics; it must retain the common owner rules and shared catalogue/outbox contracts.

- `GET /workflows/production-orders` returns `{items: ProductionOrder[], total:number}` with normal scoped pagination/filtering.
- `GET /workflows/production-orders/{orderId}` returns ProductionOrder, or 404 when the order has no new production execution.
- `POST /workflows/production-orders/{orderId}/tracks/{trackKey}/stages/{stageKey}/actions` consumes `{action, expectedVersion, requestId, values?, comment?}` and returns the updated ProductionOrder. Actions SAVE, COMPLETE, APPROVE, REQUEST_CHANGES, REOPEN, CLAIM. Version binds the stage under an order lock; request UUID deduplicates exact retries and conflicts on changed payload. No lost response auto-replay.
- `GET /workflows/production-templates` returns `{profiles: ProductionProfile[]}`.
- `POST /workflows/production-templates/{profileKey}/preview` and `/publish` consume `{expectedVersion, requestId, stages}`; preview validates typed controls/protected milestones and publish appends an immutable revision. OSA with workflow:setup only.
- Reviewed migration: explicit preview/apply routes within `/production-orders/{orderId}`; unsafe legacy paths return detailed blockers, not guessed migration.

ProductionOrder: `{orderId,orderNumber,categoryCode,schoolId,schoolName,orderedCount,placedAt,timeZone,requiredByDate,estimatedCompletionDate,status,version,tracks,history}`. Status IN_PROGRESS/COMPLETED. `tracks[]`: `{key,label,orderedCount,lineKeys,revisionId,version,assigneeUserId,currentStage,completedStages,stages}`. `stages[]`: `{key,title,slaHours,status,version,startedAt,dueAt,fields,checks,approvalRole,data,canSave,canApprove,canComplete,canReopen,errors}`. Fields `{key,label,type,required,options?}`; types TEXT, URL, DATE, NUMBER, SELECT, CHECKBOX. Checks `{key,label,required}`. Data is a JSON object with field values/check booleans and owner-only approval metadata. History entries carry `{id,trackKey,stageKey,action,actorUserId,at,details}`. Do not return internal tokens or mutable approval proof.

Profile keys MEDALS, TROPHIES, TIES_READYMADE, TIES_COTTON, TIES_SATIN; track keys STANDARD for awards and READYMADE/COTTON/SATIN for ties. ProductionProfile contains `{key,categoryCode,variant,label,version,revisionId,stages}` with typed stage documents. 9/9/5/7/7 default paths and SLAs are in the spec. Every required count/check/evidence/reviewer rule is enforced in the owner.

Workbook preview: `POST /catalog/orders/workbook-preview?category={code}` multipart file and optional orderId (for an existing draft); requires selected school through request context/explicit schoolId, and returns `{fileName,sha256,categoryCode,orderSelections,lines,errors,warnings,images}`. Lines `{sourceSheet,sourceRow,lineKey,selections,bookCount,pageCount,errors}`; images identify exact lineKey, name, contentType and base64 bytes admitted by asset limits. Confirmation uses ordinary versioned draft create/save plus existing uploads. Errors block placement; blank Medal specification gives a useful template message, no rows. No native order is created by preview alone.

### Cross-owner integration

School Core retains the existing trusted internal workflow peer path. Operations dispatches new groups on create/design access/automation policy; it must never report a missing legacy tracker as authorization to bypass a new group. New line-specific design write requests pass `lineKey` and exact production revision to Operations; order-wide receipt identity can serialize writes, while proof invalidation is limited to relevant member assets. Add backward-compatible overloads rather than break old peers/tests.

School Core summary/PDF exposes all newly saved fields without dropping assets. Catalogue normal quote authority remains server-owned; no full hardware reference estimate for school-provided items. Operations aggregate status uses its group version in the existing status outbox; events/estimates refer to the canonical order, not synthetic order IDs. New production configuration/timing changes reuse existing jobs/relays for date/overdue occurrence work.

## Task 1: School Core forms, workbook intake, asset/placement facts and PDF

**Files:** modify `ProductFormRuleEngine.java`, `ProductCatalogRepository.java`, `CatalogOrderFormService.java`, `NotebookTrackerCreationQueue.java`, `TrackerGateway.java`, `OperationsTrackerClient.java`, `ProductOrderDetails.java`, PDF owners; add focused award policy/parser/controller, catalogue migration and tests under existing packages.

**Interfaces:** produces catalogue fields/profile marker, workbook-preview contract and trusted NewTracker production facts above. Consumes production peer design-access/reservation rules. Own only School Core files, not generated contracts.

- [ ] Add failing normalization/import/placement regressions for the supplied examples, supply sources, zero/fraction/overflow counts, distinct trophy awards, missing Tie length and unchanged old snapshots.
- [ ] Implement new category/fields, profile snapshots, strict authoritative normalization, workbook preview and all retained PDF fields/images. Preserve compatibility constructors and original file ownership.
- [ ] Run focused School Core tests in the isolated worktree; report actual results and integrate any peer-shape failures with Task 2.
- [ ] Commit scoped changes and record test evidence.

## Task 2: Operations production execution, profiles, permissions and aggregate events

**Files:** add production domain/service/repository/controllers/migration and tests inside Operations; modify only required current internal workflow dispatch/access, status outbox and automation adapters. Preserve all old workflow runtime/configuration behavior.

**Interfaces:** consumes NewTracker.productionProfile/facts and implements the ProductionOrder/profile/action APIs above. Generates monotonic aggregate catalogue status and policy/date facts; exposes exact design write eligibility per canonical order/line/track/revision.

- [ ] Add tests for 9/9/5/7/7 paths, all gates, two sibling actions, mixed supply/receipt checks, strict OSA decisions and scoped visibility.
- [ ] Implement atomic persisted groups, captured composition, immutable pinned profiles, typed stage validation/actions, history, request idempotency, shared counts/longest-path estimate and safe migration previews.
- [ ] Integrate legacy internal dispatch, new design write protocols and aggregate lifecycle/date/overdue events through existing private callers/outboxes; no provider activation.
- [ ] Run focused owner/database tests, including old paths; commit scoped changes and report evidence.

## Task 3: Portal forms, workbook preview, production work area and setup

**Files:** modify `frontend/src/features/catalog/ProductFormBuilder.tsx`, catalogue types/clients; add focused awards/production components and tests; modify order entry/worklist and Workflow Setup integration. Do not edit backend files or generated clients directly.

**Interfaces:** consumes all shared wire contracts above; use typed handwritten clients until coordinator generates/reconciles registered contracts. Existing legacy forms/routes continue when productionProfile is absent; a production execution is selected by actual owner GET, not category name alone.

- [ ] Add tests for separate Trophy award rows, Medal fields/source visibility/count validation, Tie type/length entry and import review/error recovery.
- [ ] Implement native forms with existing Sub Item asset controls and stable keys; preview workbook import with row correction and explicit confirmation.
- [ ] Implement independent Tie tabs and version-bound actions, OSA approvals/configuration/timings, history/design gallery/PDF links, safe unsaved edits and responsive layout.
- [ ] Add production worklist integration and leave old workflow entry intact. Run focused Vitest/build/browser checks; report actual endpoint/shape mismatches promptly.
- [ ] Commit scoped changes and record results.

## Task 4: Integrate, verify, publish and deploy dev

**Files:** gateway policies/routes, OpenAPI/generated route/client artifacts, deployment/privacy/grant registries, source guide, evidence and execution ledger.

- [ ] Reconcile all produced contracts, private caller allowlists, storage/approval peer rules and SQL grants; confirm old/new reads/paths both work.
- [ ] Run targeted integration first, then the required CI selection once. Use build snapshots outside the primary VS Code target folders. Perform one whole-branch review and fix material findings.
- [ ] Publish feature PR to dev, verify CI, merge under existing dev authorization and observe selective CD. Do not promote production.
- [ ] Verify live revisions/migrations and owned synthetic Medal/Trophy/mixed Tie workflows, PDF designs/counts and dry-run event deduplication; clean only owned fixtures and record production unchanged.
- [ ] Update the codebase index/notes and return verified results plus precise remaining limitations.
