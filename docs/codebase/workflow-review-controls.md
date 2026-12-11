# Workflow reviews and editable vendor categories

[Feature index](INDEX.md) · [Proposal comparison](workflow-proposals-2026-12-11.md) · [Operations](operations.md) · [Separate accounts](separate-platform-accounts.md)

The 11 December release used Superadmin-only final notebook QC. The user-confirmed [12 December change](bill-book-workflows.md) supersedes that policy: **Operator Superadmin alone records final notebook QC sign-off**; both platform roles create/edit vendor categories. Separate credentials and Superadmin-only Operator Superadmin creation remain. [Design](../superpowers/specs/2026-12-11-workflow-review-controls-design.md) · [Execution/check ledger](../superpowers/plans/2026-12-11-workflow-review-controls.md).

Reviewed baseline `80e589608c9bf8bfce361d022bcb504c7efe8365`, implementation source `0f9d3d692e2a8f9156eb473da6c4245ddf87c675` on `feat/workflow-review-controls`. Original `.vscode/settings.json` excluded. Dev release `a2879b9c5110ca797ad469c31408bbc169e8bf4b` is verified in the [release record](deployment-evidence.md#workflow-review-controls-and-categories-in-dev).

## Authority

All workflow writes retain current action permission, exact order scope, stage/version and business rules.

| Action | Operator | Operator Superadmin | Superadmin |
| --- | --- | --- | --- |
| Request active Head Approval or notebook QC review | Active assigned worker | Current worker/platform access | Current worker/platform access |
| Approve design / request design changes | No | Yes | No |
| Select notebook vendors | No | Yes | No |
| Final notebook `PRE_PRINT_QUALITY_GATE` sign-off (12 December) | No | Yes | No |
| Create/rename/reorder/activate/archive categories | No, even with stale grant | `vendor-category:manage` | `vendor-category:manage` |
| Maintain vendors / workflow setup | No | Existing `workflow:setup` | No |

Other item selection and other sign-off policies remain. The shared internal workflow role still represents both platform logins, so [OrderWorkflowService](../../services/operations-service/src/main/java/com/custoking/ims/operationsservice/application/OrderWorkflowService.java) additionally checks the authenticated primary role in `openHeadApproval`, `maySignOff`, `setVendorSelections` and `assemble`. Mutation/capability checks agree. The [gateway ceiling](../../services/api-gateway/platform-role-policy.js) also refuses Superadmin design decisions.

## Review execution

1. [ReviewRequestControls](../../frontend/src/features/orders/workflow/blocks/ReviewRequestControls.tsx) is mounted in Head Approval and notebook QC. Server `canRequestReview` gates it. Stage `flush()` saves dirty evidence before sending its saved version through [workflowApi.requestReview](../../frontend/src/features/orders/workflow/api.ts).
2. Generated `requestOrderWorkflowReview` posts `{expectedVersion}` to **/api/v1/workflows/item-orders/{orderId}/steps/{step}/request-review**. [OrderWorkflowController.requestReview](../../services/operations-service/src/main/java/com/custoking/ims/operationsservice/api/OrderWorkflowController.java) validates token/identifiers/version. The owner uses its scoped, locked mutation flow, requires active worker/reviewable stage/current version and refuses already reviewed/requested evidence.
3. The owner stores protected `reviewRequest` and records `REVIEW_REQUESTED` in existing activity history. [OrderWorkflowView](../../services/operations-service/src/main/java/com/custoking/ims/operationsservice/application/orderworkflow/OrderWorkflowView.java) exposes `StepView.reviewRequest={by,byName,at}`; staff-name lookup includes the requester. The browser shows requester/time and the pending reviewer.
4. Operator Superadmin decisions retain required comments, CDR binding, stale rejection and send-back. Operator Superadmin QC sign-off records actor/time and automatically ticks the protected quality-release item. Administrators can decide without a preceding request for existing-order compatibility. Requests do not complete stages or bypass gates.
5. [StepDataRules](../../services/operations-service/src/main/java/com/custoking/ims/operationsservice/application/orderworkflow/rules/StepDataRules.java), `merge`, `requestReview`, `clearReviewRequest`, `applySignOff` and `clearSignOff`, prevent ordinary data writes forging metadata. Evidence edits, decisions and reopening clear pending requests; CDR-stage edits also clear/bump Head Approval's request. Unchanged saves preserve it.

Unauthorized writes return 403; unsupported/already-requested/already-reviewed or stale requests conflict. Existing browser mutations refresh after conflicts and do not automatically replay uncertain writes. This is an in-app handoff; **no external notification delivery is introduced**.

## Vendor execution

[VendorBlocks](../../frontend/src/features/orders/workflow/blocks/VendorBlocks.tsx) follows owner selection capabilities. Notebook operators see selected planning contacts with existing phone/group links. Downstream selected-contact behavior remains. Non-notebook held archived-category choices remain visible/removable without offering new archived choices.

[Identity V15](../../services/identity-service/src/main/resources/db/migration/V15__vendor_category_management.sql) grants the narrow category capability to both platform roles. [PrimaryRolePolicy.allows](../../services/identity-service/src/main/java/com/custoking/ims/identityservice/security/PrimaryRolePolicy.java) rejects it for other primary roles, including stale grants. It does not grant Superadmin workflow setup.

**/dashboard?panel=vendor-categories** is permission-filtered in [navigation](../../frontend/src/pages/workspace/useWorkspaceNavigation.ts) and lazy-mounted in [WorkspacePanels](../../frontend/src/pages/workspace/WorkspacePanels.tsx). [VendorCategoriesPanel](../../frontend/src/features/orders/vendors/VendorCategoriesPanel.tsx) also checks role/capability and unmounts form state on principal/access loss. Operational setup shares this editor.

[setupApi](../../frontend/src/features/orders/vendors/api.ts) sends `{name,active,sortOrder}` to generated `createVendorCategory` or edits by stable code; validates returned shape; preserves invalid/unconfirmed forms without automatic repeat creation. [VendorDirectoryController](../../services/operations-service/src/main/java/com/custoking/ims/operationsservice/api/VendorDirectoryController.java), `createCategory/updateCategory`, checks the token and delegates to [VendorDirectoryService](../../services/operations-service/src/main/java/com/custoking/ims/operationsservice/application/VendorDirectoryService.java), `requireCategoryManager`. The owner requires authenticated platform primary role plus capability.

Creation accepts name length 1–100 and position 1–9999. [VendorRepository](../../services/operations-service/src/main/java/com/custoking/ims/operationsservice/persistence/VendorRepository.java), `lockDirectory/categoryNameExists/insertCategory`, serializes mutations. Case-insensitive duplicate names return 409. Unicode names and distinct labels sharing a normalized slug get valid suffixed codes. Renames preserve codes; actor/time are recorded. POST returns 201; edits use existing PUT.

[Workflow V24](../../services/operations-service/src/main/resources/db/migration/workflow/V24__editable_vendor_categories.sql) migrates 31 labels/order while retaining matching codes, vendor memberships, saved selections, custom categories and matched active state. Only five unmatched original seeds are archived at positions 32–36. Distinct supplied duplex-board/printing labels stay separate; category creation/editing remains available after migration.

## Targeted checks

Start with [workflow owner tests](../../services/operations-service/src/test/java/com/custoking/ims/operationsservice/application/OrderWorkflowServiceIntegrationTest.java), [vendor owner tests](../../services/operations-service/src/test/java/com/custoking/ims/operationsservice/application/VendorDirectoryServiceIntegrationTest.java), [populated migration test](../../services/operations-service/src/test/java/com/custoking/ims/operationsservice/persistence/VendorCategoryMigrationTest.java), [workflow UI tests](../../frontend/src/features/orders/workflow/workflow.test.tsx), [category UI tests](../../frontend/src/features/orders/vendors/VendorCategoriesPanel.test.tsx), [browser journey](../../frontend/e2e/workflow-review-controls.spec.ts), gateway policy tests and generated contract checks. Exact observed results are in the execution ledger. Hosted adoption needs release/revision evidence.


## Observed dev adoption

[CI 48807032815](https://github.com/custokingkr-dev/ims-v1/actions/runs/48807032815) passed 931 frontend tests, 132 browser cases, 249 Identity tests (one optional skip), 605 Operations tests and 133 gateway tests plus security/static gates. [CD 48808240807](https://github.com/custokingkr-dev/ims-v1/actions/runs/48808240807) reused that proof, built/deployed the four affected services, applied V15/V24, passed digest-bound scans/runtime/health verification, and signed/approved those four images.

At 20:40 IST on 2026-12-11 independent inventory found all seven dev services ready at 100% traffic; the four runtime digests matched the release manifest. All eight production serving digests matched the preceding inventory. A fresh Superadmin session verified the 31 labels/order, five archived seeds, new category permission without workflow setup, invalid category create 400 and design-decision denial 403; its helper logged out. This check made no business-data changes. Positive category CRUD and role-separated review/selection/QC transitions were exercised by the database-backed service and browser tests, not by live business mutations in this release check. Exact artifact identifiers/digests are in the release record.
