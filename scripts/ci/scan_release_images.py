#!/usr/bin/env python3
"""Scan uncached immutable release images once; derive gate/table/SARIF from JSON."""
import argparse
from concurrent.futures import ThreadPoolExecutor
import json
import os
from pathlib import Path
import re
import shutil
import sys
import tempfile

sys.path.insert(0, str(Path(__file__).resolve().parents[2]))
from scripts.ci.scan_deployed_images import ScanError, high_critical_count, read_json, run_command, sanitize_report, write_json

SCANNER_ID = "setup-trivy@3fb12ec12f41e471780db15c232d5dd185dcb514;cli=v0.70.0;json-v2"
KEYS = {"identity-service": "identity", "school-core-service": "school_core",
        "operations-service": "operations", "platform-service": "platform",
        "billing-service": "billing", "frontend": "frontend", "api-gateway": "api_gateway"}
REFERENCE = re.compile(r"[a-z]+-[a-z]+[0-9]+-docker\.pkg\.dev/[a-z][a-z0-9-]{4,61}[a-z0-9]/"
                       r"[A-Za-z0-9][A-Za-z0-9_-]*/[a-z0-9]+(?:[._-][a-z0-9]+)*@sha256:[0-9a-f]{64}\Z")


def scan_manifest(manifest, cached, output, cache, run=run_command, workers=2):
    entries = manifest.get("services")
    if not isinstance(entries, list) or not 1 <= len(entries) <= 7 or workers not in (1, 2, 3):
        raise ScanError("Release inventory must contain one to seven resolved services")
    outputs = {f"{key}_{kind}": "skipped" for key in KEYS.values() for kind in ("gate", "sarif")}
    pending = {}
    seen = set()
    for entry in entries:
        service = entry.get("service")
        image = entry.get("immutableRef")
        digest = entry.get("digest")
        repository_image = entry.get("image")
        if service not in KEYS or service in seen:
            raise ScanError("Unsupported or duplicate release service")
        if (not isinstance(image, str) or not REFERENCE.fullmatch(image)
                or image.rsplit("@", 1)[1] != digest
                or image.rsplit("/", 1)[1].split("@", 1)[0] != repository_image):
            raise ScanError("Release image reference must match its resolved immutable digest and image")
        seen.add(service)
        if cached.get(KEYS[service]) is True:
            continue
        pending.setdefault(image, []).append(entry)
        outputs[KEYS[service] + "_gate"] = "failure"
        outputs[KEYS[service] + "_sarif"] = "failure"
    output.mkdir(parents=True, exist_ok=True)
    if not pending:
        return {"status": "passed", "outputs": outputs, "errors": [], "scannedCount": 0, "scanner": SCANNER_ID}
    cache.mkdir(parents=True, exist_ok=True)
    with tempfile.TemporaryDirectory(prefix="release-trivy-") as private:
        private = Path(private)
        config = private / "config.yaml"
        ignore = private / "ignore.txt"
        config.write_text("{}\n", encoding="utf-8")
        ignore.write_text("", encoding="utf-8")
        common = ["--config", str(config), "--cache-dir", str(cache), "--quiet"]
        for flag in ("--download-db-only", "--download-java-db-only"):
            completed = run(["trivy", "image", *common, flag])
            if completed.returncode:
                raise ScanError(f"Trivy database preparation failed (exit {completed.returncode})")

        def scan_one(pair):
            image, services = pair
            stem = services[0]["service"] + "-" + services[0]["digest"].replace(":", "-")
            raw = private / (stem + ".raw.json")
            report_path = private / (stem + ".json")
            table = private / (stem + ".table.txt")
            sarif = private / (stem + ".sarif")
            try:
                completed = run(["trivy", "image", *common, "--cache-backend", "memory", "--skip-db-update",
                    "--skip-java-db-update", "--image-src", "remote", "--scanners", "vuln,secret", "--secret-config", str(config), "--pkg-types", "os,library",
                    "--severity", "UNKNOWN,LOW,MEDIUM,HIGH,CRITICAL", "--ignore-unfixed=false", "--ignorefile", str(ignore),
                    "--exit-code", "0", "--timeout", "10m", "--format", "json", "--output", str(raw), image])
                if completed.returncode:
                    raise ScanError(f"Trivy image scan failed (exit {completed.returncode})")
                report = read_json(raw)
                count = high_critical_count(report, image)
                write_json(report_path, sanitize_report(report))
                for format_name, severities, destination in (("table", "HIGH,CRITICAL", table),
                        ("sarif", "UNKNOWN,LOW,MEDIUM,HIGH,CRITICAL", sarif)):
                    completed = run(["trivy", "convert", *common, "--ignorefile", str(ignore), "--severity", severities,
                        "--exit-code", "0", "--format", format_name, "--output", str(destination), str(report_path)])
                    if (completed.returncode == 0 and format_name == "table" and count == 0
                            and destination.is_file() and destination.stat().st_size == 0):
                        # Trivy emits an empty filtered table for a clean scan. Keep explicit,
                        # digest-bound evidence; missing files and nonzero findings still fail.
                        destination.write_text(f"No HIGH/CRITICAL findings in {image}\n", encoding="utf-8")
                    if completed.returncode or not destination.is_file() or destination.stat().st_size == 0:
                        raise ScanError(f"Trivy {format_name} conversion failed (exit {completed.returncode})")
                converted = read_json(sarif)
                if converted.get("version") != "2.1.0" or len(converted.get("runs", [])) != 1:
                    raise ScanError("Invalid converted SARIF evidence")
                for entry in services:
                    base = output / (entry["service"] + "-" + entry["digest"].replace(":", "-"))
                    for source, suffix in ((report_path, ".json"), (table, ".table.txt"), (sarif, ".sarif")):
                        shutil.copyfile(source, str(base) + suffix)
                return services, count, None
            except (ScanError, OSError) as error:
                return services, 0, str(error) if isinstance(error, ScanError) else "Trivy evidence file operation failed"

        with ThreadPoolExecutor(max_workers=workers) as executor:
            results = list(executor.map(scan_one, pending.items()))
    errors = []
    total = 0
    for services, count, error in results:
        total += count
        for entry in services:
            key = KEYS[entry["service"]]
            if error:
                errors.append({"service": entry["service"], "error": error})
            else:
                outputs[key + "_gate"] = "failure" if count else "success"
                outputs[key + "_sarif"] = "success"
    return {"status": "scanner_error" if errors else "vulnerabilities" if total else "passed", "outputs": outputs,
            "errors": errors, "highCriticalCount": total, "scannedCount": len(pending), "scanner": SCANNER_ID}


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--manifest", type=Path, default=Path("release-evidence/images.json"))
    parser.add_argument("--output-dir", type=Path, default=Path("release-evidence/trivy"))
    parser.add_argument("--cache-dir", type=Path, default=Path(".cache/trivy"))
    args = parser.parse_args()
    args.output_dir.mkdir(parents=True, exist_ok=True)
    try:
        cached = {key: os.environ.get(key.upper() + "_CACHED") == "true" for key in KEYS.values()}
        summary = scan_manifest(read_json(args.manifest), cached, args.output_dir, args.cache_dir)
    except (ScanError, OSError, KeyError, TypeError, ValueError) as error:
        summary = {"status": "scanner_error", "errors": [{"error": str(error) if isinstance(error, ScanError)
                   else "Invalid release inventory or evidence"}],
                   "outputs": {f"{key}_{kind}": "failure" for key in KEYS.values() for kind in ("gate", "sarif")}}
    write_json(args.output_dir / "single-pass-scan.json", summary)
    if os.environ.get("GITHUB_OUTPUT"):
        with open(os.environ["GITHUB_OUTPUT"], "a", encoding="utf-8") as output:
            for key, value in summary["outputs"].items():
                output.write(f"{key}={value}\n")
    print(f"Release image scan: {summary['status']}; errors: {len(summary['errors'])}")
    return {"passed": 0, "vulnerabilities": 1, "scanner_error": 2}[summary["status"]]


if __name__ == "__main__":
    sys.exit(main())
