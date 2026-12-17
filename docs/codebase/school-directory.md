# Shared school directory

[Feature index](INDEX.md) · [School Core](school-core.md) · [Frontend](frontend.md)

Reviewed from dev `1a114103d084a278074e27cabfa19d353b7e99a9` on 17 December 2026, with the controller/test correction described below. Unrelated primary workspace editor settings and local audit documentation are excluded.

## Read flow and consumers

`SaNewOrderPanel` loads `GET /api/v1/sa/schools` once and uses its returned IDs/names in the shared order forms. `SaSchoolsPanel` uses the same directory, and `workflowApi.schools` calls generated `tenantSchoolClient.listSuperadminSchools` for workflow school filters, configuration/timings, groups and operator administration. A failed read can therefore empty several pickers together. Primary consumers: [SaNewOrderPanel](../../frontend/src/pages/workspace/panels/SaNewOrderPanel.tsx), [SaSchoolsPanel](../../frontend/src/pages/workspace/panels/SaSchoolsPanel.tsx), [workflowApi.schools](../../frontend/src/features/orders/workflow/api.ts), [NotebookAdminPanel](../../frontend/src/pages/workspace/panels/NotebookAdminPanel.tsx).

The [gateway tenant route](../../services/api-gateway/routing.js) forwards the request to [TenantSchoolController.superadminSchools](../../services/school-core-service/src/main/java/com/custoking/ims/schoolcoreservice/api/TenantSchoolController.java). The controller requires authenticated `school:read` and an order administrator. [SchoolStructureReadRepository.schoolStats](../../services/school-core-service/src/main/java/com/custoking/ims/schoolcoreservice/persistence/SchoolStructureReadRepository.java) returns all visible schools, including inactive entries. Superadmin receives only `id`, `name`, `city`; Operator Superadmin receives directory metadata and Drive status for active schools. Inactive entries retain their identity and `active=false`, without `photoImportFolder`.

## Inactive-school failure and correction

Before the correction, every Operator Superadmin directory row called [DriveFolderProvisioningService.statusForSchool](../../services/school-core-service/src/main/java/com/custoking/ims/schoolcoreservice/photoimport/DriveFolderProvisioningService.java). Its [repository.currentScope](../../services/school-core-service/src/main/java/com/custoking/ims/schoolcoreservice/photoimport/DriveFolderProvisioningRepository.java) deliberately selects only active schools and throws `IllegalArgumentException("Active school not found")` otherwise. [ValidationExceptionHandler](../../services/school-core-service/src/main/java/com/custoking/ims/schoolcoreservice/api/ValidationExceptionHandler.java) turns this into HTTP400, aborting the entire list. Root Superadmin skips the folder lookup and was unaffected.

The correction checks the row's existing `active` flag before this active-only enrichment. It preserves inactive directory entries and the separate active-school checks on Drive provisioning/import. It does not catch unrelated errors, widen permissions, reactivate schools or alter school records.

## Observed verification

- Hosted dev before correction: a fresh isolated Operator Superadmin received400 `Active school not found` from `/sa/schools`, while `/schools` returned200 with nine rows and `/schools/1` returned200. Root Superadmin `/sa/schools` returned200 with nine minimal rows. The synthetic account was disabled and its session revoked.
- Regression `TenantSchoolControllerTest.schoolDirectoryKeepsInactiveRowsWithoutActiveOnlyDriveLookup` first failed with the same exception. It supplies a mixed active/inactive directory and asserts both remain visible, with active Drive status retained and no inactive lookup.
- `./mvnw.cmd -o -pl services/school-core-service '-Dtest=TenantSchoolControllerTest,TenantSchoolTenantScopingTest,DriveFolderProvisioningServiceTest' test --no-transfer-progress`: **34 passed**, zero failures/errors/skips after the correction.

Release and hosted UI verification are pending. Production remains held. Repeat verification should read the exact deployed revision, call the directory as both platform roles and inspect school options in New order request and Workflow set-up with an Operator Superadmin session. Preserve real school records; an inactive existing entry is sufficient to reproduce the old failure without changing data.
