# 12 December Workflow and Bill-book Implementation Plan

> **For agentic workers:** Use test-driven-development. Independent owner, catalog-summary and browser tasks use dispatching-parallel-agents; root integrates templates/contracts and performs final whole-branch review.

**Goal:** Complete the linked 12 December workflow and bill-book changes with correct authority and persisted specifications.

**Architecture:** Extend existing scoped/versioned Operations rules and catalog summary; reuse current workflow blocks and styles with a bill-book details component. Keep API authorization, returned capabilities and browser controls consistent.

**Tech Stack:** Existing Java/Spring/PostgreSQL, React/TypeScript, OpenAPI generator, Vitest/Playwright.

**Spec:** `docs/superpowers/specs/2026-12-12-bill-book-workflows-design.md`.

## Global constraints

- Only Operator Superadmin final notebook QC; only assigned authorized operators complete approved Head Approval.
- Real persisted bill-book data, multiple-line correctness, no new CSV import or dependency.
- Preserve existing approvals, optional values, historical checklist data and unrelated item behavior.
- Dev release only; preserve the root `.vscode/settings.json` edit and existing worktrees.

## Review focus

- Permission/capability disagreement or a forged/stale approval must not advance a stage.
- Empty/mixed bill-book values and non-bill-book summaries must render without invented specifications.
- Untrusted design URLs must not become executable links.
- Old three-checkbox state must not silently satisfy unrelated new QC checks.
- Removing a PDF gate must not delete saved evidence or leave a hidden replacement blocker/legacy control.

## Tasks

- [x] Operations owner: read completion callers/rules and role tests; add failing approval-completion and QC primary-role regressions. Implement matching writes/capabilities, preserving stage version, assignment, current approval and unrelated sign-offs. Add selected binder contacts to notebook delivery template; cover all Head Approval definitions/overrides. Own Operations Java/tests and notebook template only.
- [x] Catalog summary: add fail-first persisted bill-book tests; implement whitelisted structured `billBookDetails` using exact interface in spec, nullable for other categories. Update catalog OpenAPI binding and Java record/helper if appropriate. Own School Core Java/tests and `catalogClient` contract; no generated files.
- [x] Browser: add failing bill-book header/details/planning and QC-role/completion UI cases; implement shared bill-book details component, compact tiles, safe links, mixed/missing values and accurate reviewer text. Own frontend workflow components/tests/fixtures; coordinate backend fields. No backend/template/generated edits.
- [x] Templates/integration: root adds Bill-book Order Details item-details block, removes its PDF/folder controls and PDF gate, replaces QC three-item list with eight checks and handles historical index mapping safely. Read real template loading/override behavior. Regenerate inventory/clients once contracts stable; adjust compile fixtures. Meaningful tests must fail before behavior changes.
- [ ] Verify focused suites, full affected service/frontend checks and production-bundle browser cases; independent review and corrections. Update codebase notes/index with source and actual results; publish one tested dev PR, verify release/runtime/migrations, save evidence and sync the primary workspace. No production promotion.

## Execution ledger

- Public text and HTML exports returned HTTP 200. Nine previous images match their saved hashes; ten new images were inspected. The new section contains eight numbered proposals (there is no item 4). User resolved the notebook QC-role reversal explicitly.
- No application changes or tests have run at plan creation. Only pre-existing root edit is `.vscode/settings.json`.

- Operations role/completion RED: four intended failures, then 95 focused tests passed. Catalog saved-data RED: three intended failures, then 26 focused cases passed. Browser real-template RED: three expected failures before bill-book template integration. Separate stale-key and reload-message regressions failed before their respective fixes.
- Independent review found a stale-page compatibility defect: cached templates plus refreshed row versions could reinterpret old `qcChecks[2]`. Resolved with `billBookQcChecks`, preserved legacy data and explicit HTTP 400 reload guidance. Reviewer independently exercised the compiled merge/rejection and found no remaining confirmed defects. Internal `SignOffSpec.role` remains normalized; owner primary-role checks and capabilities decide authority.
- Final focused command: `.\mvnw.cmd -o -q -f services/operations-service/pom.xml '-Dtest=TemplateContentTest,BillBookTemplateRequirementsTest,BillBookChecklistMigrationTest' test`: **32 passed**, zero failures/errors/skips (26 content + 5 requirements + 1 migration). The first complete Operations run found six old expectations in TemplateContentTest; its other 608 tests passed. Corrected only those approved-content expectations and reran the entire affected test class plus the new migration/protocol tests. Combined final Surefire reports: **614 tests, zero failures/errors/skips**. A fresh full Linux run is required from PR CI before merge.
- Migration harness corrections: JDBC PreparedStatement treated PostgreSQL JSON `?` as a bind placeholder; raw Statement now repeats the SQL as Flyway does. A Java Integer-versus-Long assertion now compares canonical ticked indexes. Neither harness error was evidence of a product defect.
- `.\mvnw.cmd -o -f services/school-core-service/pom.xml test --no-transfer-progress`: exit 0 / BUILD SUCCESS, **1284 run, 1283 passed, one skipped**, zero failures/errors. Skip: `CatalogOrderAssetStorageTest.rejectsSymbolicParentsAndEncodedTraversal`, Windows symlink privilege unavailable. Cached test context background OutboxRelay logged disposed-container connection errors without test failures; no unrelated scheduler changes made.
- `npm.cmd test -- --reporter=dot`: exit 0, **949 tests / 120 files passed**. `npm.cmd run build`: exit 0, production build passed; existing large-chunk advisory. `PLAYWRIGHT_USE_PREBUILT=1 npx.cmd playwright test --workers=2`: exit 0, **138 passed**. Desktop 1440px/mobile 390px final screenshots inspected; persisted field table and eight QC checks reflow correctly. Requests are fixture-backed, not hosted business mutations.
- Generated inventory/client checks passed: **508 endpoints, 16 domains, 167 operations**. Generator tests **14 passed**; additional route-inventory/canonical gateway tests passed. Guarded duplicate classes and service-authorization boundary audit passed. `git diff --check` passed. No dependencies changed.
- Guide saved at `docs/codebase/bill-book-workflows.md`; index and affected owner/browser/client notes linked/refreshed. Publication and hosted adoption remain pending at this commit. Root `.vscode/settings.json` remains excluded.
