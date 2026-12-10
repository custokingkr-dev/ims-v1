# Operator Superadmin activation

No existing account is promoted by V13. Hosted activation has not been performed. Before a dev release, obtain the explicitly designated account and an accountable actor/reason. The bounded bootstrap supports an existing active `SUPERADMIN` account with no school/zone binding and exactly one active global Superadmin assignment; it refuses extra assignments, disabled accounts, changed credential versions, mismatched email/IDs and replay.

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

Verification uses disposable PostgreSQL, never hosted accounts: `PlatformRoleIntegrationTest` executes the real SQL dry-run/apply, mismatch and replay checks, and `powershell.exe -NoProfile -ExecutionPolicy Bypass -File scripts/bootstrap-operator-superadmin.test.ps1` checks wrapper arguments/defaults.

Observed locally on 2026-12-10: `.\mvnw.cmd -o -f services/identity-service/pom.xml test --no-transfer-progress` completed with 241 tests, zero failures/errors and one opt-in readiness benchmark skipped because `readiness.benchmark` was unset. The wrapper command above passed all three checks. The migration tests exercised V12 to V13 with a pre-existing Superadmin and confirmed its account/assignment were not promoted; activation/apply tests used synthetic accounts in disposable PostgreSQL only.
