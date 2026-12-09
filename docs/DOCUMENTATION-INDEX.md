# Documentation Index and Source Precedence

Source architecture and contract references reconciled: 2026-10-11.
Infrastructure and dated evidence retain their recorded capture dates.

This index covers the repository documentation under `docs/` plus the primary root-level
project documents. It prevents dated plans and test evidence from being mistaken for current live state.
Historical measurements are intentionally preserved; changing them would falsify the record.

## Source precedence

When two documents disagree, use this order:

1. Fresh live GCP/GitHub inventory and the deployed revision configuration.
2. Current source code, migrations, workflows, manifests, and scripts at the checked-out commit.
3. The `docs/current-state/` bundle, reconciled notices, and the visual architecture page.
4. Dated deployment, billing, scale, and certification evidence for the specific event it records.
5. Active runbooks and contracts.
6. Plans, roadmaps, spikes, audits, mockups, and product proposals.

No document may contain secret values, database passwords, token values, personal student data, or local
export filenames that reveal personal data. Local photographer/student exports belong outside Git; the
repository now ignores `outputs/`.

## Authoritative current documents

- [Codebase feature index](codebase/INDEX.md) links feature names to their source entry points, execution traces, tests, and verification gaps.

- `current-state/project-architecture.md` — current source topology, build boundaries, schema ownership,
  gateway modules, auth, events and maintenance boundaries; reconciled on 2026-10-11.
- `current-state/api-contracts.md` — current generated inventory and critical browser contract coverage.
- `security-remediation/acceptance-owner-actions.md` — current security and operational owner gates.
- `architecture/custoking-architecture.html` — visual overview and dated GCP/capacity evidence; use the
  source architecture above for implementation changes and each capture date for runtime claims.
- `REMAINING-WORK-2026-08-12.md` — broader August launch backlog; read with the current owner-action plan.
- `GCP-SPLIT-PROJECT-MIGRATION-PLAN-2026-08-18.md` — **executed migration plan.** Rebuilt from live
  discovery: full verified source inventory, the four decisions that must be made first (Artifact Registry
  topology above all), and the exact GitHub-variable and repository-file changes required. Records that no
  application code change is needed.
- `GCP-SPLIT-PROJECT-MIGRATION-RUNBOOK-2026-08-16.md` — **superseded** by the plan above; retained for its
  procedural scaffolding. Its factual claims about registry topology, DNS cutover, and code impact are wrong.
- `PROD-MIGRATION-PLAN-2026-08-18.md` — **the executed production plan.** Written after custoking-dev
  was migrated and verified, so it is a rehearsed procedure rather than a theory: what differs about prod,
  the variable-pinning order that must not be reversed, the measured copy set, the three integrity rules
  that prevent a false NO-GO, and the fifteen defects found — thirteen from the dev rehearsal plus two
  that only building production could surface, because prod is deployed by Cloud Deploy and dev is not.
- `GCP-CUTOVER-RUNBOOK-2026-08-18.md` — **the executable cutover.** Minute-by-minute plan targeting 5–10
  minutes of unavailability with users staying signed in. Uses Cloud Run invoker IAM (`allUsers`) as the
  atomic switch in the absence of DNS, explains why DMS/CDC is not worth it at 146 MB, and confirms the data
  surface is only Cloud SQL + GCS (no Firestore, Redis, Spanner or Bigtable anywhere).
- `DRIVE-OAUTH-REBUILD-PLAN.md` — historical analysis of the legacy OAuth client. Production now uses the
  service-account alternative and a 24 August runtime-identity probe proved Drive read/list/write access;
  the legacy source project was already `DELETE_REQUESTED` when inspected.
- `GCP-SOURCE-DELETION-CONTINUITY-2026-08-18.md` — **read this before deleting `custoking`.** What survives
  (all BCrypt passwords, scoped RBAC, Drive folders), what must be value-transferred (secrets, or 378 live
  sessions drop), what the dump does **not** carry (the `appuser`/`app_rt` database roles), and what is
  destroyed forever (Drive OAuth client, locked audit logs, backups, `.a.run.app` URLs with no DNS layer).
- `PROD-CUTOVER-EXECUTED-2026-08-19.md` — **what actually happened.** Production moved to `custoking-prod`
  with ~25 minutes of unavailability against a 5–10 minute target, and the record says why: the planned
  method for clearing the destination database was refused mid-window. Also records the two measurements
  the plan got wrong — Cloud Run IAM takes about 76 seconds to reach the serving path, so `allUsers` is not
  the atomic switch the plan assumes — and the four attempts the release path needed.
