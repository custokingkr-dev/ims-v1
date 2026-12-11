#!/usr/bin/env python3
"""Read-only Cloud Run inventory and one Trivy JSON scan per serving digest.

Exit 0: complete scan passed; 1: complete scan found HIGH/CRITICAL issues;
2: inventory, scanner or evidence error. No deployment or cloud write commands.
"""
import argparse
from concurrent.futures import ThreadPoolExecutor
import copy
from datetime import datetime, timezone
import hashlib
import json
import os
from pathlib import Path
import re
import shutil
import subprocess
import sys
import tempfile

PROJECTS = ("custoking-dev", "custoking-prod")
REGION = "asia-south2"
SERVICES = ("identity-service", "school-core-service", "operations-service",
            "platform-service", "billing-service", "api-gateway", "frontend")
IMAGE_PATTERN = re.compile(
    r"asia-south2-docker\.pkg\.dev/custoking-(?:dev|prod)/custoking/"
    r"custoking-(?:identity-service|school-core-service|operations-service|platform-service|billing-service|api-gateway|frontend|dashboard)"
    r"@sha256:[0-9a-f]{64}\Z")
MAX_IMAGES = 32
SEVERITIES = {"UNKNOWN", "LOW", "MEDIUM", "HIGH", "CRITICAL"}


class ScanError(Exception):
    """An incomplete inventory/scan, distinct from a CVE gate failure."""


def run_command(args):
    # Scanner configuration comes only from reviewed arguments and an empty config.
    # Never execute a command from cloud metadata, JSON reports or artifacts.
    env = {key: value for key, value in os.environ.items() if not key.startswith("TRIVY_")}
    try:
        return subprocess.run(args, capture_output=True, text=True, encoding="utf-8",
                              timeout=900, env=env, shell=False)
    except (OSError, subprocess.TimeoutExpired) as error:
        raise ScanError(f"{Path(args[0]).name} command could not complete ({type(error).__name__})") from None


def read_json(path):
    try:
        return json.loads(path.read_text(encoding="utf-8"))
    except (OSError, ValueError):
        raise ScanError(f"Missing or invalid JSON evidence: {path.name}") from None


def write_json(path, value):
    path.write_text(json.dumps(value, indent=2) + "\n", encoding="utf-8")


def cloud_json(args, run):
    result = run(args)
    if result.returncode:
        # Gcloud diagnostics may contain authentication context; do not publish them.
        raise ScanError(f"Cloud Run metadata query failed (exit {result.returncode})")
    try:
        return json.loads(result.stdout)
    except ValueError:
        raise ScanError("Cloud Run metadata query returned invalid JSON") from None


def ready(conditions, kind):
    return isinstance(conditions, list) and any(
        isinstance(item, dict) and item.get("type") == kind and item.get("status") == "True"
        for item in conditions)


def valid_image(image):
    if not isinstance(image, str) or not IMAGE_PATTERN.fullmatch(image):
        raise ScanError("Image must be an allowlisted registry repository and immutable sha256 reference")
    return image


