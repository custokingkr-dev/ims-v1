# Print Order Details Implementation Plan

> **For agentic workers:** Use test-driven-development with independent School Core, Operations and browser tasks; root integrates and reviews before publication. No agent commits/pushes independently.

**Goal:** Complete the 11:42 product-form/workflow proposals and prepare the explicitly unconfigured WhatsApp alert setup.

**Architecture:** Saved whitelisted detail projection plus category-scoped effective templates; preserve shared definitions, version/permission checks and historical snapshots.

**Tech Stack:** Existing Java 25/Spring/PostgreSQL, React/TypeScript, OpenAPI generators, Vitest/Playwright.

**Spec:** `docs/superpowers/specs/2026-12-12-print-order-details-design.md`.

## Global constraints

- Baseline `3d85f36a39ae84bd61ef72279aebb53cf24466dc`; only pre-existing primary-workspace change `.vscode/settings.json`, excluded. Worktree `D:/Projects/ims-wt/print-order-details`.
- User confirmed existing open + newly placed TIES adoption; preserve terminal orders/current managed instances/custom workflow mappings.
- WhatsApp recipients confirmed; no sender/template exists. Prepare the template/configuration and document blocks; no live dispatch, invented receipt or generic-provider guard removal.
- Preserve OSA-only notebook QC, current-approval Operator completion, existing counts and unrelated product PDF policy. No new dependency/CSV importer.

## Review focus

- Cached GENERAL template must never leak belt/tie/flute PDF or school-group policy into another category.
- Server completion uses the exact same effective template as returned capabilities/browser.
- Saved option retirement/new custom values must not erase snapshots, silently reinterpret data or leak an irrelevant custom number.
- Tie enrollment must tolerate existing queue/managed rows and terminal/custom workflow data without duplicate/restarted work.
- Optional/mixed data and unsafe links must remain explicit and readable at mobile width; notification preparation must never imply actual delivery.

## Tasks

### 1. Catalog projection, form rules and tie enrollment

**Own:** School Core Java/tests, catalog V42, `contracts/openapi/catalogClient.v1.openapi.json`; no generated/browser/Operations files.

**Interfaces:** required nullable `productDetails` and nested ProductOrderDetails/ProductLine/ProductField records exactly as the spec; `SLIPS_PER_PAGE_CUSTOM` typed field; current choices S6/CUSTOM/PC. Keep `billBookDetails` wire stable.

- [x] Read frozen form normalization and callers/tests, V38 enrollment and current queue facts.
- [x] Add fail-first persisted projection/choice/custom/adoption tests; observe failures.
- [x] Implement fixed category whitelist, saved labels/specs/typed dimensions, custom resolution/validation, additive current choices and narrow current combined-option deactivation.
- [x] Follow V38 for TIES mapping/open-v2 enrollment and durable deduped queueing; cover populated migration/repeat and preservation.
- [x] Run smallest focused checks, then full School Core once stable; report exact totals/skips and paths.

### 2. Effective workflow templates

**Own:** Operations Java/tests + FLIER/FLEX template JSON, `orderWorkflowClient` contract template operation/query only. Root integrates generation.

**Interfaces:** category-scoped pure resolver; `OrderWorkflowService.template(String definitionId,String categoryCode)` (preserve existing no-category overload where needed); optional `categoryCode` request param in existing GET template.

- [x] Add failing category-isolation/template/capability/completion/controller cases.
- [x] Implement allowlisted GENERAL overlays and dedicated-template changes; wire create, tracker template, reportAgain and list reads; preserve shared SLA/stage identity.
- [x] Add school-group QC for belts/ties only. Preserve legacy stored PDF data and unrelated categories' requirements.
- [x] Run focused template/controller/service tests; then full Operations once stable. Report actual results.

### 3. Browser forms and saved details

**Own:** frontend handwritten components/tests/e2e only. No generated/backend/contracts changes.

**Interfaces:** `productDetails` as above; `workflowApi.template(definitionId,categoryCode?)`; tuple cache identity. Root will generate types after contracts settle.

- [x] Add fail-first form tests for 6/custom/PC/retired option and custom visibility/validation.
- [x] Implement conditional custom field, preserve saved historical choices, show shared tables in affected first/planning blocks, safe design links and per-line specifications.
- [x] Add flier compact tiles with saved size/GSM and total quantity, mixed/missing behavior; pass category on both template load paths and test cache isolation.
- [x] Add real-template desktop/mobile browser coverage, including shared-category PDF/group isolation and existing OSA/Operator boundaries. Inspect screenshots in one review round.
- [x] Run relevant frontend tests/type/build checks. Report observed RED/GREEN and any temporary shared-type integration failures accurately.

### 4. Root integration, WhatsApp preparation and release

- [x] Save utility-template draft and exact MSG91 bulk-template sample/configuration; document missing sender/template, staff destinations and future outbox/receipt requirements. No claims of sending.
- [x] Regenerate inventory/clients, run contract/generator and source-boundary checks. Inspect each owned diff; independent review and meaningful corrections.
- [x] Complete full affected suites/build/browser checks, reconcile all ten proposals, refresh feature note/index with source and precise verification scope.
- [ ] Commit/publish once, require passing CI, merge exact reviewed head into dev, monitor scoped release/migrations/health/signing and independent inventory. Production unchanged.
- [ ] Publish documentation-only release evidence, sync primary workspace preserving settings, preserve private artifacts and remove only this task's clean merged worktree.

## Execution ledger

