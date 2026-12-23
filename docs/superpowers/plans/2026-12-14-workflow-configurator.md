# Workflow configurator implementation plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:executing-plans inline, task by task. No implementation agents. One fresh whole-branch review at the end. The user’s “proceed” approves execution; do not add another plan-approval round.

**Goal:** Full category/variant workflow editing with immutable published versions and explicitly reviewed migration of open orders.

**Architecture:** Reuse the Operations engine and five logical domain families. Store typed draft documents and immutable compiled runtime definitions, pin each order’s revision, and preserve old step/history identities during migration. Catalogue owns conditional category mapping and the placement half of the shared database ordering protocol.

**Tech Stack:** Existing Java25/Spring Boot4/JDBC/Flyway/PostgreSQL16, React18/TypeScript, Vitest/Playwright and generated OpenAPI clients. No dependencies/services/providers added.

**Spec:** [Approved design](../specs/2026-12-14-workflow-configurator-design.md).

## Global constraints

- Base75402db6, branchfeat/workflow-configurator in D:/Projects/ims-wt/workflow-configurator. Preserve root settings, prior worktrees and prior evidence. Dev release only; both live messaging channels remain off.
- Mode A: production steps/manual checklists editable; required domain controls, non-custom notebook path, primary-role QC, tenant/item permissions and financial/account authority remain.
- Stable stage/item IDs; published versions immutable; placement-time assignment history; active due dates never recalculated. Default/school/no-timer timings remain separate per category/variant and revision.
- Preview at most25 orders, expiry15 minutes, actor-bound opaque ID, owner-local fingerprints and immutable target. Apply validates/locks in deterministic order, all-or-none, with an idempotent receipt. Closed orders, rewind/removed active stage or changed completed meaning are blocked.
- Limits:30 stages,50 fields per stage,100 checklist items per stage,512KiB draft. Existing manual sign-off source remains compatible; configurable ordinary approvals have one required actor role and optional comment.
- Shared placement/publication lock namespace `workflow-configuration|<family>|<category>|<variant>`; variants STANDARD/CUSTOMISED/NON_CUSTOMISED. Exclusive publish/shared placement; use DB clock after lock. Peer capability check outside transactions.
- Logs in ignored artifacts/workflow-configurator; progress in .superpowers/sdd/2026-12-14-workflow-configurator. Save codebase trace after each task and commit focused changes.

## Review focus

- Publication racing a delayed placement/create must pin the actually applicable revision, including an old catalogue writer during rollout (Task2/3).
- Reordered checked items, renamed completed stages, type changes and stale ordinal commands must not acquire another meaning (Task1/3/5).
- Primary-role approvals, reserved metadata, compiled generic endpoints and normal school/category RLS must not provide a bypass (Task1/2/3).
- Category A→B→A, notebook variant and workflow-version selection must not reuse drafts or stale responses; unknown mutation results require reconciliation (Task6).
- Preview expiry/concurrent edits, partial batches, lost apply responses, callback/history references and reordered status pushes must retain data and apply once (Task5/7).

## File structure and interfaces

- `application/orderworkflow/configuration/WorkflowConfigurationModel.java`: typed nested records Scope, Document, Stage, ApprovalRule, Compiled, Runtime, DraftView, RevisionView, TimingProfile, Preview and Receipt.
- `WorkflowConfigurationCompiler.java`: `Document seed(Scope, WorkflowTemplate)`, `Compiled compile(Scope,Document)`, identity/reference/limit/policy validation and stable rule hashes.
- `WorkflowConfigurationPolicy.java`: exact Mode A protected controls and immutable builtin effective templates; checked-in versioned bootstrap resources under workflow-configuration/bootstrap-v1/.
- `persistence/WorkflowConfigurationRepository.java`: drafts/revisions/assignment history, compiled definition rows, pin resolution, runtime context, immutable audit, preview/receipt storage and migrations.
- `application/WorkflowConfigurationService.java`: existing setup role gate and owner transactions; draft/list/preview/publish, version timing wrappers and order migration orchestration. Break migration/runtime logic into the domain files below rather than expanding this service indefinitely.
- `WorkflowRuntimeResolver.java`: `Resolution resolve(TrackerRow)` and `Resolution forPlacement(Scope,OffsetDateTime)`, immutable order runtime snapshots and bootstrap pinning.
- `WorkflowMigrationPlanner.java`: pure `MigrationPlan plan(SourceOrder, Compiled target)` with stable identity mapping, blockers and approval/checklist handling. `WorkflowMigrationService.java` owns preview/apply/reconcile transactions.
- `api/WorkflowConfigurationController.java` plus a bound `workflowConfigurationClient.v1.openapi.json`: new configuration, runtime, version timing and migration routes. Existing workflow record/client changes only where needed for revision confirmation and approvals.
- `api/WorkflowRevisionFilter.java`: scoped expected revision context; the database capability and record checks remain in owner scope/transaction hooks.
- `services/school-core-service/.../persistence/CatalogWorkflowPlacementProtocol.java`: shared-lock key/capability fingerprint/conditional mapping helper; wire into placement and existing internal catalogue controller. Add catalogue V44 if still next; confirm before editing.
- Frontend `features/orders/configuration/{api.ts,WorkflowConfigurator.tsx,WorkflowStageEditor.tsx,WorkflowDraftPreview.tsx,WorkflowMigrationReview.tsx}` plus styles/tests; reuse setup category discovery, components and production stage renderer. Runtime/timing/approval callers get revision metadata.

