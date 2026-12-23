# One dedicated, read-only principal inventories serving images in both projects.
# Only the reviewed main security-scan workflow may impersonate it through dev WIF.
locals {
  image_scanner_projects = contains(var.environments, "dev") ? toset(["custoking-dev", "custoking-prod"]) : toset([])
}

resource "google_service_account" "image_scanner" {
  count        = contains(var.environments, "dev") ? 1 : 0
  project      = var.project_id
  account_id   = "github-security-scanner"
  display_name = "Read-only deployed image security scanner"
}

resource "google_service_account_iam_member" "image_scanner_workflow" {
  count              = contains(var.environments, "dev") ? 1 : 0
  service_account_id = google_service_account.image_scanner[0].name
  role               = "roles/iam.workloadIdentityUser"
  member             = "${local.github_principal_set_prefix}/attribute.workflow_ref/${var.github_repository}/.github/workflows/security-scan.yml@refs/heads/main"
}

resource "google_project_iam_member" "image_scanner_run_viewer" {
  for_each = local.image_scanner_projects
  project  = each.value
  role     = "roles/run.viewer"
  member   = "serviceAccount:${google_service_account.image_scanner[0].email}"
}

resource "google_artifact_registry_repository_iam_member" "image_scanner_repository_reader" {
  for_each   = local.image_scanner_projects
  project    = each.value
  location   = var.region
  repository = var.artifact_registry_repository_id
  role       = "roles/artifactregistry.reader"
  member     = "serviceAccount:${google_service_account.image_scanner[0].email}"
}
