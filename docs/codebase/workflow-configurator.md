# Configure workflows

[Index](INDEX.md) · [Approved design](../superpowers/specs/2026-12-14-workflow-configurator-design.md) · [Execution plan](../superpowers/plans/2026-12-14-workflow-configurator.md)

Implementation in progress on `feat/workflow-configurator`, from reviewed base `75402db6ecaa28244332aa59ae5ad24e20010622`. No configuration endpoint, editor or deployment is available at this checkpoint. The existing dev behavior remains [the category timing/latest design release](workflow-timings-design.md). Primary `.vscode/settings.json` is excluded.

## Compiler and protected controls

Primary source directory: `services/operations-service/src/main/java/com/custoking/ims/operationsservice/application/orderworkflow/configuration/`.

`WorkflowConfigurationModel.Scope` validates the logical family, category and explicit notebook variant. It prevents specialized categories from being reclassified as generic workflows. `Document`/`Stage` retain stable stage/checklist item identities independently of sequence, plus explicit field/checklist display order so JSONB object ordering cannot rearrange the editor.

`WorkflowConfigurationPolicy.builtin` reads eleven frozen effective templates from `services/operations-service/src/main/resources/workflow-configuration/bootstrap-v1/`, including four general-item overlays and both current/retained non-custom notebook policies. `SHA256SUMS` records their bytes. These resources are historical input; future shipped template changes require a new bootstrap version, rather than rewriting these snapshots.

`WorkflowConfigurationCompiler.seed` selects the appropriate current path, including five non-custom notebook stages and Binder-only planning. `compile` validates stable identities, limits, reserved metadata, references and the approved protected milestone sequence, then generates contiguous runtime stage positions. Removing/reordering ordinary production stages does not change their stable keys. Manual checklists compile to required checks; protected evidence/count/vendor/design gates, system cards and sign-off authority remain enforced. New fields/checklists receive cards automatically. The closed `WorkflowTemplateLoader.parse` validates the resulting runtime format. Invalid drafts return HTTP400 with the failing control/reference; retired school PDF inputs cannot return.

Configurable ordinary approval rules compile to `SIGNED_OFF`/`SIGN_OFF` with one exact primary role and an optional required comment. `SignOffSpec` retains its three-argument constructor and original serialized properties for specialized legacy sign-offs. `WorkflowProgress.canSignOff` uses the configured normalized role while active; actual primary-role/assignee checks and approval persistence still need runtime integration. A declaration alone grants no new account authority.

`Compiled.stageKeys` maps positions to stable identities; `ruleHashes` includes field/checklist semantics and stage titles for conservative migration comparisons. Cosmetic changes may therefore block migration of completed stages; they never silently reinterpret completed work.

Observed: owner baseline50 and frontend baseline38 passed. Missing compiler/approval metadata produced the expected failing compilation. The first implementation exposed legacy fields being added to editable cards; excluding read-only fields fixed that failure. A further round-trip test failed on ordinary approval protection/order and passed after deterministic approval compilation. Final focused command `mvnw.cmd -o -f services/operations-service/pom.xml -Dtest=WorkflowConfigurationCompilerTest,TemplateLoaderTest,PrintedWorkflowPolicyTest,WorkflowProgressTest test --no-transfer-progress`: **58 tests, zero failures/errors/skips**. Eleven bootstrap snapshots match the current effective source policies. No hosted behavior or full suite is claimed here.

## Remaining execution paths

Next: draft/revision storage, atomic publication/placement ordering and category activation; pinned runtime and revision confirmation/approvals; revision timing profiles; reviewed atomic migrations/history; generated contracts and portal editor/preview; final checks, whole-branch review and dev-only release/hosted synthetic acceptance. The [plan](../superpowers/plans/2026-12-14-workflow-configurator.md) records the checkpoints and verification needed. Refresh this note after each checkpoint, and reconcile entry points before release.
