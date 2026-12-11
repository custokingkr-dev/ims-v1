"""Run the release scanner and actual cache/admission workflow bodies offline."""
import copy
import importlib.util
import json
import os
from pathlib import Path
import re
import shutil
import subprocess
import tempfile
import textwrap
import unittest

from scripts.ci.test_scan_deployed_images import SecretTrivyFixture, TrivyFixture

SCRIPT = Path(__file__).with_name("scan_release_images.py")
if SCRIPT.exists():
    SPEC = importlib.util.spec_from_file_location("scan_release_images", SCRIPT)
    release = importlib.util.module_from_spec(SPEC)
    SPEC.loader.exec_module(release)
else:
    release = None

DIGEST = "sha256:" + "a" * 64
IMAGE = "asia-south2-docker.pkg.dev/custoking-dev/custoking/custoking-identity-service@" + DIGEST
SCANNER = "setup-trivy@3fb12ec12f41e471780db15c232d5dd185dcb514;cli=v0.70.0;json-v2"
ROOT = Path(__file__).resolve().parents[2]
PS = shutil.which("pwsh") or shutil.which("powershell")
PORTABLE_PS = Path("D:/Projects/ims-wt/ci-validation-tools/powershell/pwsh.exe")
if PORTABLE_PS.is_file():
    PS = str(PORTABLE_PS)


class ReleaseScannerTest(unittest.TestCase):
    def setUp(self):
        self.assertIsNotNone(release, "release scanner implementation is missing")
        self.folder = tempfile.TemporaryDirectory()
        self.addCleanup(self.folder.cleanup)
        self.output = Path(self.folder.name) / "trivy"
        self.cache = Path(self.folder.name) / "cache"
        self.manifest = {"services": [{"service": "identity-service", "image": "custoking-identity-service",
            "digest": DIGEST, "immutableRef": IMAGE}]}

    def execute(self, fixture, cached=None):
        return release.scan_manifest(self.manifest, cached or {}, self.output, self.cache, run=fixture)

    def test_one_json_scan_derives_table_sarif_and_gate_for_unfixed_high(self):
        fixture = TrivyFixture()
        result = self.execute(fixture)
        self.assertEqual(1, fixture.image_calls)
        self.assertEqual(2, fixture.db_calls)
        self.assertEqual("failure", result["outputs"]["identity_gate"])
        self.assertEqual("success", result["outputs"]["identity_sarif"])
        self.assertEqual("vulnerabilities", result["status"])
        prefix = self.output / ("identity-service-sha256-" + "a" * 64)
        self.assertTrue(prefix.with_suffix(".table.txt").is_file())
        self.assertTrue(prefix.with_suffix(".sarif").is_file())
        self.assertNotIn("secret-image-config", prefix.with_suffix(".json").read_text())

    def test_cached_success_skips_registry_and_databases(self):
        result = self.execute(lambda _: self.fail("cached digests must not invoke scanner"), {"identity": True})
        self.assertEqual("passed", result["status"])
        self.assertEqual("skipped", result["outputs"]["identity_gate"])

    def test_scanner_error_cannot_be_reported_as_success(self):
        result = self.execute(TrivyFixture(failure="scan"))
        self.assertEqual("scanner_error", result["status"])
        self.assertEqual("failure", result["outputs"]["identity_gate"])
        self.assertEqual("failure", result["outputs"]["identity_sarif"])

    def test_low_finding_passes_gate_with_both_evidence_formats(self):
        result = self.execute(TrivyFixture("LOW"))
        self.assertEqual("passed", result["status"])
        self.assertEqual("success", result["outputs"]["identity_gate"])
        self.assertEqual("success", result["outputs"]["identity_sarif"])

    def table_fixture(self, severity, *, missing=False):
        fixture = TrivyFixture(severity)
        def run(args):
            result = fixture(args)
            if args[1] == "convert" and args[args.index("--format") + 1] == "table":
                destination = Path(args[args.index("--output") + 1])
                if missing:
                    destination.unlink()
                else:
                    # Trivy 0.70.0 creates an empty table when the severity filter matches nothing.
                    destination.write_text("")
            return result
        return run

    def test_successful_empty_filtered_table_records_explicit_zero_findings(self):
        result = self.execute(self.table_fixture("LOW"))
        self.assertEqual("passed", result["status"])
        self.assertEqual("success", result["outputs"]["identity_gate"])
        self.assertEqual("success", result["outputs"]["identity_sarif"])
        table = next(self.output.glob("*.table.txt")).read_text()
        self.assertIn("No HIGH/CRITICAL findings", table)
        self.assertIn(IMAGE, table)

    def test_empty_table_cannot_hide_high_findings(self):
        result = self.execute(self.table_fixture("HIGH"))
        self.assertEqual("scanner_error", result["status"])
        self.assertEqual("failure", result["outputs"]["identity_gate"])

    def test_missing_table_is_an_error_even_for_zero_high_findings(self):
        result = self.execute(self.table_fixture("LOW", missing=True))
        self.assertEqual("scanner_error", result["status"])
        self.assertEqual("failure", result["outputs"]["identity_gate"])

    def test_same_immutable_reference_is_scanned_once_for_multiple_services(self):
        self.manifest["services"].append({"service": "frontend", "image": "custoking-identity-service",
            "digest": DIGEST, "immutableRef": IMAGE})
        fixture = TrivyFixture("LOW")
        result = self.execute(fixture)
        self.assertEqual(1, fixture.image_calls)
        self.assertEqual("success", result["outputs"]["identity_gate"])
        self.assertEqual("success", result["outputs"]["frontend_gate"])
        self.assertTrue((self.output / ("frontend-sha256-" + "a" * 64 + ".sarif")).is_file())

    def test_high_secret_blocks_release_and_is_redacted_in_all_evidence(self):
        result = self.execute(SecretTrivyFixture())
        self.assertEqual("vulnerabilities", result["status"])
        self.assertEqual("failure", result["outputs"]["identity_gate"])
        self.assertEqual("success", result["outputs"]["identity_sarif"])
        for path in self.output.iterdir():
            self.assertNotIn("synthetic-secret-value-do-not-publish", path.read_text())
        report = next(self.output.glob("*.json"))
        secret = json.loads(report.read_text())["Results"][0]["Secrets"][0]
        self.assertEqual("github-pat", secret["RuleID"])
        self.assertEqual("HIGH", secret["Severity"])

    def test_sarif_conversion_error_fails_even_with_low_severity(self):
        result = self.execute(TrivyFixture("LOW", failure="convert"))
        self.assertEqual("scanner_error", result["status"])
        self.assertEqual("failure", result["outputs"]["identity_gate"])
        self.assertEqual("failure", result["outputs"]["identity_sarif"])

    def test_duplicate_service_empty_tag_or_mismatched_digest_never_invokes_scanner(self):
        original = copy.deepcopy(self.manifest)
        variants = [{"services": []}, {"services": [original["services"][0]] * 2}]
        for field, value in (("immutableRef", IMAGE.replace("@" + DIGEST, ":latest")),
                             ("digest", "sha256:" + "b" * 64), ("service", "../unsafe")):
            variant = copy.deepcopy(original)
            variant["services"][0][field] = value
            variants.append(variant)
        for manifest in variants:
            with self.subTest(manifest=manifest):
                self.manifest = manifest
                with self.assertRaises(release.ScanError):
                    self.execute(lambda _: self.fail("invalid manifest must not invoke scanner"))


