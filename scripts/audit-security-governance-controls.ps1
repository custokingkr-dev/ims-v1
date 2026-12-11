param(
  [string]$ReadinessAudit = "scripts/audit-security-governance-readiness.ps1",
  [string]$GovernanceConfigurator = "scripts/configure-security-governance-controls.ps1",
  [string]$GitHubExactCheckVerifier = "scripts/verify-github-governance-checks.py",
  [string]$GitHubExactCheckVerifierTest = "scripts/tests/test_verify_github_governance_checks.py",
  [string]$GcpGovernanceWorkflow = ".github/workflows/gcp-governance-audit.yml",
  [string]$GcpAssetDriftAudit = "scripts/export-gcp-asset-drift.py",
  [string]$GcpAssetDriftTest = "scripts/tests/test_export_gcp_asset_drift.py",
  [string]$GcpObservabilityAudit = "scripts/audit-gcp-observability.py",
  [string]$GcpObservabilityTest = "scripts/tests/test_audit_gcp_observability.py",
  [string]$GcpAssetBaseline = "deploy/gcp/governance/cloud-assets-prod.baseline.json",
  [string]$GcpGovernanceEnablement = "deploy/gcp/governance/gcp-governance-audit-enablement.json",
  [string]$GcpGovernanceEnablementValidator = "scripts/validate-gcp-governance-audit-enablement.py",
  [string]$GcpGovernanceEnablementTest = "scripts/tests/test_validate_gcp_governance_audit_enablement.py",
  [string]$RuntimeConfigurator = "scripts/configure-runtime-service-accounts.ps1",
  [string]$ReportingConfigurator = "scripts/configure-reporting-pubsub-push-oidc.ps1",
  [string]$SecretRotationAudit = "scripts/audit-secret-rotation-policy.ps1",
  [string]$SecretRotationPolicy = "deploy/gcp/secret-rotation-policy.json",
  [string]$RecoveryBucketRole = "deploy/gcp/recovery-bucket-iam-operator-role.yaml",
  [string]$CloudDeployDevTargets = "deploy/clouddeploy/targets-dev.yaml",
  [string]$CloudDeployProdTargets = "deploy/clouddeploy/targets-prod.yaml",
  [string]$CloudDeployRenderer = "scripts/render-clouddeploy-targets.ps1",
  [string]$CloudDeployPipelineRenderer = "scripts/render-clouddeploy-pipelines.ps1",
  [string]$AffectedResolver = "scripts/resolve-affected-ci-targets.ps1",
  [string]$BuildReleaseWorkflow = ".github/workflows/build-release.yml",
  [string]$ReleaseImageResolver = "scripts/resolve-release-images.ps1",
  [string]$ReleaseImageWorker = "scripts/resolve-release-image-worker.ps1",
  [string]$CiWorkflow = ".github/workflows/ci-pr.yml",
  [string]$DetectWorkflow = ".github/workflows/_detect-changes.yml",
  [string]$ConfigWorkflow = ".github/workflows/reconcile-deployment-config.yml",
  [string]$RollbackWorkflow = ".github/workflows/rollback.yml",
  [string]$RecoveryWorkflow = ".github/workflows/recovery-drill.yml",
  [string]$RestoreDrillScript = "scripts/invoke-cloudsql-restore-drill.ps1",
  [string]$RecoveryPrerequisiteAudit = "scripts/audit-cloudsql-recovery-prerequisites.ps1",
  [string]$DeadLetterReplayScript = "scripts/replay-pubsub-dead-letter.ps1",
  [string]$AsyncSchedulerConfigurator = "scripts/configure-async-relay-scheduler.ps1",
  [string]$NotificationResilienceConfigurator = "scripts/configure-notification-pubsub-push-oidc.ps1",
  [string]$ReportingResilienceConfigurator = "scripts/configure-reporting-pubsub-resilience.ps1",
  [string]$ScaleFixtureScript = "scripts/invoke-scale-fixture.ps1",
  [string]$LoadCertificationScript = "scripts/invoke-dev-load-certification.ps1",
  [string]$CloudSqlTransportAudit = "scripts/audit-cloudsql-transport-security.ps1",
  [string]$CloudSqlTransportSql = "scripts/audit-cloudsql-transport-security.sql",
  [string]$CloudSqlTransportCapture = "scripts/capture-cloudsql-transport-evidence.ps1",
  [string]$CicdTerraform = "infra/terraform/cicd/main.tf",
  [string]$DependabotConfig = ".github/dependabot.yml",
  [string]$CodeQlWorkflow = ".github/workflows/codeql-analysis.yml",
  [string]$ContainerWorkflow = ".github/workflows/security-scan.yml",
  [string]$Msg91Provider = "services/platform-service/src/main/java/com/custoking/ims/platformservice/infrastructure/Msg91NotificationDeliveryProvider.java",
  [string]$LiveProvider = "services/platform-service/src/main/java/com/custoking/ims/platformservice/infrastructure/Msg91BroadcastLiveProvider.java",
  [string]$LiveWorker = "services/platform-service/src/main/java/com/custoking/ims/platformservice/application/BroadcastLiveWorker.java",
  [string]$LiveLedger = "services/platform-service/src/main/java/com/custoking/ims/platformservice/persistence/BroadcastLiveRepository.java",
  [string]$LiveReports = "services/platform-service/src/main/java/com/custoking/ims/platformservice/api/Msg91BroadcastReportController.java",
  [string]$ReportBodyReader = "services/platform-service/src/main/java/com/custoking/ims/platformservice/api/internal/AsyncNotificationReportBody.java",
  [string]$LiveConfiguration = "services/platform-service/src/main/java/com/custoking/ims/platformservice/application/LiveBroadcastConfiguration.java",
  [string]$PlatformApplicationConfig = "services/platform-service/src/main/resources/application.yml",
  [string]$PlatformCloudRunManifest = "deploy/cloudrun/platform-service.yaml",
  [string]$NotificationConsentEvidence = "docs/NOTIFICATION-CONSENT-ENFORCEMENT-2026-08-24.md"
)

$ErrorActionPreference = "Stop"
$repoRoot = Resolve-Path (Join-Path $PSScriptRoot "..")
$paths = @($ReadinessAudit, $GovernanceConfigurator, $GitHubExactCheckVerifier,
  $GitHubExactCheckVerifierTest, $GcpGovernanceWorkflow, $GcpAssetDriftAudit,
  $GcpAssetDriftTest, $GcpObservabilityAudit, $GcpObservabilityTest, $GcpAssetBaseline,
  $GcpGovernanceEnablement, $GcpGovernanceEnablementValidator, $GcpGovernanceEnablementTest,
  $RuntimeConfigurator,
  $ReportingConfigurator, $SecretRotationAudit, $SecretRotationPolicy, $RecoveryBucketRole,
  $CloudDeployDevTargets, $CloudDeployProdTargets, $CloudDeployRenderer,
  $CloudDeployPipelineRenderer, $AffectedResolver,
  $BuildReleaseWorkflow, $ReleaseImageResolver, $ReleaseImageWorker, $CiWorkflow, $DetectWorkflow, $ConfigWorkflow, $RollbackWorkflow,
  $RecoveryWorkflow, $RestoreDrillScript, $RecoveryPrerequisiteAudit, $CloudSqlTransportAudit, $CloudSqlTransportSql,
  $CloudSqlTransportCapture, $DeadLetterReplayScript, $AsyncSchedulerConfigurator,
  $NotificationResilienceConfigurator, $ReportingResilienceConfigurator,
  $ScaleFixtureScript, $LoadCertificationScript,
  $CicdTerraform, $DependabotConfig, $CodeQlWorkflow,
  $ContainerWorkflow, $Msg91Provider, $LiveProvider, $LiveWorker, $LiveLedger, $LiveReports, $ReportBodyReader, $LiveConfiguration, $PlatformApplicationConfig,
  $PlatformCloudRunManifest, $NotificationConsentEvidence)
