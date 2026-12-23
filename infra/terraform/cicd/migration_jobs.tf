# Owner credentials belong exclusively to a one-shot migration identity, never runtime SAs.
resource "google_service_account" "db_migration" {
  for_each     = local.environments
  project      = var.project_id
  account_id   = "ims-db-migration-${each.value}"
  display_name = "IMS ${each.value} one-shot owner schema migrations"
}

resource "google_secret_manager_secret_iam_member" "db_migration_owner_password" {
  for_each  = local.environments
  project   = var.project_id
  secret_id = "db-password-${each.value}"
  role      = "roles/secretmanager.secretAccessor"
  member    = "serviceAccount:${google_service_account.db_migration[each.value].email}"
}

locals {
  migration_release_members = {
    for env in local.environments : env => env == "dev" ? "serviceAccount:${var.dev_release_service_account}" : "serviceAccount:${google_service_account.github["release_prod"].email}"
  }
}

resource "google_service_account_iam_member" "release_act_as_migration" {
  for_each           = local.environments
  service_account_id = google_service_account.db_migration[each.value].name
  role               = "roles/iam.serviceAccountUser"
  member             = local.migration_release_members[each.value]
}

resource "google_artifact_registry_repository_iam_member" "db_migration_image_reader" {
  for_each   = local.environments
  project    = var.project_id
  location   = google_artifact_registry_repository.custoking.location
  repository = google_artifact_registry_repository.custoking.repository_id
  role       = "roles/artifactregistry.reader"
  member     = "serviceAccount:${google_service_account.db_migration[each.value].email}"
}

# The dev release identity creates, updates and runs jobs through roles/run.developer. The prod
# release identity deliberately has only roles/run.viewer (services change only through Cloud
# Deploy), so it gets the job-only migration_job_runner role below. Without it, production release
# 51445248148 (2026-12-24) was refused run.jobs.create and stopped after api-gateway was stable.
# Cleanup adds deletion for both. Cloud Run does not support resource.type/resource.name IAM conditions for this
# permission. The exact nonce restriction is an application guard, not an IAM boundary.
# https://docs.cloud.google.com/iam/docs/conditions-resource-attributes
# https://docs.cloud.google.com/run/docs/securing/managing-access
resource "google_project_iam_custom_role" "migration_job_cleanup" {
  project     = var.project_id
  role_id     = "imsMigrationJobCleanup"
  title       = "IMS migration job cleanup"
  description = "Delete transient owner migration jobs after bounded execution"
  permissions = ["run.jobs.delete"]
}

resource "google_project_iam_member" "release_migration_job_cleanup" {
  for_each = local.environments
  project  = var.project_id
  role     = google_project_iam_custom_role.migration_job_cleanup.name
  member   = local.migration_release_members[each.value]
}

# The migration runner verifies per-schema stdout markers before permitting rollout.
# Existing Cloud Run/Cloud Deploy roles do not grant logEntries.list. This is
# project-scoped read access for the trusted release principal, not a job-name
# IAM restriction; private-log access and Logging administration are excluded.
resource "google_project_iam_custom_role" "migration_job_evidence_reader" {
  project     = var.project_id
  role_id     = "imsMigrationJobEvidenceReader"
  title       = "IMS migration evidence reader"
  description = "Read migration completion markers before application rollout"
  permissions = ["logging.logEntries.list"]
}

resource "google_project_iam_member" "release_migration_job_evidence_reader" {
  for_each = local.environments
  project  = var.project_id
  role     = google_project_iam_custom_role.migration_job_evidence_reader.name
  member   = local.migration_release_members[each.value]
}

# Prod only: the job permissions the migration runner needs, and nothing that changes Cloud Run
# services or IAM policy. Created by hand in custoking-prod on 2026-12-24 to unblock the release;
# import it (see docs/runbooks/notebook-tracker-deploy.md) before the next prod apply.
resource "google_project_iam_custom_role" "migration_job_runner" {
  count       = contains(var.environments, "prod") ? 1 : 0
  project     = var.project_id
  role_id     = "imsMigrationJobRunner"
  title       = "IMS migration job runner"
  description = "Create, update and execute transient owner migration jobs (jobs only; no services or IAM). Prod counterpart of run.developer for migration jobs."
  permissions = [
    "run.executions.get",
    "run.executions.list",
    "run.jobs.create",
    "run.jobs.get",
    "run.jobs.list",
    "run.jobs.run",
    "run.jobs.runWithOverrides",
    "run.jobs.update",
    "run.operations.get",
    "run.operations.list",
    "run.tasks.get",
    "run.tasks.list",
  ]
}

resource "google_project_iam_member" "release_migration_job_runner" {
  count   = contains(var.environments, "prod") ? 1 : 0
  project = var.project_id
  role    = google_project_iam_custom_role.migration_job_runner[0].name
  member  = local.migration_release_members["prod"]
}
