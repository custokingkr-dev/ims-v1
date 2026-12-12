# Direct Meta WhatsApp date-change alerts

Status: user approved the design and proposed defaults on 12 December 2026; date-trigger answer pending. No live sends authorized.

## Intent and authorization

Implement automatic order-date alerts without a messaging-provider subscription. The user selected direct Meta Cloud API after comparing manual click-to-chat, direct Meta and MSG91. Reuse existing services, PostgreSQL and request-driven relays. No new VM, broker, automation subscription, chatbot or AI API is needed.

Recipients are the school contact, the currently assigned Operator and active Operator Superadmins. Existing authorization permits publication/deployment to dev only. Production application promotion and real provider sends are not authorized. No sender account, approved template, Meta credentials or designated acceptance recipient has been supplied. Implement and verify with local fixtures/dry run; leave live sending disabled.

Baseline: `b5a1fbe344dfe51f08702afef1651a747a206d7d`, which differs from deployed `74f49a7e5f42ed3b55fcaf8249fdbd9126fd5ec9` only in five Markdown files. The primary workspace has one excluded `.vscode/settings.json` edit. Worktree: `D:/Projects/ims-wt/meta-whatsapp-date-alerts`, branch `feat/meta-whatsapp-date-alerts`.

## Approaches

1. **Manual click-to-chat:** no messaging API fee, but staff must send separately; does not satisfy automatic alerts.
2. **Direct Meta Cloud API — selected:** our backend maintains sending/webhooks; avoids the third-party monthly platform subscription. Meta message fees, applicable taxes, number costs and incremental hosting still apply.
3. **MSG91:** existing preparation/configuration is useful context, but its public price currently includes INR500/month/number after two introductory months, plus messages/taxes. The current generic transport is SMS-only and live-disabled; it is not a ready WhatsApp adapter.

The selected architecture uses one business sender and a fixed approved Utility template. Account-wide Direct Send is not assumed: Meta currently describes it as phased/premium and generally requiring a 100,000/unlimited messaging limit. Standard approved templates fit a new low-volume account.

## One unresolved product rule

The user is being asked which date edits trigger an alert:

- **Recommended:** whenever the completion date displayed on the order changes, including a first planning date that replaces a different school-required date.
- Only after a planning/revised date was already present; exclude the first entry.
- Every saved target/revised-date edit even when the displayed completion date stays unchanged.

Do not implement the dependent producer rule until answered. The frontend currently chooses the last revised date, otherwise the last planning target, otherwise the catalog required-by date. The saved user answer must replace this section before implementation.

## Observable behavior

- A successful relevant date save persists its change fact atomically. An unchanged save, stale version, rejected edit or rolled-back transaction produces no alert.
- Each event is separate. Deduplication prevents repeating the same event/destination; it does not collapse distinct committed date changes.
- School/Staff screens show WhatsApp contact readiness, preference and missing information. Order details show per-recipient alert state without claiming provider acceptance means delivery.
- Missing contacts, absent consent, disabled mode, missing provider configuration and budget limits are visible reasons, not a reported successful send.
- Dry run prepares/audits recipient decisions but performs no provider request, reserves no paid budget and never becomes a live send automatically after activation.
- Prior disabled/dry-run events do not create an unexpected backlog when live mode is enabled. Live admission applies only to events created after the live activation boundary; stale work expires after 24 hours.

## Recipient ownership and settings

**School:** Operations owns the saved school-contact override; School Core owns its onboarding fallback. Add a narrow authenticated catalog context read for the order's school name/contact, required date and closed state. Do not widen the existing identity-directory endpoint, which intentionally returns only id/name. Follow the existing `SchoolCoreCatalogClient`/`PeerHttp` machine-caller pattern.

Add explicit school-contact WhatsApp consent to the existing workflow contact editor, using its current edit capabilities. Record the actor/time and bind consent to the effective phone; replacing that destination invalidates consent until reconfirmed. The checkbox attests that the school contact agreed to these order notifications. Old orders default to no consent.

**Staff:** Identity owns optional canonical WhatsApp number, enabled preference, consent actor/time and contact version. Add own-contact GET/PUT for authenticated OPERATIONS/OPERATOR_SUPERADMIN users. Operator Superadmin may maintain ordinary Operators' contacts with explicit consent attestation; staff contact editing cannot change role, password, email or sessions. Another Operator Superadmin updates their own contact. Existing Superadmin-only creation of Operator Superadmin and protected account administration remain unchanged.