$contents = @{}
foreach ($relative in $paths) {
  $path = Join-Path $repoRoot $relative
  if (-not (Test-Path -LiteralPath $path)) {
    throw "Missing security governance control: $relative"
  }
  $contents[$relative] = Get-Content -Raw -LiteralPath $path
}

$violations = New-Object System.Collections.Generic.List[string]
function Require-Text {
  param([string]$File, [string[]]$Required)
  foreach ($needle in $Required) {
    if (-not $contents[$File].Contains($needle)) {
      $violations.Add("$File missing required control: $needle") | Out-Null
    }
  }
}

Require-Text $ReadinessAudit @(
  "get-iam-policy",
  "workload-identity-pools providers describe",
  "ims-reporting-service-push-prod",
  "hasQueryString",
  "code-scanning/alerts",
  "withoutRotationSchedule",
  "cloudArmorPolicyCount",
  "Cloud Deploy targets still use default compute"
)
if ($contents[$ReadinessAudit].Contains("secrets versions access")) {
  $violations.Add("Readiness audit must not access secret payloads.") | Out-Null
}

Require-Text $GovernanceConfigurator @(
  "AllowExternalMutation",
  "ApplyGitHub",
  "ApplyWorkloadIdentity",
  "repository_id",
  "repository_owner_id",
  "workflow_ref",
  "deny-wrong-repository-id",
  "deny-wrong-owner-id",
  "deny-feature-ref",
  "deny-unlisted-workflow",
  "deny-mismatched-ref-and-workflow-ref",
  "deny-prod-release-identity-from-dev",
  "deny-dev-release-identity-from-main",
  "deny-prod-rollback-identity-from-dev",
  "deny-dev-rollback-identity-from-main",
  "deny-prod-config-identity-from-dev",
  "deny-dev-config-identity-from-main",
  "deny-recovery-identity-from-dev",
  "allow-governance-auditor-from-main",
  "deny-governance-auditor-from-dev",
  ".github/workflows/gcp-governance-audit.yml@refs/heads/main",
  "refs/heads/main",
  "refs/heads/dev",
  'devEnvironmentBranchPolicy = @("dev")',
  "required_approving_review_count",
  "analyze (java-kotlin)",
  "analyze (javascript-typescript)",
  "required_conversation_resolution",
  "Validate every production-environment invariant before making any external change"
)

Require-Text $GitHubExactCheckVerifier @(
  "Immutable 40-character commit SHA",
  "filter=latest&per_page=100",
  "required_status_checks",
  "strict_required_status_checks_policy",
  'ruleset.get("enforcement") != "active"',
  "unexpected required contexts",
  '"readOnly": True'
)
Require-Text $GitHubExactCheckVerifierTest @(
  "test_classic_and_active_ruleset_exact_contexts_are_ready",
  "test_missing_failed_and_mistyped_contexts_fail_closed",
  "test_excluded_or_evaluate_rulesets_do_not_count_as_enforcement",
  "test_unsupported_ruleset_pattern_fails_closed",
  "test_cli_requires_immutable_sha_and_fixture_path_never_calls_github"
)

Require-Text $GcpGovernanceWorkflow @(
  'activation-gate:',
  'Validate staged activation before requesting any cloud credential',
  'GCP_GOVERNANCE_AUDIT_ENABLED',
  'needs: activation-gate',
  "if: needs.activation-gate.outputs.enabled == 'true'",
  'GCP_PROJECT_ID: custoking-prod',
  'GCP_REGION: asia-south2',
  'GOVERNANCE_AUDITOR_SERVICE_ACCOUNT',
  'GCP governance audit is restricted to refs/heads/main',
  'google-github-actions/auth@7c6bc770dae815cd3e89ee6cdf493a5fab2cc093',
  'google-github-actions/setup-gcloud@aa5489c8933f4cc7a4f7d45035b3b1440c9c10db',
  '--require-reviewed-baseline',
  '--redact-assets',
  '--fail-on-drift',
  'audit-gcp-observability.py',
  'ASSET_OUTCOME',
  'MONITORING_OUTCOME',
  'never update the baseline automatically'
)
$activationGateIndex = $contents[$GcpGovernanceWorkflow].IndexOf('activation-gate:')
$readOnlyJobIndex = $contents[$GcpGovernanceWorkflow].IndexOf('read-only-governance:')
$cloudAuthenticationIndex = $contents[$GcpGovernanceWorkflow].IndexOf('google-github-actions/auth@')
if ($activationGateIndex -lt 0 -or $readOnlyJobIndex -lt 0 -or $cloudAuthenticationIndex -lt 0 -or
    $activationGateIndex -gt $readOnlyJobIndex -or $readOnlyJobIndex -gt $cloudAuthenticationIndex) {
  $violations.Add("GCP governance activation gate must execute before cloud authentication.") | Out-Null
} else {
  $activationJob = $contents[$GcpGovernanceWorkflow].Substring(
    $activationGateIndex,
    $readOnlyJobIndex - $activationGateIndex
  )
  if ($activationJob.Contains('id-token: write') -or
      $activationJob.Contains('google-github-actions/auth@') -or
      $activationJob.Contains('google-github-actions/setup-gcloud@')) {
    $violations.Add("GCP governance activation gate must remain credential-free.") | Out-Null
  }
}
if ($contents[$GcpGovernanceWorkflow] -match '(?m)^\s*environment\s*:') {
  $violations.Add("Read-only GCP governance audit must not enter a deployment Environment.") | Out-Null
}
foreach ($forbiddenMutation in @(
    'gcloud\s+.*\b(create|delete|deploy|update|set-iam-policy|services\s+enable)\b',
    'terraform\s+(apply|destroy|import)',
    '--write-baseline-candidate'
  )) {
  if ($contents[$GcpGovernanceWorkflow] -match $forbiddenMutation) {
    $violations.Add("Read-only GCP governance workflow contains forbidden mutation pattern: $forbiddenMutation") | Out-Null
  }
}
Require-Text $GcpAssetDriftAudit @(
  '"status": "candidate"',
  '--require-reviewed-baseline',
  '--redact-assets',
  'Ignore policy comes only from the reviewed baseline',
  'driftDetected'
)
Require-Text $GcpAssetDriftTest @(
  'test_reviewed_manifest_redacts_names_and_fails_on_unexplained_drift',
  'test_candidate_baseline_is_rejected_by_scheduled_gate'
)
Require-Text $GcpObservabilityAudit @('filterQueryErrors', 'missingResourceReferences')
Require-Text $GcpObservabilityTest @('test_monitoring_query_error_fails_closed')
Require-Text $GcpAssetBaseline @(
  '"baselineVersion": 1',
  '"status": "approved"',
  '"projectId": "custoking-prod"',
  '"reviewReference":',
  '"assetDigestSha256":',
  '"ignoredAssetTypes":'
)
Require-Text $GcpGovernanceEnablement @(
  '"configVersion": 1',
  '"enabled": false',
  '"status": "disabled-pending-post-provision-baseline"',
  '"projectId": "custoking-prod"',
  '"baselinePath": "deploy/gcp/governance/cloud-assets-prod.baseline.json"',
  '"iam.googleapis.com/Role": 2',
  '"iam.googleapis.com/ServiceAccount": 23'
)
Require-Text $GcpGovernanceEnablementValidator @(
  "Repository enable flag is true before the post-provision baseline/config review is approved",
  "Enablement config digest does not match the approved baseline",
  "Approved baseline predates required provisioned asset count",
  '"enabled": repository_enabled'
)
Require-Text $GcpGovernanceEnablementTest @(
  'test_checked_in_state_is_safely_disabled',
  'test_premature_repository_flag_fails_before_authentication',
  'test_activation_rejects_pre_provision_baseline_counts',
  'test_post_provision_count_contract_cannot_be_lowered',
  'test_dual_approval_gate_enables_only_after_post_provision_baseline'
)
Require-Text $CiWorkflow @('test_validate_gcp_governance_audit_enablement')

