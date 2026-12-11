#!/usr/bin/env python3
"""Validate prior dev release evidence for signing-only recovery. Never deploy or execute artifacts.

Cached scan recovery is deliberately unsupported: every selected image must have
a fresh successful scan in the source run. Later recovery runs do not invalidate
an otherwise eligible original source run.
"""
import argparse
from datetime import datetime, timezone
import hashlib
import io
import json
import os
from pathlib import Path
import re
import stat
import subprocess
import sys
import urllib.error
import urllib.parse
import zipfile

sys.path.insert(0, str(Path(__file__).resolve().parent))
from evidence import GitHub

REPOSITORY = "custokingkr-dev/ims-v1"
REPOSITORY_ID = 1207086249
WORKFLOW = ".github/workflows/build-release.yml"
REGISTRY = "asia-south2-docker.pkg.dev/custoking-dev/custoking"
SERVICES = {"identity-service", "school-core-service", "operations-service", "platform-service",
            "billing-service", "api-gateway", "frontend"}
SCANNER = "setup-trivy@3fb12ec12f41e471780db15c232d5dd185dcb514;cli=v0.70.0;json-v2"
SIGN_STEP = "Sign dev-tested image digests"
UPLOAD_STEP = "Run actions/upload-artifact@cf430e030ddbb5b0abf93d22962f4752f3646cd9"
MAX_ARCHIVE = 10 * 1024 * 1024
MAX_DOCUMENT = 128 * 1024
REQUIRED_DOCUMENTS = {"images.json", "trivy/exact-digest-scan.json", "services-smoke.json", "gateway-smoke.json"}


class RecoveryError(ValueError):
    """Evidence is insufficient for signing recovery; messages contain no credentials."""


def require(condition, reason):
    if not condition:
        raise RecoveryError(reason)


def positive(value):
    return type(value) is int and value > 0


def timestamp(value):
    try:
        require(isinstance(value, str) and len(value) <= 64, "INVALID_TIMESTAMP")
        result = datetime.fromisoformat(value.replace("Z", "+00:00"))
        require(result.tzinfo is not None, "INVALID_TIMESTAMP")
        return result.astimezone(timezone.utc)
    except (TypeError, ValueError):
        raise RecoveryError("INVALID_TIMESTAMP") from None


def strict_json(data):
    def pairs(items):
        result = {}
        for key, value in items:
            require(key not in result, "DUPLICATE_JSON_KEY")
            result[key] = value
        return result

    def constant(_):
        raise RecoveryError("NONFINITE_JSON_NUMBER")

    try:
        return json.loads(data.decode("utf-8-sig"), object_pairs_hook=pairs, parse_constant=constant)
    except (UnicodeError, ValueError):
        raise RecoveryError("INVALID_JSON_EVIDENCE") from None


class RecoveryAPI(GitHub):
    """Reuse bounded, no-redirect GitHub reads; allow one bearer-free blob hop."""
    def json(self, path):
        require(path.startswith(f"repos/{REPOSITORY}/actions/"), "API_SCOPE")
        return strict_json(self.read("https://api.github.com/" + path))

    def download(self, artifact_id):
        require(positive(artifact_id), "ARTIFACT_ID")
        url = f"https://api.github.com/repos/{REPOSITORY}/actions/artifacts/{artifact_id}/zip"
        try:
            return self.read(url, limit=MAX_ARCHIVE)
        except urllib.error.HTTPError as error:
            require(error.code in (301, 302, 303, 307, 308), "ARTIFACT_DOWNLOAD_FAILED")
            location = error.headers.get("Location", "")
            parsed = urllib.parse.urlsplit(location)
            require(len(location) <= 8192 and parsed.scheme == "https" and not parsed.username and not parsed.password
                    and parsed.port in (None, 443) and not parsed.fragment and bool(parsed.hostname)
                    and parsed.hostname.endswith((".blob.core.windows.net", ".actions.githubusercontent.com", ".githubusercontent.com")),
                    "UNTRUSTED_ARTIFACT_REDIRECT")
            # GitHub's Authorization header must never leave api.github.com. The
            # inherited NoRedirect opener also refuses a second signed-blob hop.
            return self.read(location, authenticated=False, limit=MAX_ARCHIVE)