- `PROD-DATA-VERIFICATION-2026-08-19.md` — **the evidence that nothing was lost.** Source against
  destination on identical queries: one differing relation out of 107, and that one is expired-session
  cleanup rather than loss. Records two harness faults that produced convincing wrong answers, which is the
  more transferable lesson than the row counts.
- `GCP-MIGRATION-DATA-LEDGER-PROD-2026-08-18.md` — **measured** production data ledger: exact row counts,
  Flyway state (matches the repo exactly), drained durable-event state, and a full Cloud Storage ↔ Postgres
  reconciliation. Zero broken photo references. Records why `source_object_key` is designed to dangle, which
  a naive integrity check would misread as hundreds of missing objects and a false NO-GO.
- `GCP-MIGRATION-DATA-INTEGRITY-PLAN-2026-08-16.md` — mandatory source/destination database, object,
  durable-event, and Drive reconciliation criteria for the split-project migration.
- `GCP-MIGRATION-PREFLIGHT-EVIDENCE-2026-08-18.md` — live status of the runbook's section 4 gates. Records
  that both destination projects now exist but sit in a **different organization**, and that their billing
  account is inaccessible to the operating account. Supersedes the "destinations not visible" blocker in
  both documents above; update this file rather than ticking boxes in the runbook.
- `current-state/README.md` — map and evidence rules.
- `current-state/gcp-infrastructure.md` — live resource inventory; its 2026-08-12 reconciliation overrides
  older point-in-time rows in the same file.
- `current-state/deployment-cicd.md` — active branch-owned build/release path and live target drift.
- `current-state/event-models.md` — outbox, Pub/Sub, inbox, idempotency and current subscription state.
- `current-state/observability-operations.md` — health, Logging, Monitoring, tracing, uptime and alert state.
- `current-state/codebase-conventions.md` — repository/runtime conventions.
- `current-state/school-student-lifecycle.md` — implemented onboarding/import/date/localization behavior.
- `current-state/gaps-and-drift.md` — evidence narrative; defer to the remaining-work document for priority.
- `PRODUCTION-CANARY-READINESS-EVIDENCE-2026-08-24.md` — live async, recovery, Drive-continuity and governed
  capacity execution evidence, plus the precise owner/approval boundaries still blocking launch.
- `GITHUB-GOVERNANCE-READINESS-2026-08-24.md` — exact required checks, current repository/environment state,
  and the verified GitHub-admin authority boundary.
- `NOTIFICATION-CONSENT-ENFORCEMENT-2026-08-24.md` — fail-closed guardian consent implementation and tests;
  distinguishes repository completion from real-provider approval and deployment.
- `PRIVACY-TECHNICAL-CONTROLS-EVIDENCE-2026-08-24.md` and
  `DATA-LIFECYCLE-POLICY-DECISION-TEMPLATE.md` — technical export/erasure and repository-history controls,
  followed by the legal/ownership fields engineering must not invent.
