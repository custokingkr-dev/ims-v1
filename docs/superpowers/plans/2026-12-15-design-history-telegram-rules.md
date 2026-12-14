# Design History and Telegram Automation Implementation Plan

> **For agentic workers:** implement the approved design task by task with focused owner tests and one integration review. The user explicitly authorized immediate implementation/deployment and skipping optional process pauses. Independent service packages execute concurrently under the parallel-agents skill; the root owns cross-service contracts and integration.

**Goal:** consistent immutable design history/editing and OSA-configurable Telegram rules, deployed to dev.
**Architecture:** extend existing catalogue assets, Operations workflow authority/deadlines and Platform Telegram queue. Explicit owner occurrences use the existing reporting outbox/inbox transport; no separate scheduler.
**Tech Stack:** installed Java/Spring/JdbcClient/PostgreSQL, React/TypeScript, existing Telegram HTTP adapter and Cloud Scheduler.
**Spec:** `docs/superpowers/specs/2026-12-15-design-history-telegram-rules-design.md`.

## Global constraints

- Preserve original files, school/item/assignment scope, exact OSA management, current PDF export and estimate policy.
- Fourth committed Operations raster upload includes replacements; retry/no-op counts once. Track future actor-role facts rather than guessing legacy counts.
- Approved design requires OSA reopen; no extra design stage for non-custom notebooks.
- Future-only disabled/dry-run rules; no live recipient sends or bot/settings edits during acceptance. Existing 15-minute late-send policy and UNKNOWN no-resend apply.
- External I/O outside SQL; bounded durable queues; old writer fences. Dev only. Preserve user settings/audit changes.

## Shared interfaces (coordinate changes before editing another owner's files)

Catalogue browser API: POST `/api/v1/catalog/orders/{id}/design-revisions` (supply alias automatically follows existing controller): multipart `requestId` UUID, `expectedVersion` long, optional `replacesAssetId` long, optional `lineKey` UUID, `assetKind` DESIGN/DESIGN_DRAFT/PRINT_REFERENCE, `reason`, `file`; existing workflowRevision request parameter retained. Result is asset metadata. GET existing `/assets` returns retained history plus `designRootId`, `revisionNumber`, `replacesAssetId`, `changeReason`, `uploadedRole`, `itemLabelAtUpload`, `subItemAtUpload` where known. Existing line-design route extends to structured categories subject to their artwork rules.

Operations/Catalogue design protocol: PUT `/api/v1/internal/order-workflows/{orderId}/design-writes/{requestId}` body `{userId,role,workflowRevision}` reserves workflow authority and freezes affected advancement; result `{allowed,reason}`. POST same path `/finish` body `{state,generation}` finalizes a Catalogue-authorized COMMITTED/ABORTED receipt. Catalogue exposes signed machine POST `/api/v1/internal/catalog/orders/{orderId}/design-writes/{requestId}/resolve`, which atomically aborts a still-pending receipt or returns its committed state/generation. Expired Operations reservations reconcile through this owner receipt before unfreezing, never timeout-unlock a possible commit. All peer I/O outside SQL; add all five MachineCallerFilter registries consistently at integration.

Occurrence transport: event type `order.automation.v1`; payload `{eventId,eventType,orderId,schoolId,categoryCode,orderNumber,schoolName,itemLabel,occurredAt,actorId,actorRole,sourceVersion,uploadNumber,uploadNumberWithAdmins,subItem,filename,completionDate,timeZone}`. Optional fields omitted/null. eventType is ORDER_PLACED / ORDER_COMPLETED / OPERATIONS_IMAGE_UPLOADED / ESTIMATED_COMPLETION_OVERDUE. UUID stable per committed occurrence. uploadNumber is OPS-only ordinal; uploadNumberWithAdmins includes OPS+OSA. Emit source facts once transactionally, no reporting-upsert inference.

Operations policy: POST `/api/v1/internal/order-workflows/{orderId}/automation-policy` body `{occurredAt,eventType,schoolId}`. Response `{orderId,schoolId,categoryCode,orderNumber,schoolName,itemLabel,status,completionDate,timeZone,recipients:[{key,role,userId,identityEligible}]}`. Keys SCHOOL / OPERATOR:id / OPERATOR_SUPERADMIN:id. School enrollment is keyed by schoolId; no WhatsApp consent requirement for Telegram. Resolve current school/item authority and estimate outside long transactions; terminal policy depends on trigger. Platform freezes eligible logical recipients at first successful resolution and rechecks them before reservation.

Platform browser API under `/api/v1/notifications/telegram`: GET/POST `/automations`, PUT `/automations/{id}`, POST `/automations/preview`, GET `/automations/{id}/history`. Rules expose `{id,name,trigger,nthUpload,includeAdmins,categoryCodes,schoolIds,destinationIds,recipientRoles,template,delayMinutes,enabled,mode,version,createdAt,updatedAt}`. Writes require request identity on create and expectedVersion on edit. GET `/automations` OSA-only; results use existing Telegram queue/history with rule occurrence metadata. Existing manual messages/date alerts remain independent.

