# Design revisions and configurable Telegram automation

Status: approved by the user's “implement and deploy” instruction on 15 December 2026; implementation in progress. Reviewed source: `c9e3cb65e87887f65795408aeaa3b8031ca3442a`. Preserve the existing editor setting, local audit-index link and saved product audit. Dev is the authorized release environment; production application promotion remains excluded.

## Intent and confirmed decisions

Operations need to change an order's uploaded designs without losing the original files or the record of which Item/Sub Item changed, who changed it and when. Uploading and viewing designs should be consistent across categories. Initial uploads remain in order placement; the new workflow action explicitly changes an existing design or adds a later design, rather than moving placement inputs again.

Operator Superadmin needs a Telegram Automations/Scheduler screen for order scenarios, with editable recipients, templates and filters. The initial supported triggers are an Nth Operations image upload, Estimated Completion becoming overdue, order placement and order completion. Existing one-off personal scheduling and completion-date-change alerts remain available.

The user explicitly decided:

- The fourth image means the fourth successful Operations image upload on the order, including replacements, rather than four current images. Retries of the same upload count once. **Superseded on 2026-12-20:** a rule can now count for each Sub Item, which is the default for new rules; see the [plan](../plans/2026-12-20-telegram-sub-item-image-count.md). Rules that count across the order, including every earlier rule, still follow this definition.
- Replacing an already-approved design requires Operator Superadmin to reopen the design stage first. A replacement cannot inherit the previous file's approval.
- Existing requirements remain: PDF-only exports; embedded PNG/JPEG/WebP plus original links; PDF/CDR links; Sub Item labels; Estimated Completion uses the order's required date first, otherwise original placement plus total applicable workflow SLA. Telegram setup belongs to Operator Superadmin. Automatic delivery may be at most 15 minutes late.

The remaining details below are implementation proposals, not additional user decisions. Approval of this document covers them.

## Approaches

1. **Extend the existing asset ledger, owner events and Telegram queue (recommended).** Use the existing Scheduler drain for bounded rule evaluation and due messages. This preserves existing permissions, enrollment, rate limits, dry runs and uncertain-send handling, without another scheduling service.
2. **Independent per-scenario jobs or a separate scheduler.** Each scenario could send directly, but would need another deduplication, authority, retry and delivery-history implementation. It also adds scheduled infrastructure for rules the existing drain can execute.

Proceed with approach 1 as the engineering recommendation. The user has specified the desired behavior and handed over the internal implementation choice; no alternative infrastructure approval is needed.

## Current evidence and change boundaries

| Area | Verified source behavior |
| --- | --- |
| Placement | `frontend/src/features/catalog/ProductFormBuilder.tsx`: Flex has independent line-key artwork inputs; other categories generally offer shared artwork; PRINT_REFERENCE can accumulate. `ProductFormRuleEngine.withDefaultArtwork` provides the optional category default while respecting explicitly inactive offers. |
| Asset owner | `CatalogOrderFormController.assets/upload/uploadLine` and `CatalogOrderFormService.assetList/store/content`: historical rows and original content remain readable; DESIGN normally supersedes the prior current file, while references/drafts accumulate. Only Flex currently accepts line-associated DESIGN. Metadata has uploader ID/time and superseding actor/time, but no explicit revision predecessor or historical item snapshot. |
| Workflow | `LatestDesignBlock` displays every current artwork file. `DesignFilesBlock` manages a separate DESIGN_DRAFT list. `OrderWorkflowService.designFileAccess` and `WorkflowProgress.canManageDesignFiles` enforce stage/assignment. `reopenStep/reopenTo` retain data and withdraw affected sign-offs/approval. Non-custom notebooks have no design stage. |
| Business events | `CatalogOrderFormService.transition/assetChanged/emitOrder`, `CatalogReadRepository.placeOrder/updateOrderStatus/emitOrderUpserted` and `CatalogOrderFormService.applyTrackerStatus` cover structured/legacy placement and versioned workflow status callbacks. Existing upserts are reporting snapshots; an upsert alone is not proof of a new upload or lifecycle transition. |
| Telegram | `TelegramController` and `TelegramService` enforce OPS/OSA and exact OSA management. `TelegramRepository.reserve/finish` implements mode/activation, current destination/access, daily/rate limits, 15-minute cutoff, known-rejection retries and UNKNOWN without automatic resend. `TelegramDateAlerts` independently consumes existing signed date-change events. |
| Runtime | `api/internal/AsyncWorkTriggerController.drain` already runs the poller and worker through the authenticated Scheduler. `CatalogFactProjector` projects current order state; it must not infer missing transient lifecycle events from arrival order. |

