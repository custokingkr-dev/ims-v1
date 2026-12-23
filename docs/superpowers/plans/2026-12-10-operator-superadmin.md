# Operator Superadmin Implementation Plan

> **For agentic workers:** Use superpowers:executing-plans for integration and superpowers:dispatching-parallel-agents for the independent service/frontend changes below. Track completed checks and decisions here.

**Goal:** Add Operator Superadmin, restrict Superadmin to its three order screens and their APIs, and correct notebook number/quantity presentation.

**Architecture:** Identity issues the distinct `OPERATOR_SUPERADMIN` role and explicit grants. Owning services enforce domain capabilities and cross-school order scope, while gateway and frontend reject removed Superadmin features even when stale grants remain. Number compatibility preserves immutable historical storage; notebook summaries use placed source lines.

**Tech Stack:** Existing Java 25/Spring/JDBC/PostgreSQL/Flyway, Node 24 gateway, React/TypeScript/Vitest/Playwright.

**Spec:** [Approved design](../specs/2026-12-10-operator-superadmin-design.md).

## Global constraints

- Superadmin navigation is exactly `orders`, `sa-all-orders`, `nb-work` across the entire workspace.
- Workflow setup and operational photo import/export belong to Operator Superadmin; ordinary school roles retain unrelated access.
- No implicit account promotion, embedded credentials or production release. An exact account must be selected before rollout; activation follows coordinated owner migrations and policy deployment.
- Keep stage-specific approval retries, caller identity, machine authentication, RLS and audit protections.
- Preserve immutable stored historical order numbers and CK IDs; display compact numbers and resolve both formats.
- Keep book counts, pages per book and title-card print sheets distinct; retain the agreed wastage formula.

## Review focus

1. Stale permissions/extra assignments must not restore removed Superadmin APIs (Tasks 1–3).
2. Deep links and retained All orders buttons must not expose invoices/create/setup (Task 4).
3. Scope-free platform administrators must work across schools without granting ordinary operators global scope (Tasks 1–3).
4. Historical order numbers must keep resolving after compact display, including counters above 9999 and invalid dates (Tasks 2–4).
5. Mixed notebook sizes/page counts must agree across header/planning/saved views and zero sizes must disappear (Tasks 2, 4).

## Task 1: Identity role policy, provisioning and activation

**Owner/files:** Identity service main/test sources and new migration V13; bounded bootstrap script and its tests. Read `IdentityAuthService`, RBAC repositories/controllers, provisioning, context/scope and current tests before editing.

**Interface:** Role string `OPERATOR_SUPERADMIN`; primary role and platform assignment agree. Superadmin grant ceiling includes existing-order/catalog quoting and workflow execution, but no new orders, invoices, setup, student import/export or generic reports. New role receives explicit existing operational permissions, plus a dedicated `workflow:setup` permission. Existing order workflow authority keeps `notebook-tracker:read/act`.

- [x] Add failing tests for primary-role permission ceilings, live introspection, platform provisioning, denied school-role escalation and a dry-run bootstrap with exact account preconditions.
- [x] Observe the relevant Identity test failure; implement forward role/grant migration, current-principal ceiling and context/scope checks.
- [x] Add audited platform provisioning and a named-account bootstrap that revokes sessions on a primary-role change; never execute against an inferred account.
- [x] Run selected Identity tests and record exact results. Keep ordinary school/operator assignment behavior intact.

## Task 2: School Core scope, numbering and source quantities

**Owner/files:** School Core security/API/domain/persistence main/tests; domain `OrderNumbers`, `OrderNumberAllocator`, catalog read/form services, `TitleCardQuantities`, notebook tracker tests.

**Interface:** `OrderNumbers.compact(String)` returns a valid legacy number's compact equivalent and leaves unrelated text unchanged. `OrderNumbers.aliases(String)` returns accepted stored lookup variants for a valid compact/legacy number. New `format` mints compact numbers. Public responses show compact numbers; queries accept both variants. Summary `lines` already contains selections/bookCount/pageCount and remains authoritative.

- [x] Write regressions for compact formatting/lookup, timezone/year/wide counters, old storage immutability, and Operator Superadmin cross-school order and import/export access with Superadmin denials.
- [x] Observe failures, implement domain formatting/query compatibility and bounded role/scope policy without new ordinary-role bypasses.
- [x] Reproduce notebook classification/source behavior with mixed SIZE/RULING/page lines; fix confirmed inconsistencies and expose the source values needed by the frontend.
- [x] Run selected domain/JDBC/controller/RLS tests and record observed results.