Require-Text $CiWorkflow @(
  'promotion-source-policy:',
  'fetch-depth: 0',
  'Enforce application promotion and automation-only exception',
  'python3 scripts/ci/promotion.py',
  'codeql-java:',
  'codeql-javascript:',
  'name: analyze (java-kotlin)',
  'name: analyze (javascript-typescript)',
  'needs: [promotion-source-policy, detect, duplicate-class-drift'
)
$promotionPolicy = "scripts/ci/promotion.py"
$contents[$promotionPolicy] = Get-Content -Raw -LiteralPath (Join-Path $repoRoot $promotionPolicy)
Require-Text $promotionPolicy @(
  "base != 'main' or same_repo",
  "head == 'dev'",
  "head.startswith('ci/') and automation_only(files)",
  "pr['head']['repo']['full_name'] == pr['base']['repo']['full_name']"
)
if ($contents[$BuildReleaseWorkflow] -match '(?m)^\s*packages:\s*write\s*$') {
  $violations.Add("GCP image builds must not retain the unused GitHub Packages write permission.") | Out-Null
}
$governancePreflightIndex = $contents[$GovernanceConfigurator].IndexOf(
  'if ($applyEnvironmentPolicyRequested)'
)
$governanceMutationIndex = $contents[$GovernanceConfigurator].IndexOf('if ($ApplyWorkloadIdentity)')
if ($governancePreflightIndex -lt 0 -or $governanceMutationIndex -lt 0 -or
    $governancePreflightIndex -gt $governanceMutationIndex) {
  $violations.Add("Governance configuration must validate production Environment invariants before any WIF/GitHub mutation.") | Out-Null
}

Require-Text $Msg91Provider @(
  "LIVE_DELIVERY_BLOCK_MESSAGE",
  "an authenticated current-consent revalidation mechanism",
  "idempotency contract must be implemented",
  "throw liveDeliveryBlocked();",
  # Provider correlation must preserve retry identity without passing internal IDs whose
  # punctuation/length violate MSG91's format. Behavioral coverage lives in the provider tests.
  'body.put("CRQID", correlationId(request.eventId()))'
)
$msg91HasLiveDispatch = $contents[$Msg91Provider].Contains('.header("authkey"') -or $contents[$Msg91Provider].Contains('.retrieve().toBodilessEntity()')
if ($msg91HasLiveDispatch) {
  $violations.Add("MSG91 provider must not contain a live HTTP dispatch path while consent revalidation and provider idempotency are unresolved.") | Out-Null
}
Require-Text $PlatformApplicationConfig @(
  'provider: ${NOTIFICATION_DELIVERY_PROVIDER:logging}',
  'dry-run: ${MSG91_DRY_RUN:true}',
  'enabled: ${BROADCAST_LIVE_ENABLED:false}',
  'sender-verified: ${BROADCAST_LIVE_SENDER_VERIFIED:false}',
  'template-verified: ${BROADCAST_LIVE_EMAIL_TEMPLATE_VERIFIED:false}'
)
# Dedicated EMAIL pilot uses a durable single-submission fence, not provider idempotency.
# These structural tripwires complement the transport, worker, and restricted-role PostgreSQL tests.
Require-Text $LiveProvider @(
  'https://control.msg91.com/api/v5/email/send',
  'TransactionSynchronizationManager.isActualTransactionActive()',
  'live.destinationAllowed(row.destinationSha256())',
  'singleUseBody(prepared.body())',
  'consumed.compareAndSet(false, true)',
  'HttpClient.Redirect.NEVER',
  'to.put("CRQID", correlation)',
  'PROVIDER_OUTCOME_UNCONFIRMED'
)
Require-Text $LiveWorker @(
  'TransactionSynchronizationManager.isActualTransactionActive()',
  'transaction.execute(tx -> queue.candidate(OffsetDateTime.now(), "LIVE"))',
  'queue.claimExpected(OffsetDateTime.now(), snapshot)',
  'provider.submit(plan.prepared())',
  'ledger.reserve(row,prepared)',
  'new NotificationPolicyGuard().requireAllowed',
  'POLICY_BINDING_CHANGED'
)
Require-Text $LiveLedger @(
  'ON CONFLICT DO NOTHING',
  'Submission fingerprint mismatch',
  'SUBMITTING',
  'REPORT_CONFLICT',
  'NEEDS_RECONCILIATION',
  'saved.destinationHash().equals(destinationHash)',
  'saved.senderHash().equals(senderHash)'
)
Require-Text $LiveReports @(
  'X-Notification-Service-Token', 'X-MSG91-Webhook-Token',
  'MessageDigest.isEqual', 'configuration.webhookToken().length()<32',
  'Duration.ofSeconds(5),32768', 'BODY.receive(request,response,this::record',
  'transaction.setTimeout(5)', 'StandardCharsets.UTF_8.newDecoder()',
  'CodingErrorAction.REPORT', 'STRICT_DUPLICATE_DETECTION',
  'FAIL_ON_TRAILING_TOKENS', 'Provider report persistence unavailable'
)
if ($contents[$LiveReports].Contains('@RequestBody') -or $contents[$LiveReports].Contains('getInputStream(')) {
  $violations.Add("EMAIL reports must authenticate before their shared bounded servlet reader; eager body conversion/direct stream reads are forbidden.") | Out-Null
}
$serviceAuthAt = $contents[$LiveReports].IndexOf('requireToken(token,"notification:report");')
$callbackAuthAt = $contents[$LiveReports].IndexOf('configuration.webhookToken().length()<32')
$bodyReadAt = $contents[$LiveReports].IndexOf('BODY.receive(request,response,this::record')
if ($serviceAuthAt -lt 0 -or $callbackAuthAt -le $serviceAuthAt -or $bodyReadAt -le $callbackAuthAt) {
  $violations.Add("EMAIL service and callback credentials must precede the bounded body read.") | Out-Null
}
Require-Text $ReportBodyReader @(
  'new Semaphore(2)', 'this(timeout,8192',
  'request.getContentLengthLong()>maxBytes', 'maxBytes+1-body.size()',
  'body.size()>maxBytes', 'System.nanoTime()>=deadline',
  'context.setTimeout(timeoutMillis)', 'processing=true',
  'processing=false', 'if(!released)', 'if(!processing)release()'
)
Require-Text $LiveConfiguration @(
  'schools.size() <= 100', 'destinations.size() <= 1000',
  'schools.contains(Long.toString(schoolId))', 'destinations.contains(sha256)'
)
Require-Text $PlatformCloudRunManifest @(
  '- name: MSG91_DRY_RUN',
  'value: "true" # from-param: ${msg91_dry_run}',
  '- name: NOTIFICATION_DELIVERY_PROVIDER',
  'value: logging # from-param: ${notification_delivery_provider}'
)
Require-Text $NotificationConsentEvidence @(
  "https://docs.msg91.com/sms/send-sms",
  "https://msg91.com/help/text-sms/custom-metadata-parameters-for-tracking-api-requests",
  "https://docs.msg91.com/email/send-email",
  "https://docs.msg91.com/whatsapp/template-bulk",
  "https://docs.msg91.com/otp/sendotp",
  "live HTTP dispatch path is absent"
)

