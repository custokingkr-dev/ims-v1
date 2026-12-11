"""Offline counterexamples for a signing-only dev recovery; no artifact code runs."""
import copy
from datetime import datetime, timezone
import hashlib
import importlib.util
import io
import json
from pathlib import Path
import tempfile
import unittest
from unittest import mock
import urllib.error
import zipfile

SCRIPT = Path(__file__).with_name("recover_dev_signing.py")
if SCRIPT.exists():
    SPEC = importlib.util.spec_from_file_location("recover_dev_signing", SCRIPT)
    recovery = importlib.util.module_from_spec(SPEC)
    SPEC.loader.exec_module(recovery)
else:
    recovery = None

REPO = "custokingkr-dev/ims-v1"
RUN = 48783500679
ARTIFACT = 16524546622
SHA = "2f602f8a12dad5f6b71aaa23332c4de5c243e6bd"
SCANNER = "setup-trivy@3fb12ec12f41e471780db15c232d5dd185dcb514;cli=v0.70.0;json-v2"
REGISTRY = "asia-south2-docker.pkg.dev/custoking-dev/custoking"
NOW = datetime(2026, 12, 11, 13, 10, tzinfo=timezone.utc)


class Fixture:
    def __init__(self):
        self.env = {"GH_TOKEN": "private-test-token", "GITHUB_REPOSITORY": REPO,
                    "GITHUB_REF": "refs/heads/dev", "GITHUB_EVENT_NAME": "workflow_dispatch",
                    "INPUT_TARGET_ENV": "dev", "INPUT_COMMIT_SHA": "", "INPUT_FORCE_FULL_DEPLOY": "false"}
        repository = {"id": 1207086249, "full_name": REPO, "fork": False}
        self.run = {"id": RUN, "workflow_id": 326457466, "path": ".github/workflows/build-release.yml",
                    "head_sha": SHA, "head_branch": "dev", "status": "completed", "conclusion": "failure",
                    "event": "workflow_dispatch", "run_attempt": 1, "repository": repository,
                    "head_repository": copy.deepcopy(repository), "created_at": "2026-12-11T12:33:39Z",
                    "updated_at": "2026-12-11T13:01:39Z", "head_commit": {"id": SHA}}
        names = ["Verify commit belongs to environment branch", "Resolve immutable release images",
                 "Enforce exact-digest Trivy gates and evidence", "Verify changed Cloud Run services",
                 "Gateway health smoke after rollout", "Sign dev-tested image digests",
                 "Approve dev-tested image digests for production", "Write release summary",
                 "Run actions/upload-artifact@cf430e030ddbb5b0abf93d22962f4752f3646cd9"]
        steps = [{"name": name, "number": index + 1, "status": "completed",
                  "conclusion": "failure" if index == 5 else "skipped" if index == 6 else "success"}
                 for index, name in enumerate(names)]
        self.jobs = {"total_count": 3, "jobs": [{"id": index + 1, "run_id": RUN, "run_attempt": 1,
            "head_sha": SHA, "name": name, "status": "completed", "conclusion": "failure" if name == "release" else "success",
            "started_at": "2026-12-11T12:42:27Z", "completed_at": "2026-12-11T13:01:38Z",
            "steps": steps if name == "release" else []} for index, name in enumerate(("resolve-target", "detect / detect", "release"))]}
        digest = "sha256:" + "b" * 64
        runtime = "sha256:" + "c" * 64
        image = REGISTRY + "/custoking-identity-service@"
        self.documents = {"images.json": {"commit": SHA, "environment": "dev", "registry": REGISTRY,
            "resolvedAtUtc": "2026-12-11T12:43:23.4789443Z", "services": [{"service": "identity-service",
            "image": "custoking-identity-service", "context": "./.", "sourceId": "a" * 64, "sourceTag": "src-" + "a" * 64,
            "resolvedTag": "src-" + "a" * 64, "securityPatchEpoch": "2026-10-20", "digest": digest,
            "immutableRef": image + digest, "runtimeDigest": runtime, "runtimeRef": image + runtime}]},
            "trivy/exact-digest-scan.json": {"commit": SHA, "environment": "dev", "scanner": SCANNER,
                "scannedAtUtc": "2026-12-11T12:46:33.7485252Z", "verdictCacheTtlHours": 24.0,
                "scannedCount": 1, "cachedCount": 0, "services": [{"service": "identity-service", "immutableImage": image + digest,
                "digestKey": "sha256-" + "b" * 64, "highCriticalGate": "success", "sarifScan": "success", "source": "scanned",
                "tableEvidence": "release-evidence/trivy/identity-service-sha256-" + "b" * 64 + ".table.txt",
                "sarifEvidence": "release-evidence/trivy/identity-service-sha256-" + "b" * 64 + ".sarif", "passed": True}]},
            "trivy/scan-cache.json": {"bucket": "custoking-dev-scan-evidence", "ttlHours": 24.0, "scanner": SCANNER, "restored": []},
            "services-smoke.json": {"environment": "dev", "checkedAtUtc": "2026-12-11T13:01:10.8931663Z",
                "services": [{"service": "identity-service", "cloudRunService": "custoking-identity-service-dev",
                "revision": "custoking-identity-service-dev-mxizfi6h", "image": image + runtime,
                "ready": True, "latestTrafficPercent": 100, "httpStatus": None}]},
            "gateway-smoke.json": {"environment": "dev", "service": "custoking-api-gateway-dev", "status": "UP",
                "gatewayUrl": "https://custoking-api-gateway-dev-hd4wfwk7mq-em.a.run.app",
                "endpoint": "https://custoking-api-gateway-dev-hd4wfwk7mq-em.a.run.app/gateway-health",
                "checkedAtUtc": "2026-12-11T13:01:14.0927084Z"}}
        self.extras = [("summary.md", b"release summary")]
        self.artifact = {"id": ARTIFACT, "name": "release-evidence-dev-" + SHA, "expired": False,
            "created_at": "2026-12-11T13:01:31Z", "expires_at": "2027-02-09T12:33:40Z",
            "archive_download_url": f"https://api.github.com/repos/{REPO}/actions/artifacts/{ARTIFACT}/zip",
            "workflow_run": {"id": RUN, "repository_id": 1207086249, "head_repository_id": 1207086249,
                "head_branch": "dev", "head_sha": SHA}}
        self.calls = []
        self.artifacts_extra = []
        self.archive_override = None

    def prepare(self):
        buffer = io.BytesIO()
        with zipfile.ZipFile(buffer, "w", zipfile.ZIP_DEFLATED) as archive:
            for name, document in self.documents.items():
                archive.writestr(name, document if isinstance(document, bytes) else json.dumps(document).encode())
            for name, value in self.extras:
                archive.writestr(name, value)
        self.archive = self.archive_override if self.archive_override is not None else buffer.getvalue()
        self.artifact["digest"] = "sha256:" + hashlib.sha256(self.archive).hexdigest()
        self.artifact["size_in_bytes"] = len(self.archive)

    def json(self, path):
        self.calls.append(path)
        if path == f"repos/{REPO}/actions/runs/{RUN}":
            return copy.deepcopy(self.run)
        if path == f"repos/{REPO}/actions/runs/{RUN}/attempts/1/jobs?per_page=100":
            return copy.deepcopy(self.jobs)
        if path == f"repos/{REPO}/actions/runs/{RUN}/artifacts?per_page=100":
            artifacts = [self.artifact, *self.artifacts_extra]
            return {"total_count": len(artifacts), "artifacts": copy.deepcopy(artifacts)}
        raise AssertionError("Unexpected or unbounded API request: " + path)

    def download(self, artifact_id):
        self.calls.append(("download", artifact_id))
        if artifact_id != ARTIFACT:
            raise AssertionError("Unexpected artifact ID")
        return self.archive