### Task 1: Typed documents, compiler and protected controls

Produces `Scope` (validated logical family/category/variant), stable-keyed `Document/Stage`, `Compiled(template,stageKeys,ruleHashes)` and compiler seed/validation. Source StepSpec/FieldSpec/ChecklistSpec/SignOffSpec/GateSpec already verified. Use existing `WorkflowTemplateLoader.parse` for closed structural validation; extend its checklist cap to100 and sign-off schema only as necessary.

- [x] Run baseline owner template/progress/profile selection and frontend setup tests; preserve observed results.
- [x] RED `WorkflowConfigurationCompilerTest`: add/remove/reorder ordinary stages, generated contiguous positions with unchanged stable keys, notebook plain5, protected milestone/role/count/URL controls, missing/duplicate keys, unknown field/gate references, limits30/50/100/512KiB, injected reserved approval fields and valid/invalid approval roles.
- [x] Implement model/compiler/policy; seed current effective builtin templates with deterministic IDs. Custom approval compilation reuses server-owned sign-off gates with explicit primary-role metadata; clients cannot forge records. Preserve label/array ordering explicitly.
- [x] Extend SignOffSpec with nullable configured role and comment flag, keeping the legacy3-argument constructor/JSON. Update loader/progress tests for assigned-Operator sign-off and comment validation; specialized notebook QC remains OSA-only in owner checks.
- [x] Run `mvnw -o -f services/operations-service/pom.xml -Dtest=WorkflowConfigurationCompilerTest,TemplateLoaderTest,PrintedWorkflowPolicyTest,WorkflowProgressTest test`; GREEN then trace/progress/commit.

### Task 2: Stored lifecycle, temporal publication and protocol

Consumes Task1; produces list/create/get/save/preview/publish/version methods, assignment history and immutable compiled definitions. `publish(id,expectedDraftVersion)` returns immutable RevisionView; no draft edit affects an assigned runtime.

- [x] RED real PostgreSQL ordinary-owner integration for draft optimistic conflict, publish/clone, immutable revision/audit, scope isolation, concurrent publication, temporal as-of lookup, compiler failure rollback and private compiled definition exclusion from generic reads/start.
- [x] Add workflow V32 with config/revision/history/audit/preview/receipt structures and runtime columns, forced RLS, no runtime update/delete on immutable ledgers, old-owner guards and role-repair parity. Confirm actual latest migration first. Seed frozen builtin resources; legacy existing physical definitions stay unchanged.
- [x] Implement repository and setup service/controller lifecycle with existing `requireSetup`, typed bodies, read-only preview and no peer calls under SQL transaction.
- [x] RED catalogue protocol tests: shared placement/exclusive publication lock, timestamp after waiting, capability mismatch/unavailable rejection before publish, old structured writer blocked, non-workflow placement unaffected, conditional mapping conflict.
- [x] Add owner-local protocol/capability endpoint over existing signed machine channel; catalogue placement lock/marker/clock and migration V44 guard; compare owner database fingerprints outside publish transaction. Conditional mapping checks old family/order code under row lock.
- [x] Verify focused new integration/API/protocol checks and existing catalogue placement checks; trace/progress/commit.

### Task 3: Pinned order runtime, revision guard and approvals

Consumes publication store/compiler; produces consistent `Runtime(view,template,revisionId,stageKeys)` and revision-aware execution. Keep legacy family identifiers public; physical compiled IDs remain private.

- [x] RED create/advance/reopen tests: publish leaves an existing order unchanged; placement predating publication stays on original even when create retries later; new placement pins assigned revision; retries do not repin; custom stage metadata projects correctly; category/variant isolation and original non-custom/retained paths survive.
- [x] Implement runtime resolver and bootstrap pinning under row locks. Wire OrderWorkflowService.item/create/template/assemble/slaOf and list/outbox physical-step joins. Add consistent per-order runtime endpoint; preserve builtin compatibility endpoint.
- [x] RED old/new runtime RLS/permission checks: configured reads/writes old owner fail closed, bootstrap compatibility allowed, missing revision428, stale409, stale step versions across migration never match, notes/calls cannot bind to a different stage.
- [x] Implement revision context and same-transaction access checks across workflow/actions/notes/calls; propagate expected revision through relevant managed asset calls. Keep shared duplicated security classes stable.
- [x] RED generic approvals: assigned Operator ownership, exact OSA/Superadmin roles, comment requirement, content change invalidation, request changes and notebook QC policy. Implement owner action and audit; reuse valid sign-off gate semantics and extend renderer later.
- [x] Verify relevant owner, machine, extras, calls and status outbox tests; trace/progress/commit.

