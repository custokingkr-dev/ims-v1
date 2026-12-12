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

- [ ] Read frozen form normalization and callers/tests, V38 enrollment and current queue facts.
- [ ] Add fail-first persisted projection/choice/custom/adoption tests; observe failures.
- [ ] Implement fixed category whitelist, saved labels/specs/typed dimensions, custom resolution/validation, additive current choices and narrow current combined-option deactivation.
- [ ] Follow V38 for TIES mapping/open-v2 enrollment and durable deduped queueing; cover populated migration/repeat and preservation.
- [ ] Run smallest focused checks, then full School Core once stable; report exact totals/skips and paths.

### 2. Effective workflow templates

**Own:** Operations Java/tests + FLIER/FLEX template JSON, `orderWorkflowClient` contract template operation/query only. Root integrates generation.

**Interfaces:** category-scoped pure resolver; `OrderWorkflowService.template(String definitionId,String categoryCode)` (preserve existing no-category overload where needed); optional `categoryCode` request param in existing GET template.

- [ ] Add failing category-isolation/template/capability/completion/controller cases.
- [ ] Implement allowlisted GENERAL overlays and dedicated-template changes; wire create, tracker template, reportAgain and list reads; preserve shared SLA/stage identity.
- [ ] Add school-group QC for belts/ties only. Preserve legacy stored PDF data and unrelated categories' requirements.
- [ ] Run focused template/controller/service tests; then full Operations once stable. Report actual results.

### 3. Browser forms and saved details

**Own:** frontend handwritten components/tests/e2e only. No generated/backend/contracts changes.

**Interfaces:** `productDetails` as above; `workflowApi.template(definitionId,categoryCode?)`; tuple cache identity. Root will generate types after contracts settle.

- [ ] Add fail-first form tests for 6/custom/PC/retired option and custom visibility/validation.
- [ ] Implement conditional custom field, preserve saved historical choices, show shared tables in affected first/planning blocks, safe design links and per-line specifications.
- [ ] Add flier compact tiles with saved size/GSM and total quantity, mixed/missing behavior; pass category on both template load paths and test cache isolation.
- [ ] Add real-template desktop/mobile browser coverage, including shared-category PDF/group isolation and existing OSA/Operator boundaries. Inspect screenshots in one review round.
- [ ] Run relevant frontend tests/type/build checks. Report observed RED/GREEN and any temporary shared-type integration failures accurately.

### 4. Root integration, WhatsApp preparation and release

- [ ] Save utility-template draft and exact MSG91 bulk-template sample/configuration; document missing sender/template, staff destinations and future outbox/receipt requirements. No claims of sending.
- [ ] Regenerate inventory/clients, run contract/generator and source-boundary checks. Inspect each owned diff; independent review and meaningful corrections.
- [ ] Complete full affected suites/build/browser checks, reconcile all ten proposals, refresh feature note/index with source and precise verification scope.
- [ ] Commit/publish once, require passing CI, merge exact reviewed head into dev, monitor scoped release/migrations/health/signing and independent inventory. Production unchanged.
- [ ] Publish documentation-only release evidence, sync primary workspace preserving settings, preserve private artifacts and remove only this task's clean merged worktree.

## Execution ledger

- Public exports HTTP 200; 19 prior images unchanged, 12 new images inspected. User confirmed WhatsApp/three recipient groups/no provider setup and both existing open/new tie adoption. Read-only source investigations complete; no application changes/tests at plan creation.
- Source corrections: screenshot Paper GSM maps to `GSM`, flex saved dimensions are `LENGTH_FT/BREADTH_FT`, and screenshot 29 reuses an old bill-book table. Remove only combined Slips and pages. TIES has no seeded workflow and requires enrollment; shared GENERAL cannot be changed globally.