class RecoveryTest(unittest.TestCase):
    def setUp(self):
        self.assertIsNotNone(recovery, "strict signing recovery guard is missing")
        self.temp = tempfile.TemporaryDirectory()
        self.addCleanup(self.temp.cleanup)
        self.output = Path(self.temp.name) / "release-evidence"
        self.fixture = Fixture()

    def recover(self, prepare=True, ancestor=lambda _: True):
        if prepare:
            self.fixture.prepare()
        return recovery.recover(RUN, env=self.fixture.env, api=self.fixture, now=NOW,
                                ancestor=ancestor, output_dir=self.output)

    def rejects(self, **kwargs):
        with mock.patch("subprocess.run", side_effect=AssertionError("No artifact command may execute")):
            with self.assertRaises(recovery.RecoveryError):
                self.recover(**kwargs)
        self.assertFalse(self.output.exists(), "Rejected evidence must not produce signing inputs")

    def test_captured_shaped_fresh_evidence_writes_only_validated_json(self):
        self.fixture.extras.append(("untrusted.ps1", b"Set-Content should-never-exist hacked"))
        with mock.patch("subprocess.run", side_effect=AssertionError("No artifact command may execute")), \
                mock.patch("os.system", side_effect=AssertionError("No artifact shell may execute")):
            result = self.recover()
        self.assertEqual(SHA, result["commit_sha"])
        self.assertEqual(RUN, result["source_run_id"])
        self.assertEqual(ARTIFACT, result["artifact_id"])
        self.assertEqual({"images.json", "trivy/exact-digest-scan.json", "signing-recovery-source.json"},
                         {str(path.relative_to(self.output)).replace("\\", "/") for path in self.output.rglob("*") if path.is_file()})
        source = json.loads((self.output / "signing-recovery-source.json").read_text())
        self.assertEqual({"identity-service": "custoking-identity-service-dev-mxizfi6h"}, source["servingRevisions"])

    def test_wrong_repository_ref_target_event_or_mixed_inputs_fail_before_api(self):
        for key, value in (("GITHUB_REPOSITORY", "fork/ims-v1"), ("GITHUB_REF", "refs/heads/main"),
                           ("INPUT_TARGET_ENV", "prod"), ("GITHUB_EVENT_NAME", "push"),
                           ("INPUT_COMMIT_SHA", SHA), ("INPUT_FORCE_FULL_DEPLOY", "true"), ("GH_TOKEN", "")):
            with self.subTest(key=key):
                self.fixture = Fixture()
                self.fixture.env[key] = value
                self.rejects()
                self.assertEqual([], self.fixture.calls)

    def test_old_future_fork_main_or_wrong_workflow_run_is_rejected(self):
        mutations = [("created_at", "2026-12-11T06:00:00Z"), ("created_at", "2026-12-11T14:00:00Z"),
                     ("head_branch", "main"), ("path", ".github/workflows/other.yml"), ("conclusion", "success"),
                     ("head_sha", "main;echo unsafe"), ("head_repository", {"id": 1, "full_name": "fork/ims-v1", "fork": True})]
        for key, value in mutations:
            with self.subTest(key=key):
                self.fixture = Fixture()
                self.fixture.run[key] = value
                self.rejects()

    def test_nonancestor_commit_is_rejected(self):
        self.rejects(ancestor=lambda _: False)

    def test_earlier_job_or_gate_failure_or_missing_smoke_cannot_recover(self):
        for scenario in ("job", "gate", "smoke", "upload", "another-failure", "truncated"):
            with self.subTest(scenario=scenario):
                self.fixture = Fixture()
                steps = self.fixture.jobs["jobs"][-1]["steps"]
                if scenario == "job":
                    self.fixture.jobs["jobs"][0]["conclusion"] = "failure"
                elif scenario == "gate":
                    steps[2]["conclusion"] = "failure"
                elif scenario == "smoke":
                    steps[4]["conclusion"] = "skipped"
                elif scenario == "upload":
                    steps[-1]["conclusion"] = "failure"
                elif scenario == "another-failure":
                    steps[-2]["conclusion"] = "failure"
                else:
                    self.fixture.jobs["total_count"] = 101
                self.rejects()

    def test_ambiguous_expired_wrong_run_or_wrong_commit_artifact_is_rejected(self):
        for scenario in ("duplicate", "expired", "run", "commit", "name", "url"):
            with self.subTest(scenario=scenario):
                self.fixture = Fixture()
                if scenario == "duplicate":
                    self.fixture.artifacts_extra.append(copy.deepcopy(self.fixture.artifact))
                elif scenario == "expired":
                    self.fixture.artifact["expired"] = True
                elif scenario in ("run", "commit"):
                    self.fixture.artifact["workflow_run"]["id" if scenario == "run" else "head_sha"] = 1 if scenario == "run" else "f" * 40
                elif scenario == "name":
                    self.fixture.artifact["name"] += "-other"
                else:
                    self.fixture.artifact["archive_download_url"] = "https://attacker.invalid/zip"
                self.rejects()

    def test_archive_digest_size_and_format_are_verified(self):
        for scenario in ("digest", "size", "zip"):
            with self.subTest(scenario=scenario):
                self.fixture = Fixture()
                if scenario == "zip":
                    self.fixture.archive_override = b"not a ZIP archive"
                self.fixture.prepare()
                if scenario == "digest":
                    self.fixture.artifact["digest"] = "sha256:" + "0" * 64
                elif scenario == "size":
                    self.fixture.artifact["size_in_bytes"] += 1
                self.rejects(prepare=False)

    def test_zip_traversal_duplicate_bad_json_and_oversized_member_are_rejected(self):
        for scenario in ("traversal", "duplicate", "json", "keys", "size"):
            with self.subTest(scenario=scenario):
                self.fixture = Fixture()
                if scenario == "traversal":
                    self.fixture.extras.append(("../untrusted.ps1", b"bad"))
                elif scenario == "duplicate":
                    self.fixture.extras.append(("IMAGES.JSON", b"{}"))
                elif scenario == "json":
                    self.fixture.documents["images.json"] = b"{"
                elif scenario == "keys":
                    self.fixture.documents["images.json"] = b'{"environment":"prod","environment":"dev"}'
                else:
                    self.fixture.documents["images.json"] = b" " * (128 * 1024 + 1)
                self.rejects()

    def test_manifest_commit_source_tag_registry_service_and_digest_bindings(self):
        mutations = [("commit", "f" * 40), ("registry", REGISTRY.replace("custoking-dev", "custoking-prod")),
                     ("service", "../identity-service"), ("image", "custoking-frontend"), ("sourceId", "bad"),
                     ("sourceTag", "src-" + "d" * 64), ("immutableRef", REGISTRY + "/custoking-identity-service:latest"),
                     ("runtimeRef", REGISTRY + "/custoking-identity-service@sha256:" + "d" * 64)]
        for key, value in mutations:
            with self.subTest(key=key):
                self.fixture = Fixture()
                manifest = self.fixture.documents["images.json"]
                (manifest if key in ("commit", "registry") else manifest["services"][0])[key] = value
                self.rejects()

    def test_exact_scan_failures_staleness_scanner_mismatch_or_cached_source_are_rejected(self):
        mutations = [("scanner", "different"), ("scannedAtUtc", "2026-12-10T12:00:00Z"),
                     ("passed", False), ("highCriticalGate", "failure"), ("sarifScan", "skipped"),
                     ("digestKey", "sha256-" + "d" * 64), ("source", "cached")]
        for key, value in mutations:
            with self.subTest(key=key):
                self.fixture = Fixture()
                scan = self.fixture.documents["trivy/exact-digest-scan.json"]
                (scan if key in ("scanner", "scannedAtUtc") else scan["services"][0])[key] = value
                self.rejects()

    def test_smoke_must_cover_exact_ready_runtime_images_and_healthy_dev_gateway(self):
        for scenario in ("ready", "traffic", "image", "coverage", "gateway", "environment", "missing-revision", "foreign-revision", "long-revision", "invalid-dns"):
            with self.subTest(scenario=scenario):
                self.fixture = Fixture()
                services = self.fixture.documents["services-smoke.json"]["services"]
                if scenario == "coverage":
                    services.clear()
                elif scenario == "gateway":
                    self.fixture.documents["gateway-smoke.json"]["status"] = "DOWN"
                elif scenario == "environment":
                    self.fixture.documents["gateway-smoke.json"]["environment"] = "prod"
                elif scenario == "missing-revision":
                    services[0].pop("revision")
                elif scenario == "foreign-revision":
                    services[0]["revision"] = "custoking-frontend-dev-mxizfi6h"
                elif scenario == "long-revision":
                    services[0]["revision"] = "custoking-identity-service-dev-" + "x" * 63
                elif scenario == "invalid-dns":
                    services[0]["revision"] = "custoking-identity-service-dev-trailing-"
                else:
                    services[0][{"ready": "ready", "traffic": "latestTrafficPercent", "image": "image"}[scenario]] = {
                        "ready": False, "traffic": 99, "image": "wrong-image"}[scenario]
                self.rejects()

    def test_changed_source_attempt_is_rejected_before_writing(self):
        original = self.fixture.json
        reads = []

        def changed(path):
            result = original(path)
            if path == f"repos/{REPO}/actions/runs/{RUN}":
                reads.append(path)
                if len(reads) > 1:
                    result["run_attempt"] = 2
            return result

        self.fixture.json = changed
        self.rejects()

    def test_later_recovery_run_does_not_block_original_source(self):
        self.fixture.env["GITHUB_RUN_ID"] = "48799999999"
        result = self.recover()
        self.assertEqual(RUN, result["source_run_id"])
        self.assertFalse(any("workflows/" in path for path in self.fixture.calls if isinstance(path, str)))

    def test_manifest_service_duplicates_and_empty_service_sets_are_rejected(self):
        for scenario in ("duplicate", "empty"):
            with self.subTest(scenario=scenario):
                self.fixture = Fixture()
                services = self.fixture.documents["images.json"]["services"]
                if scenario == "duplicate":
                    services.append(copy.deepcopy(services[0]))
                else:
                    services.clear()
                self.rejects()

    def test_archive_missing_evidence_or_symlink_is_rejected(self):
        for scenario in ("missing", "symlink", "archive-size"):
            with self.subTest(scenario=scenario):
                self.fixture = Fixture()
                if scenario == "missing":
                    self.fixture.documents.pop("gateway-smoke.json")
                elif scenario == "symlink":
                    link = zipfile.ZipInfo("untrusted-link")
                    link.create_system = 3
                    link.external_attr = 0o120777 << 16
                    self.fixture.extras.append((link, b"/outside"))
                self.fixture.prepare()
                if scenario == "archive-size":
                    self.fixture.artifact["size_in_bytes"] = 10 * 1024 * 1024 + 1
                self.rejects(prepare=False)


