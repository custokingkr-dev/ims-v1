"""Offline contracts for the real inventory and scanner orchestrator."""
import copy
import importlib.util
import json
from pathlib import Path
import subprocess
import tempfile
import unittest

SCRIPT = Path(__file__).with_name("scan_deployed_images.py")
if SCRIPT.exists():
    SPEC = importlib.util.spec_from_file_location("scan_deployed_images", SCRIPT)
    scan = importlib.util.module_from_spec(SPEC)
    SPEC.loader.exec_module(scan)
else:
    scan = None

SERVICES = ("identity-service", "school-core-service", "operations-service",
            "platform-service", "billing-service", "api-gateway", "frontend")
IMAGE = "asia-south2-docker.pkg.dev/custoking-dev/custoking/custoking-identity-service@sha256:" + "a" * 64


class CloudFixture:
    def __init__(self):
        self.services = {}
        self.revisions = {}
        self.fail = None
        for project in ("custoking-dev", "custoking-prod"):
            env = project.removeprefix("custoking-")
            self.services[project] = []
            for index, service in enumerate(SERVICES):
                name = f"custoking-{service}-{env}"
                revision = name + "-00001-abc"
                self.services[project].append({"metadata": {"name": name}, "status": {
                    "conditions": [{"type": "RoutesReady", "status": "True"}],
                    "traffic": [{"revisionName": revision, "percent": 100}],
                    "latestCreatedRevisionName": name + "-unused-warming"}})
                image = (f"asia-south2-docker.pkg.dev/custoking-dev/custoking/custoking-{service}@sha256:"
                         + str(index + 1) * 64)
                self.add_revision(project, name, revision, image)

    def add_revision(self, project, service, name, image):
        self.revisions[project, name] = {"metadata": {"name": name, "labels": {
            "serving.knative.dev/service": service, "cloud.googleapis.com/location": "asia-south2"}},
            "spec": {"containers": [{"image": image}]},
            "status": {"imageDigest": image, "conditions": [{"type": "Ready", "status": "True"}]}}

    def __call__(self, args):
        project = next(arg.split("=", 1)[1] for arg in args if arg.startswith("--project="))
        if project == self.fail:
            return subprocess.CompletedProcess(args, 1, "", "secret diagnostic must not escape")
        if args[1:4] == ["run", "services", "list"]:
            if "--limit=33" not in args or "--region=asia-south2" not in args:
                raise AssertionError("Inventory calls must be bounded and region-specific")
            payload = self.services[project]
        elif args[1:4] == ["run", "revisions", "describe"]:
            payload = self.revisions[project, args[4]]
        else:
            raise AssertionError("Only read-only list and describe operations are allowed")
        return subprocess.CompletedProcess(args, 0, json.dumps(payload), "")