## Task 3: Operations, Platform and Billing domain policy

**Owner/files:** Operations/Platform/Billing main/tests; Operations workflow template JSON. Do not modify frontend, Identity, School Core or gateway.

**Interface:** Both platform roles execute existing order workflows. Only Operator Superadmin with `workflow:setup` changes templates/SLA/designer/vendor/group/operator setup. Operator Superadmin retains former operational administration and generic approvals. Superadmin cannot manage procurement, invoices or unrelated reporting. Order-number presentation/search supports both formats as in Task 2; use local focused helpers when crossing modules would create a dependency.

- [x] Add failing positive/new-role and negative/stale-Superadmin tests across setup/aliases, procurement, reports and invoices; verify no side effects.
- [x] Implement role-specific domain gates, platform scope/RLS and bounded permission handling. Preserve ordinary operator school/category/assignee checks and machine callers.
- [x] Add notebook source-line quantity block to Production Planning and maintain template consistency tests.
- [x] Run focused tests for the three modules; record results and API differences for integration.

## Task 4: Frontend role, navigation, number and quantity presentation

**Owner/files:** Frontend auth/client types, workspace navigation/bootstrap/mounts/buttons and workflow components/tests. No service edits.

**Interface:** `OPERATOR_SUPERADMIN` is distinct. Shared layout flags must not imply shared administration. Use role/capability checks for every panel/button/loader, including All orders invoice/new-order actions. Compact display preserves legacy lookup support; Production Planning source lines show selections, pages and books.

- [x] Add failing tests for the exact three Superadmin panels and removed deep links/requests; new role has transferred panels and no-school bootstrap; ordinary operators lose photo-import/export tabs.
- [x] Add failed regressions for compact/legacy parsing, zero size tiles/table rows, and source line page/book quantities.
- [x] Implement existing-style UI changes and adapters without new dependencies; run focused Vitest tests and TypeScript/build.
- [x] Add/run authenticated browser coverage for both platform roles and retained-screen escape paths.

## Task 5: Gateway and integrated verification

**Owner/files:** Gateway `server.js`, routing/authentication/transport as required; focused role policy helper/test; generated contracts/inventory and affected documentation.

- [x] Write failing gateway tests for authenticated Superadmin feature allowlisting, aliases, stale permissions, forged role headers, new-role forwarding and preserved machine/public routes.
- [x] Implement policy before upstream mutation/transport; scope requests to the true resolved route and HTTP method. Necessary lookup APIs must not expose unrelated data.
- [x] Integrate the service/frontend work; verify contract generators and meaningful affected suites/builds. Review actual test output and fix regressions.
- [x] Obtain independent whole-branch review; resolve material findings with regression tests.
- [x] Update codebase notes, activation/deployment runbook and this ledger. Commit only intended files; preserve `.vscode/settings.json`.
- [x] Prepare release/PR. Before deployment obtain the designated bootstrap account if none was supplied, then perform only authorized dev activation/acceptance. No production promotion.

## Execution ledger

- 2026-12-10: User approved the design with "proceed". Work continues on existing feature branch `feat/operator-superadmin-role`; unrelated VS Code edit is excluded. Native integration with parallel independent file ownership avoids extra worktrees and duplicate dependency installations.
- 2026-12-10: Implementation not yet verified. No account activation has occurred.
- 2026-12-10: Identity final full module passed 241 tests (one opt-in readiness benchmark skip); initial full Operations 582, Platform 550 and Billing 104 passed with zero skips. Frontend full unit suite passed 874 tests; 10 selected browser cases and build passed. Gateway full suite passed 130 tests after review corrections. These are observed commands from this session; service review fixes are undergoing fresh checks.
- 2026-12-10: School Core first full run (compiled before role-fixture migration) reported 1275 tests, 106 failures, 43 errors and one Windows skip. Old full-administrator fixtures and old minted-number expectations are being updated; this is not a passing whole-module result. IDE-generated stale classes were detected; the final School Core verification will use a clean compile.
- 2026-12-10: Independent review identified current-grant bypasses, raw setup read exposure, zone-page legacy permission, implicit school selection, legacy workbook comparisons, a reproduced SIZE/ruling classification bug, and order status/search compatibility gaps. Each correction is being verified with a failing-before/passing-after regression. No finding is waived.
- 2026-12-10: Root verified historical number lookup preserves stored values (one PostgreSQL regression); workbook aliases/current-grant checks passed 14 tests. Gateway reviewed alias/config tests pass. Identity agent owns remaining School Core test fixtures and TitleCardQuantities correction; frontend agent owns explicit school selection/zone correction; Operations agent owns remaining owner review fixes.
- 2026-12-10: User delegated dev account selection with "taake any". Selected existing dev bootstrap test principal ID 1; a hosted read confirmed active, unscoped, primary SUPERADMIN, credential version 0 and one active global assignment ID 1. Exact normalized email stays in ignored local activation evidence. No account activation has occurred; a transaction-rollback bootstrap dry run is being prepared.

