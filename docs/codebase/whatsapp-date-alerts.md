# WhatsApp target-date alerts: direct Meta implementation

[Feature index](INDEX.md) · [Print-order design](../superpowers/specs/2026-12-12-print-order-details-design.md) · [Operations](operations.md) · [Notification owner](platform.md)

## Confirmed scope and present status

**Unreleased source checkpoint, 12 December 2026:** the user selected direct Meta Cloud API and approved the [implementation design](../superpowers/specs/2026-12-12-meta-whatsapp-date-alerts-design.md), including default live-disabled mode, INR100/month estimated message budget and 100 live attempts/day. [Execution plan](../superpowers/plans/2026-12-12-meta-whatsapp-date-alerts.md). Identity's consented staff-contact storage/APIs and exact Operations-only recipient lookup are implemented in this branch; the atomic date producer is also implemented; browser screens, recipient policy/relay, delivery and receipts remain pending. No provider account/template was configured and no message was sent. The new source has not been deployed.

Start staff questions at [StaffWhatsappContactController](../../services/identity-service/src/main/java/com/custoking/ims/identityservice/api/StaffWhatsappContactController.java), [StaffWhatsappContacts](../../services/identity-service/src/main/java/com/custoking/ims/identityservice/application/StaffWhatsappContacts.java) and [V16](../../services/identity-service/src/main/resources/db/migration/V16__staff_whatsapp_contacts.sql). Own settings admit only Operators/Operator Superadmins; Operator Superadmin may maintain ordinary Operators, not another platform account. Phone changes/enabling need consent; optimistic version conflicts require rereading. Credentials and auth responses are untouched. Public manager listing contains ordinary Operators plus self, excluding other platform contacts. [Machine recipient controller](../../services/identity-service/src/main/java/com/custoking/ims/identityservice/api/internal/StaffWhatsappRecipientController.java) resolves current eligible assignment/active OSA candidates, including missing contacts, under the existing signed Operations eligibility caller allowlist. There is no public recipient-number directory. [Canonical client](../../contracts/openapi/staffWhatsappContactClient.v1.openapi.json) is generated but has no mounted UI yet.

Observed: first10 contact HTTP tests failed404, then passed after implementation; the new signed-caller admission test failed before route registration and passed afterwards. Focused existing/new tests passed62; subsequent full Identity suite exited0 with **264 tests, zero failures/errors, one optional benchmark skip**. Concurrency, stale writes, consent changes and platform-account protection are covered by [StaffWhatsappContactsIntegrationTest](../../services/identity-service/src/test/java/com/custoking/ims/identityservice/persistence/StaffWhatsappContactsIntegrationTest.java). Generator output is513 endpoints,17 client domains,171 operations at this checkpoint. These are source/local observations, not delivery or deployment evidence.

The 12 December 11:42 proposal asks for notification when an existing target date changes. The user confirmed **WhatsApp** to **the school contact, assigned Operator and Operator Superadmin**, then stated **no sender or approved template exists yet**. The earlier batch prepared the message/provider payload only. **Automatic date delivery is still not implemented or activated at this checkpoint. No message was sent or template submitted.** The user has now confirmed that an alert follows a change to the displayed completion date: revised date, otherwise target, otherwise required-by, including a first target that changes the school's required date. A hidden target edit does not notify.

School Core's new machine-only `GET /api/v1/internal/catalog-orders/{orderId}/whatsapp-context` is registered in unreleased source. Follow [CatalogTrackerMachineController.whatsappContext](../../services/school-core-service/src/main/java/com/custoking/ims/schoolcoreservice/api/internal/CatalogTrackerMachineController.java) to [CatalogOrderFormService.whatsappContextForTracker](../../services/school-core-service/src/main/java/com/custoking/ims/schoolcoreservice/persistence/CatalogOrderFormService.java). The explicit read transaction returns only orderId/schoolId/schoolName/contactPhone/requiredByDate/status for a placed managed v2 order. Cancellation remains visible to suppress pending work; draft/unmanaged/unknown orders return404. There is no user context or public contact directory: the existing exact signed Operations catalog caller allowlist gates it. The required-by date is assigned only on creation/draft edit in current source. Real-database HTTP and existing tracker/caller checks passed **65 tests**, zero failures/errors/skips; full School Core remains for final integration. The first combined run had one new fixture assertion fail because an existing test left the school phone null; setting the new test's own phone input corrected it without a product change.

