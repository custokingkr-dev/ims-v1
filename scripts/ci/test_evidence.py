import copy
from datetime import datetime, timezone
import unittest
from unittest.mock import patch
import io
import json
import urllib.error
import zipfile
from evidence import validate, record, expected_results, ACTUAL_NAMES, reuse, GitHub, ARTIFACT
from scope import classify, summarize

SHA = 'a' * 40
TREE = 'b' * 40
REPO = 'custokingkr-dev/ims-v1'
NOW = datetime(2026, 12, 11, 12, tzinfo=timezone.utc)


def fixture():
    scope = summarize(classify(['frontend/src/App.tsx']))
    services = ['frontend']
    results = {name: ('success' if required else 'skipped') for name, required in expected_results(scope, services).items()}
    proof = record(scope, services, results, repo=REPO, head=SHA, base='d' * 40, tree=TREE, pr_number=416, run_id=123,
                   run_attempt=1, created_at='2026-12-11T11:00:00Z')
    pr = {'number': 416, 'merged': True, 'merge_commit_sha': SHA,
          'base': {'ref': 'dev', 'repo': {'full_name': REPO}},
          'head': {'sha': SHA, 'repo': {'full_name': REPO}}}
    run = {'id': 123, 'run_attempt': 1, 'event': 'pull_request', 'status': 'completed', 'conclusion': 'success',
           'path': '.github/workflows/ci-pr.yml', 'head_sha': SHA, 'head_repository': {'full_name': REPO},
           'created_at': '2026-12-11T11:00:00Z'}
    jobs = [{'name': ACTUAL_NAMES.get(name, name), 'conclusion': 'success'} for name, required in expected_results(scope, services).items()
            if required and name != 'service-test'] + [{'name': 'service-test (frontend)', 'conclusion': 'success'}, {'name': 'summary', 'conclusion': 'success'}]
    return proof, pr, run, jobs, scope, services


