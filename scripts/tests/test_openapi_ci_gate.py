import json
import re
import shutil
import subprocess
import unittest
from pathlib import Path
from scripts.ci.scope import classify


REPOSITORY_ROOT = Path(__file__).resolve().parents[2]
CI_WORKFLOW = REPOSITORY_ROOT / ".github" / "workflows" / "ci-pr.yml"
RELEASE_WORKFLOW = REPOSITORY_ROOT / ".github" / "workflows" / "build-release.yml"
RESOLVER = REPOSITORY_ROOT / "scripts" / "resolve-affected-ci-targets.ps1"
POWERSHELL = shutil.which("pwsh") or shutil.which("powershell.exe") or shutil.which("powershell")


def job_body(workflow: str, job_name: str) -> str:
    match = re.search(
        rf"(?ms)^  {re.escape(job_name)}:\s*\n(?P<body>.*?)(?=^  [A-Za-z0-9_-]+:\s*$|\Z)",
        workflow,
    )
    if match is None:
        raise AssertionError(f"CI workflow is missing job {job_name!r}")
    return match.group("body")


class OpenApiCiGateTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls) -> None:
        cls.workflow = CI_WORKFLOW.read_text(encoding="utf-8")
        cls.static_job = job_body(cls.workflow, "static-architecture-audits")

    def test_generation_check_runs_for_contracts_without_an_application_matrix(self) -> None:
        self.assertTrue(classify(["contracts/openapi/identity-auth.v1.openapi.json"])["checks"]["static"])
        self.assertFalse(classify(["docs/codebase/INDEX.md"])["checks"]["static"])
        self.assertIn("needs: detect", self.static_job)
        self.assertIn("if: needs.detect.outputs.check_static == 'true'", self.static_job)
        self.assertIn(
            "actions/setup-node@949feb2413d6458794dcd2491c4babbbce0c15c1 # v7",
            self.static_job,
        )
        self.assertIn('node-version: "24"', self.static_job)
        self.assertEqual(
            self.static_job.count("run: node scripts/generate-api-route-inventory.js --check"),
            1,
        )
        self.assertEqual(
            self.static_job.count(
                "run: node scripts/generate-openapi-typescript-client.js --check"
            ),
            1,
        )

    def test_release_static_gate_requires_inventory_and_client_freshness(self) -> None:
        release_job = job_body(RELEASE_WORKFLOW.read_text(encoding="utf-8"), "release-static-gate")
        self.assertIn("needs.detect.outputs.check_static == 'true'", release_job)
        self.assertIn("needs.detect.outputs.ci_verified != 'true'", release_job)
        self.assertIn('node-version: "24"', release_job)
        inventory_check = "node scripts/generate-api-route-inventory.js --check"
        client_check = "node scripts/generate-openapi-typescript-client.js --check"
        self.assertIn(inventory_check, release_job)
        self.assertIn(client_check, release_job)
        self.assertLess(release_job.index(inventory_check), release_job.index(client_check))

    @unittest.skipUnless(POWERSHELL, "PowerShell is required for routing checks")
    def test_contract_only_change_cannot_bypass_static_gate(self) -> None:
        selection = self.resolve("contracts/openapi/identity-auth.v1.openapi.json")
        self.assertFalse(selection["has_service_changes"])
        self.assertEqual(selection["service_matrix"]["include"], [])
        self.assertIn(
            "run: node scripts/generate-openapi-typescript-client.js --check",
            self.static_job,
        )

    @unittest.skipUnless(POWERSHELL, "PowerShell is required for routing checks")
    def test_identity_auth_service_change_selects_identity_and_static_gate(self) -> None:
        selection = self.resolve(
            "services/identity-service/src/main/java/com/custoking/ims/identityservice/"
            "application/IdentityAuthService.java"
        )
        selected_names = [entry["name"] for entry in selection["service_matrix"]["include"]]
        self.assertTrue(selection["has_service_changes"])
        self.assertEqual(selected_names, ["identity-service"])
        self.assertIn(
            "run: node scripts/generate-openapi-typescript-client.js --check",
            self.static_job,
        )

    @staticmethod
    def resolve(changed_file: str) -> dict:
        completed = subprocess.run(
            [
                POWERSHELL,
                "-NoProfile",
                "-ExecutionPolicy",
                "Bypass",
                "-File",
                str(RESOLVER),
                "-Environment",
                "prod",
                "-ChangedFilesOverride",
                changed_file,
            ],
            cwd=REPOSITORY_ROOT,
            check=True,
            capture_output=True,
            text=True,
        )
        return json.loads(completed.stdout)

    @unittest.skipUnless(POWERSHELL, "PowerShell is required for routing checks")
    def test_catalog_rule_fixture_selects_both_rule_implementations(self) -> None:
        selection = self.resolve("contracts/catalog-form-rule-fixtures.json")
        selected_names = [entry["name"] for entry in selection["service_matrix"]["include"]]
        self.assertEqual(selected_names, ["frontend", "school-core-service"])


if __name__ == "__main__":
    unittest.main()