- Public exports HTTP 200; 19 prior images unchanged, 12 new images inspected. User confirmed WhatsApp/three recipient groups/no provider setup and both existing open/new tie adoption. Read-only source investigations complete; no application changes/tests at plan creation.
- Source corrections: screenshot Paper GSM maps to `GSM`, flex saved dimensions are `LENGTH_FT/BREADTH_FT`, and screenshot 29 reuses an old bill-book table. Remove only combined Slips and pages. TIES has no seeded workflow and requires enrollment; shared GENERAL cannot be changed globally.

- Root saved `docs/codebase/whatsapp-date-alerts.md` and a synthetic bulk-template JSON example. Verified local source links and JSON parsing only; no template submission, credential access, external send or automatic date-alert implementation is claimed. Official MSG91 template/report documentation checked; existing generic live guard remains.
- Operations RED: two intended missing FLIER/FLEX intake-table assertions observed; database-backed cases still awaiting completion at this checkpoint. Frontend RED: intended custom/detail/cache failures observed; two nonspecific test queries need correction rather than product changes. Exact final counts/commands will be recorded from agent results, not inferred from partial output.
- Design/plan-only commit `da45f846`; no publication yet. Implementation checkpoint note and index links saved. Remaining: finalize source, generated contracts, service/browser verification, independent review, dev release and evidence.

- Generated route inventory remains 508 endpoints and clients 16 domains / 167 operations. The record-binding gate caught `productDetails` mistakenly attached to legacy StageView; moved it to OrderWorkflowSummary before generation. Final generator/inventory checks and all 31 generator/routing tests passed. Guarded-class consistency, service-authorization and contract-coverage audits passed.
- Operations: 4 intended RED assertions; 73 focused GREEN; full suite **618 passed**, zero failures/errors/skips. Final tightened no-PDF/endpoint/template fixture rerun **4 passed**. Production implementation unchanged after full run. Logs: operations-red.log, operations-focused.log, operations-full.log, operations-final-focused.log under artifacts/print-order-details.
- School Core focused **70 passed**, zero failures/errors/skips; full suite running. It covers field whitelist/frozen/missing/mixed values, custom counts and full save/edit/place, retired frozen numbering, and populated V42 replay/terminal/custom/managed/queue preservation. Windows symbolic-link privilege skip observed in the full run; await final counts.
- Frontend focused **151 passed**, TypeScript exit 0 and source browser **14 passed** before final quote-access correction. Review found that automatic TIES adoption would route staff away from the existing ProductOrderDetail quote screen; a narrow protected path is being added, with separate fail-first verification. Final complete frontend/browser run still required after that correction.

- Final local verification: School Core full run **1293 tests: 1291 passed, one outdated exact-key assertion failed, one Windows symlink-privilege skip**. Corrected only that assertion/null expectation, then reran **NotebookTrackerIntegrationTest: 47 passed**, zero failures/errors/skips. Final combined reports contain zero failures/errors and one skip; no production changes followed the full run. Fresh full Linux PR CI is still required before merge.
- `npm.cmd test -- --reporter=dot`: exit 0, **981 tests / 122 files passed**. `npm.cmd run build`: exit 0; existing chunk-size advisory. `PLAYWRIGHT_USE_PREBUILT=1 npx.cmd playwright test --workers=2`: exit 0, **154 passed**. Agent focused final **186 passed**, TSC exit 0, source browser **14 product + 2 quote cases passed**. Root inspected final production screenshots (flier desktop, belt mobile, tie quote mobile, flute board desktop); no correction needed. Requests are fixture-backed.
- Independent review of all changed/new source/tests and the final custom-input layout found **no open Critical/Important issue**. It verified current principal/capability/order isolation for managed-tie quote access. Review did not claim provider sends or hosted adoption. New local guide links, JSON example and `git diff --check` passed. No dependencies changed.

- Initial PR #435 run48956963637 unexpectedly selected every service because the standalone docs/codebase WhatsApp example `.json` is outside the classifier's known documentation extensions. Targeted `scripts.ci.scope.classify` observed conservative=true with that file, false without it; `.md` is known documentation. Cancelled that superseded run and moved the identical payload into a Markdown fenced example. No application/workflow/classifier code changed. The unnecessary Linux wrapper job had failed on a wget download; no application test failure was observed. Correct scoped CI is still required.

- Final baseline-role comparison found the managed-tie quote link was too narrow: existing ProductOrderDetail and CatalogOrderFormService.quote admit both platform admin roles with catalog:quote, while the new link admitted primary Superadmin alone. Restore both existing roles with the same current capability/order/category guards; no server authority change. Cancelled superseded scoped run48957308883 and added positive Operator Superadmin regression coverage before restarting CI. Earlier local test numbers precede this correction; final affected frontend checks/build/browser will be rerun. Local Operations/School Core application code is unchanged.

- Quote-policy correction: observed3RED/9passing before fix; focused38/38 passed after restoring existing `isPlatformRole` boundary. Positive Superadmin/Operator Superadmin source-browser cases passed4/4 at1440/390, including overflow. Independent reviewer acknowledged and corrected the earlier missed policy conflict, then verified source/current role/cap/order guards with no open Critical/Important finding.
- Final root rerun after role correction: `npm.cmd test -- --reporter=dot` exit0, **985 tests /122 files passed**; `npm.cmd run build` exit0. Final production-bundle Playwright run exit0, **156 passed**. Logs frontend-full-final.log, frontend-build-final.log, browser-full-final.log. No backend/contract/generated source changed in the role correction; local Java results above remain applicable. Generator/inventory checks and nonconservative scope probe passed.