### Task 4: Version-aware timings

Produces `TimingProfile` and setters keyed by revision/stable stage with current category/variant. Existing V31 profiles stay the original-version compatibility data.

- [x] RED mapped defaults and every school override survive a revision; genuinely new stages use declared defaults; copy between categories never imports another category's school overrides; null overrides remain distinct; inactive stage deadlines stay unchanged; stale version/wrong scope rejected.
- [x] Implement profile inheritance under publish lock and revision-aware resolve/set/clear routes. Original/older revisions with open orders remain selectable. Old scoped writes fail closed where version context is required.
- [x] Exercise actual stage activation under both original/new revisions and real SQL override/reset/RLS cases. Trace/progress/commit.

### Task 5: Reviewed migration planning and atomic apply

Produces pure plan/blockers, persisted actor-bound expiring Preview and idempotent Receipt; no automatic fleet migration.

- [x] RED planner checks for compatible current/future changes, stable checked-item remap, changed current approval invalidation, preserved active start/due/assignee, missing new requirements, completed-prefix/type/active removal/rewind blockers, closed/scope mismatch and callbacks.
- [x] Implement planner with canonical owner-local fingerprints and immutable source/target references. Preview expiry15 minutes; selection1..25, target published and matching scope.
- [x] RED real SQL preview read-only, all-or-none25-order apply, stale versions/action epoch/timings/conflict/expiry, concurrent apply, repeat/uncertain response receipt, no date-alert event, complete history/data retention, source revision labels, callback mapping and monotonic reordered status projection.
- [x] Implement deterministic scope/order locking, re-plan under lock, archival snapshot, physical row rebuild with version fence, revision-labelled notes/actions/calls, receipt and existing outbox commit; peer delivery after transaction. Preserve instance/order/commercial IDs.
- [x] Verify owner migration/planner/status/callback suites; trace/progress/commit.

### Task 6: Contracts and portal editor, runtime, timings and migration UI

Consumes Task1–5 endpoints; provides Configure workflows under existing setup, full form controls and reviewed migration experience.

- [x] Read relevant frontend-design guidance; keep established portal visual language and existing role gate. RED tab/keyboard/role, category/variant/version A→B→A races, unsaved draft isolation, save/publish conflicts, generated wire/revision confirmation tests.
- [x] Add OpenAPI bindings/new generated client. Explicitly allow revision-confirmation headers only on matching workflow mutation operations; retain auth/tenant header prohibition. Generate route inventory then clients, inspect actual counts.
- [x] Implement named workflow/draft/version controls, category assignment pending state, stage add/move/remove controls, typed field/choice/required editors, stable checklist editors and single-role approval/comment settings. Protected controls explain restrictions.
- [x] Preview with production StagePanel and a safe read-only provider; no real order mutations or live delivery. Add sign-off comment/request-changes controls and order-specific runtime loader with consistent revision data; never blend snapshots.
- [x] Update time slots to published/original revision selection and stable stage saves. Implement migration candidate25-page selection, diff/blockers, explicit confirmation, stale preview refresh and receipt reconciliation after ambiguous response.
- [x] Targeted frontend/API tests to green, production build, production-bundle mobile/desktop/keyboard/role browser tests using shipped templates. Trace/progress/commit.

### Task 7: Final verification and dev release

- [x] Appropriate full owner/catalogue/frontend/contract/ACL/static/browser checks; inspect every result. New source/permission APIs have targeted tests. No new claim without observed output.
- [x] One fresh whole-branch reviewer and one fix pass for actual material findings, with RED→GREEN. Save review and final source cut.
- [x] Publish one exact-head dev PR, verify digest-bound CI proof, merge and use automatic CD with proof reuse. No application main promotion or redundant manual workflow runs.
- [x] Verify image/signature/approval/schema/serving receipts and unchanged production. Hosted owned synthetic category/workflow/orders cover publish, old/new pinning, actual previewed migration, conflicts, timings, approvals, history and cleanup; both live channels off.
- [x] Refresh guide/index/source inventory and release evidence; documentation-only followup; primary FF preserving settings, private hashes/evidence archive and retained worktrees. Finish only when authorised feature and verification scope are complete.