class InventoryTest(unittest.TestCase):
    def setUp(self):
        self.assertIsNotNone(scan, "deployed-image inventory implementation is missing")
        self.cloud = CloudFixture()

    def test_shared_dev_prod_digests_scan_once_without_latest_warming_revision(self):
        inventory = scan.discover_images(run=self.cloud)
        self.assertEqual(7, len(inventory["images"]))
        self.assertTrue(all(len(item["routes"]) == 2 for item in inventory["images"]))
        self.assertFalse(any("warming" in route["revision"] for item in inventory["images"] for route in item["routes"]))

    def test_zero_percent_tag_and_optional_dashboard_are_included(self):
        service = self.cloud.services["custoking-prod"][0]
        name = service["metadata"]["name"]
        tagged = name + "-00002-tag"
        service["status"]["traffic"].append({"revisionName": tagged, "tag": "preview", "url": "https://preview.example", "percent": 0})
        self.cloud.add_revision("custoking-prod", name, tagged, IMAGE)
        dashboard = "custoking-dashboard-prod"
        self.cloud.services["custoking-prod"].append({"metadata": {"name": dashboard}, "status": {
            "conditions": [{"type": "RoutesReady", "status": "True"}],
            "traffic": [{"revisionName": dashboard + "-00001-abc", "percent": 100}]}})
        dash_image = "asia-south2-docker.pkg.dev/custoking-prod/custoking/custoking-dashboard@sha256:" + "b" * 64
        self.cloud.add_revision("custoking-prod", dashboard, dashboard + "-00001-abc", dash_image)
        inventory = scan.discover_images(run=self.cloud)
        self.assertEqual(9, len(inventory["images"]))
        tagged_routes = [route for item in inventory["images"] for route in item["routes"] if route.get("tag") == "preview"]
        self.assertEqual([tagged], [route["revision"] for route in tagged_routes])

    def test_bad_project_is_rejected_before_query(self):
        with self.assertRaises(scan.ScanError):
            scan.discover_images(projects=("custoking-other",), run=lambda _: self.fail("must not query"))

    def test_missing_required_service_or_empty_inventory_fails_closed(self):
        for services in ([], self.cloud.services["custoking-dev"][:-1]):
            with self.subTest(count=len(services)):
                self.cloud.services["custoking-dev"] = services
                with self.assertRaises(scan.ScanError):
                    scan.discover_images(run=self.cloud)

    def test_partial_project_failure_is_not_a_successful_subset(self):
        self.cloud.fail = "custoking-prod"
        with self.assertRaises(scan.ScanError) as error:
            scan.discover_images(run=self.cloud)
        self.assertNotIn("secret diagnostic", str(error.exception))

    def test_registry_digest_and_revision_ownership_are_enforced(self):
        revision = self.cloud.revisions["custoking-dev", "custoking-identity-service-dev-00001-abc"]
        original = copy.deepcopy(revision)
        invalid = (IMAGE.replace("custoking-dev/custoking", "attacker/custoking"),
                   IMAGE.replace("asia-south2-", "us-central1-"),
                   IMAGE.replace("/custoking/", "/other/"),
                   IMAGE.replace("@sha256:" + "a" * 64, ":latest"),
                   IMAGE[:-1], IMAGE + ";echo-pwned")
        for image in invalid:
            with self.subTest(image=image):
                revision["status"]["imageDigest"] = image
                with self.assertRaises(scan.ScanError):
                    scan.discover_images(run=self.cloud)
        revision.clear()
        revision.update(original)
        revision["metadata"]["labels"]["serving.knative.dev/service"] = "another-service"
        with self.assertRaises(scan.ScanError):
            scan.discover_images(run=self.cloud)

    def test_partial_traffic_unready_revision_and_sidecar_fail_closed(self):
        service = self.cloud.services["custoking-dev"][0]
        service["status"]["traffic"][0]["percent"] = 99
        with self.assertRaises(scan.ScanError):
            scan.discover_images(run=self.cloud)
        service["status"]["traffic"][0]["percent"] = 100
        revision = self.cloud.revisions["custoking-dev", "custoking-identity-service-dev-00001-abc"]
        revision["status"]["conditions"][0]["status"] = "False"
        with self.assertRaises(scan.ScanError):
            scan.discover_images(run=self.cloud)
        revision["status"]["conditions"][0]["status"] = "True"
        revision["spec"]["containers"].append({"image": IMAGE})
        with self.assertRaises(scan.ScanError):
            scan.discover_images(run=self.cloud)

    def test_split_traffic_and_same_revision_tag_routes_preserve_every_route(self):
        service = self.cloud.services["custoking-dev"][0]
        name = service["metadata"]["name"]
        first = name + "-00001-abc"
        second = name + "-00002-def"
        service["status"]["traffic"] = [{"revisionName": first, "percent": 75},
            {"revisionName": second, "percent": 25}, {"revisionName": first, "tag": "stable"}]
        self.cloud.add_revision("custoking-dev", name, second, IMAGE)
        inventory = scan.discover_images(run=self.cloud)
        routes = [route for item in inventory["images"] for route in item["routes"] if route["service"] == name]
        self.assertEqual([0, 25, 75], sorted(route["percent"] for route in routes))
        self.assertEqual(8, len(inventory["images"]))

    def test_truncated_service_list_and_unresolved_tag_target_fail_closed(self):
        self.cloud.services["custoking-dev"].extend([{"metadata": {"name": f"other-{index}"}} for index in range(26)])
        with self.assertRaises(scan.ScanError):
            scan.discover_images(run=self.cloud)
        self.cloud = CloudFixture()
        self.cloud.services["custoking-dev"][0]["status"]["traffic"].append({"tag": "preview"})
        with self.assertRaises(scan.ScanError):
            scan.discover_images(run=self.cloud)


