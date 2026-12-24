"""Record CI validation and reuse it only for the exact merged tree and producer."""
import argparse
from datetime import datetime, timezone
import io
import json
import os
from pathlib import Path
import re
import subprocess
import urllib.error
import urllib.parse
import urllib.request
import zipfile
from scope import classify, changed_files, summarize

ARTIFACT = 'ci-validation-evidence'
SERVICES = {'api-gateway', 'frontend', 'identity-service', 'school-core-service',
            'operations-service', 'platform-service', 'billing-service'}
JOB_FLAGS = {'duplicate-class-drift': 'static', 'static-architecture-audits': 'static',
             'app-rt-role-invariants': 'roles', 'privacy-technical-controls': 'privacy',
             'windows-security-helper-validation': 'windows', 'dev-edge-terraform-validation': 'terraform',
             'maven-wrapper-validation': 'wrapper', 'analyze (java-kotlin)': 'java',
             'analyze (javascript-typescript)': 'javascript'}
JOB_IDS = {'codeql-java': 'analyze (java-kotlin)', 'codeql-javascript': 'analyze (javascript-typescript)'}
ACTUAL_NAMES = {'detect': 'detect / detect'}


def require(condition, reason):
    if not condition:
        raise ValueError(reason)


def positive(value):
    return type(value) is int and value > 0


def expected_results(scope, services):
    require(isinstance(services, list) and len(set(services)) == len(services) and set(services) <= SERVICES, 'INVALID_SERVICES')
    # Jobs exchange only the summary of a classification (scope.summarize), never its file lists.
    require(isinstance(scope, dict) and scope.get('summary_version') == 1 and
            bool(re.fullmatch('[0-9a-f]{64}', str(scope.get('digest', '')))), 'INVALID_SCOPE')
    checks = scope['checks']
    require(all(type(checks.get(flag)) is bool for flag in JOB_FLAGS.values()), 'INVALID_SCOPE')
    return {'promotion-source-policy': True, 'detect': True, 'secret-scan': True,
            **{job: checks[flag] for job, flag in JOB_FLAGS.items()}, 'service-test': bool(services)}


def check_results(scope, services, results):
    for name, required in expected_results(scope, services).items():
        require(results.get(name) == 'success' if required else results.get(name) in ('success', 'skipped'),
                'CHECK_RESULT_' + name)


def record(scope, services, results, *, repo, head, base, tree, pr_number, run_id, run_attempt, created_at):
    check_results(scope, services, results)
    return {'version': 2, 'repository': repo, 'head_sha': head, 'base_sha': base, 'tested_tree': tree, 'pr_number': pr_number,
            'run_id': run_id, 'run_attempt': run_attempt, 'created_at': created_at,
            'scope': scope, 'services': services, 'results': results}


def timestamp(value):
    try:
        result = datetime.fromisoformat(value.replace('Z', '+00:00'))
        require(result.tzinfo is not None, 'INVALID_TIME')
        return result
    except (AttributeError, TypeError, ValueError) as error:
        raise ValueError('INVALID_TIME') from error


def validate(proof, pr, run, jobs, *, scope, services, repo, release, base, tree, branch, now):
    require(proof.get('version') == 2 and proof.get('repository') == repo, 'PROOF_REPOSITORY')
    require(pr.get('merged') is True and pr.get('merge_commit_sha') == release and
            pr['base']['ref'] == branch and pr['base']['repo']['full_name'] == repo and
            pr['head']['repo']['full_name'] == repo, 'MERGED_PR_REQUIRED')
    require(run.get('path') == '.github/workflows/ci-pr.yml' and run.get('event') == 'pull_request' and
            run.get('status') == 'completed' and run.get('conclusion') == 'success' and
            run['head_repository']['full_name'] == repo, 'CI_PRODUCER_REQUIRED')
    require(run.get('head_sha') == pr['head']['sha'] == proof.get('head_sha'), 'HEAD_MISMATCH')
    require(positive(proof.get('run_id')) and proof['run_id'] == run.get('id') and
            positive(proof.get('run_attempt')) and proof['run_attempt'] == run.get('run_attempt') and
            proof.get('pr_number') == pr['number'], 'RUN_MISMATCH')
    require(bool(re.fullmatch('[0-9a-f]{40}', tree)) and proof.get('tested_tree') == tree, 'TREE_MISMATCH')
    require(bool(re.fullmatch('[0-9a-f]{40}', base)) and proof.get('base_sha') == base, 'BASE_MISMATCH')
    require(proof.get('scope') == scope and proof.get('services') == services, 'SCOPE_MISMATCH')
    for date in (proof.get('created_at'), run.get('created_at')):
        require(0 <= (now - timestamp(date)).total_seconds() <= 7 * 86400, 'STALE_PROOF')
    check_results(scope, services, proof.get('results', {}))
    required_names = ['summary']
    for name, required in expected_results(scope, services).items():
        if not required:
            continue
        if name == 'service-test':
            required_names.extend('service-test (' + service + ')' for service in services)
        elif name == 'maven-wrapper-validation':
            required_names.extend('maven-wrapper-validation (' + system + ')' for system in ('ubuntu-latest', 'windows-latest'))
        else:
            required_names.append(ACTUAL_NAMES.get(name, name))
    for name in required_names:
        matches = [job for job in jobs if job.get('name') == name]
        require(len(matches) == 1 and matches[0].get('conclusion') == 'success', 'ACTUAL_JOB_' + name)
    return True


