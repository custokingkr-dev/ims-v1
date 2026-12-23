$ErrorActionPreference = 'Stop'
$runner = Join-Path $PSScriptRoot 'bootstrap-operator-superadmin.ps1'
$testDirectory = Join-Path ([IO.Path]::GetTempPath()) ('ims-bootstrap-test-' + [Guid]::NewGuid().ToString('N'))
New-Item -ItemType Directory -Path $testDirectory | Out-Null
$fixture = Join-Path $testDirectory 'psql-fixture.ps1'
$capture = Join-Path $testDirectory 'arguments.json'
$previousCapture = $env:IMS_BOOTSTRAP_TEST_CAPTURE
try {
    $env:IMS_BOOTSTRAP_TEST_CAPTURE = $capture
    Set-Content -LiteralPath $fixture -Value @'
$args | ConvertTo-Json -Compress | Set-Content -LiteralPath $env:IMS_BOOTSTRAP_TEST_CAPTURE
$global:LASTEXITCODE = 0
'@
    $parameters = @{
        HostAddress = 'localhost'; Database = 'synthetic_identity'; DatabaseUser = 'synthetic_owner'
        UserId = 17; Email = 'Named.Account@Example.com'; ExpectedRole = 'SUPERADMIN'; ExpectedAssignmentId = 41
        ExpectedCredentialVersion = 0; ActorUserId = 9; Reason = "named activation 'quoted'; SELECT is literal"; Psql = $fixture
    }
    & $runner @parameters
    $received = Get-Content -LiteralPath $capture -Raw | ConvertFrom-Json
    foreach ($value in @('apply=false', 'target_user_id=17', 'target_email=named.account@example.com',
            'expected_role=SUPERADMIN', 'expected_assignment_id=41', 'expected_credential_version=0', 'actor_user_id=9',
            "reason=named activation 'quoted'; SELECT is literal")) {
        if ($received -cnotcontains $value) { throw "Expected exact psql argument: $value; received $($received -join '|')" }
    }
    & $runner @parameters -Apply
    $received = Get-Content -LiteralPath $capture -Raw | ConvertFrom-Json
    if ($received -cnotcontains 'apply=true') { throw 'Explicit Apply was not forwarded.' }
    $parameters.Email = 'missing-account'
    $rejected = $false
    try { & $runner @parameters } catch { $rejected = $_.Exception.Message -match 'named account email' }
    if (-not $rejected) { throw 'Unnamed account was not rejected.' }
    Write-Output '3 bootstrap wrapper checks passed: default dry-run, explicit apply, invalid account refusal.'
} finally {
    $env:IMS_BOOTSTRAP_TEST_CAPTURE = $previousCapture
    foreach ($path in @($fixture, $capture)) { if (Test-Path -LiteralPath $path) { Remove-Item -LiteralPath $path } }
    Remove-Item -LiteralPath $testDirectory
}