class TrivyFixture:
    def __init__(self, severity="HIGH", failure=None):
        self.severity = severity
        self.failure = failure
        self.image_calls = 0
        self.db_calls = 0

    def __call__(self, args):
        if "--download-db-only" in args or "--download-java-db-only" in args:
            self.db_calls += 1
            return subprocess.CompletedProcess(args, 0, "", "")
        output = Path(args[args.index("--output") + 1])
        if args[1] == "image":
            self.image_calls += 1
            if self.failure == "scan":
                return subprocess.CompletedProcess(args, 17, "", "scanner transport failure")
            output.write_text(json.dumps({"SchemaVersion": 2, "ArtifactName": args[-1], "Metadata": {
                "ImageID": "sha256:" + "c" * 64, "ImageConfig": {"config": {"Env": ["PASSWORD=secret-image-config"]}}}, "Results": [
                {"Target": "os", "Vulnerabilities": [{"VulnerabilityID": "CVE-2026-1", "Severity": self.severity,
                 "PkgName": "example", "InstalledVersion": "1", "FixedVersion": ""}]}]}))
        elif args[1] == "convert":
            if self.failure == "convert":
                return subprocess.CompletedProcess(args, 1, "", "invalid SARIF")
            output.write_text(json.dumps({"version": "2.1.0", "runs": [{"tool": {"driver": {"name": "Trivy",
                "version": "0.70.0", "rules": [{"id": "CVE-2026-1"}]}}, "results": [{"ruleId": "CVE-2026-1",
                "ruleIndex": 0, "message": {"text": "vulnerable package"}, "locations": [{"physicalLocation": {
                "artifactLocation": {"uri": "os"}, "region": {"startLine": 1}}}]}]}]}))
        else:
            raise AssertionError("Unexpected scanner operation")
        return subprocess.CompletedProcess(args, 0, "", "")


class SecretTrivyFixture(TrivyFixture):
    """External scanner/converter boundary with one synthetic HIGH secret."""
    def __call__(self, args):
        result = super().__call__(args)
        if "--output" not in args:
            return result
        path = Path(args[args.index("--output") + 1])
        if args[1] == "image":
            report = json.loads(path.read_text())
            report["Results"] = [{"Target": "config.txt", "Class": "secret", "Type": "secret", "Secrets": [{
                "RuleID": "github-pat", "Category": "GitHub", "Severity": "HIGH", "Title": "GitHub Personal Access Token",
                "StartLine": 1, "EndLine": 1, "Match": "synthetic-secret-value-do-not-publish",
                "Layer": {"Digest": "sha256:" + "d" * 64, "CreatedBy": "RUN TOKEN=synthetic-secret-value-do-not-publish"},
                "Code": {"Lines": [{"Number": 1, "Content": "TOKEN=synthetic-secret-value-do-not-publish"}]}}]}]
            path.write_text(json.dumps(report))
        elif args[1] == "convert":
            report = json.loads(Path(args[-1]).read_text())
            secret = report["Results"][0]["Secrets"][0]
            sarif = json.loads(path.read_text())
            sarif["runs"][0]["tool"]["driver"]["rules"] = [{"id": "github-pat"}]
            sarif["runs"][0]["results"][0].update({"ruleId": "github-pat", "message": {"text": secret["Match"]}})
            path.write_text(json.dumps(sarif))
        return result


