"""Main application promotion stays dev-only; internal ci/* may change automation only."""
import json
import os
from pathlib import Path
from scope import automation_only, changed_files


def allowed(base, head, files, same_repo):
    return base != 'main' or same_repo and (head == 'dev' or head.startswith('ci/') and automation_only(files))


if __name__ == '__main__':
    if os.environ.get('GITHUB_EVENT_NAME') == 'pull_request':
        pr = json.loads(Path(os.environ['GITHUB_EVENT_PATH']).read_text(encoding='utf-8'))['pull_request']
        files = changed_files(pr['base']['sha'], 'HEAD')
        if not allowed(pr['base']['ref'], pr['head']['ref'], files,
                       pr['head']['repo']['full_name'] == pr['base']['repo']['full_name']):
            raise SystemExit('Main requires dev promotion or an internal ci/* branch containing only automation files.')
