# Hosted Telegram and approved-design edge checks

[Index](INDEX.md) · [Execution trace](design-history-telegram-automations.md) · [Release record](deployment-evidence.md#hosted-telegram-edge-checks-in-dev) · [Setup runbook](../runbooks/telegram-operations.md)

Reviewed documentation/source baseline `0ce5df3bc34e2fbab84ca58ee480085af8984448`, application cut `73efb92a1ae4c30e77122d5b67e909661a9ba8fd`, on 15 December 2026. The user selected **isolated hosted fixtures** for provider faults and Stop/removal. Those checks passed in Cloud Run using the exact released Platform classes and an ephemeral PostgreSQL16 database. Approved-design reopening separately passed through the actual shared-dev gateway and owner services. Production remains held. No product source, runtime setting, scheduler or shared recipient was changed.

## Provider, queue and polling checks

Entry sequence: synthetic message/registration input → `TelegramWorker.drainBatch` or `TelegramPoller.sync/handle` → actual `TelegramBotClient` HTTP parsing → `TelegramRepository` reservation, attempt, binding and message transactions. `TelegramStore` uses the migrated runtime role with forced RLS. The fixture supplies loopback HTTP responses and a controlled clock; it does not mock the repository, worker, poller or Bot client. The authority endpoint is also a loopback fixture. No real bot token is supplied and no real Telegram API call occurs.

| Scenario | Observed result | Primary source |
| --- | --- | --- |
| HTTP503, connection closed after request, response timeout (3 cases) | Each becomes UNKNOWN after one attempt. Recovery and another drain do not resend; ordinary edit returns409. | `TelegramBotClient.send`; `TelegramWorker.drainBatch`; `TelegramRepository.finish` |
| Known429 and recovery | The queue waits for `retry_after`; no early second call. Recovery sends on attempt2. | `TelegramRepository.finish/reserve` |
| Repeated known429 | Five attempts are retained; further processing rejects with `RETRY_LIMIT`, with no sixth HTTP call. | `TelegramRepository.reserve` |
| Scheduled work899 and900 seconds late (2 cases) | Both submit once, within the approved window; neither submits early. | `TelegramRepository.create/reserve` |
| Scheduled work901 seconds late | PAUSED / `SCHEDULE_MISSED`, zero attempts; a later drain does not replay. | `TelegramRepository.reserve` |
| Explicit rescheduling after lateness pause | A versioned edit reschedules the paused manual message; it then submits once. | `TelegramRepository.edit` |
| Identity authority unavailable before reservation | No provider attempt; work remains retryable and submits once after authority recovery. | `TelegramWorker.drainBatch`; `TelegramIdentityClient.allowed`; `TelegramRepository.release` |
| Private `/stop`, group `left`, group `kicked` (3 cases) | The poller records the update and deactivates/increments the binding once. Duplicate updates do not increment it again. Old queued work is SUPPRESSED with zero attempts. | `TelegramPoller.handle`; `TelegramRepository.stop/recordUpdate/reserve` |
| Re-enrollment after each of those events (3 cases) | A fresh one-use invitation and `/start` reactivate the destination. Old suppressed work stays suppressed; only a newly queued message submits. Group enrollment verifies the fixture administrator list. | `TelegramRepository.issueLink/register`; `TelegramPoller.handle`; `TelegramBotClient.isGroupAdmin` |
| Known403 | The destination is deactivated and the message rejected; recovery does not replay it. | `TelegramBotClient.send`; `TelegramRepository.finish` |
| Known401 | The activation becomes DISABLED and the message rejected; recovery does not replay it. | `TelegramBotClient.send`; `TelegramRepository.finish` |

All **18 distinct cases** passed locally with `docker run --rm --network none --memory 2g --cpus 2 ims-telegram-edges:20261215`, then passed in Cloud Run job **`ims-tg-edges-20261215-bqvs`**, execution **`ims-tg-edges-20261215-bqvs-675cg`**, project `custoking-dev`, region `asia-south2`. The single task had zero retries and completed successfully in **15.96 seconds**. The final result was logged at **14:07:59 IST** (`2026-12-15T08:37:59.582104Z`).

The fixture image was `telegram-edge-fixtures@sha256:3de61cde22703852880591d65f23d6199d5ec887e93334cfe7b0bc73723068ee`. It copied the exact released Platform runtime image `custoking-platform-service@sha256:216bf1ee1017e06f6b7bf0e3fcf8f9ba2cfbf3fb8c804181fe78a23dc409ceeb`. The released JAR's independently extracted and hosted-reported SHA256 matched **`8c6c9da3c9041707c766af6782a17fb498e72b8aa172989a9e2f192cd676b86e`**. Normalized hosted result SHA256: **`33eab537e8c0e7b7fca8e3043476bdeb802a88a6749e0ed720fe5f778c099609`**. Local and hosted case results matched exactly.

The initial command wrapper failed after successful execution because broad log retrieval timed out. A separate, narrow read-only log query retrieved the one complete result, and reconciliation checked all18 cases, JAR hash and saved execution success. The wrapper's nonzero exit is not reported as a passing command. The temporary job and exact owned fixture image were deleted. No extra SQL instance, shared database access, bot credential, public endpoint or scheduler was introduced. Early local rehearsals exposed fixture clock precision and HTTP deadline/visibility issues; the final fixture truncates its controlled time to PostgreSQL microseconds and uses a bounded two-second HTTP fixture deadline. No application fix was required.

## Approved design: deny, reopen, replace and approve again

Entry: actual dev catalogue placement → signed workflow creation → Designing Activity → CDR Conversion → Head Approval → replacement refusal → exact-role reopen → replacement → fresh approval and completion. Source entry points are `CatalogOrderFormService.reviseDesign/reserveDesign`, `OrderWorkflowService.designFileAccess/approveDesign/reopenStep/reopenTo`, and `WorkflowDesignWrites`.

Hosted API runner `design-reopen.mjs`, run **`dre-20261215-bqvs`**, exited0 using synthetic order **CK-1112**, category **DRE_BQVS**, school1 and an isolated five-stage workflow revision **`f042ce09-d4c6-489f-a714-3332608a347e`**. Separate temporary accounts219 (Operator Superadmin) and220 (Operations) exercised the actual gateway, current Identity permissions, Catalogue and Operations peers.

1. Two initial Sub Item PNGs and one production design were saved. After Designing Activity and CDR Conversion, Operations approval returned403. Operator Superadmin approved the exact CDR evidence; the returned decision recorded actor/time/comment and disabled design management.
2. Replacing that approved design returned403 and left the asset list unchanged. Superadmin and Operations attempts to reopen Designing Activity each returned403.
3. Operator Superadmin reopening succeeded. Design state became `NOT_SENT`, Designing Activity became ACTIVE and every later stage became LOCKED; the old approval no longer applied.
4. Operations replacement then succeeded. An exact retry returned the same asset. History retained four assets, the predecessor/superseded link and all original download hashes, including the approved production original.
5. The new design passed CDR conversion and a fresh Operator Superadmin approval, then the synthetic order completed. Category DRE_BQVS was deactivated, both accounts disabled and sessions revoked. Existing Telegram settings and destination records matched before/after; no automation was enabled for this order.

These are real hosted API observations, not a new browser visual audit. Relevant source tests remain `WorkflowDesignWritesIntegrationTest.approvedArtworkRequiresExactOperatorSuperadminReopen`, `TelegramRepositoryIntegrationTest`, `TelegramDispatchTest` and `TelegramBotClientTest`.

## Retained evidence and verification boundary

Private fixture sources, source hashes, released JAR binding, job definition/readback/execution, narrow result logs, reconciled18-case proof, design journal and cleanup evidence are saved under ignored `artifacts/telegram-hosted-edges/`. Repeating the run requires a new owned run ID/job/category and a refreshed exact-image binding; do not delete a journal or blindly rerun an uncertain mutation. Read the listed source/tests before adapting the fixture. No private token or user password is recorded there.

Final serving observations at **14:16:20/24 IST** (`2026-12-15T08:46:20.034Z` dev; `08:46:24.570Z` prod) matched all **seven dev** and **eight production** image/revision/traffic tuples before/after; every service retained100% ready traffic. The earlier release's before-inventory files were inadvertently overwritten when its helper was reused; they were restored from the preceding release's retained after-observations with their original timestamps. This run's fresh before/after records are separate, and no observation was backdated.

The authorized hosted fixture scope is complete. These controlled cases do not establish a real Telegram outage, human-operated Stop/removal, a15-minute wall-clock Scheduler outage, or delivery/read receipts. The user chose fixtures instead of a disposable real group/person, so those are evidence boundaries rather than outstanding work under this scope. The separate approved live test remains the evidence for actual Telegram acceptance. Business-wide rule activation and production promotion remain separate decisions.
