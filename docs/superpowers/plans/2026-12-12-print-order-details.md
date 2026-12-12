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
- [x] Publish reviewed changes, require passing CI, merge exact reviewed heads into dev, monitor scoped release/migrations/health/signing and independent inventory. Production unchanged.
- [x] Prepare documentation-only release evidence and preserve private artifacts in the primary workspace. Final publication/sync/owned-worktree cleanup is recorded in the private release-record.json after this documentation commit; it cannot record its own merge SHA in source.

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

- Final reviewed head `c5818a610b534422db0fcf3ca9b5f12226d35ad4`: [CI48957973748](https://github.com/custokingkr-dev/ims-v1/actions/runs/48957973748) succeeded on its first attempt, scoped to Frontend/Operations/School Core plus shared checks. Linux full suites **618 Operations /1293 School Core**, zero failures/errors/skips; frontend **985**, browser **156**. All static/security checks passed; unrelated wrapper/Windows/Terraform jobs skipped.
- CI proof artifact `16609464889`, ZIP SHA-256 `31f7aeedf5e799fb035a14a2bfc8fbed1e5c34cbfdefb3b325c3e5f2edaf0879`; downloaded checksum and tested-tree binding validated. [PR435](https://github.com/custokingkr-dev/ims-v1/pull/435) had no review threads and merged exact reviewed head as dev `f51848968e478d47e82ac448320ac8fe89ec6e2a`, identical tree. [CD48958768807](https://github.com/custokingkr-dev/ims-v1/actions/runs/48958768807) is building only three changed services and reuses CI instead of repeating validation. Primary workspace fast-forwarded to the merge, preserving only its pre-existing VS Code edit. Release/runtime evidence pending.

- CD48958768807 stopped before rollout: frontend Docker build's full-src typecheck imported the new static TIES test fixture outside the files copied by Dockerfile. Repository CI builds had the full checkout and did not exercise that packaging boundary. Reproduced actual container TS2307 locally in docker-context-red.log, then included e2e/fixtures in the build stage only. Full corrected Docker image built successfully; local nonroot nginx container served health/index HTTP200 and no e2e fixture directory in served runtime. Container removed; evidence docker-context-green.log/docker-smoke.json. Backend images built successfully but release was skipped, so catalogV42 and new owner code have not been rolled out yet.
- Recovery-scope hazard confirmed: a subsequent frontend-only push compares from the failed merge and would omit still-undeployed backend changes. Preparing a guarded dev-only manual comparison-base recovery, preserving existing scope/proof admission and selecting the actual cumulative three services. No fake image tags, dummy backend edits, production promotion or gate weakening.

- Recovery hotfix source: minimal frontend Docker COPY includes required JSON fixtures in build only. Added optional comparison_base_sha with conditional checkout and environment-only inputs; helper validates dev-only manual proper ancestry and refuses commit/force/finalize conflicts. Detector/evidence/scope unchanged. 10 fail-first guard tests observed; final focused10 and full CI helper119 passed with portable PowerShell7 on process PATH, zero skips. Independent Docker/guard review found no Critical/Important issue. No dispatch performed yet. Existing backend image source tags were independently read in registry and are reusable because backend inputs did not change.

- [PR436](https://github.com/custokingkr-dev/ims-v1/pull/436) merged reviewed hotfix `e64337d44170a3d8edaf4074e8160162a9b748d4` as `74f49a7e5f42ed3b55fcaf8249fdbd9126fd5ec9`, identical tree, after [CI48960534151](https://github.com/custokingkr-dev/ims-v1/actions/runs/48960534151) passed. Cancelled narrow automatic CD48960977701 before image builds/rollout. Dispatched [cumulative dev CD48961044892](https://github.com/custokingkr-dev/ims-v1/actions/runs/48961044892) on ref dev with only target_environment=dev and comparison_base_sha=d730c286ca89954dfd876f37587dd41bc853957a. It selected the three affected services and safely ran ordinary cumulative validation instead of accepting the narrower hotfix proof. First attempt passed School Core/frontend/browser and all static/security jobs; Operations stopped before compilation/tests because Maven Central returned HTTP429 for three dependency descriptors. Only failed/dependent jobs were retried with `gh run rerun 48961044892 --failed`; no application source or dependency version was changed for this upstream error. Primary workspace fast-forwarded to the hotfix merge with only its pre-existing VS Code edit retained.

- Cumulative CD48961044892 attempt 2 succeeded. Operations618/SchoolCore1293 and frontend/browser checks passed; reused both backend source images, built frontend only, passed3 fresh digest scans, applied catalogV42 once (other School Core schemas unchanged; workflowV25/firefightingV14 unchanged), rolled out3 ready services at100%, gatewayUP, signed and approved all3 immutable digests. Release artifact16612017984, ZIP SHA256 e3367e546864a1c5a7f9a9c69508bfdd141260561f4d4dd47925ea2d13fd4cc7. Checksum and exact commit/environment/image/signature/approval/migration/runtime bindings passed.
- `node artifacts/print-order-details/hosted-read-check.mjs` exited0 at15:54:45IST: live choices/category template rules and one-line flute summary passed. Complete45-order listing showed1 open tie, managed/reported; its real GENERAL/TIES workflow loaded. Zero business-data writes, no WhatsApp send, logout/revocation confirmed. This does not claim a live new-order/quote/completion mutation.
- `python scripts/ci/scan_deployed_images.py --inventory-only --output-dir artifacts/print-order-details/serving-after-release` exited0 at15:55:46IST. Independent binding:7 ready dev services at100%, exactly3 changed image/revision tuples matched runtimeRef, all8 production tuples unchanged. The private verifier initially assumed every service had an HTTP200 smoke; current verify-cloudrun-release.ps1 only probes the public frontend and records null for private owners. Corrected that checker assumption from source; readiness/runtime and authenticated owner reads passed. No release gate/source was changed. Final `python artifacts/print-order-details/verify-release.py 16612017984 sha256:e3367e546864a1c5a7f9a9c69508bfdd141260561f4d4dd47925ea2d13fd4cc7` exited0.
- Final evidence notes/index refreshed against deployed74f49a7e and current tree. WhatsApp remains explicitly preparation only, with missing provider/staff-contact/date-change producer/operational transport/receipt integration documented. Primary private artifacts include requirements/screenshots/logs/ZIP/binding/read/inventories; only the pre-existing .vscode/settings.json edit is excluded from commits. Final docs-only publication, primary fast-forward and clean owned-worktree removal remain operational steps, recorded locally after completion.
- Final documentation validation: all5 changed files are Markdown under docs, **458 local links** resolved, fenced WhatsApp sample parsed as JSON, `git diff --check` passed. Actual scope classifier returned docs_only=true/conservative=false, no test/deploy files and all expensive-check flags false. These checks cover documentation; source/runtime results are separately recorded above.
