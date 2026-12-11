# Separate platform accounts implementation plan

> **For agentic workers:** Use superpowers:executing-plans task by task, with a final independent review. Keep implementation ownership separate if delegated.

**Goal:** Preserve Superadmin's credentials and enable it to create a separate Operator Superadmin login.

**Architecture:** Reuse Identity's existing platform-user provisioner with one narrow creator permission and gateway exception. Add a Superadmin header dialog without changing the three-panel navigation. Protect root accounts from operational credential/role takeover and restore the dev bootstrap principal.

**Tech Stack:** Existing Java 25/Spring/JDBC/Flyway, Node 24, React/TypeScript/Vitest/Playwright. No new dependencies.

**Spec:** [User correction and design](../specs/2026-12-11-separate-platform-accounts-design.md).

## Constraints and review focus

- Separate email/password/user ID/role/sessions; creating a user must leave the creator unchanged.
- Dedicated `operator-superadmin:create`; no general user administration for Superadmin.
- Creation authority belongs only to Superadmin, as explicitly confirmed by the user.
- Prevent operational password reset, disabling or role mutation from taking over Superadmin; preserve ordinary account administration.
- Duplicate, invalid and uncertain creation responses must not produce duplicate users or false success; never persist passwords.
- Keep the existing three Superadmin order panels and workspace styling. A revoked capability must close the creation UI.
- Dev only. Preserve the root workspace's unrelated `.vscode/settings.json` edit.

## Task 1: Narrow Identity and gateway authority

Files: Identity `PrimaryRolePolicy`, `IdentityProvisioningController`, user/RBAC guard implementations, migration V14; `PlatformRoleAuthorizationTest`, `PlatformRoleIntegrationTest`, relevant authorization tests; gateway `platform-role-policy.js` and boundary tests.

- [x] Add failing controller/migration tests: Superadmin plus `operator-superadmin:create` creates a new platform account; missing permission, ordinary roles and forbidden creator roles get 403 without writes. Resolve the pending peer-creation decision first.
- [x] Add a real database/auth regression showing unique user IDs, independent passwords/logins, unchanged creator role/hash/session, unique-email conflict and isolated logout.
- [x] Add regressions denying operational mutation of Superadmin credentials/primary role and reserved platform roles while allowing ordinary account administration.
- [x] Implement V14 and the owner guards. Reuse the current provisioner and stamped actor; preserve validation/audit.
- [x] Add a failing gateway check for this exact POST, implement its narrow exception, and retain all removed feature denials and alias protections.
- [x] Run the focused Identity and gateway suites, then appropriate full suites.

## Task 2: Separate-account creation dialog

Files: new `frontend/src/features/platform/CreateOperatorSuperadminAction.tsx` and tests; workspace header mount and `UnifiedWorkspacePage.test.tsx`; role browser boundary coverage.

Interface: POST the existing endpoint with `{fullName,email,temporaryPassword,reason}`; response `{userId,fullName,email,role:'OPERATOR_SUPERADMIN'}`. Only Superadmin with `operator-superadmin:create` receives this header action.

- [x] Observe a failed workspace regression for the missing action while retaining exactly the three order nav entries.
- [x] Test password validation, existing-email conflicts, denied access, uncertain responses, duplicate submission protection and confirmation that the creator stays signed in.
- [x] Implement with the existing Modal, accessible labels and theme classes. Clear password state on close/success and unmount on lost role/grant.
- [x] Verify focused Vitest cases, full frontend suite/build and relevant browser cases.

## Task 3: Dev repair, verification and guide

Files: bounded dev verifier/helpers and tests as necessary; codebase Identity/frontend/role/deployment notes and generated inventory.

- [x] Read the exact current bootstrap account state and restore only principal 1 to SUPERADMIN, with audit/session revocation and unchanged password. Do not promote a shared account into the new role again.
- [x] Keep operational acceptance credentials separate from the Superadmin bootstrap credentials. New hosted proof must create a separate owned synthetic Operator Superadmin through Superadmin's API, verify distinct sessions/permissions, then disable the fixture and confirm logout.
- [x] Regenerate/check the route inventory and targeted documentation links; record reviewed commit and observed checks.
- [x] Obtain independent branch review and address material findings.
- [x] Publish, pass required checks and release only to dev. Verify serving digests, account repair, creation and cleanup before claiming completion.