Require-Text $DeadLetterReplayScript @(
  '[Parameter(Mandatory = $true)]',
  'expectedDeadLetterTopic',
  'Refusing to replay from an ambiguous source',
  'if (-not $Apply)',
  'No messages were pulled, leased, published, or acknowledged'
)
$replayReadOnlyGateIndex = $contents[$DeadLetterReplayScript].IndexOf('if (-not $Apply)')
$replayPullIndex = $contents[$DeadLetterReplayScript].IndexOf('pubsub subscriptions pull')
if ($replayReadOnlyGateIndex -lt 0 -or $replayPullIndex -lt 0 -or
    $replayReadOnlyGateIndex -gt $replayPullIndex) {
  $violations.Add("Dead-letter replay must exit through a read-only gate before leasing messages.") | Out-Null
}
Require-Text $AsyncSchedulerConfigurator @(
  '$verificationStartedAt = (Get-Date).ToUniversalTime()',
  'scheduler jobs run',
  'every target returned 2xx'
)
if ($contents[$AsyncSchedulerConfigurator].Contains('AddSeconds(-30)')) {
  $violations.Add("Async Scheduler verification must not accept a request logged before its trigger window.") | Out-Null
}
foreach ($resilienceScript in @($NotificationResilienceConfigurator, $ReportingResilienceConfigurator)) {
  Require-Text $resilienceScript @(
    '--message-retention-duration=7d --expiration-period=never',
    'updatedDeadLetterSubscription',
    'messageRetentionDuration -ne "604800s"',
    'Refusing to mutate it'
  )
}
Require-Text $ScaleFixtureScript @(
  'restricted to the split development project custoking-dev',
  'JobServiceAccount must belong to the selected development project'
)
Require-Text $LoadCertificationScript @(
  'restricted to the split development project custoking-dev',
  'may send authentication material only to localhost or the discovered'
)

