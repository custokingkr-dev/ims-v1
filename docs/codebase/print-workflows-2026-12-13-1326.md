# Flex, flute boards, standees and non-notebook intake: 13 December 13:26

[Index](INDEX.md) · [Design](../superpowers/specs/2026-12-13-print-workflows-1326-design.md) · [Execution plan](../superpowers/plans/2026-12-13-print-workflows-1326.md)

**Released and verified in dev at `f1494542b482f022ef1a397aae82fed4b581d7cf` ([PR #443](https://github.com/custokingkr-dev/ims-v1/pull/443)).** Reviewed baseline `f27e531c5f7c2bc2557ccfb2eb2c49b92d43fb45`; final tested/merged tree `cda9aab734627ef226ffae7c88826a87c2ea58b6`. The linked [proposal](https://docs.google.com/document/d/1x_x71765zkNGhFNrlfXSmb6uNSOVRilBy_tYwW9ALg0/edit?usp=sharing) section13-12-26 13:26 adds ten requests. Text SHA-256 `b530a690af4b9e4be16e5dd6a880daec5944070120c2ea5fd52124d7808bdaf8`; ten added screenshots inspected, earlier41 image pixel hashes unchanged. Primary settings remain excluded.

| Requirement | Source entry and current finding |
| --- | --- |
| Flex CDR dimensions/fonts/CorelDraw, added ribits QC, follow-up ribits | [FLEX template](../../services/operations-service/src/main/resources/workflow-templates/FLEX_ORDER_WORKFLOW.json): new checklist keys preserve the old evidence and require the changed meanings to be checked. |
| All non-notebook intake tables/PDF removal; flute-board save error/planning | [EffectiveWorkflowTemplate.resolve](../../services/operations-service/src/main/java/com/custoking/ims/operationsservice/application/orderworkflow/template/EffectiveWorkflowTemplate.java): all managed non-notebook variants now remove the PDF and render saved tables. [ProductOrderDetails.from](../../services/school-core-service/src/main/java/com/custoking/ims/schoolcoreservice/catalog/domain/ProductOrderDetails.java) projects nine bounded category schemas; bill-books retain their separate projection. |
| Flute-board cutting and standee pasting follow-up | Same effective-template resolver: substitutes cutting/pasting only at follow-up index2 under separate keys. Belts already has its distinct five-check policy and must remain unchanged. |
| Flute-board invalid PDF field / current browser refresh | [OrderWorkflowPage.refresh/reload](../../frontend/src/features/orders/workflow/OrderWorkflowPage.tsx) forces a current view/template read for Refresh, version conflict and identified unknown-field errors. [workflowApi.template](../../frontend/src/features/orders/workflow/api.ts) normally caches by saved category/customization/path; the explicit refresh option bypasses a warmed entry and protects newer entries from older rejected requests. [OrderDetailEntry](../../frontend/src/features/orders/workflow/OrderDetailEntry.tsx) serves All orders too. Exact screenshot-session cause is not yet verified. |

Implementation, full local/Linux CI checks, independent review, automatic dev rollout and hosted synthetic acceptance are complete. [Exact release evidence](deployment-evidence.md#printed-workflow-checks-saved-tables-and-stale-template-recovery-in-dev) binds the commit, images, workflow V30, readiness, cleanup and production comparison. Private progress: `.superpowers/sdd/2026-12-13-print-workflows-1326/`; logs: `artifacts/dec13-print-workflows-1326/`.

## Owner template flow and existing-data upgrade

The dev source implements the ten-category intake policy: FLIER/GENERAL remove `orderPdfLink` and its gate plus the obsolete planning folder, while `ITEM_QUANTITIES` precedes introduction. FLEX/BILLBOOKS already followed that policy; NOTEBOOKS still requires its PDF. `EffectiveWorkflowTemplate.resolve` retains category-specific detail titles, the existing belt/tie QC groups and belt five-check policy. Its shared follow-up helper substitutes the new flute-board cutting and standee pasting key/block/gate together. Current stage numbers, roles and timers are unchanged.

FLEX JSON declares `flexCdrChecks` (three new checks), `flexQcChecks` (old three plus ribits) and `flexFollowUpChecks` (third item replaced). The CDR link gate and Head Approval binding remain; `OrderWorkflowService.approveDesign` binds the saved link, rather than stage3's version. No CorelDraw file-upload extension was introduced.

Workflow V30 uses explicit local RLS bypass and bounded locks. It initializes separate keys in open instances, bumps changed stage versions, and retains original arrays, link and note values. CDR maps no old tick; QC maps numeric0/1/2; follow-up maps only numeric0/1/3. Changed requirements start unchecked. Completed stages keep their status; completed/cancelled instances and unrelated categories retain their exact stored rows. A category/definition-scoped trigger blocks legacy-key rewrites and completion without the new checklist during mixed revisions. Paths/statuses are unchanged, so no new status events or relay protocol are introduced.

Observed Task1 checks: baseline Operations31 and catalog-domain8 passed separately. New policy RED had two assertion failures/two missing-key errors; populated ordinary-owner migration RED lacked its new key. Policy4 plus populated migration1 then passed. Broader owner selection found13 outdated prior-PDF/checklist expectations and manual non-notebook PDF saves. Corrected those expectations for the new requirement. One intermediate test edit referred to an out-of-scope variable and was corrected. Final broad selection **117 passed**. The additional malformed/duplicate/string-index populated migration fixture also passed (one test). Subsequent full/release results are recorded below.

## Saved specifications: catalog owner to both intake and planning

`CatalogOrderFormService.trackerSummary` calls `ProductOrderDetails.from`; the projection reads persisted line quantities, frozen `optionSelections` labels/specifications and typed whitelisted attributes. Nine categories are supported: FLIERS, FLEX, BELTS, TIES, FLUTE_BOARDS, CERTIFICATES, REPORT_CARDS, BROCHURES, STANDEES. Added schemas are certificate category/size/card GSM, report-card size/inner pages/folding, the ten brochure text fields, and standee type/height/width/flex type. Free-text brochure units remain literal; decimal feet remain typed; absent values are null. Arbitrary attributes, prices and unrelated categories never pass through. Existing design-file links remain visible; no new upload restriction was added.

`QuantityBlocks.ItemQuantitiesBlock` first uses the dedicated bill-book projection, then `ProductDetails` for those nine categories, and otherwise the generic quantity fallback. `ProductDetails` renders separately labelled line tables in both stage1 and stage5. `ProductOrderDetailsTest` exercises frozen labels, nulls, decimals, whitelisting and two flute-board lines. The real `ProductOrderWorkflowIntegrationTest.fluteBoardSummaryKeepsSeparateTypedDimensionsAndActualQuantities` saves and places 200 boards at 1x1.5ft and 50 at 4x3ft, then asserts the actual summary has total250 and those separate quantities/dimensions. This confirms the existing flute projection; it does not establish the cause of the earlier screenshot.

## Refresh, failure recovery and All orders

`SaAllOrdersPanel` searches `catalogClient.getOrderPage`; View on a formVersion2/trackerManaged row opens `OrderDetailEntry`, which reads the saved workflow and mounts `OrderWorkflowPage`. The worklist reaches the same page. `workflowApi.template` uses the saved definition/category/customization/history tuple. A forced read replaces the cached promise. A rejected older promise removes the entry only if it still owns that entry.

`OrderWorkflowPage.reloadCurrent(true)` reads the view then forces its matching template, publishing both only if the request still belongs to the same order scope. Order changes reset old stage/draft/notice state and reject late responses, including A-to-B-to-A transitions. Explicit Refresh preserves supported same-order drafts. The public context reload remains `Promise<void>`.

A version409 or HTTP400 `INVALID_STEP_DATA` with the owner's `x is not a field of ...` message stops the failed action, refreshes view/template and asks the user to review and retry. `StagePanel.flush` includes only supported nonlegacy fields; a failed save cannot proceed to completion. There is no automatic mutation replay. Unrelated validation400 does not trigger a template refresh. Failed recovery reads explicitly say the latest workflow could not be loaded. The original screenshot's precise browser/revision state remains unknown; tests reproduce a stale PDF template against a current owner response rather than claiming that history.

Observed focused verification: catalog domain/integration **37 passed**; frontend workflow/cache/quantity/All orders selection **131 passed**, followed by `npx tsc --noEmit` exit0. The actual Axios cache adapter tests observed the old-request eviction race fail before its guard and pass afterward. `QuantityBlocks.test.tsx` covers all nine projected categories. Production-bundle and hosted results are recorded below and in the release evidence.

## Entry-point reconciliation

| Registered category | Intake table / PDF | Additional policy / primary source |
| --- | --- | --- |
| FLIERS | ProductDetails / removed | `FLIER_ORDER_WORKFLOW.json` |
| FLEX | ProductDetails / removed | `FLEX_ORDER_WORKFLOW.json`: CDR3, QC4, follow-up ribits |
| BILLBOOKS | BillBookDetails / removed | `BILL_BOOK_ORDER_WORKFLOW.json`, unchanged dedicated table |
| CERTIFICATES, REPORT_CARDS, BROCHURES | ProductDetails / removed | GENERAL base plus whitelisted catalog schema |
| FLUTE_BOARDS | ProductDetails / removed | `EffectiveWorkflowTemplate.resolve`: cutting; saved multiline specifications |
| STANDEES | ProductDetails / removed | Same resolver: pasting |
| BELTS, TIES | ProductDetails / removed | Same resolver retains belt five checks and both school QC groups |
| NOTEBOOKS | Existing notebook quantities / retained | `NOTEBOOK_ORDER_TRACKER.json`, prior notebook path/approvals unchanged |

TROPHIES has no registered workflow; its ordinary form detail is unchanged. Unknown future GENERAL categories use the generic quantity table; their deployment status must be checked separately. No discovered managed non-notebook category retains a PDF gate. Tests in `PrintedWorkflowPolicyTest` and `OrderWorkflowServiceIntegrationTest` reconcile the registry/served templates and notebook exception.

Observed Task2 browser: `PLAYWRIGHT_USE_PREBUILT=1 npx playwright test e2e/print-order-workflows.spec.ts --workers=2` **30 passed**, desktop1440/mobile390, production bundle with fixture-backed APIs. Includes actual All orders search/View, two flute lines in intake/planning, no-PDF saves/completion, forced stale-template recovery without replay, flex/ribits/cutting/pasting and saved tables for the four added categories. Full frontend `npm test`: **1031 passed**; `npm run build`: exit0. Contract/routing tests **33 passed**, generated clients/current inventory19/178 and528/91/12, eleven architecture audits passed. These are local checks, not hosted acceptance.

## Final local verification and independent review

- `mvnw.cmd -o -f services/operations-service/pom.xml test --no-transfer-progress`: **690 passed**, no skips. Initial full run found one remaining obsolete cross-template PDF assertion; corrected the assertion to notebook-only, observed its eight-test class pass, then reran the whole suite successfully.
- Equivalent full school-core command: **1309 run, 1308 passed, one skipped**, no failures/errors. `CatalogOrderAssetStorageTest.rejectsSymbolicParentsAndEncodedTraversal` skips when the Windows symbolic-link environment is unavailable; the Linux CI result must be checked separately.
- Full `PLAYWRIGHT_USE_PREBUILT=1 npx playwright test --workers=2`: **170 passed**, including production bundle and actual-source cross-tab security projects.
- Gateway `npm ci --include=dev` / `npm test`: **146 passed**. Frontend audit: **zero vulnerabilities**. Gitleaks reviewed commit range: no leaks. Generated contract/inventory checks and all eleven architecture audits passed.
- One fresh-context whole-branch read-only review at `aefd7926` against `f27e531c`: approve, no Critical/Important/Minor findings. The reviewer explicitly left original-session causation and not-yet-observed hosted evidence unresolved; the latter is verified during release below.

## Verified hosted result and future refresh

Linux CI passed Operations 690/School Core 1309 with no skips, frontend 1031 and full browser 170. Automatic CD deployed only the three changed services, applied workflow V30 once, verified scans/signatures/approvals/readiness and retained 100% traffic on seven dev services. Eight production serving tuples were unchanged. The linked release evidence records exact run/artifact IDs and hashes.

Hosted All orders fixtures CK-1068/CK-1069/CK-1070/CK-1071 verified flex, multiline flute boards, standees and certificates. Flute intake saved/completed without PDF; line 200 at 1x1.5ft and line 50 at 4x3ft appeared separately in desktop intake/mobile planning. All ten live non-notebook templates and the notebook PDF exception were read. Temporary user 189 was disabled/login-rejected; all sessions logged out. Synthetic managed orders remain marked for audit. Messaging stayed DISABLED; zero provider-attempt/reserved-cost delta.

For a refresh, diff application cut `f1494542b482f022ef1a397aae82fed4b581d7cf` to the current HEAD and inspect the working tree. Follow changes in templates/resolver into migration/StepDataRules, saved form schemas into `ProductOrderDetails`/QuantityBlocks, and API/cache changes into the shared page/All orders caller. Re-export GENERAL fixtures from the actual JVM resolver when policy changes. Use the targeted test classes above, broadening only for changed dependencies. Primary settings are an unrelated uncommitted change. No managed feature path remains untraced. Original-session causation is unavailable; a retained original browser/revision/error trace would establish it. Actual Meta delivery/receipt remains gated on external setup, covered in the WhatsApp note.