class EvidenceTests(unittest.TestCase):
    def valid(self, data):
        proof, pr, run, jobs, scope, services = data
        return validate(proof, pr, run, jobs, scope=scope, services=services, repo=REPO,
                        release=SHA, base='d' * 40, tree=TREE, branch='dev', now=NOW)

    def test_exact_merged_tree_and_actual_job_success_can_reuse(self):
        self.assertTrue(self.valid(fixture()))

    def test_changed_tree_failed_or_missing_jobs_never_reuse(self):
        for change in ['tree', 'failed', 'missing', 'unexpected_skip']:
            data = list(fixture())
            if change == 'tree': data[0]['tested_tree'] = 'c' * 40
            if change == 'failed': data[3][-1]['conclusion'] = 'failure'
            if change == 'missing': data[3].pop()
            if change == 'unexpected_skip': data[0]['results']['service-test'] = 'skipped'
            with self.subTest(change=change), self.assertRaises(ValueError): self.valid(data)

    def test_wrong_producer_event_repository_head_and_merge_are_refused(self):
        for target, key, value in [(2, 'path', '.github/workflows/other.yml'), (2, 'event', 'push'),
                                   (2, 'head_sha', 'c' * 40), (2, 'conclusion', 'failure'),
                                   (1, 'merge_commit_sha', 'c' * 40), (1, 'merged', False),
                                   (0, 'repository', 'someone/else'), (0, 'run_id', True)]:
            data = list(fixture()); data[target][key] = value
            with self.subTest(key=key), self.assertRaises(ValueError): self.valid(data)
        data = list(fixture()); data[1]['head']['repo']['full_name'] = 'fork/ims-v1'
        with self.assertRaises(ValueError): self.valid(data)

    def test_untrusted_artifact_cannot_lie_about_scope_or_services(self):
        for field, value in [('scope', summarize(classify(['docs/guide.md']))), ('services', [])]:
            data = list(fixture()); data[0][field] = value
            with self.subTest(field=field), self.assertRaises(ValueError): self.valid(data)

    def test_stale_future_or_malformed_proof_falls_back(self):
        for date in ['2025-12-11T11:00:00Z', '2027-12-11T11:00:00Z', 'invalid']:
            data = list(fixture()); data[0]['created_at'] = date
            with self.subTest(date=date), self.assertRaises(ValueError): self.valid(data)

    def test_docs_skip_only_when_expected_and_codeql_is_required_for_js(self):
        self.assertFalse(expected_results(summarize(classify(['docs/guide.md'])), [])['static-architecture-audits'])
        self.assertTrue(expected_results(summarize(classify(['frontend/src/App.tsx'])), ['frontend'])['analyze (javascript-typescript)'])
        data = list(fixture()); data[0]['results']['analyze (javascript-typescript)'] = 'skipped'
        with self.assertRaises(ValueError): self.valid(data)

    def test_recording_never_accepts_failed_or_unexpectedly_skipped_checks(self):
        proof, _, _, _, scope, services = fixture()
        for status in ['skipped', 'failure', 'cancelled', None]:
            results = copy.deepcopy(proof['results']); results['detect'] = status
            with self.subTest(status=status), self.assertRaises(ValueError):
                record(scope, services, results, repo=REPO, head=SHA, base='d' * 40, tree=TREE, pr_number=416, run_id=123,
                       run_attempt=1, created_at='2026-12-11T11:00:00Z')

    def test_live_lookup_checks_producer_artifact_jobs_and_git_parent_before_reuse(self):
        proof, pr, run, jobs, scope, services = fixture()
        pr['merged_at'] = '2026-12-11T11:30:00Z'
        class Api:
            def json(self, path):
                if '/commits/' in path: return [pr]
                if '/pulls/' in path: return pr
                if '/workflows/' in path: return {'workflow_runs': [run]}
                if path.endswith('/artifacts?per_page=100'):
                    return {'artifacts': [{'name': ARTIFACT, 'id': 456, 'expired': False, 'size_in_bytes': 1024}]}
                if '/jobs?' in path: return {'jobs': jobs}
                raise AssertionError(path)
            def artifact(self, path): return proof
        with patch('evidence.subprocess.check_output', side_effect=[TREE, 'd' * 40]), \
             patch('evidence.changed_files', return_value=['frontend/src/App.tsx']):
            result = reuse(SHA, REPO, 'dev', scope, services, api=Api(), now=NOW)
        self.assertTrue(result['verified'])
        self.assertEqual(123, result['run_id'])
        proof['tested_tree'] = 'f' * 40
        with patch('evidence.subprocess.check_output', side_effect=[TREE, 'd' * 40]), \
             patch('evidence.changed_files', return_value=['frontend/src/App.tsx']):
            self.assertFalse(reuse(SHA, REPO, 'dev', scope, services, api=Api(), now=NOW)['verified'])

    def test_missing_evidence_and_api_failure_fall_back_and_force_does_not_query(self):
        class Broken:
            def json(self, path): raise RuntimeError('private HTTP detail must not escape')
        scope = summarize(classify(['frontend/src/App.tsx']))
        self.assertEqual('NO_VERIFIED_EXACT_TREE_CI', reuse(SHA, REPO, 'dev', scope, ['frontend'], api=Broken())['reason'])
        self.assertEqual('FORCED_VALIDATION', reuse(SHA, REPO, 'dev', scope, ['frontend'], api=Broken(), force=True)['reason'])

    def test_signed_blob_redirect_never_receives_github_authorization(self):
        payload = io.BytesIO()
        with zipfile.ZipFile(payload, 'w') as archive: archive.writestr('ci-evidence.json', '{}')
        client = GitHub.__new__(GitHub)
        redirect = urllib.error.HTTPError('https://api.github.com/archive', 302, '',
                                          {'Location': 'https://results.blob.core.windows.net/signed'}, None)
        with patch.object(client, 'read', side_effect=[redirect, payload.getvalue()]) as read:
            self.assertEqual({}, client.artifact('repos/' + REPO + '/actions/artifacts/1/zip'))
            self.assertFalse(read.call_args.kwargs['authenticated'])

    def test_a_full_classification_is_refused_where_a_summary_belongs(self):
        proof, _, _, _, _, services = fixture()
        with self.assertRaises(ValueError) as refused:
            expected_results(classify(['frontend/src/App.tsx']), services)
        self.assertEqual('INVALID_SCOPE', str(refused.exception))
        forged = dict(proof['scope'], digest='not-a-digest')
        with self.assertRaises(ValueError): expected_results(forged, services)

    def test_a_proof_for_thousands_of_files_fits_the_artifact_and_any_environment(self):
        # About 1,300 changed files once overflowed Linux's 128 KiB limit for one environment
        # string, and a full scope in the proof would also exceed the 128 KiB artifact bound.
        files = [f'services/frontend-feature-{index:05d}/src/main/resources/' + 'x' * 120 + '.json' for index in range(3000)]
        scope = summarize(classify(files))
        results = {name: ('success' if required else 'skipped') for name, required in expected_results(scope, []).items()}
        proof = record(scope, [], results, repo=REPO, head=SHA, base='d' * 40, tree=TREE, pr_number=1, run_id=2,
                       run_attempt=1, created_at='2026-12-11T11:00:00Z')
        self.assertGreater(len(json.dumps(classify(files))), 128 * 1024)
        self.assertLess(len(json.dumps(scope)), 2048)
        self.assertLess(len(json.dumps(proof)), 8 * 1024)
        self.assertEqual(3000, scope['counts']['changed_files'])

    def test_an_older_full_scope_proof_never_verifies(self):
        data = list(fixture()); data[0]['version'] = 1
        with self.assertRaises(ValueError): self.valid(data)

    def test_artifact_members_and_uncompressed_size_are_bounded(self):
        for name, content in [('../ci-evidence.json', '{}'), ('ci-evidence.json', 'x' * (128 * 1024 + 1))]:
            payload = io.BytesIO()
            with zipfile.ZipFile(payload, 'w', compression=zipfile.ZIP_DEFLATED) as archive: archive.writestr(name, content)
            client = GitHub.__new__(GitHub)
            with patch.object(client, 'read', return_value=payload.getvalue()), self.assertRaises(ValueError):
                client.artifact('repos/' + REPO + '/actions/artifacts/1/zip')


if __name__ == '__main__': unittest.main()