def discover_images(projects=PROJECTS, run=run_command):
    if tuple(projects) != PROJECTS:
        raise ScanError("Inventory must cover exactly the two allowlisted projects")
    gcloud = (shutil.which("gcloud.cmd") if os.name == "nt" else shutil.which("gcloud")) or "gcloud"
    images = {}
    revision_count = 0
    for project in projects:
        env = project.removeprefix("custoking-")
        required = {f"custoking-{service}-{env}" for service in SERVICES}
        allowed = required | {f"custoking-dashboard-{env}"}
        records = cloud_json([gcloud, "run", "services", "list", f"--project={project}",
            f"--region={REGION}", "--limit=33", "--quiet",
            "--format=json(metadata.name,status.traffic,status.conditions)"], run)
        if not isinstance(records, list) or len(records) >= 33:
            raise ScanError(f"Unexpected or truncated service inventory in {project}")
        selected = {}
        for record in records:
            if not isinstance(record, dict):
                raise ScanError("Invalid service metadata")
            name = record.get("metadata", {}).get("name")
            if name in allowed:
                if name in selected:
                    raise ScanError("Duplicate service metadata")
                selected[name] = record
        if not required.issubset(selected):
            raise ScanError(f"Required Cloud Run services missing in {project}")
        for service, record in sorted(selected.items()):
            status = record.get("status", {})
            traffic = status.get("traffic")
            # A warming latest revision may make overall Ready false. RoutesReady and
            # the actual target revisions establish the currently serving boundary.
            if not ready(status.get("conditions"), "RoutesReady") or not isinstance(traffic, list) or not 1 <= len(traffic) <= 32:
                raise ScanError(f"Missing ready traffic metadata for {project}/{service}")
            targets = {}
            total = 0
            for target in traffic:
                if not isinstance(target, dict):
                    raise ScanError("Invalid traffic target")
                percent = target.get("percent", 0)
                tag = target.get("tag", "")
                if type(percent) is not int or not 0 <= percent <= 100:
                    raise ScanError("Invalid traffic percentage")
                if not isinstance(tag, str) or (tag and not re.fullmatch(r"[a-z][a-z0-9-]{0,62}", tag)):
                    raise ScanError("Invalid traffic tag")
                total += percent
                if percent == 0 and not tag:
                    continue
                revision = target.get("revisionName", "")
                if not isinstance(revision, str) or not re.fullmatch(re.escape(service) + r"-[a-z0-9-]{1,63}", revision):
                    raise ScanError("Traffic target has no resolved owned revision")
                route = {"project": project, "region": REGION, "service": service,
                         "revision": revision, "percent": percent}
                if tag:
                    route["tag"] = tag
                targets.setdefault(revision, []).append(route)
            if total != 100 or not targets:
                raise ScanError(f"Traffic coverage is not 100 percent for {project}/{service}")
            for revision, routes in sorted(targets.items()):
                revision_count += 1
                if revision_count > MAX_IMAGES:
                    raise ScanError("Serving revision count exceeds the reviewed inventory limit")
                data = cloud_json([gcloud, "run", "revisions", "describe", revision,
                    f"--project={project}", f"--region={REGION}", "--quiet",
                    "--format=json(metadata.name,metadata.labels,status.conditions,status.imageDigest,spec.containers[].image)"], run)
                if not isinstance(data, dict):
                    raise ScanError("Invalid revision metadata")
                metadata = data.get("metadata", {})
                labels = metadata.get("labels", {})
                revision_status = data.get("status", {})
                containers = data.get("spec", {}).get("containers")
                if (metadata.get("name") != revision or labels.get("serving.knative.dev/service") != service
                        or labels.get("cloud.googleapis.com/location") != REGION
                        or not ready(revision_status.get("conditions"), "Ready")):
                    raise ScanError(f"Revision is not ready or owned by {project}/{service}")
                if not isinstance(containers, list) or len(containers) != 1:
                    raise ScanError("Revision requires explicit multi-container inventory support")
                image = valid_image(revision_status.get("imageDigest"))
                configured = containers[0].get("image", "")
                repository = image.split("@", 1)[0]
                if not isinstance(configured, str) or not (configured == image or configured.startswith(repository + ":")):
                    raise ScanError("Resolved image does not match the revision container repository")
                images.setdefault(image, []).extend(routes)
    if not images:
        raise ScanError("Inventory unexpectedly contains no serving images")
    return {"schemaVersion": 1, "collectedAt": datetime.now(timezone.utc).isoformat(),
            "projects": list(projects), "region": REGION,
            "images": [{"image": image, "routes": routes} for image, routes in sorted(images.items())]}


def high_critical_count(report, image):
    if not isinstance(report, dict) or report.get("SchemaVersion") != 2 or report.get("ArtifactName") != image:
        raise ScanError("Trivy report does not identify the requested image")
    results = report.get("Results", [])
    if not isinstance(results, list):
        raise ScanError("Invalid Trivy results")
    count = 0
    for result in results:
        if not isinstance(result, dict):
            raise ScanError("Invalid Trivy result")
        for kind in ("Vulnerabilities", "Secrets"):
            findings = result.get(kind, [])
            if not isinstance(findings, list):
                raise ScanError("Invalid Trivy findings")
            for finding in findings:
                if not isinstance(finding, dict) or finding.get("Severity") not in SEVERITIES:
                    raise ScanError("Invalid Trivy finding severity")
                count += finding["Severity"] in {"HIGH", "CRITICAL"}
    return count