@unittest.skipUnless(PS, "PowerShell required to execute actual release cache/admission bodies")
class ReleaseCacheAdmissionTest(unittest.TestCase):
    def test_failed_install_cannot_run_scanner_with_unknown_binary(self):
        source = (ROOT / ".github/workflows/build-release.yml").read_text(encoding="utf-8-sig")
        block = source.split("- name: Scan uncached release digests once and derive gate/table/SARIF", 1)[1].split("      # Publish verdicts", 1)[0]
        expression = re.search(r"if: \$\{\{ (.+) \}\}", block)[1]
        for needs_scan, install, expected in (("true", "success", True), ("true", "failure", False), ("false", "skipped", True)):
            with self.subTest(needs_scan=needs_scan, install=install):
                value = expression.replace("always()", "True")
                for symbol, replacement in {"steps.images.outcome": "success", "steps.scan_cache.outputs.needs_scan": needs_scan,
                                             "steps.install_trivy.outcome": install}.items():
                    value = value.replace(symbol, repr(replacement))
                value = value.replace("&&", " and ").replace("||", " or ")
                self.assertRegex(value, r"^[a-zA-Z0-9_' !=()]+$")
                self.assertEqual(expected, bool(eval(value, {"__builtins__": {}}, {})))

    def execute_step(self, name, *, verdict_change=None, age_hours=1, gate="success", sarif="success", cached="false", evidence=True, bucket="offline-fixture"):
        from datetime import datetime, timedelta, timezone
        source = (ROOT / ".github/workflows/build-release.yml").read_text(encoding="utf-8-sig")
        match = re.search(r"^      - name: " + re.escape(name) + r"\n(.*?)(?=^      - name: |\Z)", source, re.M | re.S)
        self.assertIsNotNone(match, name)
        step = match.group(1)
        script = re.search(r"^        run: \|\n((?:^          .*\n|^\n)*)", step, re.M)
        self.assertIsNotNone(script, name)
        body = textwrap.dedent(script.group(1))
        body = body.replace("${{ needs.resolve-target.outputs.commit_sha }}", "f" * 40)
        body = body.replace("${{ needs.resolve-target.outputs.target_env }}", "dev")
        self.assertNotIn("${{", body)
        bindings = {"steps.images.outputs.identity_ref": IMAGE,
                    "steps.images.outputs.identity_digest_key": "sha256-" + "a" * 64,
                    "steps.trivy_scan.outputs.identity_gate": gate,
                    "steps.trivy_scan.outputs.identity_sarif": sarif,
                    "steps.scan_cache.outputs.identity_cached": cached}
        env = os.environ.copy()
        # Bind the workflow's actual env expressions. Missing or wrongly wired image
        # outputs become empty, rather than silently replacing them with expected values.
        declarations = re.search(r"^        env:\n(.*?)(?=^        run:)", step, re.M | re.S)
        if declarations:
            for key, value in re.findall(r"^          ([A-Z_]+): (.*)$", declarations.group(1), re.M):
                expression = re.fullmatch(r"\$\{\{ (.+) \}\}", value)
                env[key] = bindings.get(expression[1], "") if expression else value.strip('"')
        with tempfile.TemporaryDirectory(prefix="release-scan-admission-") as directory:
            folder = Path(directory)
            trivy = folder / "release-evidence/trivy"
            trivy.mkdir(parents=True)
            manifest = {"services": [{"service": "identity-service", "image": "custoking-identity-service",
                "digest": DIGEST, "immutableRef": IMAGE}]}
            (folder / "release-evidence/images.json").write_text(json.dumps(manifest))
            verdict = {"service": "identity-service", "immutableImage": IMAGE,
                "digestKey": "sha256-" + "a" * 64, "trivyAction": SCANNER, "gate": "success", "sarif": "success",
                "scannedAtUtc": (datetime.now(timezone.utc) - timedelta(hours=age_hours)).isoformat()}
            verdict.update(verdict_change or {})
            (folder / "verdict.json").write_text(json.dumps(verdict))
            if evidence:
                for suffix in (".table.txt", ".sarif"):
                    (trivy / ("identity-service-sha256-" + "a" * 64 + suffix)).write_text("existing evidence")
            env.update({"SCAN_EVIDENCE_BUCKET": bucket, "SCAN_EVIDENCE_TTL_HOURS": "24",
                        "GITHUB_OUTPUT": str(folder / "outputs.txt"), "SCAN_TEST_DIR": str(folder),
                        "SCAN_TEST_EVIDENCE": str(evidence).lower()})
            prefix = r'''
$ErrorActionPreference = "Stop"
function gcloud {
  [IO.File]::AppendAllText((Join-Path $env:SCAN_TEST_DIR "calls.jsonl"), (ConvertTo-Json -Compress -InputObject @($args)) + "`n")
  if ($args[0] -ne "storage") { throw "Unexpected non-storage command" }
  if ($args[1] -eq "cat") {
    Get-Content -Raw (Join-Path $env:SCAN_TEST_DIR "verdict.json")
    $global:LASTEXITCODE = 0
  } elseif ($args[1] -eq "cp") {
    if ([string]$args[2] -like "gs://*") {
      if ($env:SCAN_TEST_EVIDENCE -eq "true") {
        Set-Content -LiteralPath $args[3] -Value "restored evidence"
        $global:LASTEXITCODE = 0
      } else { $global:LASTEXITCODE = 1 }
    } else {
      if ([string]$args[3] -like "*/verdict.json") {
        Copy-Item -LiteralPath $args[2] -Destination (Join-Path $env:SCAN_TEST_DIR "written-verdict.json")
      }
      $global:LASTEXITCODE = 0
    }
  } elseif ($args[1] -eq "rm") { $global:LASTEXITCODE = 0 }
  else { throw "Unexpected storage operation" }
}
'''
            path = folder / "step.ps1"
            path.write_text(prefix + "\ntry {\n" + body + "\n} catch { Write-Error $_; exit 1 }\n")
            result = subprocess.run([PS, "-NoProfile", "-NonInteractive", "-ExecutionPolicy", "Bypass", "-File", str(path)],
                                    cwd=folder, env=env, capture_output=True, text=True, timeout=20)

            def read_text(path):
                raw = path.read_bytes()
                return raw.decode("utf-16" if raw.startswith(b"\xff\xfe") else "utf-8-sig")

            output_path = folder / "outputs.txt"
            outputs = dict(line.split("=", 1) for line in read_text(output_path).splitlines()) if output_path.exists() else {}
            calls_path = folder / "calls.jsonl"
            calls = [json.loads(line) for line in calls_path.read_text().splitlines()] if calls_path.exists() else []
            summary_path = trivy / "exact-digest-scan.json"
            summary = json.loads(read_text(summary_path)) if summary_path.exists() else None
            written_path = folder / "written-verdict.json"
            written = json.loads(read_text(written_path)) if written_path.exists() else None
            return result, outputs, calls, summary, written

    def test_current_exact_digest_cache_hit_avoids_scanner_setup(self):
        result, outputs, calls, _, _ = self.execute_step("Restore cached Trivy verdicts")
        self.assertEqual(0, result.returncode, result.stderr)
        self.assertEqual("true", outputs["identity_cached"])
        self.assertEqual("false", outputs["needs_scan"])
        self.assertEqual(3, len(calls))

    def test_absent_cache_bucket_still_installs_scanner_for_uncached_images(self):
        result, outputs, calls, _, _ = self.execute_step("Restore cached Trivy verdicts", bucket="")
        self.assertEqual(0, result.returncode, result.stderr)
        self.assertEqual("false", outputs["identity_cached"])
        self.assertEqual("true", outputs["needs_scan"])
        self.assertEqual([], calls)

    def test_stale_future_wrong_digest_image_or_scanner_verdict_is_a_miss(self):
        variants = [({"trivyAction": "ed142fd0673e97e23eac54620cfb913e5ce36c25"}, 1),
                    ({"digestKey": "sha256-" + "b" * 64}, 1), ({"immutableImage": IMAGE.replace("a" * 64, "b" * 64)}, 1),
                    ({"service": "frontend"}, 1), ({"gate": "failure"}, 1), ({}, 25), ({}, -1)]
        for change, age in variants:
            with self.subTest(change=change, age=age):
                result, outputs, calls, _, _ = self.execute_step("Restore cached Trivy verdicts", verdict_change=change, age_hours=age)
                self.assertEqual(0, result.returncode, result.stderr)
                self.assertEqual("false", outputs["identity_cached"])
                self.assertEqual("true", outputs["needs_scan"])
                self.assertEqual(1, len(calls))

    def test_missing_cached_evidence_is_a_miss(self):
        result, outputs, _, _, _ = self.execute_step("Restore cached Trivy verdicts", evidence=False)
        self.assertEqual(0, result.returncode, result.stderr)
        self.assertEqual("false", outputs["identity_cached"])
        self.assertEqual("true", outputs["needs_scan"])

    def test_failed_gate_or_scanner_invalidates_verdict_and_never_stores_a_pass(self):
        for gate, sarif in (("failure", "success"), ("failure", "failure"), ("success", "failure")):
            with self.subTest(gate=gate, sarif=sarif):
                result, _, calls, _, written = self.execute_step("Store Trivy verdicts for reuse", gate=gate, sarif=sarif)
                self.assertEqual(0, result.returncode, result.stderr)
                self.assertIsNone(written)
                self.assertEqual([["storage", "rm", "gs://offline-fixture/trivy/v1/identity-service/sha256-" + "a" * 64 + "/verdict.json", "--quiet"]], calls)

    def test_pass_is_published_only_after_both_evidence_objects(self):
        result, _, calls, _, written = self.execute_step("Store Trivy verdicts for reuse")
        self.assertEqual(0, result.returncode, result.stderr)
        self.assertEqual(3, len(calls))
        self.assertTrue(calls[-1][3].endswith("/verdict.json"))
        self.assertEqual(SCANNER, written["trivyAction"])
        self.assertEqual(IMAGE, written["immutableImage"])

    def test_aggregate_admission_rejects_failed_scan_or_missing_evidence(self):
        for gate, sarif, evidence in (("failure", "success", True), ("failure", "failure", True), ("success", "success", False)):
            with self.subTest(gate=gate, sarif=sarif, evidence=evidence):
                result, _, _, summary, _ = self.execute_step("Enforce exact-digest Trivy gates and evidence", gate=gate, sarif=sarif, evidence=evidence)
                self.assertNotEqual(0, result.returncode)
                self.assertFalse(summary["services"][0]["passed"])

    def test_aggregate_preserves_scanned_and_cached_evidence_schema(self):
        for cached, gate, sarif, source in (("false", "success", "success", "scanned"), ("true", "skipped", "skipped", "cached")):
            with self.subTest(source=source):
                result, _, _, summary, _ = self.execute_step("Enforce exact-digest Trivy gates and evidence", gate=gate, sarif=sarif, cached=cached)
                self.assertEqual(0, result.returncode, result.stderr)
                self.assertEqual({"commit", "environment", "scanner", "scannedAtUtc", "verdictCacheTtlHours", "scannedCount", "cachedCount", "services"}, set(summary))
                self.assertEqual(1, summary["scannedCount"] + summary["cachedCount"])
                service = summary["services"][0]
                self.assertEqual(source, service["source"])
                self.assertTrue(service["passed"])
                self.assertEqual({"service", "immutableImage", "digestKey", "highCriticalGate", "sarifScan", "source", "tableEvidence", "sarifEvidence", "passed"}, set(service))


if __name__ == "__main__":
    unittest.main()
