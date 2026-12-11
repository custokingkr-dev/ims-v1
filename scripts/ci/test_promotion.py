import unittest
from promotion import allowed


class PromotionTests(unittest.TestCase):
    def test_normal_application_promotions_still_require_same_repo_dev(self):
        self.assertTrue(allowed('main', 'dev', ['frontend/src/App.tsx'], True))
        self.assertFalse(allowed('main', 'feature/app', ['frontend/src/App.tsx'], True))
        self.assertFalse(allowed('main', 'dev', ['frontend/src/App.tsx'], False))

    def test_main_automation_exception_is_bounded_to_internal_ci_branch_and_files(self):
        self.assertTrue(allowed('main', 'ci/lean-main', ['.github/workflows/ci-pr.yml', 'scripts/ci/scope.py'], True))
        for files, same_repo, head in [(['pom.xml'], True, 'ci/main'),
            (['scripts/ci/scope.py', 'frontend/Dockerfile'], True, 'ci/main'),
            (['.github/workflows/ci-pr.yml'], False, 'ci/main'),
            (['.github/workflows/ci-pr.yml'], True, 'feature/ci'), ([], True, 'ci/main')]:
            with self.subTest(files=files):
                self.assertFalse(allowed('main', head, files, same_repo))

    def test_other_base_branches_keep_their_current_flow(self):
        self.assertTrue(allowed('dev', 'feature/app', ['frontend/src/App.tsx'], False))


if __name__ == '__main__': unittest.main()