def sanitize_report(report):
    """Preserve finding identity/severity/locations without image env or secret values."""
    def strip_build_commands(value):
        if isinstance(value, dict):
            value.pop("CreatedBy", None)
            for child in value.values():
                strip_build_commands(child)
        elif isinstance(value, list):
            for child in value:
                strip_build_commands(child)

    strip_build_commands(report)
    if "Metadata" in report:
        if not isinstance(report["Metadata"], dict):
            raise ScanError("Invalid Trivy image metadata")
        report["Metadata"] = {key: value for key, value in report["Metadata"].items()
            if key in {"OS", "Size", "ImageID", "DiffIDs", "RepoTags", "RepoDigests"}}
    for result in report.get("Results", []):
        for secret in result.get("Secrets", []):
            secret.pop("Code", None)
            secret["Match"] = "[REDACTED]"
    return report


def merge_sarif(successes):
    """One stable analysis category; remap indices and distinguish image locations."""
    driver = {"name": "Trivy", "version": "0.70.0", "informationUri": "https://github.com/aquasecurity/trivy", "rules": []}
    merged = {"tool": {"driver": driver}, "results": []}
    indexes = {}
    for item, report in successes:
        if report.get("version") != "2.1.0" or len(report.get("runs", [])) != 1:
            raise ScanError("Invalid converted SARIF report")
        run = report["runs"][0]
        rules = run.get("tool", {}).get("driver", {}).get("rules", [])
        for rule in rules:
            rule_id = rule.get("id")
            if not isinstance(rule_id, str):
                raise ScanError("Missing SARIF rule ID")
            if rule_id not in indexes:
                indexes[rule_id] = len(driver["rules"])
                driver["rules"].append(copy.deepcopy(rule))
        context = ", ".join(f"{route['project']}/{route['service']}/{route['revision']}"
                            + (f" (tag {route['tag']})" if route.get("tag") else "") for route in item["routes"])
        key = hashlib.sha256(item["image"].encode()).hexdigest()
        for source in run.get("results", []):
            result = copy.deepcopy(source)
            rule_id = result.get("ruleId")
            if rule_id not in indexes:
                raise ScanError("SARIF result references a missing rule")
            result["ruleIndex"] = indexes[rule_id]
            message = result.setdefault("message", {})
            message["text"] = f"Image: {item['image']}\nServing: {context}\n" + message.get("text", "")
            message.pop("markdown", None)
            for location in result.get("locations", []):
                artifact = location.get("physicalLocation", {}).get("artifactLocation", {})
                artifact["uri"] = f"deployed-images/{key}/" + artifact.get("uri", "image").lstrip("/")
                artifact.pop("uriBaseId", None)
            merged["results"].append(result)
    return {"version": "2.1.0", "$schema": "https://json.schemastore.org/sarif-2.1.0.json", "runs": [merged]}


