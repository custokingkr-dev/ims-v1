# Telegram Operations Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:executing-plans inline, task by task. One fresh whole-branch review at the end; no implementation agents.

**Goal:** Official Telegram bot messaging for Operators: permitted groups, scheduled people and automatic order date alerts.

**Architecture:** Platform notification owner, existing PostgreSQL/Scheduler, bounded Bot API HTTP and durable registration/send ledgers; current Identity authority and Operations date events.

**Tech Stack:** Existing Java/Spring/JDBC/Flyway/PostgreSQL and React/TypeScript/Vitest/Playwright. No Telegram SDK/new service.

**Spec:** [Design](../specs/2026-12-13-telegram-operations-design.md).

## Global constraints

- Base7a6de6fb; isolated feat/telegram-operations; dev only. Preserve primary settings/unrelated worktrees. Bot not created; no real send authorized; live WhatsApp remains disabled.
- OSA configures/grants; OPERATIONS uses permitted destinations and own messages; no new Superadmin/school sending authority.
- Fixed provider origin, token secrecy, typed expiring registration, durable polling offset/lease, no blind unknown retries, versioned/idempotent writes.
- DefaultDISABLED, explicit activation, DRY_RUN never sends; exact bot/activation/destination binding and current authority before submission.
- Date alerts reuse current producer/relay and displayed-date semantics with independent Telegram opt-in and fixed/deduplicated targets.

## Review focus

- Lost/concurrent sends, cancel during claim and expired leases cannot duplicate a provider POST.
- Bot rotation, revoked actor/access and replaced contact suppress old work.
- Wrong-type, malicious or duplicate registration cannot steal another user's destination.
- Poll offset advances only after durable handling; HTTP stays outside SQL; mode/activation survives mixed revisions.
- First/revised/no-op/stale/invalid date saves preserve original trigger and recipient rules across independent channels.

## Task1: Provider protocol and actor authority

Files: new Platform infrastructure/telegram/{TelegramBotClient,TelegramConfiguration,TelegramIdentityClient}.java; Identity api/internal/TelegramAuthorityController.java, persistence/TelegramAuthorityRepository.java and V17; shared MachineCallerFilter.callerProperty and invoker/config declarations. Tests: local HTTP transport, ordinary-DB authority/assignment validity and exact signed route admission.

- [x] Read current peers/permissions/config and run focused baseline checks.
- [x] Write/run RED for bounded acceptance/rejection/429/unknown/token secrecy, bot/member/poll shapes and current actor authority.
- [x] Implement minimal client/config/authority and exact permissions/allowlist, without new dependencies.
- [x] Run focused checks, save guide/progress and commit deliverable.

## Task2: Durable registration, destination access and dispatch

Files: new notification V20; application/telegram domain/service/worker/poller; persistence/TelegramRepository; api/TelegramController; runtime ACL repair/audit lists; AsyncWorkTriggerController. Tests: populated owner, queue concurrency/modes/leases/grants/links/rates/idempotency and HTTP authorization.

- [x] Write/run RED for request idempotency/versioning, claim/cancel/unknown results and bot/activation binding.
- [x] Implement migration/RLS/ACL and transaction-scoped owner operations; HTTP outside locks.
- [x] Write/run RED for one-use type/bot-bound registration, duplicate updates/offset restart, stop/removal and actor/grant revocation.
- [x] Implement polling, registration, reservations and failure handling; wire existing drain.
- [x] Run real owner/service/client checks, save guide and commit.

## Task3: Independent date-alert consumer

Files: existing OrderDateAlertPolicy, Platform OperationalWhatsapp recipient metadata and signed command controller; new TelegramDateAlerts capture/dispatch/history; existing relay tests. Preserve WhatsApp behavior.

- [x] Write/run RED for independent opt-in/modes, handoff retry, first/no-op/stale dates and fixed recipients.
- [x] Add explicit logical eligibility; idempotently capture Telegram and snapshot enrolled bindings once.
- [x] Test reassignment/revocation/replacement, physical-chat deduplication and prior-activation suppression.
- [x] Run affected producer/consumer checks, save trace/progress and commit.

## Task4: Portal, contracts and setup instructions

Files: new frontend/features/telegram; workspace navigation/panels/icons; generated browser contract; workflow Telegram history/entry; Platform/Gateway auth routing; deployment settings/runbook/secret helper. Tests: navigation/setup/forms/idempotency/IST scheduling/edit/cancel/history, production desktop/mobile journeys and contract/gateway checks.

- [x] Write/run RED for role-specific setup, permitted destinations, stable request identity, IST schedule and honest acceptance/unknown states.
- [x] Implement accessible portal using existing tokens and generated clients. No bot token in browser.
- [x] Prepare BotFather/managed-secret setup and explicit activation/verification instructions; assume no credentials.
- [x] Generate/check clients/inventory; run frontend/build/browser/contract checks, save guide and commit.

## Task5: Final review, release and handoff

- [x] Run affected full suites/required checks; one whole-branch review; resolve Important findings in one RED/GREEN fix pass and relevant suite. Platform718/Operations697/Identity273(one skip), frontend1,061/build, browser44+15; scoped audits/parity passed. Four Important findings fixed; no Critical findings.
- [x] Publish exact-head dev PR, verify scoped CI/evidence, merge and reuse automatic CD without duplicate validation/deploy. PR445/80d57ef7; CI49119797308 attempt2 (only Operations retried after dependency429), CD49120992567 passed with exact seven-image/migration/signing/health bindings.
- [x] Hosted synthetic/off-mode API/browser acceptance, production serving comparison and temporary account/session cleanup. Signed current authority, CK-1079 date relay/suppression, stale/no-op behavior and setup passed. Synthetic OSA190/191 disabled; sessions/probe job cleaned up; settings restored DISABLED. Seven dev serving tuples changed at100%; eight production tuples unchanged. Actual bot/delivery remains external.
- [x] Save guide/index/release evidence and documentation followup; preserve private command logs, archives, browser captures and execution ledger. Final primary sync/generated checks and copied hashes are recorded in private `artifacts/telegram-operations/workspace-completion.json`. Retain the owned worktree to preserve its ignored scratch/evidence; unrelated worktrees and primary settings remain untouched.
