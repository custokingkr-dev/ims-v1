# One-time common infrastructure. No token or secret version is provisioned by Terraform.
data "google_project" "telegram_setup" {
  project_id = var.project_id
}

resource "google_secret_manager_secret" "telegram_bot" {
  for_each  = local.environments
  project   = var.project_id
  secret_id = "telegram-bot-${each.value}"
  replication {
    auto {}
  }
  labels     = { app = "custoking-ims", env = each.value, purpose = "telegram-bot" }
  depends_on = [google_project_service.required]
}

resource "google_project_iam_custom_role" "telegram_credentials" {
  project     = var.project_id
  role_id     = "imsTelegramCredentials"
  title       = "IMS Telegram credential versions"
  description = "Add and access versions only; bound exclusively to the environment Telegram secret"
  permissions = ["secretmanager.versions.add", "secretmanager.versions.access"]
}

resource "google_secret_manager_secret_iam_member" "telegram_runtime" {
  for_each  = local.environments
  project   = var.project_id
  secret_id = google_secret_manager_secret.telegram_bot[each.value].secret_id
  role      = google_project_iam_custom_role.telegram_credentials.name
  member    = "serviceAccount:ims-platform-${each.value}@${var.project_id}.iam.gserviceaccount.com"
}

output "telegram_managed_secret_resources" {
  description = "Canonical numeric resources for TELEGRAM_MANAGED_SECRET; no token is included"
  value       = { for env in local.environments : env => "projects/${data.google_project.telegram_setup.number}/secrets/${google_secret_manager_secret.telegram_bot[env].secret_id}" }
}
