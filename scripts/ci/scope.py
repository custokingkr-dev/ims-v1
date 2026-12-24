"""Pure CI routing. Unknown files select all checks; only known documentation is cheap."""
import argparse
import hashlib
import json
from pathlib import PurePosixPath
import re
import subprocess
import sys

CHECKS = ('static', 'roles', 'privacy', 'recovery', 'windows', 'terraform', 'wrapper', 'java', 'javascript')
AUTOMATION = ('.github/workflows/', 'scripts/ci/')
AUTOMATION_FILES = {'.github/dependabot.yml', 'scripts/audit-security-governance-controls.ps1',
                    'scripts/audit-microservice-build-catalog.ps1', 'scripts/audit-microservice-test-catalog.ps1',
                    'scripts/tests/test_openapi_ci_gate.py'}
DEPLOYMENT_CONTROLS = {'infra/terraform/cicd/migration_jobs.tf', 'deploy/skaffold.yaml',
                       'scripts/render-clouddeploy-targets.ps1', 'scripts/render-clouddeploy-pipelines.ps1'}
BUILD_SCRIPTS = {
    'scripts/invoke-microservice-tests.ps1', 'scripts/microservice-test-catalog.ps1',
    'scripts/microservice-build-catalog.ps1', 'scripts/verify-microservice-migration.ps1',
    'scripts/resolve-image-source-id.ps1', 'scripts/resolve-release-images.ps1',
    'scripts/resolve-release-image-worker.ps1', 'scripts/wait-clouddeploy-rollout-group.ps1',
    'scripts/invoke-direct-cloudrun-release.ps1', 'scripts/invoke-clouddeploy-release.ps1',
    'scripts/invoke-service-migration-job.ps1', 'scripts/verify-cloudrun-release.ps1',
    'scripts/smoke-gateway-routes.ps1', 'scripts/smoke-microservice-features.ps1',
}


def normalize(path):
    if not isinstance(path, str) or not path or '\0' in path:
        raise ValueError('invalid changed path')
    path = path.replace('\\', '/')
    if path.startswith('/') or any(part in ('.', '..') for part in path.split('/')):
        raise ValueError('invalid changed path')
    return path


def documentation(path):
    parts = PurePosixPath(path).parts
    return (path.startswith('docs/') and PurePosixPath(path).suffix.lower() in
            {'.md', '.txt', '.png', '.jpg', '.jpeg', '.svg', '.webp', '.gif', '.pdf'}) or (
        len(parts) == 1 and path.endswith('.md')) or (
        parts[-1].upper() == 'README.MD' and
        (len(parts) == 2 and parts[0] == 'frontend' or
         len(parts) == 3 and parts[0] in ('services', 'tools')))


def automation_only(files):
    return bool(files) and all(normalize(path).startswith(AUTOMATION) or
                               normalize(path) in AUTOMATION_FILES for path in files)