Require-Text $SecretRotationAudit @(
  "payloadsAccessed = `$false",
  "unownedLiveSecrets",
  "policySecretsMissingLive",
  "FailOnInventoryDrift"
)
if ($contents[$SecretRotationAudit].Contains("secrets versions access")) {
  $violations.Add("Secret rotation audit must not access secret payloads.") | Out-Null
}
Require-Text $SecretRotationPolicy @(
  '"approvalState": "pending-security-owner"',
  '"intervalApproval": "proposed-defaults-pending-named-owner-and-security-approval"',
  '"notificationScheduleState": "blocked-until-reentrant-rotator-and-pubsub-subscriber-exist"',
  '"proposedRotationDays":',
  '"owner": "application-platform"',
  '"owner": "database-platform"',
  '"owner": "identity-security"',
  '"owner": "integration-platform"',
  '"owner": "security-operations"'
)
Require-Text $CicdTerraform @(
  "attribute.repository_id",
  "attribute.repository_owner_id",
  "attribute.workflow_ref",
  "attribute.workflow_file",
  'release_dev        = "github-release-dev"',
  'release_prod       = "github-release-prod"',
  'rollback_dev       = "github-rollback-dev"',
  'rollback_prod      = "github-rollback-prod"',
  'config_dev         = "github-config-dev"',
  'config_prod        = "github-config-prod"',
  'cost_controller    = "github-cost-controller"',
  'governance_auditor = "github-governance-auditor"',
  'gcp-governance-audit.yml@refs/heads/main',
  'recovery           = "custoking-recovery-operator"',
  'attribute.workflow_ref/${each.value.workflow_ref}',
  'roles/clouddeploy.operator',
  'google_project_iam_custom_role" "clouddeploy_config_reconciler',
  'custokingCloudDeployConfigReconciler',
  'clouddeploy.deliveryPipelines.create',
  'clouddeploy.deliveryPipelines.update',
  'clouddeploy.targets.create',
  'clouddeploy.targets.update',
  'release_builder_act_as_clouddeploy',
  'release_builder_act_as_dev_runtime',
  'rollback_prod_act_as_clouddeploy',
  'config_reconciler_roles',
  'config_reconciler_act_as_clouddeploy',
  'clouddeploy_image_reader',
  'release_prod_image_writer',
  'release_dev_image_writer',
  'recovery_bucket_policy_operator',
  'recovery_bucket_and_validation_prefix_only',
  'objects/recovery-drills/',
  "roles/clouddeploy.jobRunner",
  "runtime_service_account_bindings"
)
$governanceRoleMatch = [regex]::Match(
  $contents[$CicdTerraform],
  '(?s)resource\s+"google_project_iam_custom_role"\s+"governance_auditor"\s*\{.*?permissions\s*=\s*\[(?<permissions>.*?)\]\s*\r?\n\}'
)
if (-not $governanceRoleMatch.Success) {
  $violations.Add("CI/CD Terraform must define the read-only governance auditor custom role.") | Out-Null
} else {
  $governancePermissions = $governanceRoleMatch.Groups["permissions"].Value
  foreach ($requiredPermission in @(
      "cloudasset.assets.searchAllResources", "monitoring.alertPolicies.list",
      "monitoring.dashboards.list", "monitoring.timeSeries.list", "run.services.list",
      "storage.buckets.list", "pubsub.subscriptions.list", "cloudsql.instances.list"
    )) {
    if (-not $governancePermissions.Contains($requiredPermission)) {
      $violations.Add("Governance auditor custom role is missing $requiredPermission.") | Out-Null
    }
  }
  if ($governancePermissions -match '(?i)\.(create|update|delete|setIamPolicy|access)"') {
    $violations.Add("Governance auditor custom role contains a mutating or secret-access permission.") | Out-Null
  }
}
$configRoleMatch = [regex]::Match(
  $contents[$CicdTerraform],
  '(?s)resource\s+"google_project_iam_custom_role"\s+"clouddeploy_config_reconciler"\s*\{.*?permissions\s*=\s*\[(?<permissions>.*?)\]\s*\r?\n\}'
)
if (-not $configRoleMatch.Success) {
  $violations.Add("CI/CD Terraform must define the configuration-only Cloud Deploy custom role.") | Out-Null
} else {
  foreach ($forbiddenPrefix in @(
      "clouddeploy.releases.",
      "clouddeploy.rollouts.",
      "clouddeploy.deliveryPipelines.delete",
      "clouddeploy.targets.delete",
      "clouddeploy.deliveryPipelines.setIamPolicy",
      "clouddeploy.targets.setIamPolicy"
    )) {
    if ($configRoleMatch.Groups["permissions"].Value.Contains($forbiddenPrefix)) {
      $violations.Add("Configuration reconciler custom role must not include $forbiddenPrefix permissions.") | Out-Null
    }
  }
}
if ($contents[$CicdTerraform].Contains('github_principal_set = "principalSet://iam.googleapis.com/projects/${var.project_number}/locations/global/workloadIdentityPools/${google_iam_workload_identity_pool.github.workload_identity_pool_id}/attribute.repository/${var.github_repository}"')) {
  $violations.Add("CI/CD Terraform must not authorize the mutable repository-name principal set.") | Out-Null
}
Require-Text $RecoveryBucketRole @(
  "storage.buckets.getIamPolicy",
  "storage.buckets.setIamPolicy",
  "storage.objects.get",
  "storage.objects.delete"
)
if ($contents[$RecoveryBucketRole].Contains("storage.objects.restore") -or
    $contents[$RecoveryBucketRole].Contains("storage.objects.list") -or
    $contents[$RecoveryBucketRole].Contains("storage.objects.create")) {
  $violations.Add("Recovery bucket custom role must not list, create, or restore validation objects.") | Out-Null
}
Require-Text $RestoreDrillScript @(
  '[ValidateSet("dev", "prod")]',
  "AllowProductionRecoveryDrill",
  'SourceInstance -ne "custoking-db-prod"',
  "Production recovery cannot retain a failed clone",
  "Invoke-CloudSqlSchemaOnlyExport",
  "schemaOnly = `$true",
  '"--role=roles/storage.objectCreator"',
  "dataRowsValidated = `$false",
  "Test-GcloudResourceAbsent",
  '$evidence["status"] = "cleanup-failed"',
  '$evidence["cleanupConfirmed"] = $false',
  '$evidence["status"] = "PASSED"',
  '$evidence["cleanupConfirmed"] = $true',
  '$evidence["validationObjectRemoved"]',
  '$evidence["temporaryBucketIamRemoved"]',
  '$evidence["temporaryInstanceRemoved"]',
  '$allCleanupConfirmed = (',
  'if ($drillSucceeded -and -not $allCleanupConfirmed)',
  'audit-cloudsql-recovery-prerequisites.ps1',
  '$ValidationBucket = "$ProjectId-db-snapshots"'
)
if ($contents[$RestoreDrillScript].Contains('roles/storage.objectAdmin')) {
  $violations.Add("Recovery helper must grant the temporary clone only Storage Object Creator.") | Out-Null
}
$restoreFinallyIndex = $contents[$RestoreDrillScript].IndexOf("finally {")
$restorePassedIndex = $contents[$RestoreDrillScript].LastIndexOf('$evidence["status"] = "PASSED"')
if ($restoreFinallyIndex -lt 0 -or $restorePassedIndex -lt $restoreFinallyIndex) {
  $violations.Add("Recovery helper must not finalize PASSED evidence until after cleanup completes.") | Out-Null
}
Require-Text $RecoveryWorkflow @(
  "environment: prod",
  "-Environment prod",
  "PROD_CLOUDSQL_INSTANCE",
  '-SourceInstance "$env:SOURCE_INSTANCE"',
  'RECOVERY_VALIDATION_BUCKET=$($env:GCP_PROJECT_ID)-db-snapshots',
  'audit-cloudsql-recovery-prerequisites.ps1',
  '-ValidationBucket "$env:RECOVERY_VALIDATION_BUCKET"',
  "-AllowProductionRecoveryDrill"
)
Require-Text $RecoveryPrerequisiteAudit @(
  '$ValidationBucket = "$ProjectId-db-snapshots"',
  'Recovery must run as',
  'testIamPermissions',
  'cloudsql.instances.clone',
  'cloudsql.instances.delete',
  'serviceusage.services.use',
  'storage.buckets.setIamPolicy',
  'recovery-drills/',
  'No clone was created'
)
Require-Text $CloudSqlTransportAudit @(
  '[ValidateSet("source", "dev", "prod")]',
  'sslMode',
  'ENCRYPTED_ONLY',
  'TRUSTED_CLIENT_CERTIFICATE_REQUIRED',
  'Get-JdbcSslMode',
  'PGSSLMODE=require',
  'existingJobReconciliationFiles',
  '--update-env-vars=PGSSLMODE=require',
  'requiresDedicatedIdentity',
  '--service-account',
  'unexpectedUpdateFlags',
  'reconcilesExistingJob',
  'PgStatSslEvidencePath',
  'EvidenceMaxAgeMinutes',
  'capturedAtUtc',
  'projectId',
  'unencryptedBackends',
  'ReportOnly'
)
Require-Text $CloudSqlTransportSql @(
  'pg_stat_ssl',
  'pg_backend_pid()',
  'a.datname = current_database()',
  "a.usename IS DISTINCT FROM 'cloudsqladmin'",
  'clientBackends',
  'encryptedBackends',
  'unencryptedBackends'
)
$normalizedTransportSql = $contents[$CloudSqlTransportSql] -replace "`r`n", "`n"
$transportSqlSha256 = [System.Security.Cryptography.SHA256]::Create()
try {
  $transportSqlBytes = [System.Text.Encoding]::UTF8.GetBytes($normalizedTransportSql)
  $expectedTransportSqlHash = ([System.BitConverter]::ToString(
      $transportSqlSha256.ComputeHash($transportSqlBytes)
    )).Replace("-", "").ToLowerInvariant()
} finally {
  $transportSqlSha256.Dispose()
}
Require-Text $CloudSqlTransportCapture @(
  '[ValidateSet("dev", "prod")]',
  '[string]$Environment = "dev"',
  'AllowProductionEvidenceCapture',
  'ConfirmProductionInstance',
  'captureRequestedAtUtc',
  'yyyyMMdd''T''HHmmssfff''Z''',
  'Refusing to replace existing Cloud SQL transport evidence',
  'direct child of the repository artifacts directory',
  'expectedQuerySha256',
  'Assert-ReviewedJobContract',
  'private VPC access',
  '--update-env-vars=PGSSLMODE=require',
  'IMS_CLOUDSQL_TLS_EVIDENCE_',
  'Expected exactly one marker-scoped aggregate result',
  'Aggregate evidence output contained missing or unexpected fields',
  'capturedAtUtc',
  'clientBackends',
  'encryptedBackends',
  'unencryptedBackends',
  'trap ''rm -f',
  'run jobs executions delete',
  'run jobs executions describe',
  'executionCleanupConfirmed',
  'Remove-Item -LiteralPath $temporaryOutput'
)
if (-not $contents[$CloudSqlTransportCapture].Contains($expectedTransportSqlHash)) {
  $violations.Add("Cloud SQL transport evidence capture must pin the exact normalized aggregate query checksum.") | Out-Null
}
if ($contents[$CloudSqlTransportCapture].Contains("run jobs create")) {
  $violations.Add("Cloud SQL transport evidence capture must use an existing private-VPC job and must not create one.") | Out-Null
}
if ($contents[$CloudSqlTransportCapture].Contains("secrets versions access")) {
  $violations.Add("Cloud SQL transport evidence capture must not access credential payloads.") | Out-Null
}
if ($contents[$CloudSqlTransportCapture] -match '(?m)^\s*Move-Item\b.*\s-Force(?:\s|$)') {
  $violations.Add("Cloud SQL transport evidence capture must never overwrite an existing evidence artifact.") | Out-Null
}
$captureProdGuardIndex = $contents[$CloudSqlTransportCapture].IndexOf('if ($Environment -eq "prod")')
$captureGcloudInitIndex = $contents[$CloudSqlTransportCapture].IndexOf('$gcloud =')
$captureOutputCollisionIndex = $contents[$CloudSqlTransportCapture].IndexOf('if (Test-Path -LiteralPath $outputPath)')
if ($captureProdGuardIndex -lt 0 -or $captureGcloudInitIndex -lt 0 -or
    $captureProdGuardIndex -gt $captureGcloudInitIndex) {
  $violations.Add("Cloud SQL transport evidence capture must enforce both production confirmations before cloud access.") | Out-Null
}
if ($captureOutputCollisionIndex -lt 0 -or $captureOutputCollisionIndex -gt $captureGcloudInitIndex) {
  $violations.Add("Cloud SQL transport evidence capture must reject an existing output before cloud access.") | Out-Null
}
$captureEvidenceMatch = [regex]::Match(
  $contents[$CloudSqlTransportCapture],
  '(?ms)^\s*\$evidence\s*=\s*\[ordered\]@\{(?<body>.*?)^\s*\}'
)
if (-not $captureEvidenceMatch.Success) {
  $violations.Add("Cloud SQL transport evidence capture must define an inspectable ordered evidence envelope.") | Out-Null
} else {
  $captureEvidenceKeys = @([regex]::Matches(
      $captureEvidenceMatch.Groups["body"].Value,
      '(?m)^\s*(?<key>[A-Za-z][A-Za-z0-9]*)\s*='
    ) | ForEach-Object { [string]$_.Groups["key"].Value } | Sort-Object)
  $expectedCaptureEvidenceKeys = @(
    "capturedAtUtc", "clientBackends", "encryptedBackends", "environment",
    "instance", "projectId", "unencryptedBackends"
  ) | Sort-Object
  if (($captureEvidenceKeys -join ",") -cne ($expectedCaptureEvidenceKeys -join ",")) {
    $violations.Add("Cloud SQL transport evidence envelope must contain only environment/project/instance/time and three aggregate counts.") | Out-Null
  }
}
if ($contents[$CicdTerraform].Contains('release_builder = toset(["build-release.yml", "gcp-cost-controls.yml"])')) {
  $violations.Add("Cost control must not share the release-builder workflow identity binding.") | Out-Null
}
if ($contents[$CicdTerraform].Contains('/attribute.workflow_file/${each.value.workflow}')) {
  $violations.Add("CI/CD service-account WIF members must use exact workflow_ref, not workflow-file-only scope.") | Out-Null
}
if ($contents[$CicdTerraform].Contains('stage = "clouddeploy-stage-deployer"') -or
    $contents[$CicdTerraform].Contains('"stage"')) {
  $violations.Add("CI/CD Terraform must not grant an unimplemented stage deployment identity.") | Out-Null
}

