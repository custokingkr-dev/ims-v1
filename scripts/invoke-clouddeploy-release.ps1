param(
  [Parameter(Mandatory = $true)]
  [string]$ProjectId,

  [Parameter(Mandatory = $true)]
  [string]$Region,

  [Parameter(Mandatory = $true)]
  [ValidateSet("dev", "prod")]
  [string]$Environment,

  [Parameter(Mandatory = $true)]
  [ValidatePattern('^[0-9a-f]{40}$')]
  [string]$CommitSha,

  [Parameter(Mandatory = $true)]
  [string]$RunAttempt,

  [Parameter(Mandatory = $true)]
  [string]$ImagesJson,

  [string]$SourceStagingDir = $env:CLOUD_DEPLOY_SOURCE_STAGING_DIR,

  [string]$OutputPath = "release-evidence/deployment.json",

  [switch]$WaitForRollout,

  [switch]$AutoAdvanceCanary,

  [int]$RolloutTimeoutMinutes = 45,

  # Default preserves serial operator invocations. The governed workflow opts
  # into two independent backend services at a time, never parallel gateways.
  [ValidateRange(1, 2)]
  [int]$MaxParallelRollouts = 1
)

$ErrorActionPreference = "Stop"
$GcloudCommand = if ($env:OS -eq "Windows_NT") { "gcloud.cmd" } else { "gcloud" }

if (-not (Test-Path -LiteralPath $ImagesJson)) {
  throw "Release image evidence not found: $ImagesJson"
}
if ([string]::IsNullOrWhiteSpace($SourceStagingDir) -or $SourceStagingDir -notmatch '^gs://[^/]+(?:/.+)?$') {
  throw "SourceStagingDir must be an explicit gs:// staging directory; automatic bucket discovery is not allowed."
}

$repoRoot = Resolve-Path (Join-Path $PSScriptRoot "..")
$skaffoldFile = Join-Path $repoRoot "deploy/skaffold.yaml"
$images = @((Get-Content -Raw -Path $ImagesJson | ConvertFrom-Json).services)
$releaseOrder = @(
  "api-gateway",
  "identity-service",
  "frontend",
  "school-core-service",
  "operations-service",
  "billing-service",
  "platform-service"
)
$byService = @{}
foreach ($image in $images) {
  if ([string]$image.service -notin $releaseOrder -or $byService.ContainsKey([string]$image.service)) {
    throw "Unknown or duplicate release service: $($image.service)"
  }
  $byService[[string]$image.service] = $image
}
if ($images.Count -eq 0) { throw "Release image evidence must contain at least one service." }
if (-not $WaitForRollout -and @($images | Where-Object {
  $_.service -in @('api-gateway','identity-service','school-core-service','operations-service','billing-service','platform-service')
}).Count -gt 0) {
  throw 'Carrier/backend releases require -WaitForRollout to preserve readiness before dependent services.'
}
if ($MaxParallelRollouts -gt 1 -and -not $WaitForRollout) {
  throw "Parallel rollout groups require WaitForRollout to enforce dependency barriers."
}

$shortSha = $CommitSha.Substring(0, [Math]::Min(12, $CommitSha.Length))
$releaseId = ("rel-{0}-{1}-{2}" -f $Environment, $shortSha, $RunAttempt).ToLowerInvariant()
$deployments = @()

function Write-DeploymentEvidence {
  $outputDirectory = Split-Path -Parent $OutputPath
  if ($outputDirectory) {
    New-Item -ItemType Directory -Force -Path $outputDirectory | Out-Null
  }

  [ordered]@{
    mode = "cloud-deploy"
    environment = $Environment
    createdAtUtc = (Get-Date).ToUniversalTime().ToString("o")
    services = $deployments
  } | ConvertTo-Json -Depth 10 | Set-Content -Path $OutputPath
}