def scan_inventory(inventory, output, cache, run=run_command, workers=2):
    images = inventory.get("images")
    if not isinstance(images, list) or not 1 <= len(images) <= MAX_IMAGES or workers not in (1, 2, 3):
        raise ScanError("Unexpected image inventory size or worker limit")
    seen = set()
    for item in images:
        image = valid_image(item.get("image"))
        if image in seen or not isinstance(item.get("routes"), list) or not item["routes"]:
            raise ScanError("Image inventory must be deduplicated and include serving routes")
        seen.add(image)
    output.mkdir(parents=True, exist_ok=True)
    cache.mkdir(parents=True, exist_ok=True)
    config = output / "scanner-config.yaml"
    ignore = output / "scanner-ignore.txt"
    config.write_text("{}\n", encoding="utf-8")
    ignore.write_text("", encoding="utf-8")
    common = ["--cache-dir", str(cache), "--config", str(config), "--quiet"]
    for flag in ("--download-db-only", "--download-java-db-only"):
        result = run(["trivy", "image", *common, flag])
        if result.returncode:
            raise ScanError(f"Trivy database preparation failed (exit {result.returncode})")

    def scan_one(item):
        image = item["image"]
        key = hashlib.sha256(image.encode()).hexdigest()
        json_path = output / (key + ".json")
        sarif_path = output / (key + ".sarif")
        result = {"image": image, "routes": item["routes"], "highCriticalCount": 0}
        private = tempfile.TemporaryDirectory(prefix="deployed-image-scan-")
        raw_path = Path(private.name) / "raw.json"
        try:
            command = ["trivy", "image", *common, "--cache-backend", "memory", "--skip-db-update",
                "--skip-java-db-update", "--image-src", "remote", "--scanners", "vuln,secret", "--secret-config", str(config),
                "--pkg-types", "os,library", "--severity", "UNKNOWN,LOW,MEDIUM,HIGH,CRITICAL",
                "--ignore-unfixed=false", "--ignorefile", str(ignore), "--exit-code", "0",
                "--timeout", "10m", "--format", "json", "--output", str(raw_path), image]
            completed = run(command)
            if completed.returncode:
                raise ScanError(f"Trivy image scan failed (exit {completed.returncode})")
            report = read_json(raw_path)
            result["highCriticalCount"] = high_critical_count(report, image)
            write_json(json_path, sanitize_report(report))
            completed = run(["trivy", "convert", *common, "--ignorefile", str(ignore),
                "--severity", "UNKNOWN,LOW,MEDIUM,HIGH,CRITICAL", "--exit-code", "0",
                "--format", "sarif", "--output", str(sarif_path), str(json_path)])
            if completed.returncode:
                raise ScanError(f"Trivy SARIF conversion failed (exit {completed.returncode})")
            return result, (item, read_json(sarif_path))
        except ScanError as error:
            result["error"] = str(error)
            return result, None
        finally:
            private.cleanup()

    with ThreadPoolExecutor(max_workers=workers) as executor:
        outcomes = list(executor.map(scan_one, images))
    results = [result for result, _ in outcomes]
    successes = [sarif for _, sarif in outcomes if sarif is not None]
    errors = [{"image": result["image"], "error": result["error"]} for result in results if "error" in result]
    count = sum(result["highCriticalCount"] for result in results)
    if successes:
        try:
            sarif = merge_sarif(successes)
            if errors:
                sarif["runs"][0]["invocations"] = [{"executionSuccessful": False}]
            write_json(output / "deployed-images.sarif", sarif)
        except (ScanError, KeyError, TypeError, ValueError) as error:
            errors.append({"error": f"SARIF aggregation failed ({type(error).__name__})"})
    return {"status": "scanner_error" if errors else "vulnerabilities" if count else "passed",
            "imageCount": len(images), "highCriticalCount": count, "errors": errors,
            "images": results, "databasesReady": True, "sarifComplete": not errors}


def exit_code(summary):
    return {"passed": 0, "vulnerabilities": 1, "scanner_error": 2}[summary["status"]]


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--output-dir", type=Path, default=Path("deployed-image-scan"))
    parser.add_argument("--cache-dir", type=Path, default=Path(".cache/trivy"))
    parser.add_argument("--inventory-only", action="store_true")
    parser.add_argument("--workers", type=int, choices=(1, 2, 3), default=2)
    args = parser.parse_args()
    args.output_dir.mkdir(parents=True, exist_ok=True)
    try:
        inventory = discover_images()
        write_json(args.output_dir / "inventory.json", inventory)
        if args.inventory_only:
            print(f"Inventoried {len(inventory['images'])} distinct serving images in both projects")
            return 0
        summary = scan_inventory(inventory, args.output_dir, args.cache_dir, workers=args.workers)
    except (ScanError, KeyError, TypeError, ValueError) as error:
        summary = {"status": "scanner_error", "errors": [{"error": str(error) if isinstance(error, ScanError)
                   else f"Invalid metadata/evidence ({type(error).__name__})"}], "sarifComplete": False, "databasesReady": False}
    write_json(args.output_dir / "summary.json", summary)
    if os.environ.get("GITHUB_OUTPUT"):
        with open(os.environ["GITHUB_OUTPUT"], "a", encoding="utf-8") as output:
            output.write(f"sarif_complete={str(summary['sarifComplete']).lower()}\n")
            output.write(f"databases_ready={str(summary['databasesReady']).lower()}\n")
    print(f"Deployed image scan: {summary['status']}; HIGH/CRITICAL: {summary.get('highCriticalCount', 'unknown')}; errors: {len(summary['errors'])}")
    return exit_code(summary)


if __name__ == "__main__":
    sys.exit(main())