class NoRedirect(urllib.request.HTTPRedirectHandler):
    def redirect_request(self, request, response, code, message, headers, newurl):
        return None


class GitHub:
    def __init__(self):
        self.token = os.environ.get('GH_TOKEN') or os.environ.get('GITHUB_TOKEN')
        require(bool(self.token), 'GITHUB_TOKEN_UNAVAILABLE')
        self.calls = 0
        self.opener = urllib.request.build_opener(NoRedirect)

    def read(self, url, *, authenticated=True, limit=2 * 1024 * 1024):
        self.calls += 1
        require(self.calls <= 12, 'API_BUDGET')
        parsed = urllib.parse.urlsplit(url)
        require(parsed.scheme == 'https' and not parsed.username and not parsed.password, 'API_URL')
        require(not authenticated or parsed.hostname == 'api.github.com', 'AUTH_HOST')
        headers = {'User-Agent': 'ims-ci-evidence', 'Accept': 'application/vnd.github+json'}
        if authenticated:
            headers['Authorization'] = 'Bearer ' + self.token
            headers['X-GitHub-Api-Version'] = '2022-11-28'
        response = self.opener.open(urllib.request.Request(url, headers=headers), timeout=20)
        with response:
            data = response.read(limit + 1)
            require(len(data) <= limit, 'RESPONSE_TOO_LARGE')
            return data

    def json(self, path):
        require(path.startswith('repos/') and '://' not in path, 'API_PATH')
        return json.loads(self.read('https://api.github.com/' + path))

    def artifact(self, path):
        try:
            data = self.read('https://api.github.com/' + path, limit=1024 * 1024)
        except urllib.error.HTTPError as error:
            require(error.code in (301, 302, 303, 307), 'ARTIFACT_HTTP_ERROR')
            location = error.headers.get('Location', '')
            host = urllib.parse.urlsplit(location).hostname or ''
            require(host.endswith(('.blob.core.windows.net', '.actions.githubusercontent.com', '.githubusercontent.com')),
                    'ARTIFACT_HOST')
            # Never send a GitHub bearer to the signed blob URL.
            data = self.read(location, authenticated=False, limit=1024 * 1024)
        with zipfile.ZipFile(io.BytesIO(data)) as archive:
            entries = archive.infolist()
            require(len(entries) == 1 and entries[0].filename == 'ci-evidence.json' and
                    entries[0].file_size <= 128 * 1024, 'ARTIFACT_CONTENTS')
            return json.loads(archive.read(entries[0]))


