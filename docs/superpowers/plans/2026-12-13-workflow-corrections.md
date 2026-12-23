# 13 December workflow corrections implementation plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox syntax for tracking. Implementation stays with the root agent; one independent final review follows stable verification.

**Goal:** Implement the 13 December proposal for non-customized notebooks, bill-book custom pages/checklists and belt follow-up/intake verification.

**Architecture:** Extend existing workflow/template and catalog form mechanisms. Retire obsolete open-notebook steps without deleting evidence; preserve semantic checklist values under new keys. Browser template variants and owner policy must agree.

**Tech Stack:** Existing Java/Spring/JDBC/Flyway/PostgreSQL, React/TypeScript/Vitest/Playwright and Node gateway. No new dependencies.

**Spec:** [Requirements and design](../specs/2026-12-13-workflow-corrections-design.md).

## Global constraints

- Baseline `333412ce12df5be2719795e4075481a03278e31f`; preserve primary `.vscode/settings.json`.
- Dev-only release, synthetic fixtures, live WhatsApp DISABLED, no production promotion.
- Non-custom notebook path 1/5/10/11/12, BINDERS only; customized and terminal history preserved.
- New checklist keys; exact positive custom INTEGER up to 2147483647; frozen forms unchanged.
- Read actual implementation/callers/tests before editing. Record failing and passing checks precisely.

## Review focus

1. Existing non-custom orders active in retired stages must have one visible active stage, correct configured SLA and ordered callback; test populated migration and list/read/write paths in Task1.
2. Old checklist indices and stale browser variants must not attest different work; test new keys, migration mapping and cache isolation in Tasks1–3.
3. Historical terminal/customized workflows and unrelated GENERAL categories retain their path/evidence; test positive/negative fixtures in Tasks1–3.
4. Custom pages must survive save/reload/summary while hidden or malformed integers cannot leak into fixed choices; test rule engine, mapper, real catalog and UI in Task2.
5. Screenshot belt error is a hypothesis until fresh-client reproduction; test actual HTTP query serialization and fresh browser intake before deciding a fix in Task3.

## Task1: Non-custom notebook path and compatible upgrade

**Read/change:** `WorkflowTemplate`, `EffectiveWorkflowTemplate`, `WorkflowTemplates`, `NOTEBOOK_ORDER_TRACKER.json`, `OrderWorkflowService`, `OrderWorkflowRepository`, `OrderWorkflowController`; browser `workflow/api.ts`, `OrderWorkflowPage.tsx`, generated `orderWorkflowClient` contract; new workflow V27 migration and populated regression.

- [x] Write/run failing template/path/planning/follow-up tests and a populated migration regression. Include customized, new compact, open legacy, closed legacy, school SLA/disabled-clock, callback version and stale keys.
- [x] Implement effective customization/historical variants, retired step metadata/query filtering and migration transition with audited/versioned status handoff. Preserve original row evidence and terminal workflows.
- [x] Update optional template query parameters, both browser load paths/cache keys and generation; verify actual request serialization and cache isolation.
- [x] Run focused workflow rules/service/repository/controller/migration/browser tests; record results and commit this deliverable.

## Task2: Bill-book custom pages and checklist content

**Read/change:** `ProductFormRuleEngine`, `BillBookDetails`, `ProductFormBuilder`, current custom-slip tests and catalog migration fixtures; new catalog V43; `BILL_BOOK_ORDER_WORKFLOW.json`, optional comment fields and semantic checklist mapping in new workflow V28.

- [x] Write/run failing custom-page domain/real-catalog/summary/UI tests and bill-book checklist/approval tests.
- [x] Add Custom PAGES/PAGES_CUSTOM using current frozen-form and positive-integer rules; render actual saved value and remove obsolete hidden values.
- [x] Implement four follow-up items/comments and four final checks under new keys; preserve old data and map only exact semantic matches.
- [x] Run focused owner/form/bill-book/migration/browser checks and commit this deliverable.

## Task3: Belt checklist and actual intake boundary

**Read/change:** `EffectiveWorkflowTemplate`, generated workflow HTTP client, workflow API/cache and browser rendering/tests; category-scoped migration mapping in new workflow V29.

- [x] Inspect ten new-section screenshots; authenticated dev GET confirms current BELTS/TIES have no PDF field and school QC group, while CERTIFICATES retains PDF. Read-only helper logout confirmed.
- [x] Reproduce/test generated-client category query and fresh browser intake; fix only an evidenced mismatch. Test save/complete excludes orderPdfLink and shows saved table/group behavior.
- [x] Add BELTS-only five-item follow-up/new key. Test TIES/other categories and historical generic values remain separate.
- [x] Run focused owner/client/browser regressions and commit this deliverable.

