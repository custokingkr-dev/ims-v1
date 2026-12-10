param(
    [Parameter(Mandatory)][string]$HostAddress,
    [Parameter(Mandatory)][string]$Database,
    [Parameter(Mandatory)][string]$DatabaseUser,
    [int]$Port = 5432,
    [Parameter(Mandatory)][long]$UserId,
    [Parameter(Mandatory)][string]$Email,
    [Parameter(Mandatory)][ValidateSet('SUPERADMIN')][string]$ExpectedRole,
    [Parameter(Mandatory)][long]$ExpectedAssignmentId,
    [Parameter(Mandatory)][long]$ExpectedCredentialVersion,
    [Parameter(Mandatory)][long]$ActorUserId,
    [Parameter(Mandatory)][string]$Reason,
    [switch]$Apply,
    [string]$Psql = 'psql'
)
$ErrorActionPreference = 'Stop'
if ($UserId -le 0 -or $ExpectedAssignmentId -le 0 -or $ActorUserId -le 0 -or $ExpectedCredentialVersion -lt 0) {
    throw 'Explicit positive user, assignment and actor IDs and a nonnegative credential version are required.'
}
if ($Email -notmatch '^[^\s@]+@[^\s@]+\.[^\s@]+$') { throw 'A named account email is required.' }
if ($Reason.Trim().Length -lt 5 -or $Reason.Length -gt 1000) { throw 'Reason must be between 5 and 1000 characters.' }
if ($Port -lt 1 -or $Port -gt 65535) { throw 'Port is invalid.' }
foreach ($value in @($HostAddress, $Database, $DatabaseUser)) {
    if ([string]::IsNullOrWhiteSpace($value) -or $value.StartsWith('-')) { throw 'Explicit database connection parameters are required.' }
}
# Authentication uses the operator's existing PGPASSFILE/PGPASSWORD or psql prompt. No credentials are logged or embedded.
$arguments = @('-X', '-h', $HostAddress, '-p', "$Port", '-U', $DatabaseUser, '-d', $Database,
    '-v', 'ON_ERROR_STOP=1', '-v', "target_user_id=$UserId", '-v', "target_email=$($Email.Trim().ToLowerInvariant())",
    '-v', "expected_role=$ExpectedRole", '-v', "expected_assignment_id=$ExpectedAssignmentId",
    '-v', "expected_credential_version=$ExpectedCredentialVersion", '-v', "actor_user_id=$ActorUserId",
    '-v', "reason=$Reason", '-v', "apply=$($Apply.IsPresent.ToString().ToLowerInvariant())",
    '-f', (Join-Path $PSScriptRoot 'bootstrap-operator-superadmin.sql'))
& $Psql @arguments
if ($LASTEXITCODE -ne 0) { throw "Operator Superadmin bootstrap failed (psql exit $LASTEXITCODE)." }
