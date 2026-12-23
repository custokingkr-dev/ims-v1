# Workflow Review Controls Implementation Plan

> **For agentic workers:** Use superpowers:executing-plans and test-driven-development. Independent vendor-category and browser work may use dispatching-parallel-agents; coordinate the interfaces below before editing.

**Goal:** Implement role-separated review requests/decisions and editable vendor categories from the confirmed requirements.

**Architecture:** Keep owner authorization and transaction/version handling in Operations; extend generated contracts and existing React controls. Add a narrow category capability in Identity/gateway/workspace rather than reopening workflow setup.

**Tech Stack:** Existing Java/Spring/PostgreSQL, Node gateway, OpenAPI generator, React/TypeScript/Vitest.

**Spec:** `docs/superpowers/specs/2026-12-11-workflow-review-controls-design.md`

## Global Constraints

- SUPERADMIN final notebook QC, OPERATOR_SUPERADMIN design decisions and notebook vendor selection.
- Both platform roles create/edit categories with `vendor-category:manage`; no other setup privilege expansion.
- Stable category codes, vendor memberships, existing order references and other item workflows survive.
- Persisted review requests are not external notifications; source/local verification is not deployment evidence.

## Review Focus

- Stale grants/internal role collapsing must not bypass primary-role authority: test direct owner calls and returned capabilities.
- Stage evidence edits/reopening invalidate pending requests/sign-offs: test both and reject stale versions.
- Existing inactive/renamed category/vendor references remain readable: migrate a populated fixture and exercise selection reads.
- Superadmin deep links can manage only categories: navigation and gateway path/method tests.
- An unknown create response must not produce automatic duplicated writes: UI error state and duplicate category conflict.

## Tasks

- [x] Workflow owner: add failing service/controller tests, confirm failure, implement exclusive decisions and request metadata, rerun targeted Operations checks. Add `POST /item-orders/{orderId}/steps/{step}/request-review` with `expectedVersion`. `StepView.reviewRequest` is nullable `ReviewRequest {by,byName,at}`; `StepCapabilities.canRequestReview` is boolean. Keep current capabilities for other actions. Update the `orderWorkflowClient` contract and Java record consumers.
- [x] Vendor domain: failing creation/role/migration tests, confirm failures, implement `createVendorCategory` POST plus category edits using `vendor-category:manage`, forward-migrate 31 labels preserving stable mappings. Add a dedicated `VendorCategoriesPanel` in `frontend/src/features/orders/vendors/VendorCategoriesPanel.tsx`, creation/edit tests and vendorDirectory generated contract. Do not change workspace navigation, Identity or gateway in this task.
- [x] Workflow browser: failing approval/QC/request/vendor visibility tests, confirm failures, implement `workflowApi.requestReview(orderId,step,version)` and server-driven request/decision controls. Use new StepView metadata/capability; update activity labels and explain correct reviewer roles. Do not edit generated clients or backend files in this task.
- [x] Integration boundary: fail-first Identity grant/primary ceiling, gateway and workspace navigation tests, implement migration V15 and dedicated `vendor-categories` panel for both roles. Regenerate clients and route inventory using actual repository scripts; verify deterministic generation.
- [x] Run the focused suites, frontend build, contract/route checks and appropriate service authorization checks. Review combined diff; address material findings. Update codebase notes with source paths, actual commands/results and remaining deployment scope. Commit explicit task files, preserving unrelated changes. Publish/dev release only within existing authorization; do not promote application changes to main.

## Execution ledger

