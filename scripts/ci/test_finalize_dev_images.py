"""Run signing/approval boundaries through the actual PowerShell helper, without cloud calls."""
import json
import os
from pathlib import Path
import shutil
import subprocess
import sys
import tempfile
import unittest

ROOT = Path(__file__).resolve().parents[2]
PS = shutil.which('pwsh') or 'D:/Projects/ims-wt/ci-validation-tools/powershell/pwsh.exe'
SCRIPT = ROOT / 'scripts/ci/finalize_dev_images.ps1'
DIGEST = 'sha256:' + 'a' * 64
IDENTITY = 'https://github.com/custokingkr-dev/ims-v1/.github/workflows/build-release.yml@refs/heads/dev'


@unittest.skipUnless(Path(PS).is_file(), 'PowerShell 7 required')
class FinalizationTests(unittest.TestCase):
    def run_helper(self, stage='Sign', *, failures=0, existing=False, bad_verification=False, conflict=False, invalid=False):
        self.assertTrue(SCRIPT.is_file(), 'signing recovery implementation missing')
        with tempfile.TemporaryDirectory() as folder:
            folder = Path(folder)
            manifest = {'commit': 'c' * 40, 'environment': 'dev',
                        'registry': 'asia-south2-docker.pkg.dev/custoking-dev/custoking',
                        'services': [{'service': 'identity-service', 'image': 'custoking-identity-service',
                                      'digest': DIGEST, 'sourceId': 'b' * 64, 'sourceTag': 'src-' + 'b' * 64,
                                      'immutableRef': 'asia-south2-docker.pkg.dev/custoking-dev/custoking/custoking-identity-service@' + DIGEST}]}
            if invalid:
                manifest['services'][0]['immutableRef'] += ';unsafe'
            (folder / 'images.json').write_text(json.dumps(manifest), encoding='utf-8')
            receipt = folder / 'calls.json'
            wrapper = folder / 'fixture.ps1'
            wrapper.write_text('''param($Script,$Manifest,$Receipt,$Stage,[int]$Failures,[int]$Existing,[int]$BadVerify,[int]$Conflict)
$global:calls=@(); $global:signs=0; $global:signed=$Existing
function cosign {
  $global:calls+=,@('cosign',@($args))
  if($args[0] -eq 'verify') {
    if($global:signed -and -not $BadVerify){$global:LASTEXITCODE=0}else{$global:LASTEXITCODE=1}
  } elseif($args[0] -eq 'sign') {
    $global:signs++
    if($global:signs -le $Failures){$global:LASTEXITCODE=1}else{$global:signed=$true;$global:LASTEXITCODE=0}
  } else {throw 'Unexpected signing command'}
}
function gcloud {
  $global:calls+=,@('gcloud',@($args))
  if($args[2] -eq 'images') {
    if($Conflict){'sha256:'+('d'*64);$global:LASTEXITCODE=0}else{$global:LASTEXITCODE=1}
  } elseif($args[2] -eq 'tags') {$global:LASTEXITCODE=0} else {throw 'Unexpected registry command'}
}
$status=0
try { & $Script -Stage $Stage -ImagesJson $Manifest -CommitSha ('c'*40) -RetryDelaySeconds 0 }
catch { $status=1; Write-Host $_.Exception.Message }
ConvertTo-Json -InputObject $global:calls -Depth 6 | Set-Content $Receipt
exit $status
''', encoding='utf-8')
            args = [PS, '-NoProfile', '-File', str(wrapper), '-Script', str(SCRIPT), '-Manifest', str(folder/'images.json'),
                    '-Receipt', str(receipt), '-Stage', stage, '-Failures', str(failures),
                    '-Existing', str(int(existing)), '-BadVerify', str(int(bad_verification)),
                    '-Conflict', str(int(conflict))]
            result = subprocess.run(args, capture_output=True, text=True, cwd=folder, timeout=30)
            calls = json.loads(receipt.read_text(encoding='utf-8-sig')) if receipt.exists() else []
            files = {p.name: p.read_text(encoding='utf-8-sig') for p in folder.glob('dev-*.json')}
            return result, calls, files

    def test_transient_signing_failure_retries_and_verifies_exact_identity(self):
        result, calls, _ = self.run_helper(failures=2)
        self.assertEqual(0, result.returncode, result.stdout + result.stderr)
        self.assertEqual(3, sum(c[0] == 'cosign' and c[1][0] == 'sign' for c in calls))
        for call in [c[1] for c in calls if c[0] == 'cosign' and c[1][0] == 'verify']:
            self.assertIn(IDENTITY, call)
            self.assertIn('https://token.actions.githubusercontent.com', call)
            self.assertNotIn('--insecure-ignore-tlog', call)

    def test_existing_valid_signature_avoids_resigning(self):
        result, calls, _ = self.run_helper(existing=True)
        self.assertEqual(0, result.returncode, result.stdout + result.stderr)
        self.assertFalse(any(c[0] == 'cosign' and c[1][0] == 'sign' for c in calls))

    def test_exhausted_retries_fail_without_approval(self):
        result, calls, _ = self.run_helper(failures=9)
        self.assertNotEqual(0, result.returncode)
        self.assertEqual(3, sum(c[0] == 'cosign' and c[1][0] == 'sign' for c in calls))
        self.assertFalse(any(c[0] == 'gcloud' for c in calls))

    def test_successful_sign_command_without_valid_signature_fails(self):
        result, _, _ = self.run_helper(bad_verification=True)
        self.assertNotEqual(0, result.returncode)

    def test_unsigned_image_cannot_be_approved(self):
        result, calls, _ = self.run_helper(stage='Approve')
        self.assertNotEqual(0, result.returncode)
        self.assertFalse(any(c[0] == 'gcloud' for c in calls))

    def test_approval_refuses_conflicting_digest(self):
        result, calls, _ = self.run_helper(stage='Approve', existing=True, conflict=True)
        self.assertNotEqual(0, result.returncode)
        self.assertFalse(any(c[0] == 'gcloud' and c[1][2] == 'tags' for c in calls))

    def test_valid_signature_allows_exact_approval_tag(self):
        result, calls, files = self.run_helper(stage='Approve', existing=True)
        self.assertEqual(0, result.returncode, result.stdout + result.stderr)
        tags = [c[1] for c in calls if c[0] == 'gcloud' and c[1][2] == 'tags']
        self.assertEqual(1, len(tags))
        self.assertIn('asia-south2-docker.pkg.dev/custoking-dev/custoking/custoking-identity-service:dev-approved-src-'+'b'*64, tags[0])
        self.assertIn('dev-approvals.json', files)

    def test_malformed_manifest_cannot_invoke_native_commands(self):
        result, calls, _ = self.run_helper(invalid=True)
        self.assertNotEqual(0, result.returncode)
        self.assertEqual([], calls)

    def test_native_signer_failure_retries_with_strict_native_error_preference(self):
        with tempfile.TemporaryDirectory() as folder:
            folder = Path(folder)
            manifest = {'commit': 'c'*40, 'environment': 'dev',
                        'registry': 'asia-south2-docker.pkg.dev/custoking-dev/custoking',
                        'services': [{'service': 'identity-service', 'image': 'custoking-identity-service',
                                      'digest': DIGEST, 'sourceId': 'b'*64, 'sourceTag': 'src-'+'b'*64,
                                      'immutableRef': 'asia-south2-docker.pkg.dev/custoking-dev/custoking/custoking-identity-service@'+DIGEST}]}
            (folder/'images.json').write_text(json.dumps(manifest))
            state = folder/'attempts.txt'
            fixture = folder/'native.py'
            fixture.write_text('''import os,sys
from pathlib import Path
p=Path(os.environ['FINALIZE_NATIVE_STATE'])
count=int(p.read_text()) if p.exists() else 0
if sys.argv[1]=='verify':sys.exit(0 if count>=2 else 1)
if sys.argv[1]!='sign':sys.exit(9)
count+=1;p.write_text(str(count))
if count==1:
 print('Synthetic Rekor HTTP 500',file=sys.stderr);sys.exit(1)
''')
            if os.name == 'nt':
                (folder/'cosign.cmd').write_text(f'@echo off\n"{sys.executable}" "{fixture}" %*\nexit /b %errorlevel%\n')
            else:
                native = folder/'cosign'
                native.write_text(f'#!{sys.executable}\nimport runpy\nrunpy.run_path({str(fixture)!r},run_name="__main__")\n')
                native.chmod(0o755)
            wrapper = folder/'native.ps1'
            wrapper.write_text('param($Script,$Manifest)\n$PSNativeCommandUseErrorActionPreference=$true\n'
                               "& $Script -Stage Sign -ImagesJson $Manifest -CommitSha ('c'*40) -RetryDelaySeconds 0\n")
            env = dict(os.environ, PATH=str(folder)+os.pathsep+os.environ['PATH'], FINALIZE_NATIVE_STATE=str(state))
            result = subprocess.run([PS,'-NoProfile','-File',str(wrapper),'-Script',str(SCRIPT),'-Manifest',str(folder/'images.json')],
                                    env=env,capture_output=True,text=True,timeout=30)
            self.assertEqual(0,result.returncode,result.stdout+result.stderr)
            self.assertEqual('2',state.read_text())