Reviewed source baseline `3d85f36a39ae84bd61ef72279aebb53cf24466dc`. Live adoption requires additional implementation and provider evidence below; setting an environment variable alone will not make this work.

## Utility-template draft

Proposed provider name: **`workflow_target_date_changed_v1`**. Proposed language: **English (`en`)**, subject to the actual approved account language. Intended category: operational utility; actual provider approval remains external.

> Order {{1}} for {{2}}: the {{3}} completion date changed from {{4}} to {{5}}. Updated by {{6}}. Please review the order in IMS.

| Parameter | Trusted source | Synthetic example |
| --- | --- | --- |
| 1 | Compact saved order number; internal order ID only as fallback | `BB-SYNTHETIC-001` |
| 2 | Saved school name | `Synthetic School` |
| 3 | Workflow stage/target label from the current template | `Production Planning` |
| 4 | Previous committed completion date | `18 December 2026` |
| 5 | New committed completion date | `20 December 2026` |
| 6 | Authenticated actor display name | `Synthetic Operator` |

The [sample bulk payload](whatsapp-date-alerts-request.example.md) uses placeholders instead of real destinations/credentials. It is a review artifact, not a runnable send command or a payload currently consumed by the application.

## Earlier MSG91 preparation (superseded provider choice)

The following MSG91 material records the earlier preparation and is not the selected direct Meta configuration. Direct Meta's setup/API/receipt references and remaining implementation are in the approved design. Do not enter a MSG91 key expecting it to activate the new feature.

MSG91 documents a nested bulk-template request and asynchronous acceptance. A successful response's `request_id` establishes submission for processing, not device delivery. Configure authenticated reports and reconcile their correlation/state separately. [Template API](https://docs.msg91.com/en/whatsapp/template-bulk) · [Report configuration](https://msg91.com/help/webhook-new/how-to-receive-whatsapp-delivery-reports-via-webhook-new).

| Input | Status / next evidence |
| --- | --- |
| WhatsApp business account and integrated sender | Not supplied. Register/select the sender in the provider account. |
| Template name, approved status, language and six body-component mappings | Draft above; must be approved and verified against that sender before activation. |
| Authentication | Store the account auth key through the existing secret mechanism; never commit it or request it in chat. No key was read during this review. |
| School/staff destinations | School contact exists; staff WhatsApp data/API is missing, as traced below. |
| Receipt URL, account-selected callback schema, authentication and correlation | Not configured for this operational purpose. Implement/verify these before a receipt can establish delivery. |
| Designated synthetic acceptance destination | Not supplied. Existing permission covers synthetic fixtures/dry-run only; no real recipient was contacted. |

Existing names in [Platform application configuration](../../services/platform-service/src/main/resources/application.yml): `NOTIFICATION_DELIVERY_PROVIDER`, `MSG91_DRY_RUN`, `MSG91_AUTH_KEY`, `MSG91_WHATSAPP_TEMPLATE_ENDPOINT`, `MSG91_WHATSAPP_INTEGRATED_NUMBER`, `MSG91_WHATSAPP_LANGUAGE_CODE`. Keep the current logging/dry-run posture. The proposal does not introduce an application-recognized date-alert enable switch.

## Current execution paths and missing integration