These are source findings. No new product behavior, rule or hosted delivery is claimed verified by this design.

## Common design UI and revision history

Use the same design components and labels across every workflow category, including both notebook variants and configured workflows. Keep category-specific required/optional/disabled rules, file types and size limits explicit. Do not introduce a design-production stage into non-custom notebooks.

- **Order placement:** preserve the current location. Apply the existing stable Sub Item identity pattern across structured categories, with an optional design per Sub Item where the category permits artwork. Retain shared order artwork/reference uploads and historical shared files. No original shared file is guessed to belong to a Sub Item.
- **Order Workflows / Latest uploaded design:** show current files with Item/Sub Item, source, uploader/time, View/Download, Replace design and Design history. An explicit Add design action can select an existing Sub Item or shared order artwork. Multiple current designs remain visible; changing one never replaces its siblings.
- **History:** group by stable design identity, newest version first. Each entry shows version, file, Item/Sub Item at the time, uploader and role when recorded, upload time, replacement/removal actor/time and reason. Original authenticated files remain openable/downloadable. Existing incomplete metadata is labeled unknown rather than inferred from today's user role or Sub Item position.
- **Replacement:** upload a new immutable file with a mandatory short reason; retain the previous asset and link the new revision to it. Replacing a print reference or draft targets that exact file, rather than superseding all references/drafts. Removing a file is a recorded retirement, not physical deletion. Restoring an older design, if desired, is done by uploading it as a new reviewed revision; no silent pointer rewind.
- **Permissions and approval:** Operations retain school/item/assignment scope; OSA uses the existing administrative scope. Only OSA can authorize reopening for this new replacement path. Initial intake artwork can change in Order Details; later production artwork uses the current design-stage authority. An approved root cannot change until the relevant stage is reopened and affected approval/sign-offs withdrawn. For a path without a design stage, artwork changes are intake-only: OSA must reopen Order Details before changing a file after intake. Completed/cancelled orders stay read-only unless an existing authorized workflow reopen actually returns the order to active work. Do not add an approval stage to a path that lacks one or broaden Superadmin's established ceiling.

Compact screen shape:

```text
Latest uploaded design
  Sub Item 1   Design A · Version 3   [View] [Replace] [History]
  Sub Item 2   Design B · Version 1   [View] [Replace] [History]
  Shared artwork                    [View] [Replace] [History]
  [Add design]

Design history · Sub Item 1
  v3  uploaded by … at …   Reason …   Replaced v2   [View]
  v2  uploaded by … at …   Reason …   Replaced v1   [View]
  v1  original placement upload …                 [View]
```

Use a dedicated versioned replacement operation, not a relaxed call to the old intake upload. It carries a stable request UUID, expected order/file/workflow revision, target asset and immutable association. A lost response can be resolved by rereading/retrying that same operation; a different payload conflicts. Concurrent replacements of one current file allow one winner and a conflict for the other. An identical current-file checksum remains an explicit no-op, not a second upload event. A distinct successful new asset/revision creates one history occurrence and, if it is a qualifying Operations image, one counter increment in the same owner transaction.

Design-change authorization must remain valid at the asset commit, not only at an earlier workflow permission read. Bind approvals/sign-offs to the actual asset IDs and design generation; a concurrent replacement cannot produce approval of a new file based on review of its predecessor. Unresolved design-change operations must not allow the affected stage to advance. The builder must choose a bounded, crash-recoverable owner protocol and test replacement against approval/stage advance/reopen races, without cross-schema SQL or external HTTP under locks.

Keep history labels as snapshots: current `assetList` derives a line number by looking up today's line key, which does not by itself prove the old number/item label. Record future Item/Sub Item/category, actor role and workflow context when committed. Backfill only facts available in existing rows; never fabricate predecessors, actors, historical roles or event counts.

PDF and gallery use the current selected design revisions; original links remain authenticated. Full design history is a portal view, not another Excel export. Preserve existing PDF preview limits and visible fallback notes.

## Telegram Automations / Scheduler

Add an OSA-only **Automations / Scheduler** tab beside Messages, Destinations and Bot setup. OPS can see permitted resulting message records but cannot create or activate rules. Use exact `OPERATOR_SUPERADMIN` plus `telegram:manage`, including a current-authority recheck. Do not grant this capability to Superadmin merely because it is a platform role.