## Execution ledger

- 2026-12-11: User clarified distinct credentials/logins/roles and Superadmin creation. Root workspace retained its pre-existing VS Code edit. Worktree `D:/Projects/ims-wt/separate-platform-accounts` isolates the correction and reuses installed Node dependencies through junctions. Baseline gateway suite passed 131 tests. Creator-authority question is pending; independent dialog/account-separation work can proceed.
- 2026-12-11: User selected Only Superadmin. The workspace regression failed because the creation action was absent; focused form checks initially failed because the component was absent. The implementation reuses Modal/Field styling and a body portal so the sticky filtered header cannot constrain the dialog. No account or session is switched on creation.
- 2026-12-11: Focused frontend checks passed 20 tests and the production build passed with its existing chunk-size warning. Three Identity authorization tests failed in the expected directions (Superadmin refused, Operator Superadmin accepted), and the new exact-route gateway check failed before implementation. Docker Desktop was stopped, so four database tests initially skipped; started Docker and reran them before implementing their guards.
- 2026-12-11: Restored only dev principal 1 to SUPERADMIN through the existing authenticated RBAC operation. Fresh login with the same password confirmed the role, retained order read, denied operational read and revocation of the old session; fresh-session logout also confirmed. Evidence is ignored under `artifacts/operator-superadmin/account-separation-repair-20261211.json`. No new permanent Operator Superadmin credentials have been invented or shared.

- 2026-12-11: Full frontend 910 and gateway 132 checks passed; Identity 247 ran with zero failures/errors and one optional benchmark skip. Fresh build and eight production-bundle role browser cases passed. Shared dev helpers now require explicitly separate operational credentials; 31 Node and 51 PowerShell acceptance checks passed offline. The new verifier creates through Superadmin, never converts/resets users, and owns cleanup through exact nonce and ephemeral sign-in. Legacy journals fail closed.
- 2026-12-11: Ruling: protect generic role assignment/revocation of Superadmin accounts as well as reserved role definitions, because operational administration must not change root authority. The added real database regression failed before its target guard; the final Identity suite is running after correction.

- 2026-12-11: Final Identity suite after generic assignment/revocation guards: 247 run, zero failures/errors, one optional benchmark skipped. Authorization boundary audit and all 10 guarded duplicate-class groups passed. Route/client inventory checks remain current. Independent whole-branch review is in progress.

- 2026-12-11: Desktop/mobile creation screenshots inspected after a focused browser run; the submit action is in the mobile viewport and password state is empty on reopening. Local-link validation checked 595 targets with none missing. Public broadcast policy checks passed 20 offline cases.

- 2026-12-11: Fresh independent whole-branch reviewer found no Critical/Important findings after tracing implementation, callers and tests. Reviewer ran 17 targeted Node checks and `git diff --check`, all passed. Release to dev remains authorized; main/production are excluded.

- 2026-12-11: PR #414 merged to dev as `82d6efe953f33a152643a9e33c84e41f2443d513` after CI 48756751481 and both CodeQL analyses 48756751455 passed at reviewed head `17789480fcc6c386f64c2e90be28ddfc66d9eae5`. Full Linux browser suite passed 126 cases. CI initially classified plan prose as a generic API key; reworded only that prose, preserving scanner policy. Dev release 48757620473 is in progress.

- 2026-12-11: Release attempt 1 passed migration V14, serving digest/readiness verification and smoke on all three changed services, then failed a Rekor signing POST. Retried only the failed job without changing guards. Live readback confirmed all seven dev services latest/ready/100%, with four unchanged. Hosted `role-20261211-a1` passed: root1 created OP fixture184 with independent credentials; six operational reads, three retained root reads, twelve root denials, peer-creation and reserved-role denials; fixture disabled and fresh login 401; root session still 200 after child cleanup; root logout and fresh same-password Superadmin login confirmed. Signing retry and final evidence publication remain.

- 2026-12-11: Release attempt 2 completed successfully, including keyless signing and dev-approval tags. Artifact 16511215876 (created 10:04:42 UTC) archive SHA-256 `cd6a410887cbd688997aa2d4b49e9e977812d349c87c72525424da0fce648e8b` matched after download; all three runtime refs match the hosted-test revisions. First-attempt artifact 16511285172 retains the applied V14 migration proof. Final guide publication is documentation only and will not change application source.
