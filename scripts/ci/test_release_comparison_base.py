"""Exercise cumulative dev recovery against real Git graphs and the actual workflow boundary."""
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
SCRIPT = Path(__file__).with_name('release_comparison_base.py')
WORKFLOW = ROOT / '.github/workflows/build-release.yml'


def job(name):
    source = WORKFLOW.read_text(encoding='utf-8-sig')
    return re.search(r'^  ' + re.escape(name) + r':\n.*?(?=^  [a-zA-Z0-9_-]+:\n|\Z)',
                     source, re.M | re.S).group()


def selected(name, *, event='workflow_dispatch', finalize='', comparison=''):
    expression = re.search(r'^    if: \$\{\{ (.*?) \}\}$', job(name), re.M).group(1)
    for key, value in {'github.event_name': event, 'inputs.finalize_run_id': finalize,
                       'inputs.comparison_base_sha': comparison}.items():
        expression = expression.replace(key, repr(value))
    expression = expression.replace('&&', ' and ').replace('||', ' or ')
    if not re.fullmatch(r"[a-zA-Z0-9_' !=()]+", expression):
        raise AssertionError('Unexpected job condition grammar')
    return bool(eval(expression, {'__builtins__': {}}, {}))


class ReleaseComparisonBaseTests(unittest.TestCase):
    def setUp(self):
        self.directory = tempfile.TemporaryDirectory(prefix='ims-release-base-')
        self.addCleanup(self.directory.cleanup)
        self.repo = Path(self.directory.name).resolve()
        self.git('init', '-b', 'dev')
        self.git('config', 'user.name', 'Offline release test')
        self.git('config', 'user.email', 'offline@example.test')
        self.base = self.commit('backend.txt', 'released\n')
        self.feature = self.commit('backend.txt', 'pending release\n')
        self.head = self.commit('frontend.txt', 'packaging fix\n')
        self.git('update-ref', 'refs/remotes/origin/dev', self.head)
        self.git('switch', '-c', 'other', self.base)
        self.other = self.commit('other.txt', 'divergent\n')
        self.git('switch', 'dev')
        self.env = os.environ.copy()
        self.env.update({'RELEASE_EVENT_NAME': 'workflow_dispatch', 'RELEASE_REF_NAME': 'dev',
                         'RELEASE_REF': 'refs/heads/dev', 'RELEASE_HEAD_SHA': self.head,
                         'RELEASE_BEFORE_SHA': '', 'INPUT_TARGET_ENV': 'dev', 'INPUT_COMMIT_SHA': '',
                         'INPUT_COMPARISON_BASE_SHA': self.base, 'INPUT_FORCE_FULL_DEPLOY': 'false',
                         'INPUT_FINALIZE_RUN_ID': ''})

    def git(self, *args):
        return subprocess.check_output(['git', '-C', str(self.repo), *args], text=True,
                                       stderr=subprocess.PIPE).strip()

    def commit(self, name, contents):
        (self.repo / name).write_text(contents, encoding='utf-8')
        self.git('add', name)
        self.git('commit', '-m', name)
        return self.git('rev-parse', 'HEAD')

    def run_helper(self, **changes):
        self.assertTrue(SCRIPT.is_file(), 'The guarded comparison-base helper is missing')
        return subprocess.run([sys.executable, str(SCRIPT)], cwd=self.repo,
                              env={**self.env, **changes}, capture_output=True, text=True, timeout=20)

    def test_a_real_dev_ancestor_selects_the_cumulative_diff(self):
        result = self.run_helper()
        self.assertEqual(0, result.returncode, result.stderr)
        self.assertEqual(self.base, result.stdout.strip())
        self.assertEqual(['backend.txt', 'frontend.txt'],
                         self.git('diff', '--name-only', result.stdout.strip(), self.head).splitlines())

    def test_nonmanual_prod_other_ref_and_mixed_recoveries_are_refused(self):
        for values in [{'RELEASE_EVENT_NAME': 'push'}, {'INPUT_TARGET_ENV': 'prod'},
                       {'RELEASE_REF_NAME': 'main'}, {'RELEASE_REF': 'refs/tags/dev'},
                       {'INPUT_COMMIT_SHA': self.head}, {'INPUT_FORCE_FULL_DEPLOY': 'true'},
                       {'INPUT_FINALIZE_RUN_ID': '123'}]:
            with self.subTest(values=values):
                result = self.run_helper(**values)
                self.assertNotEqual(0, result.returncode)
                self.assertEqual('', result.stdout)

    def test_missing_equal_and_nonancestor_commits_are_refused(self):
        for base in ['f' * 40, self.head, self.other]:
            with self.subTest(base=base):
                result = self.run_helper(INPUT_COMPARISON_BASE_SHA=base)
                self.assertNotEqual(0, result.returncode)
                self.assertEqual('', result.stdout)

    def test_malformed_and_shell_inputs_are_data_and_never_execute(self):
        marker = self.repo / 'injected.txt'
        for base in ['', 'dev', '--help', 'A' * 40, self.base + '\n',
                     '$(New-Item injected.txt)', '`touch injected.txt`', 'a; touch injected.txt']:
            with self.subTest(base=base):
                result = self.run_helper(INPUT_COMPARISON_BASE_SHA=base)
                self.assertNotEqual(0, result.returncode)
                self.assertEqual('', result.stdout)
                self.assertFalse(marker.exists())

    def test_a_head_outside_dev_or_a_missing_dev_ref_is_refused(self):
        result = self.run_helper(RELEASE_HEAD_SHA=self.other)
        self.assertNotEqual(0, result.returncode)
        self.git('update-ref', '-d', 'refs/remotes/origin/dev')
        result = self.run_helper()
        self.assertNotEqual(0, result.returncode)
        self.assertEqual('', result.stdout)

    def run_workflow(self, **changes):
        source = job('resolve-target')
        body = re.search(r'^        run: \|\n((?:^          .*\n|^\n)*)', source, re.M).group(1)
        body = textwrap.dedent(body)
        self.assertNotIn('${{', body, 'Untrusted inputs must enter the shell through env')
        shell = shutil.which('pwsh') or shutil.which('powershell')
        self.assertIsNotNone(shell, 'PowerShell is needed to execute the workflow boundary')
        if SCRIPT.exists():
            folder = self.repo / 'scripts/ci'
            folder.mkdir(parents=True, exist_ok=True)
            shutil.copy2(SCRIPT, folder / SCRIPT.name)
        output = self.repo / 'github-output.txt'
        script = self.repo / 'workflow.ps1'
        bridge = 'function python3 { & $env:TEST_PYTHON @args; $global:LASTEXITCODE = $LASTEXITCODE }\n'
        script.write_text(bridge + 'try {\n' + body + '\n} catch { Write-Error $_; exit 1 }\n', encoding='utf-8')
        result = subprocess.run([shell, '-NoProfile', '-ExecutionPolicy', 'Bypass', '-File', str(script)],
                                cwd=self.repo, env={**self.env, 'TEST_PYTHON': sys.executable,
                                                   'GITHUB_OUTPUT': str(output), **changes},
                                capture_output=True, text=True, timeout=30)
        raw = output.read_bytes() if output.exists() else b''
        text = raw.decode('utf-16' if raw.startswith(b'\xff\xfe') else 'utf-8-sig')
        return result, dict(line.split('=', 1) for line in text.splitlines())

    def test_the_actual_resolve_step_uses_the_guarded_base(self):
        result, outputs = self.run_workflow()
        self.assertEqual(0, result.returncode, result.stderr)
        self.assertEqual({'target_env': 'dev', 'deploy_branch': 'dev', 'commit_sha': self.head,
                          'base_ref': self.base}, outputs)

    def test_empty_override_preserves_push_before_and_dispatch_parent(self):
        for event, before, expected in [('push', self.feature, self.feature),
                                         ('push', '0' * 40, self.head + '^'),
                                         ('workflow_dispatch', '', self.head + '^')]:
            with self.subTest(event=event, before=before):
                result, outputs = self.run_workflow(INPUT_COMPARISON_BASE_SHA='', RELEASE_EVENT_NAME=event,
                                                    RELEASE_BEFORE_SHA=before)
                self.assertEqual(0, result.returncode, result.stderr)
                self.assertEqual(expected, outputs['base_ref'])
        result, outputs = self.run_workflow(INPUT_COMPARISON_BASE_SHA='', RELEASE_REF_NAME='main',
                                            RELEASE_REF='refs/heads/main', INPUT_TARGET_ENV='prod',
                                            INPUT_COMMIT_SHA=self.feature)
        self.assertEqual(0, result.returncode, result.stderr)
        self.assertEqual({'target_env': 'prod', 'deploy_branch': 'main', 'commit_sha': self.feature,
                          'base_ref': self.feature + '^'}, outputs)

    def test_the_actual_resolve_step_rejects_injection_and_conflicts_before_outputs(self):
        for values in [{'INPUT_COMPARISON_BASE_SHA': '$(New-Item injected.txt)'},
                       {'INPUT_FINALIZE_RUN_ID': '123'}, {'INPUT_TARGET_ENV': 'prod'},
                       {'INPUT_COMMIT_SHA': '$(New-Item injected.txt)'}]:
            with self.subTest(values=values):
                result, outputs = self.run_workflow(**values)
                self.assertNotEqual(0, result.returncode)
                self.assertEqual({}, outputs)
                self.assertFalse((self.repo / 'injected.txt').exists())

    def test_override_routes_to_validation_and_never_signing_only(self):
        self.assertTrue(selected('resolve-target', finalize='123', comparison='a' * 40))
        self.assertFalse(selected('finalize-dev', finalize='123', comparison='a' * 40))
        self.assertTrue(selected('finalize-dev', finalize='123'))
        self.assertFalse(selected('resolve-target', finalize='123'))

    def test_checkout_and_input_wiring_are_bounded_to_the_override(self):
        source = WORKFLOW.read_text(encoding='utf-8-sig')
        self.assertRegex(source, r'      comparison_base_sha:\n(?:        .*\n)*        type: string')
        resolve = job('resolve-target')
        checkout = re.search(r'      - uses: actions/checkout@([0-9a-f]{40}).*?\n(.*?)(?=      - )',
                             resolve, re.S)
        self.assertIsNotNone(checkout, 'Override validation needs a real Git history checkout')
        self.assertIn("if: ${{ inputs.comparison_base_sha != '' }}", checkout.group(2))
        self.assertIn('fetch-depth: 0', checkout.group(2))
        self.assertIn('ref: ${{ github.sha }}', checkout.group(2))
        self.assertIn('persist-credentials: false', checkout.group(2))
        for key in ['comparison_base_sha', 'commit_sha', 'force_full_deploy', 'finalize_run_id', 'target_environment']:
            self.assertIn('${{ inputs.' + key + ' }}', resolve)
        self.assertIn('base_ref: ${{ needs.resolve-target.outputs.base_ref }}', job('detect'))
        self.assertIn("force_all: ${{ inputs.force_full_deploy || (github.event_name == 'workflow_dispatch' && inputs.commit_sha != '') }}",
                      job('detect'))


if __name__ == '__main__':
    unittest.main()
