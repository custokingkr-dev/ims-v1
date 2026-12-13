# Printed workflow changes implementation plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:executing-plans inline, task-by-task. One independent whole-branch review follows stable checks; no implementation agents.

**Goal:** Apply the ten 13 December 13:26 flex/flute-board/standee/non-notebook workflow requests.

**Architecture:** Reuse effective templates and bounded saved-form projections. Preserve old evidence through separate checklist keys and an owner migration; refresh stale browser templates without automatically replaying writes.

**Tech stack:** Existing Java/Spring/JDBC/Flyway/PostgreSQL, React/TypeScript/Vitest/Playwright. No dependency changes.

**Spec:** [Requirements and design](../specs/2026-12-13-print-workflows-1326-design.md).

## Global constraints and review focus

- Baseline `f27e531c`; dev-only release; WhatsApp DISABLED; preserve primary settings and unrelated worktrees.
- All ten managed non-notebook categories lose only the intake school-order PDF control; NOTEBOOKS/design evidence remain intact.
- Preserve original arrays/notes/terminal data. No inferred mapping from outlined fonts to visible fonts, approved artwork to CDR format, or generic finishing to cutting/pasting/ribits.
- Test the actual ordinary migration owner, old/new writes and current stage versions. Check category-specific guards cannot affect belts/ties/bill-books or existing notebook paths.
- Verify frozen option labels, typed dimensions, multiple lines, missing values and no private attribute leakage.
- Refresh must bypass an actual warmed cache and preserve current drafts; a rejected older request cannot delete newer cache state. No automatic mutation replay. Do not claim the original session cause from a fresh-client pass.

## Task1: Owner templates and protected checklist upgrade

Files: `FLEX_ORDER_WORKFLOW.json`, `FLIER_ORDER_WORKFLOW.json`, `GENERAL_ITEM_ORDER_WORKFLOW.json`, `EffectiveWorkflowTemplate.java`; new `V30__printing_checklist_meanings.sql`; owner template/service tests and a populated ordinary-owner migration regression.

- [x] Read callers/approval binding and run focused baseline checks.
- [x] Write/run behavioral RED for all new labels/keys, non-notebook PDF/table policy, notebook preservation and ordinary-owner semantic mappings/old-writer protection.
- [x] Implement minimal templates/category policies and migration with explicit RLS scope, immutable legacy arrays and new completion guards. Preserve unrelated categories, CDR link, stages/statuses and terminal evidence.
- [x] Run focused owner/service/migration checks, save the subsystem trace/progress and commit.

## Task2: Saved details and stale-template recovery

Files: `ProductOrderDetails.java`, its `CatalogOrderFormService.trackerSummary` caller and relevant real catalog tests; `ProductDetails.tsx`, `workflow/api.ts`, `OrderWorkflowPage.tsx`, actual All orders caller and browser/unit/cache tests.

- [x] Write/run RED for bounded saved details across all managed categories and multiline flute-board quantities.
- [x] Extend whitelisted frozen-field projections/rendering; preserve BillBookDetails and unknown/missing-data behavior.
- [x] Write/run RED for warmed-cache Refresh/conflict/unknown-field recovery and the old-request/new-cache race. Stop failed actions, retain supported drafts and guard order changes.
- [x] Implement targeted fresh reads/recovery; exercise actual generated query transport and All orders entry, save/complete with no retired PDF payload.
- [x] Run focused real-owner/form/frontend/browser checks, update the guide/progress and commit.

## Task3: Final verification, dev release and evidence

- [x] Run final affected full Java suites, frontend/build/browser and contract/static checks; obtain one fresh whole-branch review, resolve important findings in one TDD fix pass and verify the changed scope.
- [x] Publish one dev PR, require exact-head scoped CI, merge that head and monitor automatic migration/scan/signing/readiness evidence without duplicate full runs/deploys.
- [x] Verify hosted owned flex/flute/standee/certificate fixtures and the actual All orders entry, with messaging off, disabled temporary users/logged-out sessions and production serving-state comparison.
- [x] Save the final guide/index/evidence and prepare the documentation-only evidence follow-up.

Post-merge finalization: sync primary/generated clients, preserve and hash-check private artifacts, then remove only the owned worktree. Actual documentation merge/sync/cleanup outcomes are recorded in `artifacts/dec13-print-workflows-1326/workspace-completion.json` after they occur, rather than asserted in this pre-merge commit.

## Execution ledger

- Captured latest text/HTML at `20261213T083727Z`; new text7634 bytes and 51 images. Earlier41 pixels match, new42–51 inspected. Remote dev remains `f27e531c`. Isolated `feat/dec13-print-workflows-1326` at `D:/Projects/ims-wt/dec13-print-workflows-1326`; primary settings excluded. First npm log redirection used a missing parent directory; corrected the setup path and npm ci then exited0.
- Current source already provides flute-board variants/table projection; screenshot exact-session cause remains unverified. Current Refresh explicitly keeps the cached template, an observed source defect to reproduce and fix. All orders calls the same `OrderDetailEntry`/page; exercise that entry as well.

Task1 complete: broad117 passed; final ordinary-owner migration1 also passed with duplicate/invalid/string-index fixtures. New template/guard behavior implemented without changing past arrays, CDR link, status paths or terminal rows.

Task2 complete: catalog37/frontend131/TypeScript passed; all30 printed-workflow browser cases passed on the production bundle at desktop/mobile sizes, including actual All orders search/View, stale-field recovery with no replay, multiline flute tables and manual fresh-version completion. Full frontend 1031/build and contract 33 passed; all11 architecture audits passed. Full owner/final browser/review/release follow.

Task3 local/review gate complete: Operations690pass; SchoolCore1309run/1308pass/1Windows symlink skip; browser 170pass; frontend 1031/build, gateway 146, audit0vulnerabilities, contracts33/11audits/gitleaks passed. Fresh whole-branch reviewer aefd7926 approved with no findings. Hosted release evidence and exact original-session uncertainty are explicitly separated.

Task3 release/acceptance complete: PR443/f1494542, CI49093432229attempt2, CD49094668953, three trusted ready images, workflow V30/catalog V43; seven dev100%, eight prod tuples unchanged. Hosted CK1068FLEX/1069FLUTE/1070STAND/1071CERT passed All orders tables/checklists; flute noPDF save/complete + multiline desktop/mobile planning. User189 disabled/loginreject, all sessions loggedout, messagingDISABLED0costdelta. Final documentation-only followup and workspace handoff remain.
