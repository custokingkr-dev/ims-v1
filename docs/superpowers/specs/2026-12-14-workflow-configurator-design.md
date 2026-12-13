# Workflow configuration and reviewed order migration

Status: approved by the user’s “proceed” on14 December2026. Execute inline using recommended Mode A. Builder check completed with the stage-policy boundary made explicit below.

Reviewed baseline: `75402db6ecaa28244332aa59ae5ad24e20010622` on dev. Application cut `f7d45ee5` already supplies independent category/notebook timings and latest uploaded design. Worktree: `D:/Projects/ims-wt/workflow-configurator`, branch `feat/workflow-configurator`. The primary checkout's existing `.vscode/settings.json` edit is excluded and preserved (SHA256`c5e45c027b50bd1f0b24ee71399146214776210b497295a7f11619b7cd0034de`).

## Confirmed user requirements

- Add an option under **Workflow Set Up** to configure workflows.
- User selected **create and edit workflows: stages, sequence, fields, checklists and approval rules**; assigning a fixed template alone is insufficient.
- User selected **allow existing open orders to migrate after a reviewed preview**.
- Earlier accepted requirements remain: independent timing profiles per category/notebook variant, non-custom notebook path, Operator Superadmin-only final notebook QC, separate Superadmin/Operator Superadmin accounts and Superadmin-only creation of the latter. Retired school PDF controls stay retired; latest uploaded design stays in main content.
- Existing standing release scope is dev only. Live Telegram and WhatsApp remain disabled; no real messaging recipient/provider contact is needed.

## Approved experience and implementation choices

Add **Configure workflows** as a tab in the existing Workflow Set Up screen, between Designers and Time slots. Keep current setup access: Operator Superadmin with `workflow:setup`. Operators execute published workflows through their existing order/school/category scope; publishing does not grant account administration or financial permissions.

The editor works by catalogue category, and separately by customised/non-customised notebook variant. Each scope can have named workflow alternatives, one assigned published version, a draft, and immutable version history. Create a workflow by copying the currently effective workflow, copying another suitable workflow, or starting with required system milestones and adding custom stages. This is a category workflow editor, not a visual programming language. Names and business content are editable; runtime identifiers are generated and hidden.

```text
Workflow Set Up > Configure workflows
Category [Notebooks]   Variant [Customised | Non-customised]
Workflow [Notebook production]   Active version 2   Draft changes

Stages                         Selected stage
1 Order Details                Name / description / phase
2 Designing Activity           Fields: type, label, required, choices
3 ...                          Checklist: add, edit, move, remove items
+ Add stage                    Approval: none / assigned Operator /
Move up / down                           Operator Superadmin / Superadmin
                               Required comment [ ]

Save draft    Preview as an order    Publish version
Existing open orders > Preview migration > Review > Apply selected
```

Preview uses the production renderer with synthetic data and performs no order writes. Save draft never changes active orders or their requirements. Publishing makes an immutable version active for future placements in that category/variant. Existing orders keep their pinned version until the Operator Superadmin selects them, reviews a current migration preview and confirms Apply. Completed/cancelled orders are never migration targets.

A category with no order workflow can be configured here too. Publishing its definition and enabling its catalogue workflow mapping are explicit states: the screen shows **Published; category assignment pending** until the mapping and required order code are saved successfully. Existing mapped categories normally need only the owner-local publish transaction. A failed catalogue assignment must not be reported as active. Switching a mapping has a compare-before-write check, and does not change orders already placed.

### Stage, field and approval behavior

- Add ordinary stages, change their sequence, names, descriptions and board phase, or remove future/custom stages in a new draft. Accessible Move up/down controls avoid a new drag-and-drop dependency. System milestones show why removal or an invalid ordering is blocked.
- Fields use the engine's supported text, longer text, whole number, decimal, date, HTTPS URL and choice types. Configure labels, limits/choices and required status. Keys are generated, stable and reserved system keys cannot be overwritten. No executable expressions, arbitrary JavaScript/HTML, URLs as code or permission strings.
- Checklist items have stable identities in the configuration model. Editing/reordering must never reinterpret a previously checked index as a different item. Runtime compilation can keep the existing indexed wire format, with explicit identity-based mapping during migration.
- Ordinary stages can require **one approval** from the assigned Operator, Operator Superadmin, or Superadmin, optionally with a required comment. This proposal does not introduce multiple sequential approvers or unanimity. Approval is an authenticated owner action over saved stage content; changing relevant fields/checks/design/vendor evidence invalidates it. Request changes records the reason and returns the stage to its worker without automatically completing or approving anything.
- Existing system design/head-approval/QC/delivery blocks keep their backend permissions and specialized evidence checks. In particular, notebook final QC cannot be changed to another role or removed to bypass QC. Existing account/tenant/item scope and commercial permissions stay enforced independently of configuration. Family/category validation prevents reclassifying notebooks as a generic workflow to bypass these controls.
- Required system functions determine the valid milestone order. Custom stages can be freely arranged within that valid sequence. A new generic workflow needs intake and delivery boundaries; specialized families start with their required milestones. Ordinary checklist wording and added fields are configurable; server-owned evidence, consistency and authority controls are not client-defined checkboxes.
- Proposed initial guardrails, chosen by the implementer: at most30 stages,50 fields per stage,100 checklist items per stage, and512KiB per draft. Names/labels and field limits are bounded. Validation returns errors on the relevant stage/field before publish; referential errors and missing gate targets are refused server-side.

