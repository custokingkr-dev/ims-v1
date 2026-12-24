import json
from pathlib import Path
import subprocess
import sys
import unittest
from scope import classify, automation_only, summarize


class ScopeTests(unittest.TestCase):
    def test_documentation_has_no_expensive_or_deployment_work(self):
        result = classify(['docs/codebase/INDEX.md', 'AGENTS.md', 'frontend/README.md'])
        self.assertTrue(result['docs_only'])
        self.assertFalse(any(result['checks'].values()))
        self.assertEqual([], result['test_files'])
        self.assertEqual([], result['deploy_files'])

    def test_test_only_change_validates_service_without_releasing_it(self):
        result = classify(['services/identity-service/src/test/java/AccessTest.java'])
        self.assertTrue(result['checks']['static'])
        self.assertTrue(result['checks']['java'])
        self.assertEqual(1, len(result['test_files']))
        self.assertEqual([], result['deploy_files'])

    def test_frontend_changes_do_not_rehearse_java_database_or_windows(self):
        result = classify(['frontend/src/App.tsx', 'frontend/package-lock.json'])
        self.assertTrue(result['checks']['javascript'])
        for check in ['java', 'roles', 'privacy', 'recovery', 'windows', 'terraform']:
            self.assertFalse(result['checks'][check], check)
        self.assertEqual(2, len(result['deploy_files']))

    def test_migrations_and_shared_sql_keep_database_and_privacy_checks(self):
        for path in ['services/identity-service/src/main/resources/db/migration/V15.sql',
                     'scripts/create-app-rt-role.sql']:
            with self.subTest(path=path):
                result = classify([path])
                self.assertTrue(result['checks']['roles'])
                self.assertTrue(result['checks']['privacy'])

    def test_shared_java_dependency_change_keeps_schema_validation(self):
        result = classify(['pom.xml'])
        self.assertTrue(result['checks']['java'])
        self.assertTrue(result['checks']['roles'])
        self.assertIn('pom.xml', result['deploy_files'])

    def test_recovery_and_privacy_dependencies_are_explicit(self):
        for path in ['services/school-core-service/src/main/java/example/erasure/Store.java',
                     'scripts/verify-restored-erasure-coverage.py',
                     'scripts/tests/dev_restore_target_verifier_test.py']:
            with self.subTest(path=path):
                result = classify([path])
                self.assertTrue(result['checks']['recovery'])
                self.assertTrue(result['checks']['privacy'])

    def test_workflows_and_ci_helpers_validate_without_deploying_apps(self):
        paths = ['.github/workflows/ci-pr.yml', 'scripts/ci/scope.py']
        result = classify(paths)
        self.assertTrue(result['checks']['static'])
        self.assertTrue(result['checks']['windows'])
        self.assertEqual([], result['deploy_files'])
        self.assertEqual([], result['test_files'])

    def test_mixed_docs_do_not_hide_real_runtime_changes(self):
        path = 'services/api-gateway/server.js'
        result = classify(['docs/codebase/INDEX.md', path])
        self.assertEqual([path], result['deploy_files'])
        self.assertFalse(result['docs_only'])
        self.assertTrue(result['checks']['javascript'])

    def test_dockerfile_releases_but_e2e_does_not(self):
        self.assertEqual(['frontend/Dockerfile'], classify(['frontend/Dockerfile'])['deploy_files'])
        self.assertEqual([], classify(['frontend/e2e/auth.spec.ts'])['deploy_files'])

    def test_runtime_markdown_is_not_assumed_to_be_documentation(self):
        path = 'services/operations-service/src/main/resources/templates/content.md'
        self.assertEqual([path], classify([path])['deploy_files'])

    def test_unknown_files_and_manual_force_do_not_silently_skip_checks(self):
        result = classify(['new-build-tool.config'])
        self.assertTrue(all(result['checks'].values()))
        self.assertEqual(['new-build-tool.config'], result['deploy_files'])
        self.assertTrue(all(classify(['docs/codebase/INDEX.md'], force=True)['checks'].values()))

    def test_main_automation_exception_rejects_application_and_other_paths(self):
        self.assertTrue(automation_only(['.github/workflows/ci-pr.yml', 'scripts/ci/scope.py']))
        self.assertTrue(automation_only(['scripts/audit-security-governance-controls.ps1', 'scripts/tests/test_openapi_ci_gate.py']))
        for files in [[], ['frontend/package.json'], ['pom.xml'], ['scripts/unrelated.py'],
                      ['.github/workflows/ci-pr.yml', 'services/identity-service/src/main/A.java']]:
            self.assertFalse(automation_only(files))

    def test_summary_keeps_every_decision_and_fingerprints_the_file_lists(self):
        full = classify(['services/identity-service/src/main/java/Access.java', 'docs/guide.md'])
        summary = summarize(full)
        self.assertEqual({key: full[key] for key in ('docs_only', 'checks', 'conservative')},
                         {key: summary[key] for key in ('docs_only', 'checks', 'conservative')})
        self.assertFalse(summary['automation_only'])
        self.assertEqual({'changed_files': 2, 'test_files': 1, 'deploy_files': 1}, summary['counts'])
        self.assertEqual(summary, summarize(json.loads(json.dumps(full))))
        # Same decisions, different files: only the digest can tell them apart, and it does.
        other = summarize(classify(['services/identity-service/src/main/java/Other.java', 'docs/guide.md']))
        self.assertEqual(summary['checks'], other['checks'])
        self.assertNotEqual(summary['digest'], other['digest'])
        self.assertTrue(summarize(classify(['scripts/ci/scope.py']))['automation_only'])

    def test_summary_of_thousands_of_files_is_small_enough_for_any_environment(self):
        files = [f'scripts/ci/fixtures/bulk-{index:05d}-' + 'y' * 140 + '.txt' for index in range(1500)]
        full = classify(files)
        self.assertGreater(len(json.dumps(full)), 128 * 1024)
        self.assertLess(len(json.dumps(summarize(full))), 2048)

    def test_command_line_summary_matches_the_full_classification(self):
        files = json.dumps(['frontend/src/App.tsx', 'docs/guide.md'])
        script = Path(__file__).with_name('scope.py')
        def run(*extra):
            return json.loads(subprocess.run([sys.executable, str(script), '--files-json', files, *extra],
                                             capture_output=True, text=True, check=True, timeout=30).stdout)
        self.assertEqual(summarize(run()), run('--summary'))
        self.assertEqual(summarize(classify(json.loads(files), force=True)), run('--force', '--summary'))

    def test_invalid_paths_fail_instead_of_becoming_a_docs_bypass(self):
        for path in ['../docs/guide.md', '/docs/guide.md', 'docs/../frontend/App.tsx', 'docs/guide\x00.md']:
            with self.subTest(path=path), self.assertRaises(ValueError):
                classify([path])


if __name__ == '__main__':
    unittest.main()