foreach ($targetContract in @(
    @{ File = $CloudDeployDevTargets; Environment = "dev" },
    @{ File = $CloudDeployProdTargets; Environment = "prod" }
  )) {
  $targetText = $contents[$targetContract.File]
  $targetCount = ([regex]::Matches($targetText, '(?m)^kind:\s*Target\s*$')).Count
  # These are source templates, not rendered environment artifacts. Validate the required project
  # placeholder so one offline audit can cover both split projects without borrowing a project id
  # from the caller and accidentally accepting a dev identity in the prod template (or vice versa).
  $auditProjectId = "__PROJECT_ID__"
  $expectedExecutionAccount = "clouddeploy-$($targetContract.Environment)-deployer@$auditProjectId.iam.gserviceaccount.com"
  $executionAccountCount = ([regex]::Matches(
      $targetText,
      "(?m)^\s*serviceAccount:\s*$([regex]::Escape($expectedExecutionAccount))\s*$"
    )).Count
  $runtimeAccounts = @([regex]::Matches($targetText, '(?m)^\s*runtime_service_account:\s*(\S+)\s*$') |
    ForEach-Object { $_.Groups[1].Value })
  if ($targetCount -ne 7 -or $executionAccountCount -ne $targetCount) {
    $violations.Add("$($targetContract.File) must wire all seven targets to $expectedExecutionAccount.") | Out-Null
  }
  if ($runtimeAccounts.Count -ne $targetCount -or @($runtimeAccounts | Where-Object {
        $_ -notmatch "-$($targetContract.Environment)@$([regex]::Escape($auditProjectId))\.iam\.gserviceaccount\.com$"
      }).Count -gt 0) {
    $violations.Add("$($targetContract.File) must use seven environment-specific runtime identities.") | Out-Null
  }
  if ($targetText.Contains("305630109861-compute@developer.gserviceaccount.com")) {
    $violations.Add("$($targetContract.File) must not use the default Compute Engine service account.") | Out-Null
  }
}

