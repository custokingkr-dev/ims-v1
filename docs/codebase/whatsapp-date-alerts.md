# WhatsApp order date alerts

[Index](INDEX.md) · [Approved design](../superpowers/specs/2026-12-12-meta-whatsapp-date-alerts-design.md) · [Execution ledger](../superpowers/plans/2026-12-12-meta-whatsapp-date-alerts.md) · [Provider setup](../runbooks/meta-whatsapp-date-alerts.md)

## Status and refresh

Implemented in `feat/meta-whatsapp-date-alerts`, based on reviewed dev `b5a1fbe344dfe51f08702afef1651a747a206d7d`. Backend checkpoint `6349fe4137cec69191dc3dc054c2a42bf91aef5c` is followed by gateway, browser and deployment changes described here. Release/hosted evidence is pending; registration does not establish deployment. Live admission/template approval remain false, database mode defaults DISABLED. No Meta account, approved template, sender or credentials were supplied; no provider message was sent. Direct Meta supersedes earlier MSG91 preparation; guardian/broadcast/MSG91 guards are unchanged. Refresh from the reviewed/released commit plus working tree, reading the affected row and its peers. The primary workspace's existing `.vscode/settings.json` edit is excluded.

| Feature / search terms | Primary entry point | Next targeted read |
| --- | --- | --- |
| Date trigger, first/revised target, hidden edit | [OrderWorkflowService.saveStepData](../../services/operations-service/src/main/java/com/custoking/ims/operationsservice/application/OrderWorkflowService.java) | `CompletionDate.resolve`, `OrderDateAlertRepository.record` |
| My WhatsApp, Operator consent | [OwnWhatsappContactAction](../../frontend/src/features/whatsapp/StaffWhatsappContacts.tsx) | `StaffWhatsappContactController.own/updateOwn` → `StaffWhatsappContacts` |
| Operator Superadmin staff contacts | `StaffWhatsappContacts` browser component | `StaffWhatsappContactController.list/update` → `StaffWhatsappContacts.managed/updateManaged` |
| School consent, replacing a phone | [SchoolVendorTab](../../frontend/src/features/orders/workflow/SchoolVendorTab.tsx) → [OrderWhatsappPanel](../../frontend/src/features/whatsapp/OrderWhatsappPanel.tsx) | `OrderWorkflowService.whatsappConsent/setWhatsappConsent`, `OrderWhatsappConsentRepository` |
| Recipients, assignments, cancellation | [OrderDateAlertPolicyController.policy](../../services/operations-service/src/main/java/com/custoking/ims/operationsservice/api/internal/OrderDateAlertPolicyController.java) | `OrderDateAlertPolicy.resolve` → School Core/Identity |
| Durable handoff, lost response | [OrderDateAlertRelay.drain](../../services/operations-service/src/main/java/com/custoking/ims/operationsservice/application/OrderDateAlertRelay.java) | `PlatformDateAlertClient.enqueue` → `OrderDateAlertCommandController.enqueue` |
| Mode, readiness, spending limits | [OperationalWhatsappSettingsPanel](../../frontend/src/features/whatsapp/OperationalWhatsappSettingsPanel.tsx) | `OperationalWhatsappSettingsController` → `OperationalWhatsappAdministration` |
| Delivery, reservation, retries, unknown | [OperationalWhatsappWorker.drainBatch](../../services/platform-service/src/main/java/com/custoking/ims/platformservice/application/whatsapp/OperationalWhatsappWorker.java) | `OperationalWhatsappRepository`, `OperationsDateAlertPolicyClient`, `MetaWhatsappClient` |
| Callback, signature, receipt | [MetaWhatsappReportController](../../services/platform-service/src/main/java/com/custoking/ims/platformservice/api/MetaWhatsappReportController.java) | `provider-report-policy.js`, `MetaWhatsappReports`, `OperationalWhatsappReceiptService` |
| Order history and eligible retry | `OrderWorkflowController` WhatsApp methods | `OrderDateAlertQueries`, `OrderWorkflowService.authorizeDateAlertRetry`, `PlatformDateAlertClient.statuses/retry` |

## Date save → durable handoff

The existing scoped/versioned step save validates input and current worker permission. `CompletionDate.resolve` matches browser `estimatedCompletion`: latest revised completion by stage order, otherwise latest planning target, otherwise catalog required-by. A first target of 18 December replacing displayed 15 December alerts; an edit hidden behind a revised date does not. Stale, invalid, unchanged or rolled-back saves produce no event.

