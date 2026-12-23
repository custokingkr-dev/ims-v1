"""Validate an explicit cumulative dev release base using local Git reads only."""
import os
import re
import subprocess
import sys


def require(condition, message):
    if not condition:
        raise ValueError(message)


def comparison_base(env):
    require(env.get('RELEASE_EVENT_NAME') == 'workflow_dispatch', 'Comparison override requires a manual release.')
    require(env.get('INPUT_TARGET_ENV') == 'dev' and env.get('RELEASE_REF_NAME') == 'dev'
            and env.get('RELEASE_REF') == 'refs/heads/dev', 'Comparison override is restricted to the dev branch/environment.')
    require(env.get('INPUT_COMMIT_SHA', '') == '' and env.get('INPUT_FINALIZE_RUN_ID', '') == ''
            and env.get('INPUT_FORCE_FULL_DEPLOY', '') in ('', 'false'),
            'Comparison override cannot be combined with commit, full-deploy or signing-recovery overrides.')
    base = env.get('INPUT_COMPARISON_BASE_SHA', '')
    head = env.get('RELEASE_HEAD_SHA', '')
    require(bool(re.fullmatch(r'[0-9a-f]{40}', base)) and bool(re.fullmatch(r'[0-9a-f]{40}', head)),
            'Comparison base and selected head must be exact lowercase 40-character commit SHAs.')

    def git(*args):
        return subprocess.run(['git', *args], capture_output=True, text=True, timeout=20, shell=False)

    for sha in (base, head):
        result = git('rev-parse', '--verify', '--end-of-options', sha + '^{commit}')
        require(result.returncode == 0 and result.stdout.strip() == sha, 'Comparison base or selected head is not an existing commit.')
    require(git('merge-base', '--is-ancestor', head, 'refs/remotes/origin/dev').returncode == 0,
            'Selected head is not reachable from origin/dev.')
    require(base != head and git('merge-base', '--is-ancestor', base, head).returncode == 0,
            'Comparison base must be a proper ancestor of the selected dev head.')
    return base


if __name__ == '__main__':
    try:
        print(comparison_base(os.environ))
    except (ValueError, OSError, subprocess.SubprocessError) as error:
        print(str(error), file=sys.stderr)
        raise SystemExit(1)