## Task4: Integrated verification, evidence and dev release

- [x] Run final affected Operations/School Core full suites, frontend unit/build/browser, generation/inventory, gateway query/boundary checks and migration/runtime-role audits appropriate to changed source. Avoid duplicate full runs without new changes/failures.
- [x] Obtain one fresh whole-branch review; fix findings in one pass and recheck fixes. Publish one dev PR after local gates, require scoped CI, merge exact checked head and monitor migration/scan/health/signing evidence.
- [x] Run owned synthetic hosted notebook/bill-book/belt acceptance with cleanup and no provider send. Verify all dev services ready/100%, production serving records unchanged and exact release artifact bindings.
- [x] Update linked guide/index with commit, execution traces, observed checks and unresolved external conditions. Prepare the documentation-only evidence follow-up. After its merge, the final workspace handoff fast-forwards primary, preserves artifacts and cleans only this owned worktree; its observed completion is recorded privately in `workspace-completion.json`.

## Execution ledger

- 13 December: public export captured text6065bytes SHA256969a0e6599be7c0515988e942eda74bb9ce58104b86089ec83c792380bbc40c0; ten new screenshots inspected. User explicitly chose BINDERS only. Baseline333412ce current; isolated `feat/dec13-workflow-corrections` at `D:/Projects/ims-wt/dec13-workflow-corrections`. npm ci succeeded. No implementation edited yet. Hosted read-only templates confirm belt PDF/table/group registration; exact screenshot cause still unverified. Private progress at `.superpowers/sdd/2026-12-13-workflow-corrections/` and `artifacts/dec13-workflow-corrections/`.

- Task1: path RED observed9vs5; missing variant API compile RED; policy3green. Real PG migration RED active7not10; intermediate green-run fixture nullable JdbcClient.single() corrected; final populated test1green covers hours/weekdays/disabled clocks, original row preservation/guard, callbacks, versions and closed/customized preservation. Service RED Board Supplier accepted; first focused6green. Broader100 tests found5 obsolete expected9/BOARD_PROCUREMENT assertions; updated to required5/PRODUCTION_FOLLOW_UP. Final affected service+loader76green; preceding controller17/templateDB4/policy3/migration1green. ActualAxios cache1failure/1categorypass →2green; both UI load branches4RED → full workflow/cache86green. Generated19domains178ops/528endpoints.
- Ruling: choose retained historical path from persisted non-retired rows, including after reopen, rather than terminal status alone; otherwise reopening a closed legacy notebook would make its nine saved rows disagree with a five-stage template. Historical reopen and callback test passes. Catalog NotebookTrackerCreationQueue.withImportedProgress explicitly excludes NOTEBOOKS, so the other-product V36 import path needs no notebook change. Pre-V27 Operations cannot serve new five-row instances; record compatible rollback requirement.

- Ruling: give independent bill-book and belt checklist upgrades their own V28/V29 migrations, preserving the now-committed V27 notebook checkpoint. All execute inside the same existing owner migration job, with no additional CI/CD workflow steps. This keeps independent deliverables and historical checksums clear.

Task3: clean behavioral RED missing belt key/generic ticks/upgrade -> policy2 + migration1 + existing service57 pass. Fresh fixture-backed browser1440/390 both pass, actual generated request excludes retired PDF. Original screenshot cause remains unknown; no speculative product fix. Additional specific five-check owner regression pending collection; full suites/release follow.

Final review:3 Important,0 Critical/Minor. Populated ordinary-owner RED -> RLS mappings/old claim/old create/reopen guarded regressions pass; service reopen RED55000 -> green. One existing last-attempt fixture needed the compatible relay marker. Final owner suite rerunning. FullSchoolCore1302total1skip success; Frontend1020/build success; browser160pass; historical fixture46pass; contract33/audits pass. Database fencing preserves release step count. Private ledger records rulings and remaining release work.

Final release: PR441/d094b694, exact CI49033142014 attempt2 verified, Operations685/SchoolCore1302 allpass noskipLinux. AutomaticCD49034121146 success, four exact images signed/approved/ready; workflow29/catalog43. HostedCK1062/1063/1064 allpass; fixture188 disabled/loginrejected, sessionslogout, DISABLED/no-cost preserved. Production8unchanged/dev7traffic100. Documentation-only handoff follows; private workspace-completion records primary sync/preservation/owned cleanup. No deferred minors.
