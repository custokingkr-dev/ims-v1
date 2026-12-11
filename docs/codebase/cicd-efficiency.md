# CI/CD scope, proof reuse and runner cost

[Feature index](INDEX.md) · [Tooling](tooling.md) · [Design](../superpowers/specs/2026-12-11-lean-ci-design.md) · [Execution ledger](../superpowers/plans/2026-12-11-lean-ci.md)

Reviewed from dev `2020708e06bcc83163fe8f77b885ef0d573c506c` and main `88fbf4ad1537ddb983749eb0c4648f377322abdf` on 2026-12-11. The unrelated root `.vscode/settings.json` edit is excluded. User authorized a separately based automation-only main update and one consolidated dependency update on dev. Application promotion and production deployment are excluded.

## Observed baseline

Sum job elapsed times, not invoice minutes. GitHub's connected job view omitted timestamps, so the authenticated CLI collected bounded job metadata under ignored `.git/cicd-run-costs.json`.

| Observed run | Runner minutes | Work |
| --- | ---: | --- |
| [Docs PR CI 48760542136](https://github.com/custokingkr-dev/ims-v1/actions/runs/48760542136) | 8.82 | Architecture, all-schema role rehearsal, privacy drill, Windows and Terraform on a documentation change |
| [Docs PR CodeQL 48760542072](https://github.com/custokingkr-dev/ims-v1/actions/runs/48760542072) | 6.05 | Both languages despite unchanged source |
| [Docs merge CD 48761431897](https://github.com/custokingkr-dev/ims-v1/actions/runs/48761431897) | 1.73 | Static and secret gates despite no deployment |
| [Docs merge CodeQL 48761431494](https://github.com/custokingkr-dev/ims-v1/actions/runs/48761431494) | 4.86 | Both languages repeated |
| [Daily source rebuild 48763920404](https://github.com/custokingkr-dev/ims-v1/actions/runs/48763920404) | 19.50 | Eight source image builds and duplicated scans; five failures |

The docs PR plus merge consumed approximately **21.46 runner minutes**. App PRs also built images and ran tests again after merge. The redesigned hosted savings must be measured after adoption; local checks do not establish a hosted duration.

## From a change to required validation

1. [scope.changed_files / classify](../../scripts/ci/scope.py) resolves commit IDs and obtains both sides of moves with `git diff --no-renames`. Known documentation selects cheap checks only. Tests select owner validation without an image rollout. Runtime inputs select their owners. Unknown files and explicit full validation select conservatively. Runtime Markdown is not treated as a README.
2. [Reusable detection](../../.github/workflows/_detect-changes.yml) sends validation inputs and deploy/control inputs separately to the existing [service resolver](../../scripts/resolve-affected-ci-targets.ps1). The result exposes `has_service_changes`, `has_deploy_changes`, scope flags and reconciliation flags. Migration-job IAM, target/pipeline renderers, targets and Skaffold retain their previous control-plane decisions, including mixed runtime/control edits. CI-only changes do not roll seven apps.
3. [PR CI](../../.github/workflows/ci-pr.yml) runs contracts/architecture for relevant source/tooling, role invariants for migrations/DB dependencies, privacy/recovery checks for their consumers, Terraform for Terraform and Windows helpers for their dependencies. Wrapper validation uses its scope flag, including forced/conservative runs. A secret scan and required summary remain. Recovery Docker rehearsals do not run for frontend or docs changes.
4. CodeQL language checks are in PR CI. Unaffected languages keep a cheap explicit success context for existing governance consumers; they are not analyzed. Changed languages use the pinned security-extended queries. [Standalone CodeQL](../../.github/workflows/codeql-analysis.yml) retains weekly/manual full default-branch analysis. Default-branch alert baseline refresh is weekly; exact-tree PR analysis remains a release gate. Direct pushes/missing proof run scoped CodeQL in CD rather than silently losing coverage.
5. [promotion.allowed](../../scripts/ci/promotion.py) keeps application promotion to main restricted to same-repository dev. An internal `ci/*` branch may change only the explicit automation allowlist. Renames include deleted application paths, so moving source into a permitted directory cannot qualify.

## Exact-tree reuse and trusted release

[evidence.record](../../scripts/ci/evidence.py) enforces expected results before writing a small `ci-validation-evidence` artifact. It records the actual checked-out Git tree/parent, PR head, repository, run/attempt, scope, service names and check results. An expected test or analysis cannot become an unnoticed skip. The artifact has seven-day retention and contains no credentials.

On a release, `evidence.reuse / validate` verifies an exact merged PR association, same repository/head, trusted CI workflow/event, successful latest run, actual required job successes, parent/tree equality, independently recomputed scope and a bounded unambiguous artifact no older than seven days. Archive content/size and API reads are bounded; artifact code is never executed. GitHub authorization is not forwarded to signed blob URLs. Any missing, stale, malformed, unavailable or mismatched proof selects full validation; explicit full runs bypass reuse. Legacy main CI can omit the new proof and receives the same strict fallback.

[CD](../../.github/workflows/build-release.yml) builds images once after verified validation. It retains source/digest resolution, exact-digest admission, owner migration ordering, readiness/profile checks, smoke, keyless signing and dev approval. Its push paths exclude documentation and automation-only commits. A separately prepared main patch must also pass an application-tree equality check before merge.

[scan_release_images.scan_manifest](../../scripts/ci/scan_release_images.py) replaces repeated setup/scans with one pinned Trivy installation and one full JSON scan per uncached immutable digest. Table and SARIF come from that same report. Both vulnerabilities and secrets, including unfixed HIGH/CRITICAL findings, remain gates. Cache reuse binds service, exact immutable reference, scanner fingerprint and TTL; failed scans/gates invalidate old verdicts. All-cached releases skip tool setup. The aggregate `exact-digest-scan.json` contract remains. Secret matches, source excerpts, image environment and layer commands are redacted before retained evidence.

## Daily deployed-image checks

[Daily scan](../../.github/workflows/security-scan.yml) runs only from main with a dedicated read-only identity. [discover_images / scan_inventory](../../scripts/ci/scan_deployed_images.py) inventories the seven required services per project plus any dashboard, follows positive traffic and tagged routes, validates actual ready revision digests and deduplicates shared images. The observed read-only inventory contained **15 distinct serving images** across dev/prod. The job refreshes vulnerability databases and uses the same single-report vulnerability/secret gates. Partial failures retain evidence but cannot replace a complete SARIF analysis.

[Scanner design and observed adapter checks](image-scan-design-2026-12-11.md) describes the exact WIF/role proposal. [Terraform declaration](../../infra/terraform/cicd/image_scanner.tf) limits it to Run Viewer in the two fixed projects and Reader on the two image repositories; the workflow cannot substitute a deployer. Existing workflow identities remain separate. Actual federation, hosted scans and durations remain pending until activation is observed.

## Dependency PR disposition

Closed as incorporated/obsolete: **#371, #366, #365**, and **#373**, whose WebAuthn dependency was intentionally removed. Closed **#390** because it violates the documented OpenTelemetry JS SDK 2.x boundary and its checks failed. **#386** is folded into verified action-pin changes and closes after they merge. The eight applicable app/container updates are prepared together on `chore/consolidated-dependencies`; close their source PRs after the consolidated dev result is verified.

[Dependabot](../../.github/dependabot.yml) groups eligible nonmajor updates weekly, caps version PRs at one per ecosystem and disables routine rebasing. Existing Node/Java/OTel exclusions remain. Security update limits are independent of version limits; this does not disable alerts/security updates. Existing PRs can retain earlier rebase behavior for their first 30 days. [GitHub's options](https://docs.github.com/en/code-security/reference/supply-chain-security/dependabot-options-reference) explain those scheduling boundaries.

## Verification and refresh

The local combined suite passed **71 tests**, including execution of the actual PowerShell detection and cache/admission bodies, plus **30 existing routing/epoch tests**. Actionlint 1.7.12, governance audit and Terraform validation passed. Independent review found three routing issues; five new regressions failed before fixes and passed afterwards. The reviewer rechecked those five with no skips and reported no remaining Important findings. Native Trivy 0.70.0 adapter checks preserved HIGH vulnerabilities and secrets without retaining secret values. These establish local behavior, not a hosted release.

For changes, read `scope.py`, the affected job and its consumers first. Test with `python -m unittest discover -s scripts/ci -p 'test_*.py'` under PowerShell 7/Python UTF-8 where workflow shell fixtures need them; run actionlint for YAML edits. Check source/diff, actual job selection, proof reason, runtime references and measured elapsed times before updating this note. Hosted publication, scanner activation and dependency release evidence remain to be recorded.