## Approved stage policy

The builder check identified the stage-policy boundary. The user subsequently said “proceed”; implement the recommended Mode A and the saved design. Existing production stages/checklists are editable within the minimum controls below.

**Mode A (selected): existing production stages/checklists can change, with these minimum controls retained.** Names/descriptions may change; server function identities and approval/evidence guards remain. Required milestones retain their relative prerequisite order, with custom/production stages arranged around them. Protected controls cannot be bypassed by changing the logical family.

| Existing workflow | Required system milestones/controls | Existing production stages that may be removed/reordered in a draft |
| --- | --- | --- |
| Customised notebooks | Intake; design files/CDR/head approval; production planning and vendor requirements; notebook QC with Operator Superadmin authority; quantity reconciliation; delivery evidence/sign-off | Board Procurement, Printing Press, Factory Handover and Production Follow-up |
| Non-customised notebooks | Intake; Binder-only planning; quantity reconciliation; delivery evidence/sign-off | Production Follow-up. The currently removed design/board/pre-print/printing/handover stages are not reintroduced. |
| Existing flier, flex, bill-book and general-item workflows | Intake; design files/CDR/head approval; planning/vendor requirements; final approval; delivery evidence/sign-off | Pre-Print Quality Check and Production Follow-up; protected approval/evidence controls remain even if manual production checks change. |
| New generic workflow for a previously unconfigured category | Intake and delivery/evidence boundaries; add the complete design/approval chain when design is part of that workflow | Added ordinary stages; no specialized category may select this profile to evade its existing controls. |

Ordinary manual checklist wording/order/items can be edited, including in retained milestones. The generated required-field/gate references must remain valid. Server-owned sign-off items, quantity/evidence checks and primary-role authority are protected; a manual checkbox cannot stand in for them. Removed/changed completed checklist meaning remains a migration blocker, even when the draft itself is publishable. Required uploaded-design/head-approval checks stay required where the existing category/variant requires that function.

**Mode B (alternative): all current stages and required checklist items/gates stay mandatory.** Their relative stage order and checked-item meaning stay fixed; the editor adds custom stages, fields and extra checklist items without removing or weakening existing requirements. New workflows retain the relevant required system milestones. The migration/version/audit design otherwise stays the same.

This table is the implementation boundary approved with the saved design. No additional approval round is needed for the implementation plan. The single-role approval model, category/variant scope, preview/apply protocol and guardrails were stated in that design; routine implementation choices remain the builder’s responsibility.

## Approaches and rationale

Use **versioned configuration inside the existing Operations engine**, with stable identities, immutable compiled runtime definitions and an explicit preview/apply migration protocol. This follows the user's selected reviewed-migration behavior. The technical implementation is the assistant's proposal, not an already-approved product change.

Editing shipped JSON in place cannot retain per-order rules or provide a meaningful reviewed migration. Introducing a separate workflow service/engine would duplicate the existing permission, gate, status, asset, date and reporting flows. Reuse the five domain families, existing renderers and peer protocols; add stored definitions and revisions in the owner schema. There are no new services, packages, dependencies or providers.

## Verified current source and constraints

