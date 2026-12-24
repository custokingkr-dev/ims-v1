"""Execute the real detection step against a disposable Git repository."""
import json
import os
from pathlib import Path
import re
import shutil
import subprocess
import sys
import tempfile
import textwrap
import unittest

ROOT = Path(__file__).resolve().parents[2]
SHELL = shutil.which('pwsh')


@unittest.skipUnless(SHELL, 'PowerShell 7 is required for the actual workflow shell')
class DetectionTests(unittest.TestCase):
    def route(self, files, *, rename=None, force=False, environment=''):
        with tempfile.TemporaryDirectory(prefix='ims-ci-routing-') as temporary:
            root = Path(temporary).resolve()
            self.assertEqual(root.parent, Path(tempfile.gettempdir()).resolve())
            for source in ['scripts/resolve-affected-ci-targets.ps1', 'scripts/microservice-test-catalog.ps1',
                           'scripts/microservice-build-catalog.ps1', 'scripts/ci/scope.py', 'scripts/ci/evidence.py']:
                target = root / source
                target.parent.mkdir(parents=True, exist_ok=True)
                shutil.copyfile(ROOT / source, target)
            if rename:
                source = root / rename[0]; source.parent.mkdir(parents=True, exist_ok=True)
                source.write_text('fixture\n', encoding='utf-8')
            def git(*args):
                return subprocess.check_output(['git', *args], cwd=root, stderr=subprocess.PIPE, text=True).strip()
            git('init', '-q'); git('config', 'user.name', 'CI fixture'); git('config', 'user.email', 'ci@example.invalid')
            git('add', '.'); git('commit', '-qm', 'fixture baseline'); base = git('rev-parse', 'HEAD')
            for name in files:
                path = root / name; path.parent.mkdir(parents=True, exist_ok=True)
                path.write_text('fixture\n', encoding='utf-8')
            if rename:
                target = root / rename[1]; target.parent.mkdir(parents=True, exist_ok=True)
                (root / rename[0]).rename(target)
            git('add', '.'); git('commit', '-qm', 'fixture change')
            workflow = (ROOT / '.github/workflows/_detect-changes.yml').read_text(encoding='utf-8')
            body = textwrap.dedent(re.search(r'        run: \|\n((?:          .*\n|\n)*)', workflow)[1])
            # Windows uses python.exe; no PATH or OS-level aliases are changed.
            prefix = "function python3 { & '" + sys.executable.replace("'", "''") + "' @args }\n"
            script = root / 'detect.ps1'; script.write_text(prefix + body, encoding='utf-8')
            output = root / 'output.txt'; summary = root / 'summary.md'
            variables = {**os.environ, 'INPUT_BASE': base, 'INPUT_HEAD': 'HEAD', 'INPUT_ENVIRONMENT': environment,
                           'INPUT_FORCE': str(force).lower(), 'GITHUB_OUTPUT': str(output), 'GITHUB_STEP_SUMMARY': str(summary),
                           'GH_TOKEN': '', 'GITHUB_TOKEN': ''}
            result = subprocess.run([SHELL, '-NoProfile', '-File', str(script)], cwd=root, env=variables,
                                    capture_output=True, text=True, timeout=120)
            self.assertEqual(result.returncode, 0, result.stderr)
            return dict(line.split('=', 1) for line in output.read_text(encoding='utf-8-sig').splitlines())

    def test_docs_create_neither_application_tests_nor_images(self):
        result = self.route(['docs/codebase/INDEX.md'])
        self.assertEqual('false', result['has_service_changes'])
        self.assertEqual('false', result['has_deploy_changes'])
        self.assertEqual([], json.loads(result['service_matrix'])['include'])

    def test_test_only_change_runs_identity_without_image_or_deployment(self):
        result = self.route(['services/identity-service/src/test/java/AccessTest.java'])
        self.assertEqual('true', result['has_service_changes'])
        self.assertEqual('false', result['has_deploy_changes'])
        self.assertEqual(['identity-service'], [s['name'] for s in json.loads(result['service_matrix'])['include']])

    def test_runtime_change_selects_the_same_owner_for_validation_and_deployment(self):
        result = self.route(['services/identity-service/src/main/java/Access.java'])
        self.assertEqual('true', result['has_deploy_changes'])
        self.assertEqual(['identity-service'], [s['name'] for s in json.loads(result['docker_matrix'])['include']])

    def test_automation_update_does_not_accidentally_roll_all_seven_services(self):
        result = self.route(['.github/workflows/_detect-changes.yml'])
        self.assertEqual('false', result['has_service_changes'])
        self.assertEqual('false', result['has_deploy_changes'])
        self.assertEqual('true', result['check_static'])

    def test_mixed_migration_iam_and_runtime_cannot_bypass_reconciliation(self):
        result = self.route(['infra/terraform/cicd/migration_jobs.tf',
                             'services/identity-service/src/main/java/Access.java'])
        self.assertEqual('true', result['has_deploy_changes'])
        self.assertEqual('true', result['deployment_config_changed'])
        self.assertEqual('true', result['deployment_reconciliation_required'])

    def test_skaffold_and_renderers_keep_existing_control_plane_decisions(self):
        result = self.route(['deploy/skaffold.yaml'])
        self.assertEqual('true', result['has_deploy_changes'])
        self.assertEqual('true', result['deployment_config_changed'])
        result = self.route(['scripts/render-clouddeploy-targets.ps1'])
        self.assertEqual('true', result['deployment_reconciliation_required'])

    def test_runtime_renamed_into_docs_still_validates_and_releases_deleted_source(self):
        result = self.route([], rename=('services/identity-service/src/main/java/Access.java', 'docs/Access.md'))
        self.assertEqual('true', result['has_deploy_changes'])
        self.assertEqual('true', result['check_java'])
        self.assertFalse(json.loads(result['scope'])['docs_only'])

    def test_runtime_renamed_into_ci_does_not_become_an_automation_only_change(self):
        result = self.route([], rename=('services/identity-service/src/main/java/Access.java', 'scripts/ci/Access.java'))
        self.assertFalse(json.loads(result['scope'])['automation_only'])
        self.assertNotIn('changed_files', result)

    def test_a_release_of_over_a_thousand_files_still_starts_its_programs(self):
        # Promotion #473 (about 1,300 files) died with 'Argument list too long': the full scope sat
        # in one environment string over Linux's 128 KiB limit, so git and Python could not start.
        files = [f'scripts/ci/fixtures/bulk-{index:04d}-' + 'z' * 140 + '.txt' for index in range(1000)]
        result = self.route(files, environment='dev')
        self.assertEqual('true', result['check_static'])
        self.assertLess(len(result['scope']), 2048)
        self.assertEqual(1000, json.loads(result['scope'])['counts']['changed_files'])
        self.assertEqual('false', result['ci_verified'])

    def test_full_validation_scope_requires_every_service_and_wrapper(self):
        result = self.route(['docs/guide.md'], force=True)
        self.assertEqual('true', result['check_wrapper'])
        self.assertEqual(7, len(json.loads(result['service_matrix'])['include']))
        workflow = (ROOT / '.github/workflows/ci-pr.yml').read_text(encoding='utf-8')
        wrapper = workflow.split('  maven-wrapper-validation:', 1)[1].split('    steps:', 1)[0]
        self.assertIn("if: needs.detect.outputs.check_wrapper == 'true'", wrapper)


if __name__ == '__main__': unittest.main()
