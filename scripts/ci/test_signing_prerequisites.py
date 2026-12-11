"""Exercise the actual verifier under the recovery adapter, including pinned rollback traffic."""
import json
import os
from pathlib import Path
import shutil
import subprocess
import sys
import tempfile
import unittest

ROOT=Path(__file__).resolve().parents[2]
PS=shutil.which('pwsh') or 'D:/Projects/ims-wt/ci-validation-tools/powershell/pwsh.exe'
SCRIPT=ROOT/'scripts/ci/verify_signing_prerequisites.ps1'

@unittest.skipUnless(Path(PS).is_file(),'PowerShell 7 required')
class RecoveryServingTests(unittest.TestCase):
    def invoke(self, mode, *, lookup=False):
        with tempfile.TemporaryDirectory() as folder:
            folder=Path(folder)
            image='asia-south2-docker.pkg.dev/custoking-dev/custoking/custoking-identity-service@sha256:'+'a'*64
            revision='custoking-identity-service-dev-00002-abc'
            (folder/'images.json').write_text(json.dumps({'environment':'dev','services':[{'service':'identity-service','runtimeRef':image}]}))
            (folder/'source.json').write_text(json.dumps({'servingRevisions':{'identity-service':revision}}))
            fixture=folder/'fixture.ps1'
            fixture.write_text('''$arguments=@($args)
ConvertTo-Json -InputObject $arguments -Compress | Add-Content $env:RECOVERY_READ_RECEIPT
$global:LASTEXITCODE=0
$revision='custoking-identity-service-dev-00002-abc'
if($env:RECOVERY_READ_MODE -eq 'new-config'){$revision='custoking-identity-service-dev-00003-def'}
if($arguments[1] -eq 'services'){
 $traffic=if($env:RECOVERY_READ_MODE -eq 'rollback'){'custoking-identity-service-dev-00001-old'}else{$revision}
 $spec=if($env:RECOVERY_READ_MODE -eq 'rollback'){@{revisionName=$traffic;percent=100}}else{@{latestRevision=$true;percent=100}}
 @{metadata=@{name='custoking-identity-service-dev'};spec=@{traffic=@($spec)};status=@{conditions=@(@{type='Ready';status='True'});latestReadyRevisionName=$revision;latestCreatedRevisionName=$revision;traffic=@(@{revisionName=$traffic;percent=100})}} | ConvertTo-Json -Depth 8
}else{
 @{metadata=@{name=$revision};status=@{conditions=@(@{type='Ready';status='True'});imageDigest=$env:RECOVERY_READ_IMAGE}} | ConvertTo-Json -Depth 5
}
''')
            receipt=folder/'calls.jsonl';output=folder/'verified.json'
            env=dict(os.environ,RECOVERY_READ_MODE=mode,RECOVERY_READ_RECEIPT=str(receipt),RECOVERY_READ_IMAGE=image)
            arguments=[PS,'-NoProfile','-File',str(SCRIPT),'-ImagesJson',str(folder/'images.json'),
                       '-SourceEvidence',str(folder/'source.json'),'-OutputPath',str(output)]
            if lookup:
                bins=[]
                for name in ('first','second'):
                    binary=folder/name;binary.mkdir();bins.append(str(binary))
                    if os.name=='nt':
                        (binary/'gcloud.cmd').write_text(f'@echo off\n"{PS}" -NoProfile -File "{fixture}" %*\nexit /b %errorlevel%\n')
                    else:
                        executable=binary/'gcloud'
                        executable.write_text(f'#!{sys.executable}\nimport subprocess,sys\nsys.exit(subprocess.call({[PS,"-NoProfile","-File",str(fixture)]!r}+sys.argv[1:]))\n')
                        executable.chmod(0o755)
                env['PATH']=os.pathsep.join(bins+[env['PATH']])
            else:
                arguments+=['-GcloudExecutable',str(fixture)]
            result=subprocess.run(arguments,
                                  env=env,capture_output=True,text=True,timeout=30)
            calls=[json.loads(s) for s in receipt.read_text().splitlines()] if receipt.exists() else []
            return result,calls,output.exists()

    def test_previously_verified_revision_still_serving_passes_read_only(self):
        result,calls,evidence=self.invoke('ready')
        self.assertEqual(0,result.returncode,result.stdout+result.stderr)
        self.assertTrue(evidence)
        self.assertEqual(2,len(calls))
        self.assertTrue(all(c[:3] in (['run','services','describe'],['run','revisions','describe']) for c in calls))

    def test_pinned_rollback_cannot_be_repaired_by_signing_recovery(self):
        result,calls,evidence=self.invoke('rollback')
        self.assertNotEqual(0,result.returncode)
        self.assertFalse(evidence)
        self.assertFalse(any('update-traffic' in c for c in calls))

    def test_config_only_new_revision_is_rejected_even_with_same_image(self):
        result,calls,evidence=self.invoke('new-config')
        self.assertNotEqual(0,result.returncode)
        self.assertFalse(evidence)
        self.assertEqual(1,len(calls))

    def test_multiple_gcloud_installations_select_one_executable(self):
        result,calls,evidence=self.invoke('ready',lookup=True)
        self.assertEqual(0,result.returncode,result.stdout+result.stderr)
        self.assertTrue(evidence)
        self.assertEqual(2,len(calls))