def validate_environment(env):
    require(bool(env.get("GH_TOKEN")), "GH_TOKEN_REQUIRED")
    require(env.get("GITHUB_REPOSITORY") == REPOSITORY, "RECOVERY_REPOSITORY")
    require(env.get("GITHUB_REF") == "refs/heads/dev" and env.get("INPUT_TARGET_ENV") == "dev", "DEV_ONLY_RECOVERY")
    require(env.get("GITHUB_EVENT_NAME") == "workflow_dispatch", "MANUAL_RECOVERY_REQUIRED")
    require(env.get("INPUT_COMMIT_SHA", "") == "" and env.get("INPUT_FORCE_FULL_DEPLOY", "") in ("", "false"),
            "MIXED_RECOVERY_INPUTS")


def validate_run(run, run_id, now):
    require(isinstance(run, dict) and run.get("id") == run_id and positive(run.get("run_attempt")), "SOURCE_RUN_ID")
    require(run.get("path") == WORKFLOW and run.get("head_branch") == "dev" and run.get("event") in ("push", "workflow_dispatch"), "SOURCE_WORKFLOW")
    require(run.get("status") == "completed" and run.get("conclusion") == "failure", "SOURCE_NOT_COMPLETED_FAILURE")
    sha = run.get("head_sha")
    require(isinstance(sha, str) and bool(re.fullmatch(r"[0-9a-f]{40}", sha)), "SOURCE_COMMIT")
    require(run.get("head_commit", {}).get("id") == sha, "SOURCE_HEAD_COMMIT")
    for field in ("repository", "head_repository"):
        repo = run.get(field, {})
        require(repo.get("full_name") == REPOSITORY and repo.get("id") == REPOSITORY_ID and repo.get("fork") is False, "SOURCE_REPOSITORY")
    created, updated = timestamp(run.get("created_at")), timestamp(run.get("updated_at"))
    require(0 <= (now - created).total_seconds() <= 6 * 3600 and created <= updated <= now, "SOURCE_RUN_AGE")
    return sha