- `frontend/src/pages/workspace/panels/NotebookAdminPanel.tsx`: `TABS` currently has Vendors, Designers, Time slots, Groups and Operators; access requires Operator Superadmin plus workflow setup.
- `services/operations-service/.../application/OrderWorkflowAccess.java`: `requireSetup`, `clear`, `requireScope`, primary-role normalization and action permissions are separate.
- `.../application/orderworkflow/template/ClasspathWorkflowTemplates.java`, `WorkflowTemplates`, `WorkflowTemplateLoader`, `TemplateDatabaseCheck`: five shipped definitions load at startup; stored step metadata must match the packaged definitions.
- `WorkflowTemplate` requires contiguous stage order. `StepSpec.order` is also a stored FK identity. `ChecklistSpec` explicitly warns that checked indexes carry stored meaning. A raw reorder of current definitions is unsafe.
- `OrderWorkflowService.item/create/template/assemble/slaOf`, `WorkflowProgress`, `EffectiveWorkflowTemplate`, `NotebookWorkflowTemplate`: category/variant policy, gates, progress, data and role decisions currently resolve from shipped templates. These consumers must resolve the pinned runtime, not the newest editor draft.
- `OrderWorkflowRepository.LIST_FROM` currently joins `workflow_steps` using `t.definition_id`; custom runtime definitions require joining the instance/step's physical definition while preserving the logical family exposed to existing contracts.
- `frontend/.../workflow/OrderWorkflowPage.tsx`: `loadTemplate` currently calls a definition/category/variant template endpoint. Configured orders need an order-specific consistent runtime read, rather than whatever template is currently assigned to their category.
- `WorkflowTimingRepository`, workflow V31 and the timing API/UI: stage timing identity currently includes definition/category/variant, and old-owner activation fails closed for configured timings. Integrate version/stable-stage identity without changing active deadlines or destroying these values.
- `CatalogOrderFormService.transition`: `placed_at` is set by PostgreSQL `now()` in the placing transaction, and `workflowDefinition` is frozen in order attributes when the tracker is queued. `NotebookTrackerCreationQueue` forwards these placement facts. Creation may be delayed/retried; configuration must resolve at placement, not at retry time.
- `CatalogOrderFormService.applyTrackerStatus` accepts safe workflow stage codes and monotonic tracker versions, with step title/order/count metadata. Preserve this producer/consumer ordering; custom step titles/codes and migration projections need tests, not a new reporting system.
- V18 keeps the tracker's definition as a logical family FK; instance/step definitions have their own FK. New physical compiled definitions must not replace the five logical family identifiers in public category/type contracts.

Paths abbreviated above are under `services/operations-service/src/main/java/com/custoking/ims/operationsservice/` or `services/school-core-service/src/main/java/com/custoking/ims/schoolcoreservice/` respectively. These are source observations only; no new behavior has been run.

## Stored model and runtime resolution

Operations owns configuration, compiled definitions, revisions, scope assignment history, migration previews, approval records and migration history in `workflow`. Use a new workflow migration after V31. School Core continues to own catalogue mappings, order codes, form/placement facts and assets; no cross-owner SQL joins or peer calls while holding database transactions.

Store a workflow's UUID/name/category/variant/logical family, its optimistic draft version and canonical draft JSON. Publishing creates an immutable revision with stable stage/field/item IDs, content/rule hashes, author/time and a compiled runtime definition. The compiler validates closed field/block/gate kinds and protected domain policies, then writes a unique physical `workflow_definitions/workflow_steps` identity for that revision. Compiled definitions are private runtime records: exclude them from generic workflow definition listings/step lookup and reject generic start/execute against them. `WorkflowReadRepository.definitions/steps/create` currently accepts active stored definitions, so UUID opacity alone is insufficient. Normal configured execution stays exclusively behind the item-workflow permission/gate paths.

The same category/variant can switch named alternatives; assignment history identifies exactly which revision was active at each placement time. Publishing and changing the owner-local active pointer are atomic under a scope lock and expected draft version.

Public `definitionId` and catalogue `workflow_definition` keep their five logical family values. A version UUID and opaque physical runtime identity are additional owner metadata. Step rows and instances reference the physical revision; the tracker retains its logical family for category/business policies. Update all joins/filters/progress/status projection callers accordingly. Stable configuration keys, rather than displayed sequence numbers, map data across revisions.

Seed immutable, checksummed copies of this release's effective builtin templates, including category overlays and current/retained notebook paths, as migration resources. Do not reconstruct historical bootstrap versions from future mutable classpath files. Bootstrap existing instances to their matching original revision and record an immutable initial revision; do not change their stages, saved data, counts, assignments, approvals, dates or history. Old in-flight creates can still arrive: resolve the scope assignment at the trusted PostgreSQL placement time (with builtin fallback before the first assignment), then pin the resulting revision at successful creation. Retry of an existing order never repins it.

Keep compatible builtin bootstrap orders accessible to the old release during rollout. Configured/migrated instances require a new owner capability marker in addition to all existing RLS scope checks. Old binaries must not interpret/write a custom step using the old ordinal meaning. Use narrow restrictive RLS/SQL guards and owner-local scope hooks; avoid changing duplicated shared security classes unnecessarily. Configured writes also require the client's current workflow revision and normal record versions. Missing revision returns428/reload; a mismatched/stale revision returns409. The expected revision is client confirmation, never authority.