class ScannerTest(unittest.TestCase):
    def setUp(self):
        self.assertIsNotNone(scan, "deployed-image scanner implementation is missing")
        self.folder = tempfile.TemporaryDirectory()
        self.addCleanup(self.folder.cleanup)
        self.output = Path(self.folder.name) / "reports"
        self.inventory = {"images": [{"image": IMAGE, "routes": [{"project": "custoking-dev", "service":
            "custoking-identity-service-dev", "revision": "custoking-identity-service-dev-00001-abc", "percent": 100}]}]}

    def run_scan(self, fixture):
        return scan.scan_inventory(self.inventory, self.output, Path(self.folder.name) / "cache", run=fixture, workers=2)

    def test_unfixed_high_fails_gate_but_retains_full_report_and_sarif_without_rescan(self):
        fixture = TrivyFixture()
        result = self.run_scan(fixture)
        self.assertEqual("vulnerabilities", result["status"])
        self.assertEqual(1, scan.exit_code(result))
        self.assertEqual(1, fixture.image_calls)
        self.assertEqual(2, fixture.db_calls)
        self.assertEqual(1, result["highCriticalCount"])
        sarif = json.loads((self.output / "deployed-images.sarif").read_text())
        finding = sarif["runs"][0]["results"][0]
        self.assertIn(IMAGE, finding["message"]["text"])
        self.assertIn("custoking-identity-service-dev", finding["message"]["text"])

    def test_medium_finding_passes_gate_and_is_retained_in_sarif(self):
        result = self.run_scan(TrivyFixture("MEDIUM"))
        self.assertEqual("passed", result["status"])
        self.assertEqual(0, scan.exit_code(result))
        self.assertEqual(1, len(json.loads((self.output / "deployed-images.sarif").read_text())["runs"][0]["results"]))

    def test_image_configuration_environment_is_removed_from_published_json(self):
        self.run_scan(TrivyFixture())
        image_reports = list(self.output.glob("*.json"))
        self.assertEqual(1, len(image_reports))
        report = json.loads(image_reports[0].read_text())
        self.assertNotIn("secret-image-config", image_reports[0].read_text())
        self.assertEqual("sha256:" + "c" * 64, report["Metadata"]["ImageID"])

    def test_high_secret_fails_gate_and_retains_redacted_json_and_sarif(self):
        result = self.run_scan(SecretTrivyFixture())
        self.assertEqual("vulnerabilities", result["status"])
        self.assertEqual(1, result["highCriticalCount"])
        reports = list(self.output.glob("*.json"))
        secret = json.loads(reports[0].read_text())["Results"][0]["Secrets"][0]
        self.assertEqual("github-pat", secret["RuleID"])
        self.assertEqual("HIGH", secret["Severity"])
        self.assertNotIn("Code", secret)
        for path in list(self.output.glob("*.json")) + list(self.output.glob("*.sarif")):
            self.assertNotIn("synthetic-secret-value-do-not-publish", path.read_text())
        self.assertEqual("github-pat", json.loads((self.output / "deployed-images.sarif").read_text())["runs"][0]["results"][0]["ruleId"])

    def test_scanner_or_conversion_errors_are_distinct_from_vulnerabilities(self):
        for operation in ("scan", "convert"):
            with self.subTest(operation=operation):
                result = self.run_scan(TrivyFixture(failure=operation))
                self.assertEqual("scanner_error", result["status"])
                self.assertEqual(2, scan.exit_code(result))
                self.assertEqual(1, len(result["errors"]))

    def test_partial_scanner_failure_retains_successful_reports_without_complete_sarif(self):
        second = IMAGE.replace("a" * 64, "b" * 64)
        self.inventory["images"].append({"image": second, "routes": self.inventory["images"][0]["routes"]})
        fixture = TrivyFixture()

        def fail_second(args):
            if args[1] == "image" and args[-1] == second:
                return subprocess.CompletedProcess(args, 1, "", "remote error")
            return fixture(args)

        result = self.run_scan(fail_second)
        self.assertEqual("scanner_error", result["status"])
        self.assertEqual(1, result["highCriticalCount"])
        self.assertFalse(result["sarifComplete"])
        self.assertEqual(1, len(list(self.output.glob("*.json"))))
        self.assertFalse(json.loads((self.output / "deployed-images.sarif").read_text())["runs"][0]["invocations"][0]["executionSuccessful"])

    def test_malformed_scanner_metadata_is_an_evidence_error(self):
        fixture = TrivyFixture()

        def malformed(args):
            result = fixture(args)
            if args[1] == "image" and "--output" in args:
                path = Path(args[args.index("--output") + 1])
                report = json.loads(path.read_text())
                report["Metadata"] = ["invalid"]
                path.write_text(json.dumps(report))
            return result

        result = self.run_scan(malformed)
        self.assertEqual("scanner_error", result["status"])
        self.assertEqual(2, scan.exit_code(result))

    def test_empty_or_untrusted_inventory_never_invokes_scanner(self):
        for images in ([], [{"image": "malicious:latest", "routes": []}]):
            self.inventory["images"] = images
            with self.assertRaises(scan.ScanError):
                self.run_scan(lambda _: self.fail("must not run scanner"))

    def test_combined_sarif_remaps_rules_and_keeps_distinct_image_locations(self):
        self.inventory["images"].append({"image": IMAGE.replace("a" * 64, "b" * 64), "routes":
            [{"project": "custoking-prod", "service": "custoking-identity-service-prod", "revision":
              "custoking-identity-service-prod-00001-abc", "percent": 100}]})
        fixture = TrivyFixture()
        result = self.run_scan(fixture)
        sarif = json.loads((self.output / "deployed-images.sarif").read_text())["runs"][0]
        self.assertEqual(2, result["highCriticalCount"])
        self.assertEqual(2, fixture.image_calls)
        self.assertEqual(1, len(sarif["tool"]["driver"]["rules"]))
        self.assertEqual([0, 0], [finding["ruleIndex"] for finding in sarif["results"]])
        self.assertEqual(2, len({finding["locations"][0]["physicalLocation"]["artifactLocation"]["uri"]
                                 for finding in sarif["results"]}))


if __name__ == "__main__":
    unittest.main()