Expose a dedicated bounded internal operational-recipient lookup, callable only by Operations' signed service identity. Resolve active assignments and contact eligibility afresh; do not expose the numbers through the public staff-name lookup or generic auth introspection.

The assigned Operator means the order's current active-stage assignee, with the existing last-stage fallback for a finished workflow. No assignment means a blocked/missing Operator recipient, not a guessed school Operator. Include all active, opted-in Operator Superadmins; show that count because it affects cost. Normalize/deduplicate a shared destination across recipient roles. Require an explicit valid international number for enabling new settings; invalid historical school phones remain visibly blocked.

Builder decision for review: fix the event's logical recipient identities at its first successful policy resolution. Thereafter, recheck and suppress obsolete identities/assignments/consent; do not add newly appointed Operators or Operator Superadmins to that old event. New date events use the new assignment. A missing contact can be corrected and explicitly retried within expiry only for the same still-eligible logical recipient and only before a possibly accepted submission. A changed destination after acceptance/uncertainty is never used to resend that event automatically.

## Execution and transaction boundaries

1. `OrderWorkflowService.saveStepData` preserves existing worker, current-step/version and schema checks. A pure date comparison follows the confirmed policy and writes a new immutable date-alert outbox row in the same workflow transaction. Capture order/instance/school/category/step, stable event id, resulting version, old/new dates, actor id and occurrence time.
2. If the chosen policy requires the catalog fallback, fetch its bounded owner context outside the locked mutation transaction after an authorization preflight; recheck normal authorization/version inside the transaction. Current source only assigns `required_by_date` during creation or `CatalogOrderFormService.updateDraft`, which locks and requires DRAFT; placed workflow orders cannot change it through that path. Verify this remains true when implementing. Never trust a browser-supplied previous date.
3. Extend the existing Operations outbox relay with a bounded drain (initial batch10). Send a fixed-purpose, authenticated idempotent event command to Platform after commit. A lost enqueue response retries the same event id; Platform returns its existing record on replay and rejects conflicting content.
4. Platform owns the delivery ledger, budget reservations, single-use provider attempts, Meta adapter and receipts. It retrieves current event/recipient policy from a narrow Operations endpoint before reserving work. Operations resolves its current assignment/contact plus current Identity staff and School Core fallback through its existing peers. No provider HTTP executes while a database transaction/lock is open.
5. Platform's existing async drain processes due work with a bounded batch and row claims. Recheck current role/assignment/consent/contact versions before submission; suppress changed/ineligible destinations. Each `(event, canonical destination)` is sent at most once unless an explicit safe pre-submission failure permits a retry.
6. Store the provider message id and attempt correlation. Return accepted/queued status; only authenticated matching delivered/read receipts establish delivery. Operations reads the narrow Platform status response for its own event/order and exposes the scoped status in the workflow UI.

Proposed internal routes (new, not existing): Operations event-policy read under `/api/v1/internal/order-workflows/...`; School Core order alert-context read under `/api/v1/internal/catalog-orders/...`; Identity operational-recipient lookup under `/api/v1/internal/operator-directory/...`; Platform idempotent operational alert enqueue/status under `/api/v1/internal/notifications/order-date-alerts`. Register exact paths in the applicable machine-caller filters, caller allowlists and boundary audits. The public gateway must continue refusing internal/diagnostic aliases.

## Delivery state and failures

Use a dedicated operational purpose and tables; do not impersonate guardians or add an event to the reporting inbox and assume delivery. Preserve current attendance, broadcast and MSG91 live guards.

States distinguish DISABLED, DRY_RUN, BLOCKED, QUEUED, SUBMITTING, ACCEPTED, DELIVERED, READ, DELIVERY_FAILED, UNKNOWN, SUPPRESSED and EXPIRED. Keep concise reason codes and masked destination/status/time for the UI; redact phones, tokens, body text and raw provider responses from logs. Normal scoped persistence may contain necessary recipient data; public replies must not expose unrelated contacts.