Preserve the legacy template endpoint as a builtin compatibility view. Add a consistent order runtime endpoint that assembles the pinned template, configuration metadata, stage keys and order view from one owner transaction. The frontend loads this snapshot and never combines a view from one revision with another revision's template. Extend the generated workflow client to carry the revision confirmation only on explicitly allowed workflow mutations; do not permit arbitrary auth/tenant headers. Enforce the check inside the same owner transaction and lock as the mutation, including order/stage actions, notes and call logs. Propagate opaque revision confirmation through workflow-managed asset writes where relevant, retaining existing owner access/evidence checks.

Store generic stage approvals separately from client-editable data. Bind an approval to the immutable revision, stage/rule identity and relevant content fingerprint; optimistic step versions still prevent concurrent commands. A caller cannot forge approval by saving a field. Existing specialized head approval/sign-off remains specialized. A successful approval does not silently complete the stage.

## Timings and catalogue activation

Time slots continue to be independent per category and notebook variant. Extend the timing editor to select the workflow version: assigned published version by default, and original/older versions with open orders when needed. Old-version orders activate future stages using that version's matching timings; already active due dates remain fixed. A new revision starts with mapped values from stable stages, and compiler defaults for genuinely new stages. School overrides and explicit no-timer remain distinct from inheritance. Draft editing does not mutate timing profiles.

Use physical revision/stable stage identity internally for configured timing rows and FK resolution, while preserving builtin V31 profiles and legacy routes for compatibility. A save includes the version the editor loaded; reassigning/publishing another workflow cannot redirect a stale timing save onto the same displayed ordinal with a different meaning. Missing/stale confirmation fails closed. Time-slot setup and workflow setup must share the same assigned revision resolution.

For unconfigured categories, enabling the catalogue family and assigning an order code uses a dedicated conditional catalogue mapping operation, with the existing role/module checks and a row lock comparing the prior mapping/order code. No new category fields or cross-owner FK are necessary. Existing mapped categories retain their mapping during publish. If a catalogue change is needed, the UI presents its state separately and offers a deliberate retry after conflict/reload; it never claims a failed assignment succeeded. Known specialized categories cannot be mapped to a generic family to evade their policies.

## Reviewed migration protocol

1. Choose a published target revision and explicitly select eligible open orders in that category/variant/family. Use paginated selection and batches of at most25, not an unbounded automatic fleet job. Completed/cancelled orders are excluded on both preview and apply.
2. Preview records the immutable target hash, actor, source revisions, tracker and step versions, relevant owner-local data/evidence references and timing-profile versions. External checks are gathered outside owner transactions; no distributed-transaction guarantee is claimed. Preserve specialized evidence access rules, and block a migration that would orphan or newly authorize an external workflow capability. An approval is never created by migration. Return a server-owned opaque preview ID, visible per-order changes/blockers and an expiry (proposed15 minutes). Preview does not mutate orders.
3. Show added/removed/reordered stages, field/checklist mappings, current stage/assignees/deadline, approval invalidations, unmet new requirements, affected callbacks and the status projection. Preview uses exactly the migration planner that apply will run. It cannot accept a client-invented plan.
4. Safe mapping uses stable IDs and compatible field types. Removed fields and obsolete stage data remain in revision-labelled read-only history. Checklist ticks map by stable item ID and unchanged meaning, not by index. Added/current-stage requirements may remain unmet for the worker to complete; no values, dates, checkmarks or approvals are invented.
5. Preserve the completed prefix and the same active stage, its assignee and exact started/due timestamps. New future stages may be inserted/reordered after the active stage. Removing/replacing the active stage, requiring a rewind, changing completed-stage meaning, incompatible saved data, or orphaning pending callbacks/evidence blocks that order. Required system policies cannot be removed. Deliberate reopen/repair is a separate existing action followed by a fresh preview; there is no force/skip-validation switch.
6. Changed current-stage approval rules/evidence invalidate the applicable approval and show that explicitly. Unchanged approvals are retained only when identity/rule/content checks prove compatibility. No completed work is automatically reapproved. Date/planning fields and displayed completion dates are preserved; migration alone must not create a date-change alert.
7. Apply is an explicit Operator Superadmin confirmation tied to its preview, not a second-person workflow. In one bounded owner transaction, lock selected orders in a deterministic order, recheck role/scope/target/versions/fingerprints/expiry and re-run the plan. If any selected order has changed or is blocked, roll back the batch and return409 with a refresh action. Do not partly migrate an acknowledged batch.
8. Keep instance/order IDs and commercial identifiers. Archive the old runtime rows as revision-labelled immutable history, install mapped target rows and move the instance to its compiled definition. Use monotonically higher row versions than every pre-migration row so stale ordinal-based commands cannot match a new row by accident. Preserve the existing tracker version ordering and increment it for the migration.
9. Stage notes, approvals, calls/callbacks and actions must carry revision/stable-stage identity. Existing untagged history resolves against the immutable initial revision; do not relabel old stage3 as a different new stage3. Explicitly remap compatible open callbacks, or block the preview; old history stays readable even for removed stages.
10. Commit a migration receipt/audit event with preview/actor/source/target/mapping counts and before/after fingerprints, then queue the existing monotonic tracker status outbox in that transaction. Deliver peers after commit. Repeating an applied preview returns its receipt without applying it again; an uncertain response is reconciled by receipt ID. Reordered/retried projection events must not overwrite a newer state.