When exactly one side needs required-by, `CatalogOrderFormClient.whatsappContext` reads outside SQL. `CatalogOrderFormService.whatsappContextForTracker` returns six fields for a placed managed v2 order; draft/unmanaged/unknown returns 404, cancellation remains visible. Operations then locks/rechecks every step version plus stage-progress version before writing date and immutable `OrderDateAlertEvent` atomically. Unavailable required fallback fails without changing the date. `(instance_id,step_order,step_version)` uniqueness preserves distinct saves; a database sequence orders handoff.

[Workflow V26](../../services/operations-service/src/main/resources/db/migration/workflow/V26__order_date_alerts.sql) stores events, consent and frozen identities. `OrderDateAlertRelay` uses the existing outbox trigger, ten-item bound, 60-second lease, per-order predecessor ordering, same UUID after lost response, bounded backoff/max 48 attempts and 24-hour expiry. Signed Operations identity invokes Platform outside SQL; Operations makes no provider call.

## Consent → fixed current recipient policy

Identity [V16](../../services/identity-service/src/main/resources/db/migration/V16__staff_whatsapp_contacts.sql) stores separate versioned WhatsApp consent. GET/PUT `/users/me/whatsapp-contact` admits primary Operators/Operator Superadmins. Manager GET/PUT `/users/whatsapp-contacts[/{userId}]` requires Operator Superadmin plus `user:read/update`, permits ordinary Operators/self, and excludes other platform accounts. International phones normalize to E.164. Enabling/replacing an enabled number needs consent; missing expected version returns 428, stale 409. Login credentials are unaffected.

School GET/PUT `/workflows/item-orders/{orderId}/whatsapp-consent` uses current order scope/contact-edit authority, saved effective number, phone binding and expected version. Replacing an override invalidates consent; a changed school fallback no longer matches. Explicit opt-out clears stale binding too. The UI says to save contacts first and resets attestation after conflict/reread.

`OrderDateAlertPolicy.resolve` checks event/order ownership, fetches catalog/Identity outside locks and rechecks workflow state. First successful resolution fixes SCHOOL, current-stage eligible assigned OPERATOR (last-stage fallback on completion), and active/in-window primary OPERATOR_SUPERADMIN identities. Later checks suppress departed/reassigned identities without adding replacement staff to old events. Missing/invalid/unassigned/non-consenting contacts retain reasons; missing/cancelled orders suppress work. Identity recipient lookup is bounded at 200 candidates, under an Operations-only machine capability, not a public number directory.

## Platform reservation → provider → signed receipt

[Notification V19](../../services/platform-service/src/main/resources/db/migration/notification/V19__operational_whatsapp_date_alerts.sql) creates immutable facts/attempt identities, bindings, shared usage, settings and audit. Tables force RLS; owner transactions explicitly apply privileged scope, with constrained runtime column grants. Internal commands enqueue idempotently, batch up to 20 status reads and retry only an event/order-bound request.

`OperationalWhatsappWorker` runs from the existing async drain: ten total work units/provider attempts, signed policy reads outside SQL, fresh eligibility/contact-version recheck before reservation and canonical-phone dedupe across roles. Disabled/dry-run work never calls Meta; pending work expires after 24 hours. Unique LIVE activation UUID prevents old disabled/dry-run/prior-LIVE history from being adopted after mode changes.

`OperationalWhatsappRepository.reserve` locks shared settings/counters before the event. Daily attempt/monthly estimated charge commit with SUBMITTING before HTTP. Defaults: **100 live attempts/day, ₹100/month estimated Meta fees**, India calendar boundaries, INR 0.0001 integer units. Default configurable rate ₹0.1150/message is an estimate, not an invoice guarantee. Known pre-acceptance rejection refunds the monthly reservation once, while daily attempts remain used. UNKNOWN/crash retains possible charge and never automatically resends. Only explicit documented rate rejection retries automatically, max five submissions/backoff.

`MetaWhatsappClient` fixes Graph v26.0 sender `/messages`, six template parameters and attempt UUID correlation; one bounded request/deadline, no redirect/transport retry. Ambiguous response, timeout, mismatched acceptance and unknown/internal error become UNKNOWN. Accepted differs from Delivered/Read. Matched receipts can resolve late acceptance and never downgrade READ. Known auth/template configuration failure disables only the current activation, increments settings version and audits SYSTEM actor 0/non-secret reason. Recipient-specific, old/unbound and READ-contradicting failures cannot pause a healthy/new episode. Mixed config-failure receipts prelock settings before events; persistence failure returns retryable 503.

## Browser and gateway boundaries