def validate_jobs(payload, run):
    jobs = payload.get("jobs")
    require(isinstance(jobs, list) and 1 <= len(jobs) < 100 and payload.get("total_count") == len(jobs), "INCOMPLETE_JOB_LIST")
    names, identifiers = set(), set()
    for job in jobs:
        require(isinstance(job, dict) and positive(job.get("id")) and job["id"] not in identifiers, "DUPLICATE_JOB")
        require(isinstance(job.get("name"), str) and job["name"] not in names, "DUPLICATE_JOB_NAME")
        names.add(job["name"])
        identifiers.add(job["id"])
        require(job.get("run_id") == run["id"] and job.get("run_attempt") == run["run_attempt"]
                and job.get("head_sha") == run["head_sha"] and job.get("status") == "completed", "JOB_RUN_BINDING")
        if job["name"] != "release":
            require(job.get("conclusion") in ("success", "skipped"), "OTHER_JOB_FAILED")
            for step in job.get("steps") or []:
                require(step.get("status") == "completed" and step.get("conclusion") in ("success", "skipped"), "OTHER_JOB_STEP_FAILED")
    require({"resolve-target", "detect / detect", "release"} <= names, "MISSING_RELEASE_JOBS")
    release = next(job for job in jobs if job["name"] == "release")
    require(release.get("conclusion") == "failure", "RELEASE_JOB_NOT_FAILED")
    steps = release.get("steps")
    require(isinstance(steps, list) and 1 <= len(steps) <= 100, "MISSING_RELEASE_STEPS")
    by_name, numbers = {}, set()
    for step in steps:
        require(isinstance(step, dict) and isinstance(step.get("name"), str) and step["name"] not in by_name
                and positive(step.get("number")) and step["number"] not in numbers, "AMBIGUOUS_RELEASE_STEPS")
        by_name[step["name"]] = step
        numbers.add(step["number"])
        require(step.get("status") == "completed", "INCOMPLETE_RELEASE_STEP")
        require(step.get("conclusion") == "failure" if step["name"] == SIGN_STEP else step.get("conclusion") in ("success", "skipped"),
                "FAILURE_NOT_ISOLATED_TO_SIGNING")
    ordered = ["Verify commit belongs to environment branch", "Resolve immutable release images",
               "Enforce exact-digest Trivy gates and evidence", "Verify changed Cloud Run services", "Gateway health smoke after rollout"]
    for name in ordered + [UPLOAD_STEP]:
        require(name in by_name and by_name[name].get("conclusion") == "success", "REQUIRED_RELEASE_STEP_NOT_SUCCESSFUL")
    require(SIGN_STEP in by_name, "SIGNING_FAILURE_MISSING")
    order = [by_name[name]["number"] for name in ordered + [SIGN_STEP, UPLOAD_STEP]]
    require(order == sorted(order), "RELEASE_STEP_ORDER")
    approval = by_name.get("Approve dev-tested image digests for production", {})
    require(approval.get("conclusion") == "skipped" and approval.get("number", 0) > by_name[SIGN_STEP]["number"], "APPROVAL_NOT_SKIPPED")
    require(timestamp(run["created_at"]) <= timestamp(release.get("started_at")) <= timestamp(release.get("completed_at")) <= timestamp(run["updated_at"]), "JOB_TIME_BINDING")
    return release


def select_artifact(payload, run, release, now):
    artifacts = payload.get("artifacts")
    require(isinstance(artifacts, list) and len(artifacts) < 100 and payload.get("total_count") == len(artifacts), "INCOMPLETE_ARTIFACT_LIST")
    selected = [item for item in artifacts if item.get("name") == "release-evidence-dev-" + run["head_sha"] and item.get("expired") is False]
    require(len(selected) == 1, "ARTIFACT_NOT_UNIQUE_OR_EXPIRED")
    artifact = selected[0]
    require(positive(artifact.get("id")) and type(artifact.get("size_in_bytes")) is int and 0 < artifact["size_in_bytes"] <= MAX_ARCHIVE, "ARTIFACT_SIZE_OR_ID")
    require(bool(re.fullmatch(r"sha256:[0-9a-f]{64}", artifact.get("digest", ""))), "ARTIFACT_DIGEST_METADATA")
    expected_url = f"https://api.github.com/repos/{REPOSITORY}/actions/artifacts/{artifact['id']}/zip"
    require(artifact.get("archive_download_url") == expected_url, "ARTIFACT_DOWNLOAD_SCOPE")
    source = artifact.get("workflow_run", {})
    require(source.get("id") == run["id"] and source.get("head_sha") == run["head_sha"] and source.get("head_branch") == "dev"
            and source.get("repository_id") == REPOSITORY_ID and source.get("head_repository_id") == REPOSITORY_ID, "ARTIFACT_SOURCE_BINDING")
    require(timestamp(release["started_at"]) <= timestamp(artifact.get("created_at")) <= timestamp(release["completed_at"])
            and timestamp(artifact.get("expires_at")) > now, "ARTIFACT_ATTEMPT_OR_EXPIRY")
    return artifact