- 2026-12-10: Final local full-suite results: Identity 241 (one optional benchmark skip), clean School Core 1282 (one Windows symlink skip), Operations 589, Platform 556, Billing 105, gateway 130, frontend 900; production frontend build and six role-boundary browser cases passed. Review findings were corrected and regressions observed.
- 2026-12-10: Hosted bootstrap dry run `ims-role-bootstrap-20261210-rtkjg` validated exact account ID 1 / assignment 1 / credential version 0 and rolled back. No activation committed.
- 2026-12-10: Independent runner review corrected fixture ownership/collision, reserved cleanup budget, uncertain disable reconciliation, cleanup-only/dead-process recovery, independent placed-form comparison and truthful logout revocation. Seven regression checks failed before correction; combined runner checks passed 34/34 and wrapper checks 3/3. Dev release, activation and hosted acceptance remain pending.

- 2026-12-10: PR #411 published commit `8f6a6aea090b6f756a3adaa23f3fc995fbaf4728`. Initial CI caught the export audit still requiring the former compound role helper. The exact audit now requires `requireOperatorSuperAdmin`; the local authorization audit passed. No product guard was loosened.

- 2026-12-10: Reviewed head `c7a79256ef5acd2422d02d5606b0ee4f8a03cec1` passed PR CI 48551307410 and both CodeQL analyses 48551307448. Linux School Core passed 1282 with zero skips; frontend passed 900 unit and 124 browser cases. PR #411 merged to dev as `a59f91d8c038a667123e54e642f544d7caa5b60e`; automatic dev release 48552873172 is running.

- 2026-12-10: Initial release 48552873172 passed all service/security gates but stopped before owner migrations on gateway startup. Cloud Run logs and a real Docker-build regression showed missing `platform-role-policy.js` from the explicit COPY. The corrected Docker image passed a production-dependency/server-health smoke as USER node; gateway 131 tests passed. Independent packaging review found no material issue. A corrected all-seven-service release is required; account activation remains pending.

- 2026-12-10: Packaging PR #412 passed CI 48556727464 and CodeQL 48556727215, merged as `00814e481a51bd87dd09c35a7b091767d3905ecf`. Explicit all-service recovery run 48557742445 superseded the automatic gateway-only run. Its first attempt passed all seven tests/security gates (one fresh image scan, six cached verdicts) but correctly refused an unhealthy latest-created gateway revision. Deployed only its verified gateway digest to restore ready LATEST100 revision `custoking-api-gateway-dev-00060-snj`, then reran the failed release job. No guard was relaxed; owner migrations and activation remain pending.

- 2026-12-10: Recovery release 48557742445 attempt 2 completed: seven service tests/security verdicts, Identity V13, coordinated owner rollout, serving-image verification, gateway smoke, signing and dev approvals passed. Source `00814e481a51bd87dd09c35a7b091767d3905ecf`; successful artifact 16413571657. All seven current revisions were ready at 100% with no old tagged traffic.
- 2026-12-10: Exact-account apply `ims-role-bootstrap-20261210-sc4cf` committed user ID 1 to OPERATOR_SUPERADMIN, version 1, revoking 20 sessions; independent read `ims-role-bootstrap-20261210-pmgp4` confirmed one unscoped global assignment ID 191. Hosted role run passed (six operational reads, three retained reads, twelve denials, number/form lineage); fixture 183 disabled and both sessions revoked. Live planning block confirmed. Temporary job deleted and absence verified. Production untouched. The final guide records this evidence.
- 2026-12-11: Final documentation refresh preserves application baseline `00814e481a51bd87dd09c35a7b091767d3905ecf` and publishes the serving digests, activation/readback, hosted acceptance and cleanup results. The service-local activation Markdown is documentation only; the affected-service detector nevertheless selects Identity, so its redundant automatic deployment will be cancelled after merging this documentation refresh.
