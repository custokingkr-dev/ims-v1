# Category timings and latest-design implementation plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:executing-plans inline, task by task. One fresh whole-branch review at the end; no implementation agents.

**Goal:** Independent category/notebook-variant timings and a latest uploaded design card replacing the school PDF feature.

**Architecture:** Existing Operations workflow definitions plus scoped owner configuration; existing School Core assets and React workflow renderer. No new service/provider/dependency.

**Tech Stack:** Java/Spring/JDBC/Flyway/PostgreSQL; React/TypeScript/Vitest/Playwright; existing generated contracts.

**Spec:** [Design](../specs/2026-12-13-workflow-timings-design.md).

## Global constraints

- Base b2f7beff; isolated feat/workflow-timings-design. Preserve primary settings/unrelated worktrees. Dev-only release authority persists; both messaging channels stay off.
- Independent timing profiles preserve existing values; no renumbering stages or destructive historical-data cleanup. Unconfigured categories have no invented workflow.
- Keep setup, upload, approval and file-read permissions. Latest-design presentation never creates an intake upload gate.

## Review focus

- Category/variant/default/school isolation, null no-timer semantics and Use default after first-write initialization.
- Concurrent first writes cannot lose overrides or reset an edited profile; current stage due dates cannot change retroactively.
- Catalogue option remapping, stale reads after selection/order changes and legacy non-custom notebook paths.
- Newest active file with tied/unsorted timestamps; loading/error/removed files; authenticated blob cleanup and file types.
- Retired PDF values stay historical and cannot reappear as editable inputs or completion gates.

## Task1: Replace PDF controls with latest uploaded design

Files: workflow templates/BlockType, frontend workflow Sidebar/blocks/designFiles/context, tests and OpenAPI block enum. No data deletion.

- [x] Read affected implementation/callers/tests; baseline owner4 and frontend122 passed.
- [x] Write/run RED for all-template PDF retirement, retained old values and newest-design rendering/races.
- [x] Implement owner template policy/new read-only block, remove sidebar preview, fix relevant asset request races.
- [x] Run affected owner/frontend checks, save feature trace/progress and commit. Owner6 and affected frontend129 passed; broader checks follow after timing changes.

## Task2: Independent timing profiles and catalogue choices

Files: new workflow V31 and timing scope/repository helper, OrderWorkflowService/Controller/Repository, setupApi/TimeSlotsTab, contracts/generated client, owner/UI/integration tests.

- [x] Confirm independent category and notebook-variant timings with user.
- [x] Write/run RED for scoped defaults/school reset/inheritance/concurrent initialization and real stage activation.
- [x] Implement transactional profile initialization, owner reads/writes on distinct scoped routes preserving legacy APIs. An old server must return404, never ignore new scope and mutate shared values.
- [x] Discover catalogue choices, load category templates and applicable stages, version selection requests/drafts, save correct scope.
- [x] Generate/check contracts (548 routes/196 operations), run affected checks (profile10, activation3, controller19 and frontend38), save trace and commit. Full checks follow in Task3.

## Task3: Final verification, review and dev release

- [x] Full owner713/frontend1078, build, scoped browser47+2, ACL44 and contracts31 passed;11 audits/generation/secret scan clean. One fresh whole-branch review found no issues; no fix pass needed.
- [x] PR447/head85ee99b6 exact-tree CI49140817796 verified; merged f7d45ee5, automatic dev CD49141697117 passed with proof reuse.
- [x] Three images and V31 bound;7dev ready/8prod unchanged. Hosted c47b passed; c47a fixture assumptions reconciled. Both accounts disabled/sessions logged out, categories removed, defaults restored and active assets superseded.
- [x] Guide/index/release evidence refreshed; primary application cut f7d45ee5 and original settings hash verified. Private evidence archive and documentation publication complete the handoff; final documentation fast-forward is recorded in the private execution ledger after merge. Retain ignored scratch if required by finishing guidance.