# When both approval components change, Operations must finish accepting the
# stage precondition before Platform starts issuing decisions for it.
$backendGroups = if ($byService.ContainsKey('operations-service') -and $byService.ContainsKey('platform-service')) {
  @{ services = @('operations-service', 'billing-service') }
  @{ services = @('platform-service') }
} else {
  @{ services = @('operations-service', 'billing-service', 'platform-service') }
}
$groups = @(
  @{ services = @('api-gateway') },
  @{ services = @('identity-service') },
  @{ services = @('frontend') },
  @{ services = @('school-core-service') }
) + @($backendGroups)
# Install the gateway carrier, identity and browser support before their dependent services.
foreach ($group in $groups) {
  $selected = @($group.services | Where-Object { $byService.ContainsKey($_) })
  for ($offset = 0; $offset -lt $selected.Count; $offset += $MaxParallelRollouts) {
    $wave = @($selected | Select-Object -Skip $offset -First $MaxParallelRollouts)
    $waveDeployments = @()
    foreach ($service in $wave) {
      $image = $byService[$service]
      if (-not $image) {
        continue
      }

      $pipeline = "custoking-$service-$Environment"
      if ($service -in @('identity-service','school-core-service','operations-service','platform-service','billing-service')) {
        $migrationImage = if ($image.PSObject.Properties.Name -contains 'runtimeRef' -and $image.runtimeRef) { [string]$image.runtimeRef } else { [string]$image.immutableRef }
        & (Join-Path $PSScriptRoot 'invoke-service-migration-job.ps1') -ProjectId $ProjectId -Region $Region -Environment $Environment -Service $service -ImageRef $migrationImage -CommitSha $CommitSha -ConfigSource CloudDeploy -OutputDirectory (Join-Path (Split-Path -Parent $OutputPath) 'migrations') | Out-Null
      }
      $deployment = [ordered]@{
        service = $service
        cloudRunService = "custoking-$service-$Environment"
        image = $image.immutableRef
        pipeline = $pipeline
        release = $releaseId
        target = "$service-$Environment"
        rollout = $null
        status = "create-requested"
      }
      $deployments += $deployment
      # Journal intent before a remote create: a lost response must still leave
      # the exact release name to inspect, never invite a blind retry.
      Write-DeploymentEvidence
      Write-Host "Creating Cloud Deploy release $pipeline/$releaseId."
      $createArguments = @(
        "deploy"
        "releases"
        "create"
        $releaseId
        "--project=$ProjectId"
        "--region=$Region"
        "--delivery-pipeline=$pipeline"
        "--to-target=$service-$Environment"
        "--skaffold-file=$skaffoldFile"
        "--images=$($image.image)=$($image.immutableRef)"
        "--deploy-parameters=git_sha=$CommitSha"
        "--quiet"
      )
      $createArguments += "--gcs-source-staging-dir=$($SourceStagingDir.TrimEnd('/'))/$releaseId/$service"

      & $GcloudCommand @createArguments
      if ($LASTEXITCODE -ne 0) {
        throw "Could not create Cloud Deploy release $pipeline/$releaseId."
      }

      $rawRollout = & $GcloudCommand deploy rollouts list `
        "--project=$ProjectId" `
        "--region=$Region" `
        "--delivery-pipeline=$pipeline" `
        "--release=$releaseId" `
        --limit=1 `
        --format="value(name)"
      $rollout = ($rawRollout -join "").Trim()
      if ($LASTEXITCODE -ne 0 -or [string]::IsNullOrWhiteSpace($rollout)) {
        throw "Cloud Deploy release $pipeline/$releaseId did not create an initial rollout."
      }

      $deployment.rollout = $rollout.Split("/")[-1]
      $deployment.status = "submitted"
      $waveDeployments += $deployment

      # Persist after every release so failed jobs retain actionable rollout evidence.
      Write-DeploymentEvidence

    }
    if ($WaitForRollout -and $waveDeployments.Count -gt 0) {
      $waitArguments = @{
        ProjectId = $ProjectId
        Region = $Region
        Rollouts = $waveDeployments
        TimeoutMinutes = $RolloutTimeoutMinutes
      }
      if ($AutoAdvanceCanary) {
        $waitArguments.AutoAdvanceCanary = $true
      }

      & (Join-Path $PSScriptRoot "wait-clouddeploy-rollout-group.ps1") @waitArguments
      foreach ($completed in $waveDeployments) { $completed.status = "succeeded" }
      Write-DeploymentEvidence
    }
  }
}

Write-DeploymentEvidence

Write-Host "Created Cloud Deploy releases for $($deployments.Count) service(s)."