The workspace header lazily exposes **My WhatsApp** to Operators (including item-only) and Operator Superadmins. Only primary Operator Superadmin plus `notification:read` sees **WhatsApp date alerts**; saving needs `notification:send`. A narrow Identity summary GET requires primary OSA plus `notification:read` and shows the active, opted-in OSA account count before phone deduplication; inactive/expired/missing-consent identities are excluded. Staff management separately needs `user:read/update`. Superadmin/item-only panel restrictions remain. Superadmin retains the existing scoped order consent/history/retry authority through the gateway; this does not grant staff preference or delivery-settings access. Browser APIs expose no provider secret, arbitrary destination, body, template or URL.

`OrderWhatsappPanel` shows school consent, latest 20 date facts, recorded mode, masked recipients and actual state; unavailable status differs from no history. Explicit retry uses current contact-worker permission and `DATE_ALERT_RETRY_REQUESTED` intent audit, then current policy. It cannot resend possibly accepted/UNKNOWN destinations or promote dry-run/disabled history. Browser keys isolate late order/contact-revision responses; stale versions reread without a blind write retry.

Gateway `isCanonicalMetaReport` admits only raw exact GET/POST `/api/v1/notifications/provider-reports/meta/whatsapp`; aliases/normalized/encoded variants/siblings/other methods retain user auth. It strips forged private/caller headers, injects notification credential, preserves signature/raw bytes and bounds even chunked callbacks at 2 MiB. Within-bound buffering keeps owner 401 responses observable with native Node fetch. Internal commands stay unrouteable through public/diagnostic prefixes.

GET token query data moves to a gateway-owned private header before proxying. Application logs use path only; automatic HTTP/Undici URL spans exclude verification URLs. Platform independently checks token plus gateway credential. POST verifies raw HMAC-SHA256 before parsing/persistence and returns **200 after acceptance**, even with sending off. Empty provider config rejects proof without breaking startup. Managed ingress/request logs remain outside app control: configure exclusion/redaction before real callback registration (runbook).

Dedicated envs: `ORDER_DATE_ALERT_POLICY_CALLER_SERVICE_ACCOUNTS` (Platform → Operations), `ORDER_DATE_ALERT_DELIVERY_CALLER_SERVICE_ACCOUNTS` (Operations → Platform). Identity/School Core reuse existing Operations-only capabilities. All five machine filters agree. Runtime IAM adds only missing Operations → Platform invocation. Existing schedulers drain work; no new worker service, queue product, subscription or workflow step.

## Observed verification and gaps

Private logs live under ignored `artifacts/meta-whatsapp-date-alerts/`:

- Full final Identity: **265**, zero failures/errors, one optional `AuthoritativeAuthLocalBenchmarkTest` skip, after the aggregate audience-count refinement.
- Full School Core: **1,296**, zero failures/errors, one Windows symlink-privilege skip (`CatalogOrderAssetStorageTest.rejectsSymbolicParentsAndEncodedTraversal`). Full Operations: **666**, zero failures/errors/skips. Full Platform: **643**, zero failures/errors/skips; subsequent private-header refinement: **9** callback HTTP tests passed.
- Final gateway full: **145 passed**. Final frontend full: **1,003 passed** after the review fixes; production TypeScript/Vite build passed. The earlier full browser run passed **158**; both affected browser fixtures passed again after the audience-count refinement.
- New production-bundle Playwright: **2 passed**, desktop 1280/mobile 390 screenshots inspected, no horizontal page overflow. Stream-limit, malformed-history and mobile-checkbox failures were reproduced/corrected.
- Canonical generation: **528 endpoints, 19 domains, 178 operations**. Deployment/runtime/authorization audits passed; authorization mutation/runtime-secret tests: **26 passed**. Full browser suite: **158 passed**; rendered dev/prod target regression suite: **10 passed**; contract tests: **31 passed**; final Identity/Billing machine tests: **12/11 passed**. CI/release evidence remains pending.

Local PostgreSQL/fake HTTP/browser fixtures establish implementation, not live delivery. Actual account/sender, approved template, credentials, designated consented acceptance number and signed provider delivery receipt remain external activation evidence. Dev publication/rollout and hosted synthetic evidence are pending at this checkpoint.

Independent review at `1737444b` found a Superadmin gateway-ceiling omission, missing aggregate audience count and stale Operations wording. All three were fixed in one pass and the same reviewer confirmed them; no remaining finding. Identity summary real-DB15, frontend feature15, authorization mutation24 and contract31 checks passed after the fixes. The exact reviewed service-scoped Operations-to-Platform dev invoker edge was applied; no production IAM changed. Dev PR/CI/release evidence is still pending.
