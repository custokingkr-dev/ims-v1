# Operator Superadmin activation

No existing account is promoted by V13. The delegated dev test-account activation is recorded below; other activations still require exact account preconditions. Before a dev release, obtain the explicitly designated account and an accountable actor/reason. The bounded bootstrap supports an existing active `SUPERADMIN` account with no school/zone binding and exactly one active global Superadmin assignment; it refuses extra assignments, disabled accounts, changed credential versions, mismatched email/IDs and replay.

Pause affected traffic, apply Identity V13 using the migration owner, then inspect the named account's ID, normalized email, primary role, credential version and exact active assignment ID. Do not select an account by inference or change the script's preconditions to force a match. A reviewed alternative is required when the designated account does not meet these bounds.

Use the operator's existing PostgreSQL authentication (`PGPASSFILE`, `PGPASSWORD` or the psql prompt); the script contains no password or environment-specific connection defaults. Supply every connection/account parameter explicitly. The same arguments are used for both steps:

```powershell
$activation = @{
    HostAddress = '<explicit dev database host>'
    Database = '<explicit dev database>'
    DatabaseUser = '<migration owner>'
    UserId = <designated existing account ID>
    Email = '<designated existing account email>'
    ExpectedRole = 'SUPERADMIN'
    ExpectedAssignmentId = <reviewed active global assignment ID>
    ExpectedCredentialVersion = <reviewed credential version>
    ActorUserId = <accountable active actor ID>
    Reason = '<activation ticket and reason>'
}
.\scripts\bootstrap-operator-superadmin.ps1 @activation
# Review the returned account, assignment and session changes, then:
.\scripts\bootstrap-operator-superadmin.ps1 @activation -Apply
```

Dry-run validates the real database preconditions under a transaction and reports the exact proposed changes; it rolls back without changing persistent account, assignment, session or audit rows. Apply changes one named primary role and global assignment, increments its credential version, revokes all its sessions and records `OPERATOR_SUPERADMIN_BOOTSTRAPPED` with actor/reason. A successful second sign-in should issue the distinct role, explicit operational grants and no tenant/operator school binding.

The authenticated ongoing provisioning API is `POST /api/v1/users/provisioning/platform/operator-superadmin`. It requires `OPERATOR_SUPERADMIN`, `user:create`, the existing trusted caller and Identity token; accepts `fullName`, `email`, `temporaryPassword`, `reason`; stamps the actor from the authenticated principal; and creates a new normalized account plus matching global assignment with `PLATFORM_USER_PROVISIONED` audit. It rejects existing emails and tenant bindings. Generic platform role assignment updates the primary role and revokes sessions on a primary-role change; school/zone endpoints reject platform roles. Revoking the current primary platform assignment returns 409: change the primary platform role or disable the account to retain role/assignment consistency.

Deploy the coordinated gateway and owner policy builds before admitting sessions. Drain old revisions that grant unconditional Superadmin authority. A rollback must keep the bounded policy or roll back all affected owners together; a legacy owner alone reopens removed capabilities. Verify new-role operations and Superadmin denials with designated/synthetic dev identities before resuming traffic. Production promotion is outside this change.

Local regression verification uses disposable PostgreSQL: `PlatformRoleIntegrationTest` executes the real SQL dry-run/apply, mismatch and replay checks, and `powershell.exe -NoProfile -ExecutionPolicy Bypass -File scripts/bootstrap-operator-superadmin.test.ps1` checks wrapper arguments/defaults.

Observed locally on 2026-12-10: `.\mvnw.cmd -o -f services/identity-service/pom.xml test --no-transfer-progress` completed with 241 tests, zero failures/errors and one opt-in readiness benchmark skipped because `readiness.benchmark` was unset. The wrapper command above passed all three checks. The migration tests exercised V12 to V13 with a pre-existing Superadmin and confirmed its account/assignment were not promoted; activation/apply tests used synthetic accounts in disposable PostgreSQL only.

Observed dev activation on 2026-12-10: coordinated release `00814e481a51bd87dd09c35a7b091767d3905ecf` passed all seven serving-digest/readiness checks before execution `ims-role-bootstrap-20261210-sc4cf` applied the exact transition for test account ID 1 / former assignment 1 / credential version 0. It revoked 20 sessions and audited the change. Independent read `ims-role-bootstrap-20261210-pmgp4` confirmed active, unscoped OPERATOR_SUPERADMIN, credential version 1 and one global assignment ID 191. Synthetic hosted role acceptance passed; the fixture was disabled, sessions revoked and temporary SQL job deleted. The normalized target email is retained only in ignored local evidence. [Release and acceptance evidence](../../docs/codebase/deployment-evidence.md#operator-superadmin-release-in-dev). Production was not promoted.