def read_documents(data, artifact):
    require(isinstance(data, bytes) and len(data) == artifact["size_in_bytes"] and len(data) <= MAX_ARCHIVE, "ARCHIVE_SIZE")
    require("sha256:" + hashlib.sha256(data).hexdigest() == artifact["digest"], "ARCHIVE_SHA256")
    documents = {}
    with zipfile.ZipFile(io.BytesIO(data)) as archive:
        entries = archive.infolist()
        require(1 <= len(entries) <= 256, "ARCHIVE_ENTRY_LIMIT")
        seen = set()
        for entry in entries:
            name = entry.filename
            parts = name.rstrip("/").split("/")
            require(name == entry.orig_filename and not name.startswith("/") and "\\" not in name and ":" not in name
                    and all(part not in ("", ".", "..") for part in parts) and all(ord(char) >= 32 for char in name), "UNSAFE_ARCHIVE_PATH")
            require(name.casefold() not in seen, "DUPLICATE_ARCHIVE_ENTRY")
            seen.add(name.casefold())
            require(not entry.flag_bits & 1 and not stat.S_ISLNK(entry.external_attr >> 16), "UNSAFE_ARCHIVE_ENTRY")
            if name not in REQUIRED_DOCUMENTS | {"trivy/scan-cache.json"}:
                continue
            require(not entry.is_dir() and 0 < entry.file_size <= MAX_DOCUMENT, "EVIDENCE_DOCUMENT_SIZE")
            with archive.open(entry) as member:
                raw = member.read(MAX_DOCUMENT + 1)
            require(len(raw) == entry.file_size and len(raw) <= MAX_DOCUMENT, "EVIDENCE_DOCUMENT_SIZE")
            value = strict_json(raw)
            require(isinstance(value, dict), "EVIDENCE_DOCUMENT_OBJECT")
            documents[name] = value
    require(REQUIRED_DOCUMENTS <= documents.keys(), "MISSING_EVIDENCE_DOCUMENT")
    return documents


def evidence_time(value, run, now, max_hours=6):
    moment = timestamp(value)
    require(timestamp(run["created_at"]) <= moment <= timestamp(run["updated_at"])
            and 0 <= (now - moment).total_seconds() <= max_hours * 3600, "EVIDENCE_TIME_BINDING")


