# Lean CI/CD and dependency consolidation

User goal: substantially fewer GitHub runner minutes, repeated runs and steps, plus resolution of the open dependency PRs. Preserve evidence-based releases. Explicit approvals: consolidate valid dependency updates into one tested dev PR; publish automation-only changes to main without application promotion or production deployment.

Baseline: dev `2020708e06bcc83163fe8f77b885ef0d573c506c`; main `88fbf4ad1537ddb983749eb0c4648f377322abdf`. Only unrelated root edit is `.vscode/settings.json`. Worktree `D:/Projects/ims-wt/lean-ci`, branch `perf/lean-ci`.

## Evidence and design decisions

- Documentation PR #415 used 8.82 runner minutes for CI and 6.05 for CodeQL; its merge used another 1.73 for CD and 4.86 for CodeQL: about 21.46 total. Sum of job elapsed time, not an invoice or a claim about billed minutes. GitHub's connector omits timing fields, so job timestamps were collected via the authenticated CLI. Raw inventory stays ignored in `.git/cicd-*.json`.
- CodeQL currently runs both languages on every PR and dev/main push. Integrate PR language checks into CI with the existing check names; retain scheduled/default-branch analysis. Documentation changes skip analyses and expensive jobs through tested job-level conditions. Keep the required summary present and reject unexpected skips/failures.
- Separate validation changes from deployable changes. README/docs/tests/CI helper edits must not rebuild or deploy application images. Known shared build inputs still affect all relevant services; unknown runtime files fail conservatively. Route migrations, privacy/recovery, Terraform and Windows helper checks to their dependencies. Cancellation removes superseded PR validation, without cancelling an active production deployment.
- Record the exact tested Git tree and expected successful job results in a small CI artifact. CD can reuse a successful CI run for the merged PR only after verifying repository/workflow/event, merged association, head SHA, tree equality, age, expected jobs and bounded artifact contents against GitHub metadata. Any absent, stale, malformed or mismatched proof runs full checks. No untrusted artifact is executed. Manual full validation remains available.
- Build application images once in trusted CD; keep exact digest scans, owner migration ordering, readiness, smoke, signing and approval. Remove repetitive Trivy setup and redundant second vulnerability scans by producing gate/SARIF evidence from the same scan result, retaining existing verdict cache and fail-closed admission.
- Daily security checks should inspect deployed image digests, including unchanged images, rather than rebuilding eight stale source images. Use a read-only scanner identity. Fresh builds remain part of releases and an explicit source-build check if needed. Activate the scheduled workflow on main with an automation-only diff and a no-production-deployment proof.
- Group eligible nonmajor Dependabot updates by ecosystem in a weekly batch with one open update per ecosystem and no constant rebases. Preserve SDK/runtime exclusions and urgent security updates. Close only proved superseded/incompatible PRs; consolidate valid updates into one verified dev PR before closing their source PRs. Actions pins can join the CI change.

## Open PR disposition

- Already in dev: #371 (Cloud BOM 26.90.0), #366 (Google Auth 1.54.0), #365 (GCP OTel auth 1.61.0-alpha).
- Removed dependency: #373 proposes WebAuthn, which was intentionally removed in `b082e088`; close it without reintroducing the library.
- Incompatible with explicit SDK 2.x policy: #390 proposes OTel API 1.10.0/auto-instrumentations 0.83.1. Close with the policy and observed failed checks as evidence; do not relax the SDK guard.
- Fold #386's pinned action updates into the automation change, verifying action versions and audit expectations.
- Consolidate #405 (nginx), #399 (axios), #398 (Vite), #372 (Playwright), #369 (Lucide), #389 (Cloud BOM), #388 (GCP OTel auth), #387 (Google Auth). Test these as a single dependency change before dev release. Main receives no dependency/application promotion.

## Verification and delivery

Use counterexamples for routing and evidence reuse (docs, mixed edits, migrations, unknown files, changed merge tree, wrong producer, missing/failed jobs, stale/oversized artifacts). Validate YAML/action references and relevant existing workflow admission tests. Compare hosted run job minutes after adoption, distinguishing observations from projections. Save source/PR dispositions and commands in a codebase note linked from INDEX. Review independently before release.

## Observed signing-service failure and recovery boundary

Release `48783500679` passed all seven scans, Cloud Deploy groups, serving readbacks and gateway smoke, then failed on Rekor HTTP 500 during signing. Earlier release `48757620473` showed the same failure class. The recovery design therefore preserves the already verified deployment and separates finalization from application work.

Normal dev signing and the optional manual `finalize_run_id` route share `scripts/ci/finalize_dev_images.ps1`: exact production-consumer identity/issuer verification, reuse of existing valid signatures, at most three signing attempts and verification before any approval tag. Recovery validates a completed same-repository dev build-release run whose only failed step is signing; it requires fresh scan proof and a checksummed bounded artifact, reads only fixed JSON documents and checks source ancestry/age. Cached-source recovery is explicitly rejected. The current source verifier is wrapped by a strict read-only adapter that requires the exact prior ready revisions and current traffic, rejecting rollbacks or new configuration revisions without repairing traffic. Neither artifact code nor arbitrary commands execute. Recovery stays in the existing build-release workflow to retain its OIDC trust identity, queues behind a deployment, and cannot select prod or override the commit/full-deploy inputs.

The normal release keeps all scan, migration, readiness, signing and approval controls. Recovery runs only evidence validation, current serving/health reads, signing and approval tagging; it does not repeat tests, builds, scans, migrations or deployment.