def classify(files, force=False):
    files = list(dict.fromkeys(normalize(path) for path in files))
    active = [path for path in files if not documentation(path)]
    checks = dict.fromkeys(CHECKS, bool(force))
    test_files, deploy_files = [], []
    conservative = False
    for path in active:
        checks['static'] = True
        lower = path.lower()
        automation = path.startswith(AUTOMATION) or path == '.github/dependabot.yml'
        service = path.startswith(('services/', 'frontend/'))
        script = path.startswith(('scripts/', 'tools/'))
        infra = path.startswith(('deploy/', 'infra/', 'contracts/', '.github/', '.mvn/'))
        root_build = path in ('pom.xml', 'mvnw', 'mvnw.cmd', 'docker-compose.yml',
                              'docker-compose.local.yml', 'Tiltfile', '.dockerignore', '.gitignore',
                              '.gitleaks.toml', '.gitleaksignore', '.npmrc', 'package.json', 'package-lock.json')
        if not (automation or service or script or infra or root_build):
            conservative = True
            checks = dict.fromkeys(CHECKS, True)
        if lower.endswith(('.java', '.kt', '.kts')) or path.endswith('pom.xml'):
            checks['java'] = True
        if lower.endswith(('.js', '.mjs', '.cjs', '.ts', '.tsx', '.jsx')) or path.endswith(('package.json', 'package-lock.json')):
            checks['javascript'] = True
        if automation:
            checks['windows'] = True
            if path.endswith('codeql-analysis.yml') or path.endswith('ci-pr.yml'):
                checks['java'] = checks['javascript'] = True
        if lower.endswith(('.ps1', '.psm1', '.cmd')) or path.startswith('.mvn/') or path == 'mvnw':
            checks['windows'] = True
        if path.startswith('.mvn/wrapper/') or path in ('mvnw', 'mvnw.cmd'):
            checks['wrapper'] = True
        if lower.endswith(('.tf', '.tfvars', '.hcl')):
            checks['terraform'] = True
        if ('/db/migration/' in path or path.endswith('pom.xml') or
            any(marker in lower for marker in ('app-rt-role', 'app_rt_role', 'runtimedbrole',
                                               'tenantdatasource', 'migrationonlymain'))):
            checks['roles'] = checks['privacy'] = True
        if any(marker in lower for marker in ('erasure', 'photo', 'restore', 'export', 'privacy', 'recovery')):
            checks['privacy'] = True
            checks['recovery'] = True
        if path.startswith('services/school-core-service/src/main/') or '/security/' in path:
            checks['privacy'] = True
        test_only = bool(re.search(r'(?:^|/)(?:src/test|tests?|__tests__|e2e|test-results)(?:/|$)|\.(?:test|spec)\.[^/]+$', path))
        if service or root_build or path in BUILD_SCRIPTS or path == 'contracts/catalog-form-rule-fixtures.json':
            test_files.append(path)
            if not test_only:
                deploy_files.append(path)
        elif path in DEPLOYMENT_CONTROLS or path.startswith(('deploy/cloudrun/', 'deploy/clouddeploy/')) or path == 'deploy/runtime-patch-epoch.txt':
            deploy_files.append(path)
        elif conservative:
            test_files.append(path)
            deploy_files.append(path)
    return {'changed_files': files, 'docs_only': not active and not force, 'checks': checks,
            'test_files': test_files, 'deploy_files': deploy_files, 'conservative': conservative or force}


def summarize(scope):
    """The small form of a classification that steps and jobs hand to each other.

    Linux refuses to start any program once a single environment string exceeds 128 KiB, which a
    change of about 1,000 files reached, so the file lists never leave the detect step. Equal
    digests mean equal full classifications, so every comparison of summaries stays exact."""
    canonical = json.dumps(scope, sort_keys=True, separators=(',', ':'), ensure_ascii=True)
    return {'summary_version': 1, 'docs_only': scope['docs_only'], 'checks': dict(scope['checks']),
            'conservative': scope['conservative'], 'automation_only': automation_only(scope['changed_files']),
            'counts': {key: len(scope[key]) for key in ('changed_files', 'test_files', 'deploy_files')},
            'digest': hashlib.sha256(canonical.encode('ascii')).hexdigest()}


def changed_files(base, head):
    def commit(ref):
        return subprocess.check_output(['git', 'rev-parse', '--verify', '--end-of-options', ref + '^{commit}'], text=True).strip()
    raw = subprocess.check_output(['git', 'diff', '--no-renames', '--name-only', '-z', commit(base), commit(head), '--'])
    return raw.decode('utf-8').rstrip('\0').split('\0') if raw else []


if __name__ == '__main__':
    parser = argparse.ArgumentParser()
    parser.add_argument('--base', default='HEAD~1')
    parser.add_argument('--head', default='HEAD')
    parser.add_argument('--force', action='store_true')
    parser.add_argument('--files-json')
    parser.add_argument('--summarize', action='store_true',
                        help='read a full classification on standard input and print its summary')
    args = parser.parse_args()
    if args.summarize:
        print(json.dumps(summarize(json.load(sys.stdin)), separators=(',', ':')))
    else:
        print(json.dumps(classify(json.loads(args.files_json) if args.files_json is not None else
                                  changed_files(args.base, args.head), force=args.force), separators=(',', ':')))