Require-Text $CloudDeployRenderer @(
  '[ValidateSet("dev", "prod")]',
  "expectedExecutionAccount",
  "environment-specific dedicated runtime identity"
)
Require-Text $CloudDeployPipelineRenderer @(
  '[ValidateSet("dev", "prod")]',
  "Expected exactly seven",
  "delivery pipelines",
  "targetId"
)
Require-Text $AffectedResolver @(
  "ChangedFilesOverride",
  "deployment_reconciliation_required"
)
Require-Text $DetectWorkflow @("deployment_reconciliation_required")
Require-Text $BuildReleaseWorkflow @(
  "release-static-gate",
  "release-service-test",
  "release-secret-scan",
  "release-codeql-java",
  "release-codeql-javascript",
  "needs.release-codeql-java.result == 'success'",
  "needs.release-codeql-javascript.result == 'success'",
  "npm run test:coverage",
  "npm run test:e2e",
  "configuration-reconciliation-required",
  "No image was built and no release was created",
  "Ops / Reconcile deployment configuration",
  "Resolve immutable release images",
  "id: images",
  'resolve-release-images.ps1',
  '-MaxConcurrency 3',
  'resolve-release-images-test.ps1',
  "Scan uncached release digests once and derive gate/table/SARIF",
  "aquasecurity/setup-trivy@3fb12ec12f41e471780db15c232d5dd185dcb514 # v0.2.6",
  "version: v0.70.0",
  "run: python3 scripts/ci/scan_release_images.py",
  "Enforce exact-digest Trivy gates and evidence",
  "exact-digest-scan.json",
  '@sha256:[0-9a-f]{64}$',
  "Get-Item -LiteralPath `$tablePath",
  "Get-Item -LiteralPath `$sarifPath",
  "No immutable release image was scanned. Deployment is blocked."
)
Require-Text $ReleaseImageResolver @(
  '[ValidateRange(1,3)]', 'ForEach-Object -Parallel', '-ThrottleLimit $MaxConcurrency',
  '$failed.Count -gt 0', '${key}_ref=$($service.immutableRef)',
  '${key}_digest_key=$($service.digest.Replace', 'resolve-release-image-worker.ps1'
)
Require-Text $ReleaseImageWorker @(
  'Invoke-ImageCommand cosign', '--certificate-identity', '--certificate-oidc-issuer',
  '.github/workflows/build-release.yml@refs/heads/dev', 'https://token.actions.githubusercontent.com',
  'dev-approved-', 'Read-OciManifest $sourceRef', '$promoted -cne $digest',
  'Promotion tag conflict', 'immutableRef=$immutableRef', 'runtimeRef=',
  "'artifacts','tags','create'", '--prefer-index=false'
)
if ($contents[$BuildReleaseWorkflow].Contains("Apply changed deployment configuration") -or
    $contents[$BuildReleaseWorkflow].Contains("gcloud deploy apply") -or
    $contents[$BuildReleaseWorkflow].Contains("apply_deployment_config")) {
  $violations.Add("Build/release must not reconcile Cloud Deploy control-plane configuration.") | Out-Null
}
$buildReleaseContent = $contents[$BuildReleaseWorkflow]
$globalPermissionMatch = [regex]::Match(
  $buildReleaseContent,
  '(?ms)^permissions:\s*(?<body>.*?)^concurrency:'
)
if (-not $globalPermissionMatch.Success -or
    $globalPermissionMatch.Groups["body"].Value -match '(?m)^\s+(id-token|packages):\s*write\s*$') {
  $violations.Add("Build/release must not grant OIDC or package-write permission globally to test/scanner jobs.") | Out-Null
}
foreach ($privilegedJob in @("build-images", "release")) {
  $privilegedPermissionMatch = [regex]::Match(
    $buildReleaseContent,
    "(?ms)^  $([regex]::Escape($privilegedJob)):\s*.*?^    permissions:\s*(?<body>.*?)(?=^    [A-Za-z_-]+:|^  [A-Za-z_-]+:)"
  )
  if (-not $privilegedPermissionMatch.Success -or
      $privilegedPermissionMatch.Groups["body"].Value -notmatch '(?m)^\s+id-token:\s*write\s*$') {
    $violations.Add("Build/release job '$privilegedJob' must hold its OIDC permission locally.") | Out-Null
  }
}
# The CLI helper owns the single JSON scan and its two local conversions. The
# executable counterexample suite exercises the actual restore/store/admission
# workflow bodies, including expiry, scanner revision changes and failed verdicts.
$releaseScanner = "scripts/ci/scan_release_images.py"
$releaseScannerTests = "scripts/ci/test_scan_release_images.py"
foreach ($relative in @($releaseScanner, $releaseScannerTests)) {
  $path = Join-Path $repoRoot $relative
  if (-not (Test-Path -LiteralPath $path -PathType Leaf)) {
    throw "Missing executable release scan control: $relative"
  }
  $contents[$relative] = Get-Content -Raw -LiteralPath $path
}
Require-Text $releaseScanner @(
  'SCANNER_ID = "setup-trivy@3fb12ec12f41e471780db15c232d5dd185dcb514;cli=v0.70.0;json-v2"',
  'def scan_manifest(', 'entry.get("immutableRef")', 'entry.get("digest")',
  'image.rsplit("@", 1)[1] != digest', 'pending.setdefault(image, []).append(entry)',
  '"--format", "json"', '"--scanners", "vuln,secret"', '"--pkg-types", "os,library"',
  '"--severity", "UNKNOWN,LOW,MEDIUM,HIGH,CRITICAL"', '"--ignore-unfixed=false"',
  'count = high_critical_count(report, image)', '"trivy", "convert"',
  '"table", "HIGH,CRITICAL"', '"sarif", "UNKNOWN,LOW,MEDIUM,HIGH,CRITICAL"',
  '"_gate"] = "failure" if count else "success"', '"scanner_error" if errors',
  '".table.txt"', '".sarif"', 'single-pass-scan.json'
)
Require-Text $releaseScannerTests @(
  'test_one_json_scan_derives_table_sarif_and_gate_for_unfixed_high',
  'test_stale_future_wrong_digest_image_or_scanner_verdict_is_a_miss',
  'test_failed_gate_or_scanner_invalidates_verdict_and_never_stores_a_pass',
  'test_aggregate_admission_rejects_failed_scan_or_missing_evidence',
  'test_aggregate_preserves_scanned_and_cached_evidence_schema',
  'subprocess.run([PS'
)
$releaseScanOutputs = @("identity", "school_core", "operations", "platform", "billing", "frontend", "api_gateway")
foreach ($scanOutput in $releaseScanOutputs) {
  foreach ($suffix in @("gate", "sarif")) {
    $expectedOutcome = '${{ steps.trivy_scan.outputs.' + $scanOutput + '_' + $suffix + ' }}'
    if (-not $buildReleaseContent.Contains($expectedOutcome)) {
      $violations.Add("Build/release must bind '$scanOutput' $suffix to its single-pass scanner output.") | Out-Null
    }
  }
  $expectedRef = '${{ steps.images.outputs.' + $scanOutput + '_ref }}'
  $expectedDigestKey = '${{ steps.images.outputs.' + $scanOutput + '_digest_key }}'
  $expectedCache = '${{ steps.scan_cache.outputs.' + $scanOutput + '_cached }}'
  if (-not $buildReleaseContent.Contains($expectedRef) -or
      -not $buildReleaseContent.Contains($expectedDigestKey) -or
      -not $buildReleaseContent.Contains($expectedCache)) {
    $violations.Add("Build/release must admit only the resolved '$scanOutput' immutable image, digest and verified cache verdict.") | Out-Null
  }
}
$releaseTrivyPinCount = [regex]::Matches(
  $buildReleaseContent,
  '(?m)^\s*uses:\s*aquasecurity/setup-trivy@3fb12ec12f41e471780db15c232d5dd185dcb514\s+#\s+v0\.2\.6\s*$'
).Count
$releaseHelperCount = [regex]::Matches($buildReleaseContent, '(?m)^\s*run:\s*python3 scripts/ci/scan_release_images\.py\s*$').Count
$releaseContinueCount = [regex]::Matches($buildReleaseContent, '(?m)^\s*continue-on-error:\s*true\s*$').Count
if ($releaseTrivyPinCount -ne 1 -or $releaseHelperCount -ne 1 -or $releaseContinueCount -ne 1 -or
    $buildReleaseContent.Contains('uses: aquasecurity/trivy-action@')) {
  $violations.Add("Build/release must install pinned Trivy once, invoke the tested single-pass helper once, and defer failure to the aggregate pre-deploy gate.") | Out-Null
}
$releaseGateIndex = $buildReleaseContent.IndexOf("- name: Enforce exact-digest Trivy gates and evidence", [System.StringComparison]::Ordinal)
$devDeployIndex = $buildReleaseContent.IndexOf("- name: Fast dev deployment", [System.StringComparison]::Ordinal)
$prodDeployIndex = $buildReleaseContent.IndexOf("- name: Create and promote Cloud Deploy dependency groups", [System.StringComparison]::Ordinal)
if ($releaseGateIndex -lt 0 -or $devDeployIndex -le $releaseGateIndex -or $prodDeployIndex -le $releaseGateIndex) {
  $violations.Add("The aggregate exact-digest Trivy gate must precede every deploy or promotion step.") | Out-Null
}
Require-Text $ConfigWorkflow @(
  "workflow_dispatch",
  "environment: `${{ inputs.environment }}",
  "Enforce configuration branch boundary",
  "refs/heads/dev",
  "refs/heads/main",
  "DEPLOYMENT_CONFIG_SERVICE_ACCOUNT",
  "render-clouddeploy-targets.ps1",
  "render-clouddeploy-pipelines.ps1",
  "gcloud deploy apply",
  "releases created: 0",
  "rollouts created: 0"
)
if ($contents[$ConfigWorkflow].Contains("gcloud deploy releases") -or
    $contents[$ConfigWorkflow].Contains("gcloud deploy rollouts")) {
  $violations.Add("Configuration reconciliation workflow must not create releases or rollouts.") | Out-Null
}
Require-Text $RollbackWorkflow @(
  "Enforce rollback branch boundary",
  "refs/heads/main",
  "refs/heads/dev"
)

foreach ($file in @($RuntimeConfigurator, $ReportingConfigurator)) {
  Require-Text $file @(
    'if ($Apply -and $Environment -eq "prod" -and -not $AllowProduction)',
    "Dry run only"
  )
}

Require-Text $DependabotConfig @("package-ecosystem: npm", "package-ecosystem: maven", "package-ecosystem: docker")
Require-Text $CodeQlWorkflow @(
  "java-kotlin",
  "javascript-typescript",
  "security-extended",
  "github/codeql-action/analyze@33d7b85da1a04171e211befe2c739303b9a4c066 # v4"
)
if ($contents[$CodeQlWorkflow] -match '(?m)^  (push|pull_request):') {
  $violations.Add("Standalone CodeQL must refresh the default baseline on schedule/manual dispatch; exact PR and fallback release analyses run in their owning workflows.") | Out-Null
}
Require-Text $ContainerWorkflow @(
  "scan_deployed_images.py",
  "SECURITY_SCANNER_SERVICE_ACCOUNT",
  "github-security-scanner@custoking-dev.iam.gserviceaccount.com",
  "aquasecurity/setup-trivy@3fb12ec12f41e471780db15c232d5dd185dcb514 # v0.2.6",
  "category: deployed-images",
  "sarif_complete == 'true'"
)