def validate_documents(documents, run, now):
    manifest, scan = documents["images.json"], documents["trivy/exact-digest-scan.json"]
    require(manifest.get("commit") == run["head_sha"] and manifest.get("environment") == "dev" and manifest.get("registry") == REGISTRY, "MANIFEST_SOURCE_BINDING")
    evidence_time(manifest.get("resolvedAtUtc"), run, now)
    services = manifest.get("services")
    require(isinstance(services, list) and 1 <= len(services) <= 7, "MANIFEST_SERVICE_COUNT")
    bound = {}
    canonical_services = []
    for item in services:
        service = item.get("service")
        require(service in SERVICES and service not in bound and item.get("image") == "custoking-" + service, "MANIFEST_SERVICE_IMAGE")
        require(bool(re.fullmatch(r"[0-9a-f]{64}", item.get("sourceId", ""))) and item.get("sourceTag") == "src-" + item["sourceId"], "MANIFEST_SOURCE_ID_TAG")
        require(item.get("resolvedTag", item["sourceTag"]) == item["sourceTag"], "MANIFEST_RESOLVED_TAG")
        image_prefix = REGISTRY + "/custoking-" + service + "@"
        for digest, reference in (("digest", "immutableRef"), ("runtimeDigest", "runtimeRef")):
            require(bool(re.fullmatch(r"sha256:[0-9a-f]{64}", item.get(digest, "")))
                    and item.get(reference) == image_prefix + item[digest], "MANIFEST_DIGEST_BINDING")
        bound[service] = item
        canonical_services.append({key: item[key] for key in ("service", "image", "sourceId", "sourceTag", "digest", "immutableRef", "runtimeDigest", "runtimeRef")})
    require(scan.get("commit") == run["head_sha"] and scan.get("environment") == "dev" and scan.get("scanner") == SCANNER, "SCAN_SOURCE_OR_SCANNER")
    evidence_time(scan.get("scannedAtUtc"), run, now, max_hours=24)
    require(type(scan.get("cachedCount")) is int and scan["cachedCount"] == 0, "CACHED_RECOVERY_UNSUPPORTED")
    require(type(scan.get("scannedCount")) is int and scan["scannedCount"] == len(bound)
            and type(scan.get("verdictCacheTtlHours")) in (int, float) and scan["verdictCacheTtlHours"] == 24, "SCAN_COUNTS_OR_TTL")
    records = scan.get("services")
    require(isinstance(records, list) and len(records) == len(bound), "SCAN_COVERAGE")
    seen = set()
    for record in records:
        service = record.get("service")
        require(service in bound and service not in seen, "SCAN_SERVICE_BINDING")
        seen.add(service)
        require(record.get("source") == "scanned", "CACHED_RECOVERY_UNSUPPORTED")
        item = bound[service]
        stem = "release-evidence/trivy/" + service + "-" + item["digest"].replace(":", "-")
        require(record.get("passed") is True and record.get("highCriticalGate") == "success" and record.get("sarifScan") == "success"
                and record.get("immutableImage") == item["immutableRef"] and record.get("digestKey") == item["digest"].replace(":", "-")
                and record.get("tableEvidence") == stem + ".table.txt" and record.get("sarifEvidence") == stem + ".sarif", "SCAN_EXACT_DIGEST_GATE")
    cache = documents.get("trivy/scan-cache.json")
    if cache is not None:
        require(cache.get("scanner") == SCANNER and cache.get("ttlHours") == 24 and cache.get("restored") == [], "CACHED_RECOVERY_UNSUPPORTED")
    smoke = documents["services-smoke.json"]
    require(smoke.get("environment") == "dev" and isinstance(smoke.get("services"), list) and len(smoke["services"]) == len(bound), "SERVICE_SMOKE_COVERAGE")
    evidence_time(smoke.get("checkedAtUtc"), run, now)
    seen = set()
    for record in smoke["services"]:
        service = record.get("service")
        require(service in bound and service not in seen, "SERVICE_SMOKE_IDENTITY")
        seen.add(service)
        name = "custoking-" + service + "-dev"
        revision = record.get("revision")
        require(record.get("cloudRunService") == name and record.get("ready") is True
                and type(record.get("latestTrafficPercent")) is int and record["latestTrafficPercent"] == 100
                and record.get("image") == bound[service]["runtimeRef"]
                and isinstance(revision, str) and len(revision) <= 63
                and bool(re.fullmatch(re.escape(name) + r"-[a-z0-9](?:[a-z0-9-]*[a-z0-9])?", revision)), "SERVICE_SMOKE_RUNTIME_BINDING")
        if service == "frontend":
            require(type(record.get("httpStatus")) is int and 200 <= record["httpStatus"] < 400, "FRONTEND_SMOKE_FAILED")
    gateway = documents["gateway-smoke.json"]
    require(gateway.get("environment") == "dev" and gateway.get("service") == "custoking-api-gateway-dev" and gateway.get("status") == "UP", "GATEWAY_NOT_HEALTHY")
    evidence_time(gateway.get("checkedAtUtc"), run, now)
    url = gateway.get("gatewayUrl", "")
    require(isinstance(url, str) and bool(re.fullmatch(r"https://custoking-api-gateway-dev-[a-z0-9-]+\.a\.run\.app", url))
            and gateway.get("endpoint") == url + "/gateway-health", "GATEWAY_ENDPOINT_BINDING")
    canonical_manifest = {"commit": run["head_sha"], "environment": "dev", "registry": REGISTRY,
                          "resolvedAtUtc": manifest["resolvedAtUtc"], "services": canonical_services}
    return canonical_manifest, scan


def is_ancestor(sha):
    # The only subprocess is a fixed, read-only Git ancestry check with a validated
    # hexadecimal SHA. No artifact field is ever interpreted as a command.
    result = subprocess.run(["git", "merge-base", "--is-ancestor", sha, "HEAD"], capture_output=True, timeout=20, shell=False)
    return result.returncode == 0