## Failures, compatibility and limits

Draft conflicts preserve the user's edits and offer reload/compare; failed loads are distinct from empty state. Invalid drafts cannot publish. A publication with a stale expected draft/assignment version returns409 without overwriting another editor. Published versions are immutable; restore an older version by copying it into a new draft and publishing normally. Referenced history is never hard-deleted.

A catalogue assignment failure leaves a visible pending state and the last valid mapping. Missing/deleted catalogue categories can have retained config history but cannot be enabled blindly. Old owner/frontend combinations must fail closed on configured mutation/read rather than silently substitute the five packaged stages. Test old/new owner coexistence, stale clients, delayed creation, projection ordering and a rollback to the prior owner. Rollback leaves custom instances guarded until a compatible owner returns; it does not reinterpret or rewrite them with the old engine.

The builder may choose class/table names, component decomposition and internal DTO organization. The external behavior, temporal pinning, single-role approvals, protected policies, migration mapping/atomicity, timing semantics and permission checks above are proposed product choices for the user to approve. Do not add triggers/jobs/providers, multi-approver approval chains, a separate workflow engine or automatic migration beyond what is necessary for these guarantees.

## Verification and release acceptance

Before implementation, run the relevant existing owner/frontend setup/template baseline. Use failing regression tests for meaningful behavior, then the smallest checks to green. No test/working-fix claim exists yet for this design-only checkpoint.

Required coverage: draft isolation/optimistic conflict and publish validation; all family/variant bootstrap snapshots; preserved original/retained notebook paths; category activation conflict/pending state; real create/advance/reopen against pinned versions and custom stages; edits/publish between placement and delayed create; RLS and allowed primary roles; field/checklist stable mapping, content-bound approvals and specialized QC; version-aware default/school/no-timer timing isolation; migration preview/apply agreement, stale/concurrent/expired preview, mixed batches/rollback, repeat/uncertain response receipts, unchanged active deadlines/dates, incompatible completed history and callback blockers; history labels and monotonic consumer projection; old binaries/clients fail closed; keyboard/mobile editor and order renderer with no retired PDF regression.

Run affected full suites, generated contract/routing checks, required migration/runtime-ACL checks and production-bundle browser checks once the relevant changes are complete. One fresh whole-branch review at the end of inline implementation; no implementation agents. Dev release reuses exact-head CI proof and automatic CD. Hosted acceptance uses owned synthetic category/workflow/order/account fixtures, an actual reviewed migration, no live messaging and verified cleanup/history retention. Record exact commit, images/schema receipts, production comparison, commands/results and gaps in the codebase guide. Preserve primary settings and old worktrees.

## Temporal ordering implementation clarification

The current owners share a PostgreSQL database with separate schemas. Publication and structured-order placement must share a schema-independent advisory-lock protocol keyed by logical family/category/variant: publish takes an exclusive transaction lock; placement takes a shared transaction lock and sets its placement timestamp with `clock_timestamp()` after acquiring that lock. Publication assigns its monotonic effective timestamp after acquiring the exclusive lock. This prevents a queued create from selecting a revision that was not yet committed at placement. No cross-owner table query is needed.

Add a small, existing-channel internal catalogue capability read outside the publish transaction. It confirms the protocol version and a hash of the database identity obtained from standard PostgreSQL connection functions; publishing is unavailable if the owners cannot synchronize in the same database. The catalogue migration refuses old structured-workflow placement writers without the new protocol marker during rollout; ordinary existing-order actions and non-workflow orders remain supported. Test concurrent placement/publication and old-writer rejection. Future separate owner databases require a different protocol rather than silently dropping this guarantee.
