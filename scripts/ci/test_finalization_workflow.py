"""Exercise the real workflow's normal-versus-recovery routing and approval ordering."""
from pathlib import Path
import re
import unittest

SOURCE=(Path(__file__).resolve().parents[2]/'.github/workflows/build-release.yml').read_text(encoding='utf-8')

def job(name):
    return re.search(r'^  '+re.escape(name)+r':\n.*?(?=^  [a-zA-Z0-9_-]+:\n|\Z)',SOURCE,re.M|re.S).group()

def selected(name,event,identifier,comparison=''):
    expression=re.search(r'^    if: \$\{\{ (.*?) \}\}$',job(name),re.M).group(1)
    expression=expression.replace('github.event_name',repr(event)).replace('inputs.finalize_run_id',repr(identifier)).replace('inputs.comparison_base_sha',repr(comparison)).replace('&&',' and ').replace('||',' or ')
    if not re.fullmatch(r"[a-zA-Z0-9_' !=()]+",expression):raise AssertionError('Unexpected condition grammar')
    return bool(eval(expression,{'__builtins__':{}},{}))

class FinalizationWorkflowTests(unittest.TestCase):
    def test_normal_and_recovery_paths_are_mutually_exclusive(self):
        for event,identifier,normal,recovery in [('push','',True,False),('workflow_dispatch','',True,False),
                                                 ('workflow_dispatch','123',False,True),('push','123',False,False)]:
            with self.subTest(event=event,identifier=identifier):
                self.assertEqual(normal,selected('resolve-target',event,identifier))
                self.assertEqual(recovery,selected('finalize-dev',event,identifier))

    def test_recovery_validates_before_auth_and_live_recheck_before_signing(self):
        source=job('finalize-dev')
        self.assertLess(source.index('recover_dev_signing.py'),source.index('google-github-actions/auth@'))
        self.assertLess(source.index('verify_signing_prerequisites.ps1'),source.index('-Stage Sign'))
        self.assertLess(source.index('smoke-gateway-health.ps1'),source.index('-Stage Sign'))
        self.assertLess(source.index('-Stage Sign'),source.index('-Stage Approve'))
        self.assertNotIn('invoke-clouddeploy',source)
        self.assertNotIn('invoke-direct-cloudrun',source)
        self.assertNotIn('docker/setup-buildx',source)
        self.assertNotIn('setup-trivy',source)
        self.assertIn('environment: dev',source)
        self.assertIn('INPUT_COMMIT_SHA: ${{ inputs.commit_sha }}',source)
        self.assertIn('INPUT_FORCE_FULL_DEPLOY: ${{ inputs.force_full_deploy }}',source)

    def test_normal_release_uses_the_same_signature_and_approval_guard(self):
        source=job('release')
        self.assertIn('finalize_dev_images.ps1 -Stage Sign',source)
        self.assertIn('finalize_dev_images.ps1 -Stage Approve',source)
        self.assertLess(source.index('Gateway health smoke after rollout'),source.index('-Stage Sign'))
        self.assertLess(source.index('-Stage Sign'),source.index('-Stage Approve'))

    def test_recovery_queues_without_cancelling_a_running_deployment(self):
        condition=re.search(r'^  cancel-in-progress: \$\{\{ (.*?) \}\}$',SOURCE,re.M).group(1)
        self.assertIn("inputs.finalize_run_id == ''",condition)