## Review focus

1. Replacement versus approval/stage advance race: frozen operation plus owner receipt reconciliation and exact asset/generation approval binding.
2. Concurrent fourth upload/retries: one committed occurrence, monotonic ordinal, one rule/destination message.
3. Rule edits/global mode/recipient changes between preparation and reservation: pause/suppress old work; never silently upgrade DRY_RUN.
4. Required-date/SLA/zone changes and completion during overdue processing: latest authoritative estimate, deterministic local midnight, no backlog replay.
5. Historical shared or reordered Sub Items: preserve original association facts; never infer old role, predecessor or position.

## Task 1: Catalogue asset revisions and source occurrences

Files: School Core `CatalogOrderFormService`, `CatalogOrderFormController`, `CatalogReadRepository`, `TrackerGateway`, `OperationsTrackerClient`, `api/internal/CatalogTrackerMachineController`, new focused history/protocol helpers and next catalogue migration. Tests: focused PostgreSQL revision/occurrence integration and controller protocol checks.

- [ ] Add tests for targeted sibling replacement, immutable history, stale/idempotent requests, ordinal4 including replacement/no-op/rollback, all category line keys and historical labels.
- [ ] Implement shared revision metadata and owner request receipts. Guard all upgraded design write/removal routes; preserve legacy metadata without invented history.
- [ ] Integrate Operations authority reservation/finalization and resolve endpoint, including failed/unknown outcomes and old-writer fence.
- [ ] Emit explicit placement/completion/upload occurrences on all canonical and compatibility paths.
- [ ] Run focused owner tests in an isolated source snapshot, then commit only owned paths.

## Task 2: Operations authority and deadline producer

Files: Operations `OrderWorkflowService`, relevant workflow rules/repository/async drain, `CatalogOrderGateway`/client, new internal design-write/automation controller and focused repository/services; next workflow migration. Tests: design race/reconcile and deadline/policy PostgreSQL integration.

- [ ] Add failing tests for OSA reopen, no-design intake fallback, pending grant blocking advance, expiry resolving owner receipt, policy scope and authoritative overdue boundaries.
- [ ] Implement the shared peer protocol and current automation policy without widening existing Superadmin setup authority.
- [ ] Capture/recompute a bounded indexed deadline queue through placement, source dates, timing and runtime changes; emit overdue occurrences once through the outbox.
- [ ] Run focused owner tests in an isolated source snapshot; coordinate actual interface changes with Task1/3/root.

## Task 3: Platform automation and management UI

Files: Platform Telegram model/service/repository/worker/controller, new rule/occurrence helpers and reporting event projector, policy client and notification migration; frontend `features/telegram` automation component/tests only. Tests: PostgreSQL/protocol rules, source replay, recipients, dry-run/live fencing, lateness/UNKNOWN and UI conflicts.

- [ ] Add tests for rule validation/versioning/preview, future-only ordinal4 matching and idempotent lifecycle/overdue consumption.
- [ ] Implement the shared rule API, immutable versions and bounded deferred policy/fan-out; reuse global limits/attempts and manual message history.
- [ ] Implement the OSA-only rule UI with editable recipients/templates/filters, preview, history and visible default DRY_RUN/disabled status.
- [ ] Recheck rule, global activation, current owner eligibility, logical recipient and physical binding before reservation; stale work cannot send.
- [ ] Run focused checks; retain existing manual/date-alert regressions.

## Task 4: Root frontend/contracts/integration and release

Files: catalogue placement and workflow gallery/history components/tests, OpenAPI/generated clients, route/authorization/RLS audits, MachineCallerFilter registries, linked codebase guide, release evidence.

- [ ] Implement common per-Sub Item placement controls and workflow Add/Replace/History using shared APIs, stable upload request IDs and explicit reasons/conflicts.
- [ ] Update precise routes/contracts/clients and all trust registries after owner interfaces settle; verify installed APIs rather than adding dependencies.
- [ ] Run smallest focused frontend/browser/owner checks, then one whole-branch integration review and required CI. No repeat broad runs without new changes/failures.
- [ ] Merge exact tested head to dev; observe scoped CD/migrations/health. Use owned hosted DRY_RUN fixtures only, without changing existing live Telegram settings or recipients.
- [ ] Save guide/release evidence; preserve unrelated workspace changes and finish synced to dev.

## Execution record

- Approved implementation begins from `fe1916804e17e1d68f1f1e6ada2b8a5cefec4754`.
- Ruling: one coordinated integration review replaces repeated procedural approval/review pauses, per the user's immediate implementation/deployment instruction. Independent owners work concurrently; root resolves interface conflicts and records actual checks.
- Primary Maven target must not be used: the VS Code Java builder can overwrite it. Use an isolated source snapshot; coordinate heavy owner runs to avoid machine contention.