class TransportTest(unittest.TestCase):
    def setUp(self):
        self.assertIsNotNone(recovery, "recovery transport is missing")

    def test_signed_blob_redirect_does_not_receive_github_bearer(self):
        requests = []
        destination = "https://example.blob.core.windows.net/artifacts/file.zip?sig=private"

        class Opener:
            def open(self, request, timeout):
                requests.append(request)
                if len(requests) == 1:
                    raise urllib.error.HTTPError(request.full_url, 302, "redirect", {"Location": destination}, None)
                return io.BytesIO(b"zip-bytes")

        with mock.patch.dict("os.environ", {"GH_TOKEN": "private-token"}):
            api = recovery.RecoveryAPI()
        api.opener = Opener()
        self.assertEqual(b"zip-bytes", api.download(ARTIFACT))
        self.assertEqual("Bearer private-token", requests[0].get_header("Authorization"))
        self.assertIsNone(requests[1].get_header("Authorization"))

    def test_untrusted_redirects_are_rejected_before_a_second_request(self):
        for destination in ("http://example.blob.core.windows.net/file", "https://attacker.invalid/file",
                            "https://example.blob.core.windows.net.attacker.invalid/file",
                            "https://user:password@example.blob.core.windows.net/file", "https://example.blob.core.windows.net:444/file"):
            with self.subTest(destination=destination):
                requests = []

                class Opener:
                    def open(self, request, timeout):
                        requests.append(request)
                        raise urllib.error.HTTPError(request.full_url, 302, "redirect", {"Location": destination}, None)

                with mock.patch.dict("os.environ", {"GH_TOKEN": "private-token"}):
                    api = recovery.RecoveryAPI()
                api.opener = Opener()
                with self.assertRaises(recovery.RecoveryError):
                    api.download(ARTIFACT)
                self.assertEqual(1, len(requests))

    def test_second_signed_blob_redirect_is_not_followed(self):
        requests = []

        class Opener:
            def open(self, request, timeout):
                requests.append(request)
                raise urllib.error.HTTPError(request.full_url, 302, "redirect",
                                             {"Location": "https://example.blob.core.windows.net/another"}, None)

        with mock.patch.dict("os.environ", {"GH_TOKEN": "private-token"}):
            api = recovery.RecoveryAPI()
        api.opener = Opener()
        with self.assertRaises(urllib.error.HTTPError):
            api.download(ARTIFACT)
        self.assertEqual(2, len(requests))
        self.assertIsNone(requests[1].get_header("Authorization"))


if __name__ == "__main__":
    unittest.main()
