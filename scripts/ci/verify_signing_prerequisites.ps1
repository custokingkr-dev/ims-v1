#requires -Version 7.0
param(
  [string]$ImagesJson='release-evidence/images.json',
  [string]$SourceEvidence='release-evidence/signing-recovery-source.json',
  [string]$OutputPath='release-evidence/recovery-services-smoke.json',
  [string]$GcloudExecutable=''
)
$ErrorActionPreference='Stop'
$PSNativeCommandUseErrorActionPreference=$false
$manifest=Get-Content -Raw -LiteralPath $ImagesJson | ConvertFrom-Json
$source=Get-Content -Raw -LiteralPath $SourceEvidence | ConvertFrom-Json
$allowed=@('api-gateway','frontend','identity-service','school-core-service','operations-service','platform-service','billing-service')
$expected=@{}
foreach($entry in @($manifest.services)){
  $name=[string]$entry.service
  $revision=[string]$source.servingRevisions.$name
  if($name -cnotin $allowed -or $expected.ContainsKey("custoking-$name-dev") -or
      $revision.Length -gt 63 -or $revision -cnotmatch ('^custoking-'+[regex]::Escape($name)+'-dev-[a-z0-9][a-z0-9-]*$')){
    throw 'Invalid prior serving revision evidence.'
  }
  $expected["custoking-$name-dev"]=$revision
}
if($manifest.environment -cne 'dev' -or $expected.Count -lt 1 -or $expected.Count -gt 7 -or
    @($source.servingRevisions.PSObject.Properties).Count -ne $expected.Count){throw 'Recovery requires the exact prior dev service set.'}
if(-not $GcloudExecutable){
  $command=if($env:OS -eq 'Windows_NT'){'gcloud.cmd'}else{'gcloud'}
  $GcloudExecutable=@(Get-Command $command -CommandType Application -ErrorAction Stop)[0].Source
}
$recoveryContext=@{Executable=$GcloudExecutable;Expected=$expected}
$readOnlyCommand={
  $arguments=@($args)
  $context=$recoveryContext
  if($arguments.Count -ne 7 -or $arguments[0] -cne 'run' -or $arguments[2] -cne 'describe' -or
      $arguments[1] -cnotin @('services','revisions') -or $arguments[4] -cne '--project=custoking-dev' -or
      $arguments[5] -cne '--region=asia-south2' -or $arguments[6] -cne '--format=json'){
    throw 'Signing recovery permits only fixed dev metadata reads; traffic repair and deployment are forbidden.'
  }
  if(($arguments[1] -ceq 'services' -and -not $context.Expected.ContainsKey([string]$arguments[3])) -or
      ($arguments[1] -ceq 'revisions' -and $arguments[3] -cnotin $context.Expected.Values)){
    throw 'Recovery metadata read is outside the prior verified service set.'
  }
  $raw=@(& $context.Executable @arguments 2>$null)
  $nativeExit=$LASTEXITCODE
  $global:LASTEXITCODE=0
  if($nativeExit -ne 0){throw 'Read-only recovery metadata query failed.'}
  if($arguments[1] -ceq 'services'){
    $observed=($raw -join "`n") | ConvertFrom-Json
    $revision=[string]$context.Expected[[string]$arguments[3]]
    $primary=@($observed.status.traffic | Where-Object { [int]$_.percent -gt 0 })
    $latest=@($observed.spec.traffic | Where-Object { $_.latestRevision -eq $true -and [int]$_.percent -eq 100 })
    if($observed.status.latestCreatedRevisionName -cne $revision -or $observed.status.latestReadyRevisionName -cne $revision -or
        $primary.Count -ne 1 -or $primary[0].revisionName -cne $revision -or [int]$primary[0].percent -ne 100 -or $latest.Count -ne 1){
      throw 'Serving revisions or traffic changed since the verified release; signing recovery cannot repair them.'
    }
  }
  $raw
}.GetNewClosure()
Set-Item -Path Function:gcloud -Value $readOnlyCommand
Set-Item -Path Function:gcloud.cmd -Value $readOnlyCommand
# Execute only the current checked-in verifier, never downloaded artifact code.
& (Join-Path (Split-Path -Parent $PSScriptRoot) 'verify-cloudrun-release.ps1') -ProjectId custoking-dev -Region asia-south2 -Environment dev -ImagesJson $ImagesJson -OutputPath $OutputPath -TimeoutMinutes 2 -PollSeconds 2