Each rule has name, trigger, category/school filters (All or a selected set), recipient configuration, editable plain-text template, optional nonnegative delay, state and version. New rules are disabled and start in rule-level DRY_RUN; preview/test renders text and eligible recipients without sending. Enabling LIVE requires an explicit reviewed save under the existing verified bot/global LIVE admission. No live rule is created automatically by this release.

```text
Telegram · Automations / Scheduler
  Fourth Operations image   All categories   DRY RUN   [Edit] [History]
  Order overdue             Notebooks, Flex  Disabled  [Edit] [History]
  [Create automation]

Trigger: [Operations image upload]   Upload number: [4]
Categories / Schools: [All or selected]
Recipients: [enrolled groups/people and/or supported order roles]
Message: [{school_name}: {order_number}, Sub Item {sub_item}, upload {upload_number}…]
Send after: [0 minutes]   Mode: [Dry run]
[Preview recipients and message] [Save disabled / Enable]
```

| Trigger | Occurrence and proposed defaults |
| --- | --- |
| Nth Operations image upload | N is configurable, default4. Count successful committed PNG/JPEG/WebP uploads per order across Sub Items, including replacements. Default actor filter is OPERATIONS; OSA can explicitly include OPERATOR_SUPERADMIN. Failed uploads, identical-current no-ops, request retries and PDF/CDR do not increment. Retiring an image does not decrement. Match exactly N once; N+1 does not repeat it. |
| Estimated Completion overdue | Once when the displayed completion date has passed while the order remains open. Use the authoritative required-date-first/placement-plus-total-SLA estimate, not the planning/revised date or current step deadline. A date-only value expires at the next local midnight in the order's workflow timezone. Missing/incomplete SLA estimates are unavailable, never guessed overdue. Recheck completion/cancellation and effective date before queueing and sending. |
| Order placed | Once at the first committed placement from DRAFT, including supported structured and legacy placement entry points; saving/editing a draft or retrying handoff does not count. |
| Order completed | Once for the first authoritative completion/delivery transition, including the versioned workflow callback and supported legacy delivery. A status replay is not a new completion; reopening and completing again does not repeat this first-completion rule. |

New rules match future occurrences only. Existing open orders can contribute future uploads/completion and future deadlines; saving a rule does not broadcast historical placements, old uploads or already-overdue orders. Maintain the Operations image ordinal from new trusted upload events after this feature starts tracking; legacy files without historical actor-role evidence remain visible but are not guessed into a counter. Show that tracking boundary in preview. A separate historical backfill/send is outside this request.

Recipients may be explicitly selected active enrolled groups/private destinations or the already-supported order roles: enrolled school contact, assigned Operator and active Operator Superadmins. Dynamic identities are frozen at first successful policy resolution, with enrollment eligibility anchored to the original event/due occurrence; delivery rechecks current eligibility and exact destination binding. New assignees/registrations must not join an old occurrence silently. Dedupe by physical bot/chat so a group/person selected through two paths receives one message. Unavailable recipients produce a visible suppression reason; never guess chat IDs from phone numbers.

Template fields are a documented allowlist, appropriate to the selected trigger: order number/link, school, item/category, Sub Item if applicable, effective completion date/timezone, upload ordinal/file and occurrence time. Plain text only; no arbitrary scripts, SQL or provider API methods. Validate the rendered Telegram text limit, show a realistic preview and reject oversize output rather than losing text or the order link. This feature sends text notifications; it does not forward the uploaded design files to Telegram.

Rules have immutable published versions and audit history. Editing or disabling a rule prevents not-yet-submitted work from its old version from sending; already submitted/UNKNOWN work retains its original recorded result. Do not silently rewrite queued payloads, recipients or mode. Rule changes must not affect unrelated manual messages or the existing completion-date-change alert policy. OSA can inspect trigger, rule/version, order, due time, recipients, rendered text and outcome/reason from rule/order/message history.

The cancellation boundary is the existing atomic SUBMITTING reservation. Work already reserved there is in flight and cannot be recalled by a subsequent rule/date/order change; show that outcome rather than promising cancellation. Current owner/rule/destination eligibility is resolved before this boundary. Never claim recipient delivery/read or that cross-service changes after reservation can recall a provider request.

## Producers, scheduling and delivery