- [OrderWorkflowService.saveStepData](../../services/operations-service/src/main/java/com/custoking/ims/operationsservice/application/OrderWorkflowService.java) receives `targetCompletion` / `revisedCompletion` through the existing scoped versioned save. `mutate` locks the tracker/transaction; identical normalized saves return without a write. Current `STEP_DATA_SAVED` records field names, not an old/new-date notification. The unreleased producer now compares with `CompletionDate.resolve` and appends through `OrderDateAlertRepository.record` in the same transaction. V26 preserves distinct events with `(instance,step,step_version)` uniqueness and an ordering sequence. A necessary required-by lookup runs outside the transaction; all step versions and stage-progress version are rechecked before saving. Focused capture/helper/catalog tests passed28 with zero skips. Consent/policy/relay are not implemented at this checkpoint.
- [model.estimatedCompletion](../../frontend/src/features/orders/workflow/model.ts) chooses revised completion, then planning target, then the order's required date. The user confirmed displayed-date changes, including the first planning target; hidden target edits do not alert.
- [TrackerStatusOutbox](../../services/operations-service/src/main/java/com/custoking/ims/operationsservice/persistence/TrackerStatusOutbox.java) coalesces by order and queues status changes. Reusing it unchanged would discard intermediate date changes. The current Operations reporting outbox is also not a notification route merely because an event is added to it.
- [SchoolVendorTab](../../frontend/src/features/orders/workflow/SchoolVendorTab.tsx) displays the saved workflow school-contact override, falling back to the summary's onboarding phone. A future resolver must use that same precedence. [CatalogOrderFormService.trackerSummary](../../services/school-core-service/src/main/java/com/custoking/ims/schoolcoreservice/persistence/CatalogOrderFormService.java) supplies the onboarding fallback.
- Staff contact storage/maintenance and the restricted internal lookup now exist in unreleased source, as traced above. They do not yet have a mounted browser screen or an operational delivery consumer. Resolve actual current eligible role holders through that dedicated lookup; multiple Operator Superadmins may exist.
- [Msg91NotificationDeliveryProvider](../../services/platform-service/src/main/java/com/custoking/ims/platformservice/infrastructure/Msg91NotificationDeliveryProvider.java), `validateMsg91Configuration`, deliberately refuses generic live sends. Its existing WhatsApp body is preparation, not the verified bulk-template wire format. [Msg91GenericSubmissionTransport](../../services/platform-service/src/main/java/com/custoking/ims/platformservice/infrastructure/Msg91GenericSubmissionTransport.java) implements SMS only. Do not remove these guards to simulate readiness.
- [NotificationPolicyGuard](../../services/platform-service/src/main/java/com/custoking/ims/platformservice/application/NotificationPolicyGuard.java) and current recipient policy are guardian-purpose specific. Operational staff/school contacts must get a dedicated narrow purpose and owner authorization; they are not substitute guardians or a school broadcast audience.

## Concrete follow-up implementation and verification

1. Atomically append a unique date-change record after a successful changed versioned save. Bind order, school, step, resulting step version, old/new dates and actor. Preserve every committed change; stale/failed/unchanged saves must enqueue none.
2. Connect the new Identity contacts/lookup to current school-contact precedence and assigned Operator/active Operator Superadmin policy. Normalize/deduplicate destinations, retain role audit and record missing/invalid numbers as blocked. Add browser contact maintenance and the school-contact consent binding.
3. Hand off through a dedicated authenticated operational Platform command with durable retries. Recheck current recipient eligibility before external submission. Do not rely on the reporting topic or guardian purpose.
4. Implement the documented WhatsApp transport plus authenticated, replay-safe receipt reconciliation. Distinguish queued, blocked, submitting, accepted, unknown, delivered and failed. Quarantine uncertain submissions rather than automatically duplicating a possibly accepted send. Never present local dry-run processing as device delivery.
5. Exercise transactional rollback, unchanged replay, first/revised target policy, stale version, recipient/assignment changes, per-destination dedupe, bounded retries, lost-response handling and repeated/out-of-order callbacks. Then run an explicitly scoped provider acceptance with a designated synthetic recipient and associate a real receipt with that attempt.

These are remaining implementation/activation requirements, not tests run or promised working behavior. Future sessions should verify the installed transport/source and current provider contract before implementing them.