$approvedActionPins = @{
  "actions/checkout@v4"                 = "11d5960a326750d5838078e36cf38b85af677262"
  "actions/checkout@v7"                 = "3d3c42e5aac5ba805825da76410c181273ba90b1"
  "actions/checkout@v7.0.1"             = "3d3c42e5aac5ba805825da76410c181273ba90b1"
  "actions/setup-java@v6.0.1"           = "de7274f081f381c8f8158605e0321c36c376e2e6"
  "actions/setup-node@v7"               = "820762786026740c76f36085b0efc47a31fe5020"
  "actions/upload-artifact@v4"          = "ea165f8d65b6e75b540449e92b4886f43607fa02"
  "actions/upload-artifact@v7"          = "cf430e030ddbb5b0abf93d22962f4752f3646cd9"
  "actions/upload-artifact@v7.0.1"      = "043fb46d1a93c77aae656e7c1c64a875d1fc6a0a"
  "actions/upload-artifact@v7.0.2"      = "cf430e030ddbb5b0abf93d22962f4752f3646cd9"
  "aquasecurity/setup-trivy@v0.2.6"      = "3fb12ec12f41e471780db15c232d5dd185dcb514"
  "actions/cache@v5.0.5"                = "27d5ce7f107fe9357f9df03efb73ab90386fccae"
  "aquasecurity/trivy-action@v0.36.0"    = "ed142fd0673e97e23eac54620cfb913e5ce36c25"
  "docker/build-push-action@v7"         = "c3c9e263c25d99ce0380d002d59b67737d91b0dc"
  "docker/login-action@v4"              = "dbcb813823bdd20940b903addbd779551569679f"
  "docker/setup-buildx-action@v4"       = "594f3bf4285d9ea8dc53c9a0c9c4092420091003"
  "github/codeql-action@v4"             = "33d7b85da1a04171e211befe2c739303b9a4c066"
  "gitleaks/gitleaks-action@v3"         = "e0c47f4f8be36e29cdc102c57e68cb5cbf0e8d1e"
  "google-github-actions/auth@v3"       = "7c6bc770dae815cd3e89ee6cdf493a5fab2cc093"
  "google-github-actions/setup-gcloud@v3" = "aa5489c8933f4cc7a4f7d45035b3b1440c9c10db"
  "hashicorp/setup-terraform@v3"        = "b9cd54a3c349d3f38e8881555d616ced269862dd"
  "sigstore/cosign-installer@v4.1.2"    = "6f9f17788090df1f26f669e9d70d6ae9567deba6"
}
$actionSourceFiles = @(
  Get-ChildItem -LiteralPath (Join-Path $repoRoot ".github/workflows") -File |
    Where-Object { $_.Extension -in @(".yml", ".yaml") }
)
$localActionsRoot = Join-Path $repoRoot ".github/actions"
if (Test-Path -LiteralPath $localActionsRoot) {
  $actionSourceFiles += @(Get-ChildItem -LiteralPath $localActionsRoot -Recurse -File |
      Where-Object { $_.Name -in @("action.yml", "action.yaml") })
}
foreach ($actionSourceFile in $actionSourceFiles) {
  foreach ($line in Get-Content -LiteralPath $actionSourceFile.FullName) {
    if ($line -notmatch '^\s*-?\s*uses:\s*(?<target>[^\s#]+)(?:\s+#\s*(?<version>v\S+))?\s*$') {
      continue
    }
    $target = [string]$Matches.target
    $version = [string]$Matches.version
    if ($target.StartsWith("./")) {
      continue
    }
    if ($target -notmatch '^(?<owner>[^/@]+)/(?<repository>[^/@/]+)(?:/[^@]+)?@(?<sha>[0-9a-f]{40})$') {
      $violations.Add("External action is not pinned to a 40-character commit SHA: $($actionSourceFile.Name): $target") | Out-Null
      continue
    }
    $owner = [string]$Matches.owner
    $repository = [string]$Matches.repository
    $sha = [string]$Matches.sha
    if ([string]::IsNullOrWhiteSpace($version)) {
      $violations.Add("Pinned external action lacks a readable version comment: $($actionSourceFile.Name): $target") | Out-Null
      continue
    }
    $pinKey = "$owner/$repository@$version"
    if (-not $approvedActionPins.ContainsKey($pinKey)) {
      $violations.Add("External action/version is not in the reviewed pin inventory: $pinKey") | Out-Null
      continue
    }
    if ($sha -ne [string]$approvedActionPins[$pinKey]) {
      $violations.Add("External action pin differs from the reviewed GitHub commit for ${pinKey}.") | Out-Null
    }
  }
}

foreach ($script in @($ReadinessAudit, $GovernanceConfigurator, $RuntimeConfigurator,
    $ReportingConfigurator, $SecretRotationAudit, $CloudDeployRenderer,
    $CloudDeployPipelineRenderer, $AffectedResolver,
    $RestoreDrillScript, $CloudSqlTransportAudit, $CloudSqlTransportCapture)) {
  $tokens = $null
  $parseErrors = $null
  [void][System.Management.Automation.Language.Parser]::ParseFile(
    (Join-Path $repoRoot $script), [ref]$tokens, [ref]$parseErrors)
  if (@($parseErrors).Count -gt 0) {
    foreach ($parseError in @($parseErrors)) {
      $violations.Add("$script parse error: $($parseError.Message)") | Out-Null
    }
  }
}

if ($violations.Count -eq 0) {
  $transportJson = & (Join-Path $repoRoot $CloudSqlTransportAudit) -Environment source -ReportOnly
  $transportResult = ($transportJson -join "`n") | ConvertFrom-Json
  if (-not [bool]$transportResult.compliant) {
    $violations.Add("Checked-in Cloud SQL clients do not all require encrypted transport: $(@($transportResult.violations) -join '; ')") | Out-Null
  }

  function Resolve-TestChangeSet([string[]]$ChangedFiles) {
    $json = & (Join-Path $repoRoot $AffectedResolver) `
      -Environment prod -ChangedFilesOverride $ChangedFiles
    return ($json -join "`n") | ConvertFrom-Json
  }

  $configOnly = Resolve-TestChangeSet @("deploy/clouddeploy/targets-prod.yaml")
  if ($configOnly.has_service_changes -or @($configOnly.service_matrix.include).Count -ne 0 -or
      -not $configOnly.deployment_reconciliation_required) {
    $violations.Add("Config-only target change must require reconciliation with a zero-service matrix.") | Out-Null
  }

  $configAndOneService = Resolve-TestChangeSet @(
    "deploy/clouddeploy/targets-prod.yaml",
    "services/school-core-service/src/main/java/example/OneServiceChange.java"
  )
  $selected = @($configAndOneService.service_matrix.include)
  if ($selected.Count -ne 1 -or [string]$selected[0].name -ne "school-core-service" -or
      -not $configAndOneService.deployment_reconciliation_required) {
    $violations.Add("Target plus one service change must retain exactly that one service and require reconciliation.") | Out-Null
  }

  $pipelineOnly = Resolve-TestChangeSet @("deploy/clouddeploy/delivery-pipelines.yaml")
  if ($pipelineOnly.has_service_changes -or @($pipelineOnly.service_matrix.include).Count -ne 0 -or
      -not $pipelineOnly.deployment_reconciliation_required) {
    $violations.Add("Pipeline-only change must require reconciliation with a zero-service matrix.") | Out-Null
  }

  $oneManifest = Resolve-TestChangeSet @("deploy/cloudrun/platform-service.yaml")
  $manifestSelection = @($oneManifest.service_matrix.include)
  if ($manifestSelection.Count -ne 1 -or [string]$manifestSelection[0].name -ne "platform-service" -or
      $oneManifest.deployment_reconciliation_required) {
    $violations.Add("One service manifest must select exactly that service without control-plane reconciliation.") | Out-Null
  }
}

if ($violations.Count -gt 0) {
  Write-Host "Security governance control violations:"
  $violations | ForEach-Object { Write-Host "  $_" }
  exit 1
}

Write-Host "Security governance controls passed: guarded mutations, exact branch-scoped WIF identities, dedicated Cloud Deploy/runtime accounts, schema-only production recovery, fail-closed Cloud SQL transport checks, dependency coverage, CodeQL, and HIGH/CRITICAL container gates are present."
