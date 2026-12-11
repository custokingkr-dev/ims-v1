"""Exercise workflow routing, required contexts and referenced source boundaries."""
import fnmatch
import os
from pathlib import Path
import re
import shutil
import subprocess
import textwrap
import unittest

ROOT = Path(__file__).resolve().parents[2]
BASH = str(Path("C:/Program Files/Git/bin/bash.exe")) if os.name == "nt" else shutil.which("bash")
if BASH and not Path(BASH).is_file():
    BASH = shutil.which("bash")


def job(source, name):
    match = re.search(r"^  " + re.escape(name) + r":\n.*?(?=^  [a-zA-Z0-9_-]+:\n|\Z)", source, re.M | re.S)
    if match is None:
        raise AssertionError("Missing workflow job " + name)
    return match.group()


def language_condition(expression, language, changed):
    expression = expression.replace("needs.detect.result", repr("success"))
    expression = expression.replace("needs.detect.outputs.check_" + language, repr("true" if changed else "false"))
    expression = expression.replace("&&", " and ").replace("||", " or ")
    if not re.fullmatch(r"[A-Za-z0-9_' !=()]+", expression):
        raise AssertionError("Unsupported condition grammar: " + expression)
    return bool(eval(expression, {"__builtins__": {}}, {}))


def release_condition(expression, values):
    expression = expression.removeprefix("${{ ").removesuffix(" }}").replace("always()", "True")
    expression = re.sub(r"needs\.[a-z0-9_-]+\.(?:outputs\.[a-z0-9_]+|result)", lambda item: repr(values[item[0]]), expression)
    expression = expression.replace("&&", " and ").replace("||", " or ")
    if not re.fullmatch(r"[A-Za-z0-9_' !=()]+", expression):
        raise AssertionError("Unsupported release condition grammar: " + expression)
    return bool(eval(expression, {"__builtins__": {}}, {}))


