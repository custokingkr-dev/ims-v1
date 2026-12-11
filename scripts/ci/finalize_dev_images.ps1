#requires -Version 7.0
param(
  [Parameter(Mandatory=$true)][ValidateSet('Sign','Approve')][string]$Stage,
  [string]$ImagesJson='release-evidence/images.json',
  [Parameter(Mandatory=$true)][ValidatePattern('^[a-f0-9]{40}$')][string]$CommitSha,
  [ValidateRange(0,10)][int]$RetryDelaySeconds=5
)
$ErrorActionPreference='Stop'
# Native failures are inspected explicitly so transient signer errors can retry.
$PSNativeCommandUseErrorActionPreference=$false
$registry='asia-south2-docker.pkg.dev/custoking-dev/custoking'
$identity='https://github.com/custokingkr-dev/ims-v1/.github/workflows/build-release.yml@refs/heads/dev'
$issuer='https://token.actions.githubusercontent.com'
$allowed=@('api-gateway','frontend','identity-service','school-core-service','operations-service','platform-service','billing-service')
$images=Get-Content -Raw -LiteralPath $ImagesJson | ConvertFrom-Json
if($images.commit -cne $CommitSha -or $images.environment -cne 'dev' -or $images.registry -cne $registry){throw 'Signing requires this exact dev release manifest.'}
$services=@($images.services)
if($services.Count -lt 1 -or $services.Count -gt 7){throw 'Signing requires one to seven resolved services.'}
$seen=@{}
foreach($entry in $services){
  $name=[string]$entry.service
  if($name -cnotin $allowed -or $seen.ContainsKey($name) -or $entry.image -cne "custoking-$name" -or
      [string]$entry.digest -cnotmatch '^sha256:[a-f0-9]{64}$' -or
      [string]$entry.sourceId -cnotmatch '^[a-f0-9]{64}$' -or
      $entry.sourceTag -cne "src-$($entry.sourceId)" -or
      $entry.immutableRef -cne "$registry/$($entry.image)@$($entry.digest)"){throw 'Invalid dev signing manifest entry.'}
  $seen[$name]=$true
}
function Test-DevSignature([string]$DigestRef){
  & cosign verify --timeout 2m $DigestRef --certificate-identity $identity --certificate-oidc-issuer $issuer --output text *> $null
  $valid=$LASTEXITCODE -eq 0
  $global:LASTEXITCODE=0
  return $valid
}
$output=Split-Path -Parent $ImagesJson
if(-not $output){$output='.'}
if($Stage -eq 'Sign'){
  $records=@()
  foreach($entry in $services){
    $digestRef=[string]$entry.immutableRef
    $reused=Test-DevSignature $digestRef
    $valid=$reused
    for($attempt=1; -not $valid -and $attempt -le 3; $attempt++){
      & cosign sign --yes --timeout 2m $digestRef
      $signExit=$LASTEXITCODE
      $global:LASTEXITCODE=0
      if($signExit -eq 0){$valid=Test-DevSignature $digestRef}
      if(-not $valid -and $attempt -lt 3){
        Write-Host "Signing attempt $attempt failed for $($entry.service); retrying."
        Start-Sleep -Seconds ($RetryDelaySeconds*$attempt)
      }
    }
    if(-not $valid){throw "Could not verify a dev-workflow signature for $($entry.service) after three attempts. Approval remains blocked."}
    $records+=@{service=[string]$entry.service;image=$digestRef;reused=$reused}
  }
  @{commit=$CommitSha;identity=$identity;issuer=$issuer;checkedAtUtc=(Get-Date).ToUniversalTime().ToString('o');services=$records} |
    ConvertTo-Json -Depth 8 | Set-Content -LiteralPath (Join-Path $output 'dev-signatures.json')
} else {
  # Verify the complete set before creating any approval tags, including on recovery.
  foreach($entry in $services){if(-not (Test-DevSignature ([string]$entry.immutableRef))){throw 'Unsigned or wrong-identity digest cannot receive dev approval.'}}
  $approvals=@()
  foreach($entry in $services){
    $approvalRef="$registry/$($entry.image):dev-approved-$($entry.sourceTag)"
    $existing=@(& gcloud artifacts docker images describe $approvalRef '--format=value(image_summary.digest)' 2>$null)
    $describeExit=$LASTEXITCODE
    $global:LASTEXITCODE=0
    $existingDigest=($existing -join "`n").Trim()
    if($describeExit -eq 0){
      if($existingDigest -cne [string]$entry.digest){throw "Approval tag conflict for $($entry.service)."}
    } else {
      & gcloud artifacts docker tags add $entry.immutableRef $approvalRef --quiet
      if($LASTEXITCODE -ne 0){throw "Could not approve the exact digest for $($entry.service)."}
    }
    $approvals+=@{service=[string]$entry.service;sourceId=[string]$entry.sourceId;image=[string]$entry.immutableRef;approvalTag=$approvalRef}
  }
  @{commit=$CommitSha;approvedAtUtc=(Get-Date).ToUniversalTime().ToString('o');services=$approvals} |
    ConvertTo-Json -Depth 8 | Set-Content -LiteralPath (Join-Path $output 'dev-approvals.json')
}