def recover(run_id, *, env=None, api=None, now=None, ancestor=None, output_dir=Path("release-evidence")):
    env = os.environ if env is None else env
    validate_environment(env)
    require(positive(run_id), "INVALID_SOURCE_RUN_ID")
    require(str(run_id) != env.get("GITHUB_RUN_ID"), "SOURCE_IS_CURRENT_RUN")
    now = now or datetime.now(timezone.utc)
    api = api or RecoveryAPI()
    prefix = f"repos/{REPOSITORY}/actions/runs/{run_id}"
    try:
        run = api.json(prefix)
        sha = validate_run(run, run_id, now)
        jobs = api.json(prefix + f"/attempts/{run['run_attempt']}/jobs?per_page=100")
        release = validate_jobs(jobs, run)
        artifact = select_artifact(api.json(prefix + "/artifacts?per_page=100"), run, release, now)
        require((ancestor or is_ancestor)(sha) is True, "SOURCE_NOT_ANCESTOR_OF_HEAD")
        documents = read_documents(api.download(artifact["id"]), artifact)
        manifest, scan = validate_documents(documents, run, now)
        current = api.json(prefix)
        validate_run(current, run_id, now)
        require(all(current.get(key) == run.get(key) for key in ("head_sha", "run_attempt", "created_at", "updated_at", "status", "conclusion")), "SOURCE_RUN_CHANGED")
        metadata = {"policy": "dev-signing-only/fresh-scan/v1", "repository": REPOSITORY, "sourceRunId": run_id,
                    "sourceRunAttempt": run["run_attempt"], "sourceCommit": sha, "sourceArtifactId": artifact["id"],
                    "sourceArtifactSha256": artifact["digest"], "sourceRunUrl": f"https://github.com/{REPOSITORY}/actions/runs/{run_id}",
                    "validatedAtUtc": now.isoformat(), "scanner": SCANNER, "services": [item["service"] for item in manifest["services"]],
                    "servingRevisions": {item["service"]: item["revision"] for item in documents["services-smoke.json"]["services"]}}
        outputs = {"images.json": manifest, "trivy/exact-digest-scan.json": scan, "signing-recovery-source.json": metadata}
        output_dir = Path(output_dir)
        require(not output_dir.is_symlink() and not (output_dir / "trivy").is_symlink(), "UNSAFE_OUTPUT_DIRECTORY")
        require(not any((output_dir / name).exists() or (output_dir / name).is_symlink() for name in outputs), "RECOVERY_OUTPUT_EXISTS")
        for name, document in outputs.items():
            destination = output_dir / name
            destination.parent.mkdir(parents=True, exist_ok=True)
            with destination.open("x", encoding="utf-8") as output:
                json.dump(document, output, indent=2, allow_nan=False)
                output.write("\n")
        return {"commit_sha": sha, "source_run_id": run_id, "artifact_id": artifact["id"]}
    except RecoveryError:
        raise
    except (ValueError, KeyError, TypeError, AttributeError, OSError, zipfile.BadZipFile, RuntimeError):
        raise RecoveryError("INVALID_OR_UNAVAILABLE_RECOVERY_EVIDENCE") from None


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--run-id", type=int, required=True)
    args = parser.parse_args()
    try:
        outputs = recover(args.run_id)
        if os.environ.get("GITHUB_OUTPUT"):
            with open(os.environ["GITHUB_OUTPUT"], "a", encoding="utf-8") as output:
                for key, value in outputs.items():
                    output.write(f"{key}={value}\n")
        print(f"Validated signing-only dev recovery evidence for run {outputs['source_run_id']} at {outputs['commit_sha']}")
        return 0
    except (RecoveryError, OSError) as error:
        print("Signing recovery rejected: " + (str(error) if isinstance(error, RecoveryError) else "OUTPUT_WRITE_FAILED"), file=sys.stderr)
        return 1


if __name__ == "__main__":
    sys.exit(main())