Capture explicit immutable owner occurrences with UUID, order/version, source timestamp and minimum typed facts. Upload events and ordinals commit with the new asset/history write; placement/completion events commit with the real transition. Cover both modern and compatibility routes, including callback retries. Add a separate business occurrence type/consumer with source-ordering/idempotency checks; do not infer every transition from `catalog-order.upserted.v1` arrival order or disturb its reporting projector.

The Operations owner supplies the authoritative estimate and deadline candidates. Refresh a bounded durable deadline queue when placement, required date, applicable timings, pinned workflow/migration or terminal state changes; use the current estimate resolver and timing-change capture paths. A late SLA/date edit that newly makes a still-open order overdue creates a new current occurrence, without sending old superseded dates. Recheck at preparation and immediately before provider submission so a completed/replanned order is suppressed. Repeated ticks dedupe the same effective order/date/rule occurrence; moving away from and back to the same expired date does not resend that occurrence.

Reuse outbox/inbox and signed service peers for cross-service handoff and policy resolution. Keep external storage, Identity and Telegram HTTP outside SQL transactions; recheck versions under bounded owner locks. Delivery fan-out has a unique source-occurrence/rule-version/recipient identity and a stable due time (occurrence time plus configured delay). Scheduler batches are bounded/indexed with leases; never full-scan every order per rule per tick. Existing global daily/rate controls apply across manual and automated messages. Current grant, rule version, mode/activation, destination/bot binding and order policy are checked before reservation. The configured scheduled time never resets during relay retries.

Preserve the approved 15-minute lateness window from the intended due time. Late work pauses visibly for OSA review/rescheduling; it does not send an outage backlog automatically. Known rate-limit/rejection retry policies remain; an ambiguous provider submission is UNKNOWN/Needs review without automatic resend. Disabled/dry-run work cannot inherit a later live activation. “Sent to Telegram” records provider acceptance, not delivered/read evidence.

## Data, rollout and verification

Use owner migrations with forced RLS and explicit runtime ACLs: immutable revision/occurrence metadata and request receipts in catalogue, authoritative deadline capture in Operations, rule versions/occurrences/recipient work in notification. Reuse asset bytes/immutable storage keys and existing enrollment/attempts. Retain historical files. Rolling-deploy guards must reject old writers that would bypass revision history or overwrite line associations; compatibility routes must call the new recording logic once upgraded. No destructive asset migration or historical role inference.

Before implementation planning, verify exact routes, payloads, owner schema versions and installed APIs again. Builder may choose table/DTO names, indexes, batch sizes, caps, component decomposition and shared helper placement, provided the observable rules and owner boundaries above hold.

Required checks:

- Owner PostgreSQL tests: add/replace/retire/history, sibling isolation, historical snapshots after line reorder/removal, stale versions, idempotent lost-response retry, checksum no-op, concurrent replacement/count4, rollback, school/item/assignment scope, approved/reopened stage gates and no-design notebook path.
- Event/deadline tests: structured/legacy placement/completion, callback replay/reordering, timing/required-date/workflow changes, timezone/date boundary, unavailable SLA, terminal-order suppression, no historical catch-up and old writer fencing.
- Telegram owner/protocol tests: rule version/authority, filters/templates, fixed/dynamic recipient freeze and binding recheck, physical-chat dedupe, source/rule occurrence idempotency, global limits, delayed delivery, 15-minute pause, activation changes and UNKNOWN without resend. Existing manual/date-alert behavior must remain passing.
- Frontend/browser checks: placement and workflow/history consistency for every shipped category, both notebook variants and generic/configured workflows; Sub Item/image association; desktop/mobile; OSA rule creation/preview/conflicts/history; OPS permission boundaries; original file and PDF previews/links.
- Hosted dev acceptance: synthetic owned order/assets and rule in DRY_RUN, observe natural Scheduler processing and exact fourth-upload behavior, pause/disable test rule and retain audit evidence. Do not touch the user's live bot/settings or send to real enrolled destinations as an acceptance shortcut. Actual live acceptance requires designated recipient/rule approval. Publish/deploy dev only using exact-head CI and scoped CD; record actual commands/results and remaining external evidence in `docs/codebase/INDEX.md` and linked feature notes.

## Approval

Approved in this conversation on 15 December 2026. The user requested implementation and deployment as soon as possible, skipping optional/unnecessary steps. Proceed without another design/plan approval. New rules remain disabled/dry-run; no existing live bot setting or destination is changed by acceptance.
