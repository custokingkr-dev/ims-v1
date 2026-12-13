# Browser API callers

At application commit `f7d45ee5`, there are **20 generated clients/196 canonical operations**. The [category timing trace](workflow-timings-design.md#independent-category-and-notebook-variant-timing-profiles) indexes the five new scoped `orderWorkflowClient` operations; notebook `customised=false` is explicit on the wire. The [Telegram portal trace](telegram-operations.md#portal-and-targeted-browser-contracts-task4) covers its 12 operations. Verify current generated source before relying on this snapshot.

The [bill-book summary extension](bill-book-workflows.md#shared-reads-saved-form-to-browser) adds required nullable `OrderWorkflowSummary.billBookDetails` and bound line types to the existing `getOrderWorkflowSummary`; operation and endpoint counts remain unchanged.

The 19 generated TypeScript clients expose **178 operations** after the [direct Meta date-alert extension](whatsapp-date-alerts.md) (original 165-operation survey at `f687339f`). Three new domains are mounted by `features/whatsapp/api.ts`: staff contacts (own/manager GET/PUT and aggregate OSA audience count, 5 operations), order consent/history/retry (4), and operational delivery settings (2). Their consumers and authority boundaries are indexed in the linked trace. The tables below preserve the preceding 167-operation client inventory. Each table shows the generated method, the HTTP path relative to `/api/v1`, and the source file that references the method. Adapter links lead to a function or object consumed by panels. Where a screen calls Axios directly, uses a different route or has no mounted caller, the table says so. A route can still have service, operator or test consumers. See [ERP journeys](frontend-erp.md), [supply journeys](frontend-orders.md) and [runtime/role gates](frontend.md).

The OpenAPI files are a selected set of browser-facing contracts. The [generator](../../scripts/generate-openapi-typescript-client.js) declares the output per domain. Run `node scripts/generate-openapi-typescript-client.js --check` at repository root to compare the generated files with source contracts. Compare [gateway registration](gateway.md) and the owning service before adding a new browser call.

## Handwritten adapters and calls

| Area | Where to trace it |
| --- | --- |
| Auth and downloads | All generated instances share the Axios transport. Export uses credentialed fetch with a single refresh retry and streaming support. Student photos use a session-versioned blob cache. Authenticated file downloads revoke temporary object URLs. [Transport](../../frontend/src/services/api.ts) · [Export](../../frontend/src/features/students/studentExport.ts) · [Portrait display](../../frontend/src/features/students/StudentPhotoAvatar.tsx) |
| School, people and zones | Page handlers call `/schools`, `/sa/schools`, `/zones`, `/users/provisioning`, `/users` and `/rbac` directly alongside generated tenant/identity clients. Structure, staff, guardian/consent and classes/sections use handwritten paths in the respective mounted panels. [Management](../../frontend/src/pages/SchoolManagementPage.tsx) · [ERP handlers](frontend-erp.md) |
| Fee configuration | Structure, health, discounts, bands, heads, installments, publish/revision and assignments use Axios. Collection and overdue adapters unwrap generated report pages. `confirmFeePayment` and helpers scope and reconcile local pending payment recovery. Overdue adapter's consumer is the older fee panel. [Fee adapter](../../frontend/src/services/feeApi.ts) · [Mounted module](../../frontend/src/pages/workspace/panels/FeeModulePanel.tsx) |
| Timetable | `timetableApi` directly exposes bell schedules and periods, class mappings/subjects, entries, rooms, availability, health/overview and publication. The active Studio and Bell Schedules consume them. `deleteSubject` and `putEntriesBulk` have consumers in earlier non-mounted timetable components. [Timetable adapter](../../frontend/src/services/timetableApi.ts) · [Studio](../../frontend/src/pages/workspace/panels/TimetableStudioPanel.tsx) |
| Attendance and reporting | The register, daily summary/finalization, exceptions/notify, report views/exports, dashboard feed/brief and action decisions have direct calls. The dashboard command-center adapter combines generated reporting and student clients with private class-photography and vendor-paid routes. [Attendance](frontend-erp.md) · [Home](../../frontend/src/pages/workspace/panels/HomePanel.tsx) · [Dashboard adapter](../../frontend/src/api/dashboardCommandCenterApi.ts) |
| Catalog, planning and procurement | Category, form detail, CRUD and placement, quote/design approval, reorders, plan-item creation and many urgent fulfilment/approval calls use Axios directly. `workflowApi`, `setupApi` and `callsApi` construct several generated clients and decode compound responses for the worklist and tracker. [Catalog form readers](../../frontend/src/features/catalog/api.ts) · [Stage adapter](../../frontend/src/features/orders/workflow/api.ts) · [Set-up adapter](../../frontend/src/features/orders/vendors/api.ts) · [Call adapter](../../frontend/src/features/orders/calls/api.ts) · [Screen map](frontend-orders.md) |
| Invoice management | Generated billing is the statistics query. Creation, list, edit and order lookup are handwritten requests in the two portal panels. [All orders](../../frontend/src/pages/workspace/panels/SaAllOrdersPanel.tsx) · [Invoices](../../frontend/src/pages/workspace/panels/SaInvoicesPanel.tsx) |

The generic workflow, legacy fee, earlier timetable and bulk profile/photo campaign controls merit special attention when using tests or older product docs. `ProofOfLifeModals` also has no import path from the current app entry. The dashboard links into operational panels or its six real drilldowns. [Workspace mounts](../../frontend/src/pages/workspace/WorkspacePanels.tsx) · [Order mounts](../../frontend/src/pages/workspace/SupplyOrdersPanels.tsx) · [Dashboard](../../frontend/src/pages/workspace/panels/HomePanel.tsx)

## Authentication

[Generated client](../../frontend/src/generated/identityAuthApi.ts) · [OpenAPI contract](../../contracts/openapi/identity-auth.v1.openapi.json) · [Service guide](identity.md)

| Operation | HTTP | Browser consumer |
| --- | --- | --- |
| `login` | `POST /auth/login` | [AuthContext](../../frontend/src/contexts/AuthContext.tsx) |
| `refresh` | `POST /auth/refresh` | [Shared transport](../../frontend/src/services/api.ts) |
| `logout` | `POST /auth/logout` | [AuthContext](../../frontend/src/contexts/AuthContext.tsx) |
| `passwordResetCapabilities` | `GET /auth/password-reset/capabilities` | [ResetPasswordPage](../../frontend/src/pages/ResetPasswordPage.tsx) |
| `requestPasswordReset` | `POST /auth/password-reset/request` | [ResetPasswordPage](../../frontend/src/pages/ResetPasswordPage.tsx) |
| `confirmPasswordReset` | `POST /auth/password-reset/confirm` | [ResetPasswordPage](../../frontend/src/pages/ResetPasswordPage.tsx) |

## Tenant schools

[Generated client](../../frontend/src/generated/tenantSchoolClient.ts) · [OpenAPI contract](../../contracts/openapi/tenantSchoolClient.v1.openapi.json) · [Service guide](school-core.md)

| Operation | HTTP | Browser consumer |
| --- | --- | --- |
| `listSuperadminSchools` | `GET /sa/schools` | [Workflow adapter](../../frontend/src/features/orders/workflow/api.ts) · [Set-up adapter](../../frontend/src/features/orders/vendors/api.ts) |
| `createSchool` | `POST /schools` | [SchoolManagementPage](../../frontend/src/pages/SchoolManagementPage.tsx) · [SaSchoolsPanel](../../frontend/src/pages/workspace/panels/SaSchoolsPanel.tsx) |
| `updateSchool` | `PATCH /schools/{id}` | [SchoolManagementPage](../../frontend/src/pages/SchoolManagementPage.tsx) · [SaSchoolsPanel](../../frontend/src/pages/workspace/panels/SaSchoolsPanel.tsx) |

## Operator administration

[Generated client](../../frontend/src/generated/operatorAdminClient.ts) · [OpenAPI contract](../../contracts/openapi/operatorAdminClient.v1.openapi.json) · [Service guide](identity.md)

| Operation | HTTP | Browser consumer |
| --- | --- | --- |
| `listOperators` | `GET /rbac/operators` | [Workflow adapter](../../frontend/src/features/orders/workflow/api.ts) · [Set-up adapter](../../frontend/src/features/orders/vendors/api.ts) |
| `assignOperatorScope` | `POST /rbac/users/{userId}/operator-scopes` | [Set-up adapter](../../frontend/src/features/orders/vendors/api.ts) |
| `revokeRoleAssignment` | `DELETE /rbac/users/{userId}/roles/{assignmentId}` | [Set-up adapter](../../frontend/src/features/orders/vendors/api.ts) |
| `listUsers` | `GET /users` | [Set-up adapter](../../frontend/src/features/orders/vendors/api.ts) |
| `provisionSchoolUser` | `POST /users/provisioning/schools/{schoolId}/users/{role}` | [Set-up adapter](../../frontend/src/features/orders/vendors/api.ts) |

## Student records and lifecycle

[Generated client](../../frontend/src/generated/studentClient.ts) · [OpenAPI contract](../../contracts/openapi/studentClient.v1.openapi.json) · [Service guide](school-core.md)

| Operation | HTTP | Browser consumer |
| --- | --- | --- |
| `createStudent` | `POST /students` | [AddStudentPanel](../../frontend/src/pages/workspace/panels/AddStudentPanel.tsx) |
| `getStudentDirectory` | `GET /students` | [StudentsPanel](../../frontend/src/pages/workspace/panels/StudentsPanel.tsx) |
| `uploadStudentPhoto` | `POST /students/{id}/photo` | [StudentsPanel](../../frontend/src/pages/workspace/panels/StudentsPanel.tsx) · [AddStudentPanel](../../frontend/src/pages/workspace/panels/AddStudentPanel.tsx) · [BulkImportPanel](../../frontend/src/pages/workspace/panels/BulkImportPanel.tsx) |
| `getStudentPhoto` | `GET /students/{id}/photo/content` | [StudentPhotoAvatar](../../frontend/src/features/students/StudentPhotoAvatar.tsx) loads the returned protected photo URL through Axios. |
| `getRoster` | `GET /students/roster` | The [fees module](../../frontend/src/pages/workspace/panels/FeeModulePanel.tsx) and [attendance reports](../../frontend/src/pages/workspace/panels/AttendanceReportsPanel.tsx) call `/students/roster` directly. |
| `updateStudent` | `PUT /students/{id}` | [StudentsPanel](../../frontend/src/pages/workspace/panels/StudentsPanel.tsx) |
| `deleteStudent` | `DELETE /students/{id}` | [StudentsPanel](../../frontend/src/pages/workspace/panels/StudentsPanel.tsx) |
| `getStudent` | `GET /students/{id}` | Student detail opens through `getStudentWorkspace`. |
| `previewImport` | `POST /students/imports/preview` | Bulk intake uses multipart `previewImportFile`. |
| `previewImportFile` | `POST /students/import/upload-preview` | [BulkImportPanel](../../frontend/src/pages/workspace/panels/BulkImportPanel.tsx) |
| `confirmImport` | `POST /students/imports/confirm` | [BulkImportPanel](../../frontend/src/pages/workspace/panels/BulkImportPanel.tsx) |
| `getImportStatus` | `GET /students/imports/status/{jobId}` | [BulkImportPanel](../../frontend/src/pages/workspace/panels/BulkImportPanel.tsx) |
| `createPromotionBatch` | `POST /students/promotion-batches` | [StudentsPanel](../../frontend/src/pages/workspace/panels/StudentsPanel.tsx) |
| `getPromotionBatch` | `GET /students/promotion-batches/{batchId}` | The promotion wizard renders batch state returned by create/update/apply. |
| `updatePromotionItem` | `PATCH /students/promotion-batches/{batchId}/items/{itemId}` | [StudentsPanel](../../frontend/src/pages/workspace/panels/StudentsPanel.tsx) |
| `applyPromotionBatch` | `POST /students/promotion-batches/{batchId}/apply` | [StudentsPanel](../../frontend/src/pages/workspace/panels/StudentsPanel.tsx) |
| `getIdCardReviewStatus` | `GET /students/reviews/id-card/status` | [dashboardCommandCenterApi](../../frontend/src/api/dashboardCommandCenterApi.ts) |
| `initiateIdCardReview` | `POST /students/reviews/id-card/initiate` | [dashboardCommandCenterApi](../../frontend/src/api/dashboardCommandCenterApi.ts) |
| `getFullNameReviewStatus` | `GET /students/reviews/full-name/status` | [dashboardCommandCenterApi](../../frontend/src/api/dashboardCommandCenterApi.ts) |
| `initiateFullNameReview` | `POST /students/reviews/full-name/initiate` | [dashboardCommandCenterApi](../../frontend/src/api/dashboardCommandCenterApi.ts) |
| `getProfileReviewStatus` | `GET /students/reviews/profile/status` | Adapter has a caller in the unmounted [StudentVerificationDrawer](../../frontend/src/pages/workspace/panels/StudentVerificationDrawer.tsx). Per-student checks use separate methods below. |
| `initiateProfileReview` | `POST /students/reviews/profile/initiate` | Adapter has a caller in the unmounted [StudentVerificationDrawer](../../frontend/src/pages/workspace/panels/StudentVerificationDrawer.tsx). Per-student checks use separate methods below. |
| `getPhotoReviewStatus` | `GET /students/reviews/photo/status` | Adapter has a caller in the unmounted [StudentVerificationDrawer](../../frontend/src/pages/workspace/panels/StudentVerificationDrawer.tsx). Per-student checks use separate methods below. |
| `initiatePhotoReview` | `POST /students/reviews/photo/initiate` | Adapter has a caller in the unmounted [StudentVerificationDrawer](../../frontend/src/pages/workspace/panels/StudentVerificationDrawer.tsx). Per-student checks use separate methods below. |
| `getStudentVerification` | `GET /students/{id}/verification` | [dashboardCommandCenterApi](../../frontend/src/api/dashboardCommandCenterApi.ts) |
| `verifyStudentProfile` | `POST /students/{id}/verification/profile/verify` | [dashboardCommandCenterApi](../../frontend/src/api/dashboardCommandCenterApi.ts) |
| `verifyStudentPhoto` | `POST /students/{id}/verification/photo/verify` | [dashboardCommandCenterApi](../../frontend/src/api/dashboardCommandCenterApi.ts) |
| `updateReviewItem` | `POST /students/reviews/items/{itemId}` | [dashboardCommandCenterApi](../../frontend/src/api/dashboardCommandCenterApi.ts) |
| `verifyFullName` | `POST /students/reviews/items/{itemId}/full-name-verification` | [dashboardCommandCenterApi](../../frontend/src/api/dashboardCommandCenterApi.ts) |
| `getCampaignItems` | `GET /students/review-campaigns/{campaignId}/items` | [dashboardCommandCenterApi](../../frontend/src/api/dashboardCommandCenterApi.ts) |
| `completeReviewCampaign` | `POST /students/review-campaigns/{campaignId}/complete` | [dashboardCommandCenterApi](../../frontend/src/api/dashboardCommandCenterApi.ts) |
| `attachStudentPhotoFromUrl` | `POST /students/{id}/photo-from-url` | [BulkImportPanel](../../frontend/src/pages/workspace/panels/BulkImportPanel.tsx) |
| `getSchoolStudentDirectory` | `GET /students/workspace` | The mounted directory uses `getStudentDirectory`. |
| `getStudentWorkspace` | `GET /students/{id}/workspace` | [StudentsPanel](../../frontend/src/pages/workspace/panels/StudentsPanel.tsx) |
| `getStudentHistory` | `GET /students/{id}/history` | [StudentsPanel](../../frontend/src/pages/workspace/panels/StudentsPanel.tsx) |
| `getImportBatches` | `GET /students/imports/batches` | No mounted SPA caller found. |
| `getImportEvidenceRows` | `GET /students/imports/rows` | No mounted SPA caller found. |
| `getImportUsage` | `GET /students/imports/usage` | No mounted SPA caller found. |
| `getReviewCampaigns` | `GET /students/review-campaigns` | No mounted SPA caller found. |
| `getReviewEvidenceItems` | `GET /students/review-items` | No mounted SPA caller found. |

## Photo intake

[Generated client](../../frontend/src/generated/photoImportClient.ts) · [OpenAPI contract](../../contracts/openapi/photoImportClient.v1.openapi.json) · [Service guide](school-core.md)

| Operation | HTTP | Browser consumer |
| --- | --- | --- |
| `getContext` | `GET /student-photo-imports/context` | [PhotoImportPanel](../../frontend/src/pages/workspace/panels/PhotoImportPanel.tsx) |
| `listBatches` | `GET /student-photo-imports` | [PhotoImportPanel](../../frontend/src/pages/workspace/panels/PhotoImportPanel.tsx) |
| `createBatch` | `POST /student-photo-imports` | [PhotoImportPanel](../../frontend/src/pages/workspace/panels/PhotoImportPanel.tsx) |
| `provisionFolder` | `POST /student-photo-imports/folders/{schoolId}/provision` | [PhotoImportPanel](../../frontend/src/pages/workspace/panels/PhotoImportPanel.tsx) · [SaSchoolsPanel](../../frontend/src/pages/workspace/panels/SaSchoolsPanel.tsx) |
| `getBatch` | `GET /student-photo-imports/{id}` | [PhotoImportPanel](../../frontend/src/pages/workspace/panels/PhotoImportPanel.tsx) |
| `scanBatch` | `POST /student-photo-imports/{id}/scan` | Dynamic `photoImportClient` method selected by `runAction` in [PhotoImportPanel](../../frontend/src/pages/workspace/panels/PhotoImportPanel.tsx). |
| `freezeBatch` | `POST /student-photo-imports/{id}/freeze` | Dynamic `photoImportClient` method selected by `runAction` in [PhotoImportPanel](../../frontend/src/pages/workspace/panels/PhotoImportPanel.tsx). |
| `cancelBatch` | `POST /student-photo-imports/{id}/cancel` | [PhotoImportPanel](../../frontend/src/pages/workspace/panels/PhotoImportPanel.tsx) |
| `executeBatch` | `POST /student-photo-imports/{id}/execute` | Dynamic `photoImportClient` method selected by `runAction` in [PhotoImportPanel](../../frontend/src/pages/workspace/panels/PhotoImportPanel.tsx). |
| `markAccessRevoked` | `POST /student-photo-imports/{id}/access-revoked` | [PhotoImportPanel](../../frontend/src/pages/workspace/panels/PhotoImportPanel.tsx) |
| `reviewRow` | `POST /student-photo-imports/{batchId}/rows/{rowId}` | [PhotoImportPanel](../../frontend/src/pages/workspace/panels/PhotoImportPanel.tsx) |
| `recoverPhotos` | `POST /student-photo-imports/{id}/recover` | [PhotoImportPanel](../../frontend/src/pages/workspace/panels/PhotoImportPanel.tsx) |
| `getRecoveryProgress` | `GET /student-photo-imports/{id}/recovery-progress` | No dedicated request found. The panel restores progress from batch detail and recovery responses. |
| `getPreview` | `GET /student-photo-imports/{batchId}/rows/{rowId}/preview` | [PhotoImportPanel](../../frontend/src/pages/workspace/panels/PhotoImportPanel.tsx) |
| `downloadResult` | `GET /student-photo-imports/{id}/result` | [PhotoImportPanel](../../frontend/src/pages/workspace/panels/PhotoImportPanel.tsx) |

## Attendance

[Generated client](../../frontend/src/generated/attendanceClient.ts) · [OpenAPI contract](../../contracts/openapi/attendanceClient.v1.openapi.json) · [Service guide](school-core.md)

| Operation | HTTP | Browser consumer |
| --- | --- | --- |
| `getSectionRegister` | `GET /attendance/section-register` | [AttendancePanel](../../frontend/src/pages/workspace/panels/AttendancePanel.tsx) performs the read directly. |
| `saveSectionRegister` | `PUT /attendance/section-register` | [AttendancePanel](../../frontend/src/pages/workspace/panels/AttendancePanel.tsx) |
| `submitSection` | `POST /attendance/submit-section` | [AttendancePanel](../../frontend/src/pages/workspace/panels/AttendancePanel.tsx) |

## School fees

[Generated client](../../frontend/src/generated/feeClient.ts) · [OpenAPI contract](../../contracts/openapi/feeClient.v1.openapi.json) · [Service guide](school-core.md)

| Operation | HTTP | Browser consumer |
| --- | --- | --- |
| `recordPayment` | `POST /fees/payments` | [feeApi](../../frontend/src/services/feeApi.ts) |
| `getPaymentReceipt` | `GET /fees/payments/{paymentId}/receipt` | No mounted receipt metadata request found. Collection displays the returned receipt number. |
| `getCollectionReport` | `GET /fees/reports/collection` | [feeApi](../../frontend/src/services/feeApi.ts) |
| `getOverdueReport` | `GET /fees/reports/overdue` | Adapter `getFeeOverdueRows` serves the unmounted [FeesPanel](../../frontend/src/pages/workspace/panels/FeesPanel.tsx). |
| `requestFeeReminders` | `POST /fees/reminders/fee` | Mounted Fees disables reminders. An unmounted [FeesPanel](../../frontend/src/pages/workspace/panels/FeesPanel.tsx) has a handwritten request. |
| `downloadPaymentReceipt` | `GET /fees/payments/{paymentId}/receipt/pdf` | The unmounted [FeesPanel](../../frontend/src/pages/workspace/panels/FeesPanel.tsx) contains a handwritten PDF download. |

## Products and orders

[Generated client](../../frontend/src/generated/catalogClient.ts) · [OpenAPI contract](../../contracts/openapi/catalogClient.v1.openapi.json) · [Service guide](school-core.md)

| Operation | HTTP | Browser consumer |
| --- | --- | --- |
| `getOrderPage` | `GET /catalog/orders/page` | [useSupplyOrders](../../frontend/src/pages/workspace/useSupplyOrders.ts) · [SaAllOrdersPanel](../../frontend/src/pages/workspace/panels/SaAllOrdersPanel.tsx) |
| `getOrderSummary` | `GET /catalog/orders/summary` | [useSupplyOrders](../../frontend/src/pages/workspace/useSupplyOrders.ts) · [SaAllOrdersPanel](../../frontend/src/pages/workspace/panels/SaAllOrdersPanel.tsx) |
| `updateOrderStatus` | `PATCH /catalog/orders/{id}/status` | [SaAllOrdersPanel](../../frontend/src/pages/workspace/panels/SaAllOrdersPanel.tsx) |
| `markDelivered` | `POST /catalog/orders/{id}/deliver` | [ProductOrderDetail](../../frontend/src/features/catalog/ProductOrderDetail.tsx) · [SaAllOrdersPanel](../../frontend/src/pages/workspace/panels/SaAllOrdersPanel.tsx) |
| `reviewAnnualPlan` | `GET /catalog/annual-plan/review` | [PlanningPanel](../../frontend/src/pages/workspace/panels/PlanningPanel.tsx) |
| `confirmAnnualPlan` | `POST /catalog/annual-plan/confirm` | [PlanningPanel](../../frontend/src/pages/workspace/panels/PlanningPanel.tsx) |
| `getOrderWorkflowSummary` | `GET /catalog/orders/{id}/tracker-summary` | [Workflow adapter](../../frontend/src/features/orders/workflow/api.ts) |
| `previewNotebookOrderWorkbook` | `POST /catalog/orders/{id}/workbook-preview` | No mounted workbook-preview request found. |
| `ensureOrderWorkflow` | `POST /catalog/orders/{id}/tracker/ensure` | [Workflow adapter](../../frontend/src/features/orders/workflow/api.ts) |
| `listOrderAssets` | `GET /catalog/orders/{id}/assets` | [Workflow adapter](../../frontend/src/features/orders/workflow/api.ts) |
| `uploadOrderAsset` | `POST /catalog/orders/{id}/assets` | [Workflow adapter](../../frontend/src/features/orders/workflow/api.ts) |
| `deleteOrderAsset` | `DELETE /catalog/orders/{id}/assets/{assetId}` | [Workflow adapter](../../frontend/src/features/orders/workflow/api.ts) |
| `getOrderAssetContent` | `GET /catalog/orders/{id}/assets/{assetId}/content` | [Workflow adapter](../../frontend/src/features/orders/workflow/api.ts) |
| `listProductCategories` | `GET /supply/product-catalog/categories` | [Workflow adapter](../../frontend/src/features/orders/workflow/api.ts) · [Set-up adapter](../../frontend/src/features/orders/vendors/api.ts) |
| `createProductCategory` | `POST /supply/product-catalog/categories` | Handwritten dynamic POST in [ProductCatalogManager](../../frontend/src/features/catalog/ProductCatalogManager.tsx). |
| `getOrderByNumber` | `GET /catalog/orders/by-number/{orderNumber}` | [Workflow adapter](../../frontend/src/features/orders/workflow/api.ts) |
| `quoteOrder` | `PUT /catalog/orders/{id}/quote` | The mounted [ProductOrderDetail](../../frontend/src/features/catalog/ProductOrderDetail.tsx) uses the `/supply/orders/{id}/quote` path. |
| `getProductionWorkflow` | `GET /catalog/orders/{id}/production-workflow` | No mounted request found. Item workflows open through `OrderDetailEntry`. |
| `listAdminProductCategories` | `GET /supply/product-catalog/admin/categories` | [Set-up adapter](../../frontend/src/features/orders/vendors/api.ts) |
| `updateProductCategory` | `PATCH /supply/product-catalog/categories/{code}` | Handwritten dynamic PATCH in [ProductCatalogManager](../../frontend/src/features/catalog/ProductCatalogManager.tsx). |

## Item order workflows

[Generated client](../../frontend/src/generated/orderWorkflowClient.ts) · [OpenAPI contract](../../contracts/openapi/orderWorkflowClient.v1.openapi.json) · [Service guide](operations.md)

| Operation | HTTP | Browser consumer |
| --- | --- | --- |
| `listOrderWorkflows` | `GET /workflows/item-orders` | [Workflow adapter](../../frontend/src/features/orders/workflow/api.ts) |
| `listWorkflowTemplates` | `GET /workflows/item-orders/templates` | [Workflow adapter](../../frontend/src/features/orders/workflow/api.ts) · [Set-up adapter](../../frontend/src/features/orders/vendors/api.ts) |
| `getWorkflowTemplate` | `GET /workflows/item-orders/templates/{definitionId}` | [Workflow adapter](../../frontend/src/features/orders/workflow/api.ts) |
| `setTemplateStepSla` | `PUT /workflows/item-orders/templates/{definitionId}/steps/{step}/sla` | [Set-up adapter](../../frontend/src/features/orders/vendors/api.ts) |
| `getOrderWorkflow` | `GET /workflows/item-orders/{orderId}` | [Workflow adapter](../../frontend/src/features/orders/workflow/api.ts) |
| `saveStepData` | `PUT /workflows/item-orders/{orderId}/steps/{step}/data` | [Workflow adapter](../../frontend/src/features/orders/workflow/api.ts) |
| `completeStep` | `POST /workflows/item-orders/{orderId}/steps/{step}/complete` | [Workflow adapter](../../frontend/src/features/orders/workflow/api.ts) |
| `reopenStep` | `POST /workflows/item-orders/{orderId}/steps/{step}/reopen` | [Workflow adapter](../../frontend/src/features/orders/workflow/api.ts) |
| `signOffStep` | `POST /workflows/item-orders/{orderId}/steps/{step}/sign-off` | [Workflow adapter](../../frontend/src/features/orders/workflow/api.ts) |
| `requestOrderWorkflowReview` | `POST /workflows/item-orders/{orderId}/steps/{step}/request-review` | [Workflow adapter](../../frontend/src/features/orders/workflow/api.ts), `requestReview` |
| `approveDesign` | `POST /workflows/item-orders/{orderId}/head-approval/approve` | [Workflow adapter](../../frontend/src/features/orders/workflow/api.ts) |
| `requestDesignChanges` | `POST /workflows/item-orders/{orderId}/head-approval/request-changes` | [Workflow adapter](../../frontend/src/features/orders/workflow/api.ts) |
| `assignStep` | `PUT /workflows/item-orders/{orderId}/steps/{step}/assignee` | [Workflow adapter](../../frontend/src/features/orders/workflow/api.ts) |
| `assignOrder` | `PUT /workflows/item-orders/{orderId}/assignee` | [Workflow adapter](../../frontend/src/features/orders/workflow/api.ts) |
| `claimOrder` | `POST /workflows/item-orders/{orderId}/claim` | [Workflow adapter](../../frontend/src/features/orders/workflow/api.ts) |
| `setVendorSelections` | `PUT /workflows/item-orders/{orderId}/vendor-selections` | [Workflow adapter](../../frontend/src/features/orders/workflow/api.ts) |
| `setDesigner` | `PUT /workflows/item-orders/{orderId}/designer` | [Workflow adapter](../../frontend/src/features/orders/workflow/api.ts) |
| `setContacts` | `PUT /workflows/item-orders/{orderId}/contacts` | [Workflow adapter](../../frontend/src/features/orders/workflow/api.ts) |
| `addNote` | `POST /workflows/item-orders/{orderId}/notes` | [Workflow adapter](../../frontend/src/features/orders/workflow/api.ts) |
| `listCalls` | `GET /workflows/item-orders/{orderId}/calls` | [Workflow adapter](../../frontend/src/features/orders/workflow/api.ts) · [Call adapter](../../frontend/src/features/orders/calls/api.ts) |
| `logCall` | `POST /workflows/item-orders/{orderId}/calls` | [Call adapter](../../frontend/src/features/orders/calls/api.ts) |
| `getOrderActivity` | `GET /workflows/item-orders/{orderId}/activity` | [Workflow adapter](../../frontend/src/features/orders/workflow/api.ts) |
| `getOrderWhatsAppGroups` | `GET /workflows/item-orders/{orderId}/whatsapp-groups` | No dedicated read found. Group blocks consume resolved links from the workflow view. |
| `setOrderSchoolGroup` | `PUT /workflows/item-orders/{orderId}/whatsapp-groups/school` | [Workflow adapter](../../frontend/src/features/orders/workflow/api.ts) |
| `getInternalApprovalGroup` | `GET /workflows/settings/internal-approval-group` | [Set-up adapter](../../frontend/src/features/orders/vendors/api.ts) |
| `setInternalApprovalGroup` | `PUT /workflows/settings/internal-approval-group` | [Set-up adapter](../../frontend/src/features/orders/vendors/api.ts) |
| `listDesigners` | `GET /workflows/designers` | [Workflow adapter](../../frontend/src/features/orders/workflow/api.ts) · [Set-up adapter](../../frontend/src/features/orders/vendors/api.ts) |
| `createDesigner` | `POST /workflows/designers` | [Set-up adapter](../../frontend/src/features/orders/vendors/api.ts) |
| `updateDesigner` | `PUT /workflows/designers/{id}` | [Set-up adapter](../../frontend/src/features/orders/vendors/api.ts) |
| `getTimingTemplate` / `setTimingDefault` | `GET /workflows/item-orders/timing-profiles/{definitionId}/{categoryCode}` / `PUT .../steps/{step}/sla` | [Timing setup adapter](../../frontend/src/features/orders/vendors/api.ts), `TimingProfile` and keyed `TimingEditor` |
| `listTimingSlots` / `setTimingSlot` / `clearTimingSlot` | `GET /workflows/time-slots/{schoolId}/profiles/{definitionId}/{categoryCode}` / `PUT,DELETE .../{step}` | [Timing setup adapter](../../frontend/src/features/orders/vendors/api.ts), keyed `SchoolTimingEditor`; nullable effective value plus explicit overridden flag |
| `listTimeSlots` | `GET /workflows/time-slots/{schoolId}` | [Set-up adapter](../../frontend/src/features/orders/vendors/api.ts) |
| `setTimeSlot` | `PUT /workflows/time-slots/{schoolId}/{definitionId}/{step}` | [Set-up adapter](../../frontend/src/features/orders/vendors/api.ts) |
| `clearTimeSlot` | `DELETE /workflows/time-slots/{schoolId}/{definitionId}/{step}` | [Set-up adapter](../../frontend/src/features/orders/vendors/api.ts) |
| `getSchoolWhatsAppGroupLinks` | `GET /workflows/school-whatsapp-groups/{schoolId}` | [Set-up adapter](../../frontend/src/features/orders/vendors/api.ts) |
| `saveSchoolWhatsAppGroupLink` | `PUT /workflows/school-whatsapp-groups/{schoolId}/{target}` | [Set-up adapter](../../frontend/src/features/orders/vendors/api.ts) |
| `listSchoolItemGroupLinks` | `GET /workflows/school-whatsapp-groups/{schoolId}/items` | [Set-up adapter](../../frontend/src/features/orders/vendors/api.ts) |
| `saveSchoolItemGroupLink` | `PUT /workflows/school-whatsapp-groups/{schoolId}/items/{categoryCode}` | [Set-up adapter](../../frontend/src/features/orders/vendors/api.ts) |
| `importWhatsAppGroupLinks` | `POST /workflows/whatsapp-groups/import` | [Set-up adapter](../../frontend/src/features/orders/vendors/api.ts) |
| `listWhatsAppGroupLinkChanges` | `GET /workflows/whatsapp-groups/changes` | [Set-up adapter](../../frontend/src/features/orders/vendors/api.ts) |

## Vendor directory

[Generated client](../../frontend/src/generated/vendorDirectoryClient.ts) · [OpenAPI contract](../../contracts/openapi/vendorDirectoryClient.v1.openapi.json) · [Service guide](operations.md)

| Operation | HTTP | Browser consumer |
| --- | --- | --- |
| `listVendorCategories` | `GET /workflows/vendor-categories` | [Workflow adapter](../../frontend/src/features/orders/workflow/api.ts) · [Set-up adapter](../../frontend/src/features/orders/vendors/api.ts) |
| `createVendorCategory` | `POST /workflows/vendor-categories` | [Category adapter](../../frontend/src/features/orders/vendors/api.ts), `createVendorCategory` |
| `updateVendorCategory` | `PUT /workflows/vendor-categories/{code}` | [Set-up adapter](../../frontend/src/features/orders/vendors/api.ts) |
| `listVendors` | `GET /workflows/vendors` | [Workflow adapter](../../frontend/src/features/orders/workflow/api.ts) · [Set-up adapter](../../frontend/src/features/orders/vendors/api.ts) |
| `createVendor` | `POST /workflows/vendors` | [Set-up adapter](../../frontend/src/features/orders/vendors/api.ts) |
| `updateVendor` | `PUT /workflows/vendors/{id}` | [Set-up adapter](../../frontend/src/features/orders/vendors/api.ts) |

## Urgent procurement

[Generated client](../../frontend/src/generated/firefightingClient.ts) · [OpenAPI contract](../../contracts/openapi/firefightingClient.v1.openapi.json) · [Service guide](operations.md)

| Operation | HTTP | Browser consumer |
| --- | --- | --- |
| `createRequest` | `POST /ff/requests` | Handwritten recoverable POST in [FirefightingNewPanel](../../frontend/src/pages/workspace/panels/FirefightingNewPanel.tsx). |
| `createQuotation` | `POST /ff/requests/{code}/quotations` | Handwritten recoverable POST in [FirefightingNewPanel](../../frontend/src/pages/workspace/panels/FirefightingNewPanel.tsx). |

## Private quotations

[Generated client](../../frontend/src/generated/quotationDocumentClient.ts) · [OpenAPI contract](../../contracts/openapi/quotationDocumentClient.v1.openapi.json) · [Service guide](operations.md)

| Operation | HTTP | Browser consumer |
| --- | --- | --- |
| `getCapabilities` | `GET /ff/quotation-documents/capabilities` | [FirefightingNewPanel](../../frontend/src/pages/workspace/panels/FirefightingNewPanel.tsx) |
| `uploadDocument` | `POST /ff/requests/{code}/quotations/{quotationId}/document` | [FirefightingNewPanel](../../frontend/src/pages/workspace/panels/FirefightingNewPanel.tsx) |
| `downloadDocument` | `GET /ff/requests/{code}/quotations/{quotationId}/document` | [FirefightingNewPanel](../../frontend/src/pages/workspace/panels/FirefightingNewPanel.tsx) · [FirefightingApprovalsPanel](../../frontend/src/pages/workspace/panels/FirefightingApprovalsPanel.tsx) |
| `removeDocument` | `DELETE /ff/requests/{code}/quotations/{quotationId}/document` | [FirefightingNewPanel](../../frontend/src/pages/workspace/panels/FirefightingNewPanel.tsx) |

## Generic workflow decisions

[Generated client](../../frontend/src/generated/workflowClient.ts) · [OpenAPI contract](../../contracts/openapi/workflowClient.v1.openapi.json) · [Service guide](operations.md)

| Operation | HTTP | Browser consumer |
| --- | --- | --- |
| `getWorkflowInstance` | `GET /workflows/instances/{id}` | No mounted SPA caller found. |
| `approveWorkflowInstance` | `POST /workflows/instances/{id}/approve` | No mounted SPA caller found. |
| `rejectWorkflowInstance` | `POST /workflows/instances/{id}/reject` | No mounted SPA caller found. |

## Platform invoices

[Generated client](../../frontend/src/generated/billingClient.ts) · [OpenAPI contract](../../contracts/openapi/billingClient.v1.openapi.json) · [Service guide](billing.md)

| Operation | HTTP | Browser consumer |
| --- | --- | --- |
| `getInvoiceStatistics` | `GET /billing/sa/invoices/stats` | [SaRevenuePanel](../../frontend/src/pages/workspace/panels/SaRevenuePanel.tsx) · [SaInvoicesPanel](../../frontend/src/pages/workspace/panels/SaInvoicesPanel.tsx) |

## Reporting

[Generated client](../../frontend/src/generated/reportingClient.ts) · [OpenAPI contract](../../contracts/openapi/reportingClient.v1.openapi.json) · [Service guide](platform.md)

| Operation | HTTP | Browser consumer |
| --- | --- | --- |
| `getWorkspace` | `GET /reporting/workspace` | [useWorkspaceBootstrap](../../frontend/src/pages/workspace/useWorkspaceBootstrap.ts) |
| `getDashboardCommandCenter` | `GET /reporting/dashboard-command-center` | [dashboardCommandCenterApi](../../frontend/src/api/dashboardCommandCenterApi.ts) |
| `getFeeDefaulters` | `GET /reporting/fee-defaulters` | [dashboardCommandCenterApi](../../frontend/src/api/dashboardCommandCenterApi.ts) |
| `getLowAttendanceSections` | `GET /reporting/low-attendance/sections` | [dashboardCommandCenterApi](../../frontend/src/api/dashboardCommandCenterApi.ts) |
| `getLowAttendanceStudents` | `GET /reporting/low-attendance/sections/{sectionId}/students` | [dashboardCommandCenterApi](../../frontend/src/api/dashboardCommandCenterApi.ts) |
| `getVendorDues` | `GET /reporting/vendor-dues` | [dashboardCommandCenterApi](../../frontend/src/api/dashboardCommandCenterApi.ts) |
| `getReorderSignals` | `GET /reporting/reorder-signals` | [dashboardCommandCenterApi](../../frontend/src/api/dashboardCommandCenterApi.ts) |

## Communications

[Generated client](../../frontend/src/generated/broadcastClient.ts) · [OpenAPI contract](../../contracts/openapi/broadcastClient.v1.openapi.json) · [Service guide](platform.md)

| Operation | HTTP | Browser consumer |
| --- | --- | --- |
| `listBroadcasts` | `GET /notifications/broadcasts` | [BroadcastDrafts](../../frontend/src/pages/workspace/dashboard/components/BroadcastDrafts.tsx) |
| `createBroadcast` | `POST /notifications/broadcasts` | [BroadcastDrafts](../../frontend/src/pages/workspace/dashboard/components/BroadcastDrafts.tsx) |
| `getCapabilities` | `GET /notifications/broadcasts/capabilities` | [BroadcastDrafts](../../frontend/src/pages/workspace/dashboard/components/BroadcastDrafts.tsx) |
| `previewBroadcast` | `POST /notifications/broadcasts/{id}/preview` | [BroadcastDrafts](../../frontend/src/pages/workspace/dashboard/components/BroadcastDrafts.tsx) |
| `approveBroadcast` | `POST /notifications/broadcasts/{id}/approve` | [BroadcastDrafts](../../frontend/src/pages/workspace/dashboard/components/BroadcastDrafts.tsx) |
| `queueBroadcast` | `POST /notifications/broadcasts/{id}/send` | [BroadcastDrafts](../../frontend/src/pages/workspace/dashboard/components/BroadcastDrafts.tsx) |
| `getDeliveryStatus` | `GET /notifications/broadcasts/{id}/delivery-status` | [BroadcastDrafts](../../frontend/src/pages/workspace/dashboard/components/BroadcastDrafts.tsx) |
| `retryBroadcast` | `POST /notifications/broadcasts/{id}/retry` | [BroadcastDrafts](../../frontend/src/pages/workspace/dashboard/components/BroadcastDrafts.tsx) |

## What an environment must establish

A release check needs the actual gateway base, permitted user/school, effective menu entitlements, returned capability flags and server templates. Inspect responses for the selected scope, then confirm downstream jobs or provider status separately. Browser fixtures can prove interaction and request shape. They cannot establish a deployed tenant's feature configuration. [Role gating](frontend.md) · [Gateway reconciliation](gateway.md) · [Service and deployment map](system.md)