- `SECURITY-REVIEW-2026-09-22.md` — whole-codebase security review: the gateway alias root cause, the
  five verified findings and their fixes (PR #255), the OIDC caller-identity configuration this introduced,
  and the follow-ups still open. The live model it changed is described in
  `INTERNAL-SERVICE-AUTHORIZATION.md`.
- `SECURITY-REVIEW-2026-09-22-COMPLETION.md` — what was deployed and measured on dev, the decisions taken
  and their reasons (notably why immutable registry tags were rejected), the two items blocked on
  permissions this account lacks with the exact commands and the expected Terraform plan, and the
  three-step production promotion sequence. Read before promoting to production.

## Active contracts, operational procedures, and reference designs

These describe behavior or an operator procedure. They do not by themselves prove that a live resource or
business approval exists.

- `ADR-001-service-consolidation-topology.md`
- `ARCHITECTURE-HLD.md`, `ARCHITECTURE-LLD.md`, `HLD-architecture-hardening.md`
- `architecture/time-and-timezones.md`
- `EVENT-ENVELOPE-CONTRACT.md`, `INTERNAL-SERVICE-AUTHORIZATION.md`
- `DB-SCALING-THRESHOLDS.md`, `tenant-isolation.md`, `rbac.md`, `workflow-transitions.md`
- `LOCAL-SETUP.md`, `LOGICAL-E2E-TESTS.md`, `runbook.md`
- `GCP-COST-GUARDRAILS-RUNBOOK.md`, `MSG91-PRODUCTION-SETUP.md`
- `MICROSERVICE-APP-RT-PROVISIONING-RUNBOOK.md`
- `MICROSERVICE-OBSERVABILITY-RUNBOOK.md`
- `MICROSERVICE-RLS-ROLLOUT-RUNBOOK.md`
- `MICROSERVICE-ROLLBACK-RUNBOOK.md`
- `MICROSERVICE-TENANT-KEY-ROLLOUT-RUNBOOK.md`
- `operations/bulk-import-dob-reconciliation.md`
- `operations/foundation-controls-runbook.md`
- `operations/student-photo-import-runbook.md`
- `runbooks/cicd-break-glass.md`, `runbooks/deployment-evidence.md`
- `runbooks/release-operator.md`, `runbooks/rollback.md`
- `runbooks/notebook-tracker-deploy.md` — order workflows (formerly the notebook order tracker): routes, what each
  release carries, rollout windows, post-deploy checks, the rollout bridges' clean-up, production and rollback
- `MONOLITH_ROUTE_OWNERSHIP_MAP.md`

## Dated evidence — immutable observations

These answer what happened at the stated time. Reconciled banners link to current state; numeric test results
and deployment history must remain unchanged.

- `EXECUTION-PLAN-EXECUTION-EVIDENCE-2026-08-25.md` — repository implementation and verification companion
  to the deep analysis plan; separates the green local batch from governed production applies, destructive
  retirement, billing-account enablement, and real-school certification that were not performed.
- `DEV-SCALE-VALIDATION-2026-08-10.md`
- `GCP-BUDGET-INCIDENT-2026-08-11.md`
- `PRODUCTION-DEPLOYMENT-2026-08-11.md`
- `PRODUCTION-DEPLOYMENT-2026-08-14.md`
- `PLANNED-CHANGES-EXECUTION-2026-08-11.md`
- `SCALE-READINESS-AND-COST-PLAN-2026-08-10.md`
- `workstreams/ONBOARDING-CERTIFICATION-RESULTS-2026-08-11.md`
- `workstreams/ONBOARDING-COST-COMPLIANCE-CHANGES-2026-08-11.md`
- `workstreams/RELIABILITY-SCALE-RECOVERY-CHANGES-2026-08-11.md`
- `workstreams/SECURITY-GOVERNANCE-CHANGES-2026-08-11.md`
- `FRONTEND-AB-DECISIONS-2026-07-02.md`
- `FRONTEND-E2E-AUDIT-2026-07-02.md`

## Historical plans, audits, spikes, and migration records

These remain useful context but are not current topology or live-state claims unless adopted by an
authoritative current document.

- `PROJECT-DEEP-ANALYSIS-AND-EXECUTION-PLAN-2026-08-25.md` — dated repository, API, database, dependency,
  live GCP, billing, observability, and production-readiness analysis with a gated eight-phase execution
  plan. Its measurements are a 2026-08-25 snapshot; newer live inventory takes precedence.
- `CHANGELOG-architecture-hardening.md`
- `frontend-design-audit.md`
- `GCP-COST-OPTIMIZATION-PLAN-2026-08.md` — its 2026-08-12 banner provides current deltas.
- `GREENFIELD-DEPLOYMENT-PLAN.md`, `PHASE1-DEPLOYMENT-PLAN.md`
- `MICROSERVICES-COMPLETION-PLAN.md`, `MICROSERVICES-MIGRATION-ROADMAP.md`
- `MONOLITH_REMOVAL_EXECUTION_PLAN.md`
- `PRODUCTION_READINESS_OVERHAUL_PLAN.md`
- `REPORTING-OUTBOX-SPIKE-FINDINGS.md`, `SB4-SPIKE-FINDINGS.md`
- `SUPERSEDED-GCP-IN-PLACE-PROJECT-MIGRATION-RUNBOOK-2026-08-16.md` and
  `SUPERSEDED-GCP-IN-PLACE-MIGRATION-DATA-INTEGRITY-PLAN-2026-08-16.md` — rejected in-place project-move
  analysis; retained for audit history and explicitly marked DO NOT EXECUTE.

## Product proposals and visual mockups

- `product/student-profile-photo-verification.md`
- `mockups/student-verification-mvp.html`
- `mockups/student-verification-future.html`

## Root-level document status

- `README.md`, `CONTRIBUTING.md`, and `DEVELOPMENT_GUIDE.md` are active entry points.
- `PRD.md` is the product baseline; implemented behavior still requires code/current-state evidence.
- `DEMO.md` and `DEMO_CHECKLIST.md` are demonstration procedures, not production certification.
- `ARCHITECTURE_REVIEW.md` and `ENTERPRISE_READINESS.md` are audits/reference analysis; use the current-state
  bundle and the remaining-work document for present decisions.

## Documentation maintenance rule

For every material deployment or infrastructure mutation:

1. capture immutable evidence in a dated document or generated artifact;
2. update the relevant current-state document and its reconciliation date;
3. update the remaining-work item state and acceptance evidence;
4. update the visual architecture only if the topology or a material live boundary changed; and
5. run link/markup checks without adding generated evidence or personal-data exports to Git.