class WorkflowSafetyTest(unittest.TestCase):
    def test_standalone_codeql_only_runs_on_schedule_or_manual_dispatch(self):
        source = (ROOT / ".github/workflows/codeql-analysis.yml").read_text(encoding="utf-8-sig")
        triggers = re.search(r"^on:\n(.*?)(?=^[A-Za-z_]+:)", source, re.M | re.S)[1]
        self.assertEqual({"schedule", "workflow_dispatch"}, set(re.findall(r"^  ([a-z_]+):", triggers, re.M)))

    def test_automation_and_docs_paths_cannot_trigger_push_deployment(self):
        source = (ROOT / ".github/workflows/build-release.yml").read_text(encoding="utf-8-sig")
        push = re.search(r"^  push:\n(.*?)(?=^  [a-z_]+:)", source, re.M | re.S)[1]
        rules = re.findall(r"^      - ['\"]?([^'\"\n]+)['\"]?$", push, re.M)
        self.assertTrue(rules, "CD push routing requires a positive path allowlist")

        def triggers(path):
            included = False
            for rule in rules:
                if fnmatch.fnmatchcase(path, rule.removeprefix("!")):
                    included = not rule.startswith("!")
            return included

        for path in (".github/workflows/build-release.yml", ".github/workflows/ci-pr.yml",
                     ".github/dependabot.yml", "scripts/ci/scan_release_images.py",
                     "scripts/audit-security-governance-controls.ps1", "scripts/tests/test_openapi_ci_gate.py",
                     "docs/codebase/INDEX.md", "services/identity-service/README.md"):
            with self.subTest(path=path):
                self.assertFalse(triggers(path))
        for path in ("services/identity-service/src/main/java/Access.java", "frontend/src/App.tsx",
                     "deploy/cloudrun/identity-service.yaml", "pom.xml",
                     "scripts/render-clouddeploy-targets.ps1", "scripts/render-clouddeploy-pipelines.ps1"):
            with self.subTest(path=path):
                self.assertTrue(triggers(path))

    def test_unaffected_codeql_context_is_successful_without_analysis_steps(self):
        source = (ROOT / ".github/workflows/ci-pr.yml").read_text(encoding="utf-8-sig")
        for name, language in (("codeql-java", "java"), ("codeql-javascript", "javascript")):
            body = job(source, name)
            for changed in (False, True):
                active = []
                for step in re.split(r"(?=^      - )", body, flags=re.M)[1:]:
                    condition = re.search(r"^        if: (.+)$", step, re.M)
                    if condition is None or language_condition(condition[1], language, changed):
                        active.append(step)
                with self.subTest(language=language, changed=changed):
                    self.assertEqual(int(changed), sum("github/codeql-action/init@" in step for step in active))
                    self.assertEqual(int(changed), sum("github/codeql-action/analyze@" in step for step in active))
                    self.assertEqual(int(not changed), sum("No relevant language changes" in step for step in active))

    def test_release_fallback_codeql_requires_unverified_relevant_language(self):
        source = (ROOT / ".github/workflows/build-release.yml").read_text(encoding="utf-8-sig")
        for name, language in (("release-codeql-java", "java"), ("release-codeql-javascript", "javascript")):
            expression = re.search(r"^    if: (.+)$", job(source, name), re.M)[1]
            for verified, changed, reconcile, expected in (("false", "true", "false", True),
                    ("true", "true", "false", False), ("false", "false", "false", False), ("false", "true", "true", False)):
                values = {"needs.detect.outputs.ci_verified": verified,
                          "needs.detect.outputs.check_" + language: changed,
                          "needs.detect.outputs.deployment_reconciliation_required": reconcile}
                with self.subTest(name=name, verified=verified, changed=changed, reconcile=reconcile):
                    self.assertEqual(expected, release_condition(expression, values))

    def test_release_admission_blocks_missing_relevant_codeql_and_automation_only_changes(self):
        source = (ROOT / ".github/workflows/build-release.yml").read_text(encoding="utf-8-sig")
        baseline = {"needs.resolve-target.outputs.target_env": "dev", "needs.detect.outputs.has_deploy_changes": "true",
                    "needs.detect.outputs.deployment_reconciliation_required": "false", "needs.detect.outputs.ci_verified": "false",
                    "needs.detect.outputs.has_service_changes": "true", "needs.detect.outputs.check_java": "true",
                    "needs.detect.outputs.check_javascript": "false", "needs.release-static-gate.result": "success",
                    "needs.release-service-test.result": "success", "needs.release-secret-scan.result": "success",
                    "needs.release-codeql-java.result": "success", "needs.release-codeql-javascript.result": "skipped",
                    "needs.build-images.result": "success"}
        for name in ("build-images", "release"):
            expression = re.search(r"^    if: (.+)$", job(source, name), re.M)[1]
            cases = [({}, True), ({"needs.release-codeql-java.result": "failure"}, False),
                     ({"needs.release-codeql-java.result": "skipped"}, False),
                     ({"needs.detect.outputs.has_deploy_changes": "false"}, False),
                     ({"needs.detect.outputs.check_java": "false", "needs.release-codeql-java.result": "skipped"}, True),
                     ({"needs.detect.outputs.check_javascript": "true"}, False),
                     ({"needs.detect.outputs.ci_verified": "true", "needs.release-codeql-java.result": "skipped"}, True)]
            for change, expected in cases:
                with self.subTest(name=name, change=change):
                    self.assertEqual(expected, release_condition(expression, {**baseline, **change}))

    @unittest.skipUnless(BASH, "Bash required to execute legacy main summary")
    def test_legacy_summary_rejects_failed_cancelled_or_skipped_codeql(self):
        source = (ROOT / ".github/workflows/ci-pr.yml").read_text(encoding="utf-8-sig")
        if "- name: Enforce required job results" not in source:
            self.skipTest("Evidence-based summaries are exercised by test_evidence")
        block = source.split("- name: Enforce required job results", 1)[1]
        body = textwrap.dedent(re.search(r"        run: \|\n((?:          .*\n|\n)*)", block)[1])
        optional = {"duplicate-class-drift", "static-architecture-audits", "windows-security-helper-validation",
                    "dev-edge-terraform-validation", "privacy-technical-controls", "maven-wrapper-validation", "service-test"}
        for selected, outcome in (("codeql-java", "success"), ("codeql-java", "failure"),
                                  ("codeql-java", "cancelled"), ("codeql-java", "skipped"),
                                  ("codeql-javascript", "failure"), ("detect", "failure")):
            def value(match):
                name = match[1]
                return outcome if name == selected else "skipped" if name in optional else "success"

            script = re.sub(r"\$\{\{ needs\.([a-z0-9_-]+)\.result \}\}", value, body)
            self.assertNotIn("${{", script)
            result = subprocess.run([BASH, "-c", script], capture_output=True, text=True, timeout=10)
            with self.subTest(selected=selected, outcome=outcome):
                self.assertEqual(outcome == "success", result.returncode == 0, result.stderr)

    def test_ci_and_release_do_not_reference_missing_script_or_test_modules(self):
        for workflow in ("ci-pr.yml", "build-release.yml", "_detect-changes.yml", "security-scan.yml"):
            source = (ROOT / ".github/workflows" / workflow).read_text(encoding="utf-8-sig")
            references = set(re.findall(r"(?<![\w/])(scripts/[A-Za-z0-9_./-]+\.(?:py|ps1|mjs|cjs|js))\b", source))
            references.update(name.replace(".", "/") + ".py" for name in
                              re.findall(r"\bscripts\.(?:tests|ci)\.[A-Za-z0-9_]+", source))
            for path in references:
                with self.subTest(workflow=workflow, path=path):
                    self.assertTrue((ROOT / path).is_file(), path)


if __name__ == "__main__":
    unittest.main()