- Ruling: the user instructed us to proceed after resolving QC authority; implement the confirmed requirements without another design/permission round. Independent owner, vendor-domain and browser work used the dispatching-parallel-agents skill in a shared isolated worktree; root owned integration and final checks.
- All three implementation areas observed targeted failing tests before their changes. The CDR non-link evidence invalidation regression also failed before correction. Initial gateway, navigation and Identity grant tests reproduced missing category access.
- `npm.cmd ci --no-audit --no-fund`: frontend292 packages15s; gateway158 packages6s, both exit0. No manifest/lock dependency change.
- `.\mvnw.cmd -q -f services/identity-service/pom.xml test`: exit0;249 tests,0 failures/errors,1 optional benchmark skipped. The targeted grant/migration selector also passed9 tests.
- `.\mvnw.cmd -o -f services/operations-service/pom.xml '-Dtest=OrderWorkflowServiceIntegrationTest,StepDataRulesTest,OrderWorkflowControllerTest' test --no-transfer-progress`:88 passed,0fail/errors/skips.
- `.\mvnw.cmd -o -f services/operations-service/pom.xml '-Dtest=VendorDirectoryControllerTest,VendorDirectoryServiceIntegrationTest,VendorCategoryMigrationTest,OrderWorkflowRepositoryVendorSelectionsTest' test --no-transfer-progress`:31 passed,0fail/errors/skips; includes Unicode/collision/concurrency and populated V24 migration preservation.
- Full Operations605-test run found one old exception-class assertion: the category denial still returned403, now through ResponseStatusException instead of the former setup exception. Reused its existing `assertForbidden` helper and retained no-repository-interaction checks. Focused `-Dtest=OperatorSuperadminPolicyTest` recheck passed10/10. Do not describe the earlier full command as passing.
- `npm.cmd test -- --reporter=dot` in frontend:930 passed in120 files after correcting the old three-panel source-menu expectation. The subsequent archived-selection regression reproduced hidden saved SASHES selection, then passed after retaining held archived categories and only held options. Follow-up workflow+transport run:103 passed in6 files. These are separate overlapping runs, not additive counts.
- Category UI/rules subset:24 passed. Workspace navigation/config subset:36 passed. Gateway `npm.cmd test`:133 passed.
- `node --test scripts/tests/generate-openapi-typescript-client.test.js`:14 passed. Both generator `--check` commands passed at508 endpoints/16 domains/167operations; inventory regenerated after final source line changes.
- Service authorization audit passed; duplicate-class drift check passed all10 guarded class groups. Changed-note link check covered997 relative links; all167 generated operation names appear in the browser caller index.
- `npm.cmd run build`:passed with the existing chunk-size advisory. Fourteen selected production-bundle browser cases passed (new category create/edit, operator requests, QC authority and existing role boundaries). Final full browser run uses `PLAYWRIGHT_USE_PREBUILT=1 npx.cmd playwright test --workers=2`.
- Independent review found one Important migration/UI compatibility issue (hidden held archived selections). Its fix was re-reviewed and its regression independently passed1/1; no remaining review findings. Desktop/mobile category captures identified checkbox alignment, corrected once with existing `ck-vd-check` layout; final browser run captures confirmation.
- Private local logs are ignored under `artifacts/workflow-review-controls/`; screenshots under frontend test-results. No hosted behavior is established by these fixtures.

- Final frontend full suite:931 passed,120 files,exit0. Full browser run:132 passed,exit0. A final category-checkbox width regression then reproduced two desktop/mobile layout failures; a scoped width/flex override fixed both, rebuilt production bundle passed, and both layout+create/edit cases passed on that bundle. No further visual changes planned.

- Final full Operations re-run:605 tests,0failures/errors/skips,process exit0. Surefire emitted its fork-shutdown timeout warning after System.exit(0); this did not mark tests failed. Source implementation committed as `0f9d3d692e2a8f9156eb473da6c4245ddf87c675`.

- Published PR [#429](https://github.com/custokingkr-dev/ims-v1/pull/429), reviewed head `cfde64509fa668481cfcbac2a89a71a8d88bf439`; merged to dev as `a2879b9c5110ca797ad469c31408bbc169e8bf4b`. Merged tree equals reviewed tree. CI [48807032815](https://github.com/custokingkr-dev/ims-v1/actions/runs/48807032815) passed all selected gates, including 931 frontend/132 browser/249 Identity (one optional skip)/605 Operations. Proof artifact `16533824471`, digest `sha256:4965b13d06a4716691438eb6223a6c9d37ffe9d27ea8f701c4a976dba47b5fa0`.
- An initial docs whitespace check prevented the guide commit; the source-only PR run `48806942644` was cancelled before its service/CodeQL jobs ran. Final guide/head was pushed and tested by the successful run above. No obsolete run was retried.
- Dev CD [48808240807](https://github.com/custokingkr-dev/ims-v1/actions/runs/48808240807) started from the merge. Root VS Code checkout fast-forwarded to the merge after exact comparison/back-up of the two task-owned earlier doc edits. Only pre-existing `.vscode/settings.json` remains local there. Deployment result remains pending this record.

- Dev CD 48808240807 succeeded. Its checksum-verified release artifact 16535881615 (SHA-256 5b1f695cbbfe33f724923c66926bcae8c9f2eb46b6c79da396af529cf0d43b91) binds four updated runtime references, four signature/approval references, Identity V15 and workflow V24 to the merge cut. Independent inventory found seven dev services at 100% traffic and the same eight production digests as before. The fresh Superadmin check verified 31 labels, five archived seeds, the new capability without workflow setup, invalid create 400 and design denial 403. Auth helper logged out. Positive live business mutations were not part of this release check; local/CI service and browser checks cover them.
- All implementation, validation, independent review fixes, dev publication/release and guide updates complete. Remaining boundary: no production application promotion, as authorized. A documentation-only release-evidence PR follows; it must not redeploy services.