- Worker claims and paid reservations are durable before the external request. Crash recovery never repeats an uncertain SUBMITTING attempt automatically.
- A valid Meta response with a message id is acceptance, not delivery.
- Known explicit pre-acceptance rate-limit rejection may retry with bounded exponential backoff (max5). Invalid credentials/template/configuration block further attempts. Timeouts, lost responses, ambiguous 5xx and crashes after starting submission become UNKNOWN and retain their possible-charge reservation; do not blindly resend.
- Replayed/out-of-order callbacks are idempotent. READ implies DELIVERED; later SENT/FAILED must not overwrite proven delivered/read. Bind account, sender phone-number id, attempt correlation, destination and provider id; unknown callbacks cannot create deliveries.
- Signed callbacks arriving before the send response may bind the same reserved attempt; later response updates cannot downgrade them.
- Failure to enqueue/resolve a peer remains retryable within the 24-hour event expiry. Disabled/dry-run history is never retried as live.
- Recheck the catalog state before submission: missing or CANCELLED orders terminally suppress remaining work, even if a tracker survives. Completion/delivery by itself does not cancel an already committed date alert; the existing completed-stage edit rules and final-assignee fallback continue to apply. These are proposed builder rules for review, not previously supplied user requirements.

## Meta API and public webhook

Use Java's existing HTTP/JSON stack and a fixed `https://graph.facebook.com` origin; configurable pinned Graph version and numeric sender/account ids, never an arbitrary UI URL. Pin `v26.0`: the current official supported-version table lists its introduction on 29 July 2026 and no expiry. The site labels v27.0 latest but its linked changelog still renders a v26 table, so do not infer v27-specific behavior. Check the supported table and matching message/webhook contract again when implementing. Send the six prepared body parameters using a standard approved template, language and `biz_opaque_callback_data` attempt id. No marketing text, chatbot or attachments are needed.

Add exactly `/api/v1/notifications/provider-reports/meta/whatsapp` through the gateway:

- GET validates `hub.mode=subscribe` and a dedicated verify token, then returns the bounded challenge as plain text.
- POST preserves raw bytes and `X-Hub-Signature-256`, validates HMAC-SHA256 using the Meta app secret before parsing, bounds request size/time, and durably reconciles relevant status records. Acknowledge authenticated irrelevant/inbound non-status events without storing message text. Callback processing remains available while sending is disabled.
- Keep public exceptions exact; reject sibling/encoded/diagnostic variants. Platform still requires the gateway's normal injected service credential/Cloud Run identity in addition to Meta proof. No shared application token can substitute for the signature.
- Verify request-signature and webhook payload examples against matching official documentation. Never log verify-token query strings or bearer/app secrets; test access-log redaction for this new path.

## Low-cost controls and activation

Builder proposal: one sender, default live-disabled; default daily maximum100 live submission attempts and monthly estimated Meta budgetINR100, configurable by Operator Superadmin within bounded server limits. These are conservative defaults for review, not values supplied by the user. Estimate each potentially charged Utility submission using configurable INR0.1150 (not hard-coded as a permanent tariff). Atomically reserve against shared daily/monthly counters; concurrent workers cannot overspend the configured estimate. Unknown submissions retain reservations. Provider tax, category reclassification, number and hosting costs are not included in the estimate and the UI says so. No automatic SMS/paid fallback.

Mode/configuration changes are audited. The UI can configure recipients, limits and dry run; LIVE also requires a deployment-controlled admission flag, a configured approved Utility template/sender/account, credentials and positive limits. Default deployment manifests keep admission false and do not reference nonexistent secrets, so missing account setup cannot break application startup. Provide an operator setup/check command/runbook; do not create a paid account, register a number, submit a template, read unknown credentials or send to a real number as part of this task.

Secrets to provision later through existing Secret Manager/deployment controls: system-user access token, Meta app secret and webhook verify token. Non-secret configuration: API version, business account id, phone-number id, approved template name/language and current rate estimate. Business account/billing ownership and live acceptance remain external setup steps. Test endpoints/transports are injected in fixtures only, never accepted from production requests.

## Frontend scope

- An own-contact preferences dialog from the authenticated workspace header for Operators/Operator Superadmins, including item-only Operators without granting additional workspace panels.
- An Operator Superadmin WhatsApp settings/status panel: setup readiness, send mode, caps, estimated usage, bounded staff contact management and blocked/unknown delivery reasons. Secrets are not editable/readable in the browser.
- School contact opt-in in the existing `SchoolVendorTab` contact area and scoped date-alert status in order details. Preserve current order edit capabilities, protected notebook QC, quote access and unrelated workspace navigation.
- Reuse current components/styles. Mobile/desktop keyboard, labels and overflow checks; browser fixtures cannot be presented as real device delivery.