def reuse(release, repo, branch, scope, services, *, force=False, api=None, now=None):
    if force:
        return {'verified': False, 'reason': 'FORCED_VALIDATION'}
    try:
        require(bool(re.fullmatch('[A-Za-z0-9_.-]+/[A-Za-z0-9_.-]+', repo)) and branch in ('dev', 'main') and
                bool(re.fullmatch('[0-9a-f]{40}', release)), 'RELEASE_SCOPE')
        api = api or GitHub()
        prs = api.json(f'repos/{repo}/commits/{release}/pulls?per_page=10')
        require(isinstance(prs, list) and len(prs) < 10, 'PR_LOOKUP_NOT_BOUNDED')
        prs = [pr for pr in prs if pr.get('merged_at') and pr.get('merge_commit_sha') == release and pr['base']['ref'] == branch]
        require(len(prs) == 1, 'NO_EXACT_MERGED_PR')
        pr = api.json(f'repos/{repo}/pulls/{prs[0]["number"]}')
        head = pr['head']['sha']
        require(bool(re.fullmatch('[0-9a-f]{40}', head)), 'PR_HEAD')
        runs = api.json(f'repos/{repo}/actions/workflows/ci-pr.yml/runs?event=pull_request&head_sha={head}&per_page=10')['workflow_runs']
        require(isinstance(runs, list) and len(runs) < 10, 'RUN_LOOKUP_NOT_BOUNDED')
        candidates = [run for run in runs if run.get('status') == 'completed' and run.get('conclusion') == 'success']
        require(bool(candidates), 'NO_SUCCESSFUL_CI')
        run = max(candidates, key=lambda item: item['id'])
        require(positive(run.get('id')), 'RUN_ID')
        artifacts = api.json(f'repos/{repo}/actions/runs/{run["id"]}/artifacts?per_page=100')['artifacts']
        require(len(artifacts) < 100, 'ARTIFACT_LOOKUP_NOT_BOUNDED')
        artifacts = [item for item in artifacts if item.get('name') == ARTIFACT and not item.get('expired')]
        require(len(artifacts) == 1 and positive(artifacts[0].get('id')) and artifacts[0].get('size_in_bytes', 0) <= 1024 * 1024,
                'NO_UNAMBIGUOUS_CI_ARTIFACT')
        proof = api.artifact(f'repos/{repo}/actions/artifacts/{artifacts[0]["id"]}/zip')
        jobs = api.json(f'repos/{repo}/actions/runs/{run["id"]}/jobs?per_page=100')['jobs']
        require(len(jobs) < 100, 'JOB_LOOKUP_NOT_BOUNDED')
        tree = subprocess.check_output(['git', 'rev-parse', release + '^{tree}'], text=True).strip()
        # Compare against the same base used by CI, including any intervening merge changes.
        base = subprocess.check_output(['git', 'rev-parse', release + '^1'], text=True).strip()
        actual_scope = summarize(classify(changed_files(base, release)))
        require(actual_scope == scope, 'CURRENT_DIFF_CHANGED')
        validate(proof, pr, run, jobs, scope=scope, services=services, repo=repo, release=release,
                 base=base, tree=tree, branch=branch, now=now or datetime.now(timezone.utc))
        return {'verified': True, 'reason': 'EXACT_TREE_CI', 'run_id': run['id'], 'artifact_id': artifacts[0]['id']}
    except Exception:
        # Availability, stale proof or malformed input triggers full checks, never a successful bypass.
        return {'verified': False, 'reason': 'NO_VERIFIED_EXACT_TREE_CI'}


if __name__ == '__main__':
    parser = argparse.ArgumentParser()
    parser.add_argument('command', choices=['record', 'reuse'])
    parser.add_argument('--scope', default=os.environ.get('CI_SCOPE'))
    parser.add_argument('--services', default=os.environ.get('CI_SERVICES'))
    parser.add_argument('--release')
    parser.add_argument('--branch', choices=['dev', 'main'])
    parser.add_argument('--force', action='store_true')
    args = parser.parse_args()
    scope = json.loads(args.scope)
    services = json.loads(args.services)
    repo = os.environ.get('GITHUB_REPOSITORY', '')
    if args.command == 'reuse':
        print(json.dumps(reuse(args.release, repo, args.branch, scope, services, force=args.force)))
    else:
        needs = json.loads(os.environ['CI_NEEDS'])
        results = {JOB_IDS.get(name, name): item['result'] for name, item in needs.items()}
        check_results(scope, services, results)
        event = json.loads(Path(os.environ['GITHUB_EVENT_PATH']).read_text(encoding='utf-8'))
        if os.environ.get('GITHUB_EVENT_NAME') == 'pull_request':
            proof = record(scope, services, results, repo=repo, head=event['pull_request']['head']['sha'],
                           base=subprocess.check_output(['git', 'rev-parse', 'HEAD^1'], text=True).strip(),
                           tree=subprocess.check_output(['git', 'rev-parse', 'HEAD^{tree}'], text=True).strip(),
                           pr_number=event['number'], run_id=int(os.environ['GITHUB_RUN_ID']),
                           run_attempt=int(os.environ['GITHUB_RUN_ATTEMPT']),
                           created_at=datetime.now(timezone.utc).isoformat())
            Path('ci-evidence.json').write_text(json.dumps(proof, indent=2) + '\n', encoding='utf-8')