## Evidence and verification plan

Read affected implementations, consumers and tests before editing. Add meaningful fail-first tests for transactional capture, no-op/stale/rollback, confirmed date precedence, authorization/assignment/consent changes, phone normalization/dedupe, exact replay/conflict, bounded reservations under concurrency, budget gates, disabled/dry-run non-promotion, lost-response/unknown attempts, signature/handshake/body bounds, early/repeated/out-of-order receipts, and exact public/machine route admission.

Use real disposable PostgreSQL for migrations/transaction/idempotency/budget races and fixture HTTP for Meta; no paid/provider traffic. Run focused suites first, then each affected owner/frontend/gateway full suite once stable, generated-client/controller-inventory checks and deployment/boundary audits. Inspect representative browser screenshots. Independently review before publication. Reuse successful scoped PR CI during dev CD; no production promotion.

Update `docs/codebase/whatsapp-date-alerts.md`, the feature index, owner/async notes and setup runbook with final source symbols, reviewed commits and precise observed results. Preserve original MSG91 sample only as superseded historical preparation, clearly labeled. Mark live provider delivery unverified until a designated authorized recipient produces a real receipt.

## Reviewed current source

- Operations: `OrderWorkflowService.saveStepData/mutate`, `TrackerStatusOutbox`, `OutboxRelayTriggerController.relay`, `SchoolCoreCatalogClient`, `OperatorDirectoryClient`, `PeerHttp`.
- Identity: `OperatorDirectoryController`, `OperatorDirectoryRepository`, `MachineCallerFilter.callerProperty`, `UserDirectoryController`, `UserDirectoryReadRepository.updateProfile/requireOperationalAccountTarget`.
- School Core: `CatalogOrderFormService.trackerSummary`, `IdentityDirectoryController` (id/name only), existing machine catalog routes.
- Platform: `NotificationDeliveryCommandController` (guardian-purpose direct delivery), `AsyncWorkTriggerController.drain`, `Msg91BroadcastReportController`, `Msg91GenericSubmissionTransport` (SMS-only), `Msg91NotificationDeliveryProvider.validateMsg91Configuration` (live-disabled).
- Gateway: `authentication.requiresUserAuth`, `transport.proxy/outboundHeaders/serviceHeaders`, `routing.isInternalUpstreamPath`, current exact MSG91 callback exception.
- Browser: `model.estimatedCompletion`, `SchoolVendorTab`, `UnifiedWorkspacePage`, workspace navigation/config and current generated operator clients.
- Deployment: `scripts/configure-runtime-service-accounts.ps1` invoker matrix, `scripts/audit-service-authorization-boundaries.ps1`, Cloud Run owner manifests and existing async scheduler configurator. Add only the necessary authenticated peer edges; keep production unchanged.

## Builder check

A fresh read-only builder review asked when recipients become fixed and whether cancellation suppresses committed alerts. The explicit proposed rules above resolve those implementation questions without adding a subscription or extra service. The only outstanding product question is the date-trigger policy; the proposed caps and recipient/cancellation rules are called out for the user's design review. No implementation tests have run for this design-only checkpoint.

## Official provider references checked on 12 December 2026

- [Meta Cloud API setup](https://developers.facebook.com/documentation/business-messaging/whatsapp/get-started)
- [Message API](https://developers.facebook.com/documentation/business-messaging/whatsapp/reference/whatsapp-business-phone-number/message-api)
- [Utility templates](https://developers.facebook.com/documentation/business-messaging/whatsapp/templates/utility-templates/utility-templates)
- [Webhook endpoint/handshake/signature](https://developers.facebook.com/documentation/business-messaging/whatsapp/webhooks/create-webhook-endpoint)
- [Status payload/correlation](https://developers.facebook.com/documentation/business-messaging/whatsapp/webhooks/reference/messages/status)
- [Current pricing and billing](https://developers.facebook.com/documentation/business-messaging/whatsapp/pricing)
- [Direct Send eligibility](https://developers.facebook.com/documentation/business-messaging/whatsapp/direct-send)
- [MSG91 subscription comparison](https://msg91.com/in/pricing/whatsapp)
- [Supported Graph API versions](https://developers.facebook.com/docs/graph-api/changelog/v27.0)
