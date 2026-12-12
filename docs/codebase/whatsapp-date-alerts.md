# WhatsApp target-date alerts: template and setup proposal

[Feature index](INDEX.md) · [Print-order design](../superpowers/specs/2026-12-12-print-order-details-design.md) · [Operations](operations.md) · [Notification owner](platform.md)

## Confirmed scope and present status

The 12 December 11:42 proposal asks for notification when an existing target date changes. The user confirmed **WhatsApp** to **the school contact, assigned Operator and Operator Superadmin**, then stated **no sender or approved template exists yet**. This batch prepares the message, provider payload and setup requirements while implementing the separate product changes. **Automatic date alerts are not implemented or activated by these preparation files. No message was sent or template submitted.**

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

The [sample bulk payload](whatsapp-date-alerts-request.example.json) uses placeholders instead of real destinations/credentials. It is a review artifact, not a runnable send command or a payload currently consumed by the application.

## Provider configuration to prepare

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

- [OrderWorkflowService.saveStepData](../../services/operations-service/src/main/java/com/custoking/ims/operationsservice/application/OrderWorkflowService.java) receives `targetCompletion` / `revisedCompletion` through the existing scoped versioned save. `mutate` locks the tracker/transaction; identical normalized saves return without a write. Current `STEP_DATA_SAVED` records field names, not an old/new-date notification. The date-change producer does **not** exist yet.
- [model.estimatedCompletion](../../frontend/src/features/orders/workflow/model.ts) chooses revised completion, then planning target, then the order's required date. Before implementing notification semantics, decide whether a hidden planning-date edit after a revision should notify, and how an initial planning target differs from revising the school's required date. Source alone does not settle those product outcomes.
- [TrackerStatusOutbox](../../services/operations-service/src/main/java/com/custoking/ims/operationsservice/persistence/TrackerStatusOutbox.java) coalesces by order and queues status changes. Reusing it unchanged would discard intermediate date changes. The current Operations reporting outbox is also not a notification route merely because an event is added to it.
- [SchoolVendorTab](../../frontend/src/features/orders/workflow/SchoolVendorTab.tsx) displays the saved workflow school-contact override, falling back to the summary's onboarding phone. A future resolver must use that same precedence. [CatalogOrderFormService.trackerSummary](../../services/school-core-service/src/main/java/com/custoking/ims/schoolcoreservice/persistence/CatalogOrderFormService.java) supplies the onboarding fallback.
- [Identity schema](../../services/identity-service/src/main/resources/db/migration/V1__identity_schema.sql), [OperatorDirectoryRepository](../../services/identity-service/src/main/java/com/custoking/ims/identityservice/persistence/OperatorDirectoryRepository.java) and existing account provisioning expose name/email, not a staff WhatsApp destination. Add optional Identity-owned contact storage plus restricted existing-account maintenance before attempting Operator/Operator Superadmin delivery. Resolve actual current eligible role holders; multiple Operator Superadmins may exist.
- [Msg91NotificationDeliveryProvider](../../services/platform-service/src/main/java/com/custoking/ims/platformservice/infrastructure/Msg91NotificationDeliveryProvider.java), `validateMsg91Configuration`, deliberately refuses generic live sends. Its existing WhatsApp body is preparation, not the verified bulk-template wire format. [Msg91GenericSubmissionTransport](../../services/platform-service/src/main/java/com/custoking/ims/platformservice/infrastructure/Msg91GenericSubmissionTransport.java) implements SMS only. Do not remove these guards to simulate readiness.
- [NotificationPolicyGuard](../../services/platform-service/src/main/java/com/custoking/ims/platformservice/application/NotificationPolicyGuard.java) and current recipient policy are guardian-purpose specific. Operational staff/school contacts must get a dedicated narrow purpose and owner authorization; they are not substitute guardians or a school broadcast audience.

## Concrete follow-up implementation and verification

1. Atomically append a unique date-change record after a successful changed versioned save. Bind order, school, step, resulting step version, old/new dates and actor. Preserve every committed change; stale/failed/unchanged saves must enqueue none.
2. Resolve current school-contact precedence, assigned eligible Operator and active Operator Superadmin recipients. Normalize/deduplicate destinations, retain role audit and record missing/invalid numbers as blocked. Introduce the missing staff contact maintenance under the existing account/role boundaries.
3. Hand off through a dedicated authenticated operational Platform command with durable retries. Recheck current recipient eligibility before external submission. Do not rely on the reporting topic or guardian purpose.
4. Implement the documented WhatsApp transport plus authenticated, replay-safe receipt reconciliation. Distinguish queued, blocked, submitting, accepted, unknown, delivered and failed. Quarantine uncertain submissions rather than automatically duplicating a possibly accepted send. Never present local dry-run processing as device delivery.
5. Exercise transactional rollback, unchanged replay, first/revised target policy, stale version, recipient/assignment changes, per-destination dedupe, bounded retries, lost-response handling and repeated/out-of-order callbacks. Then run an explicitly scoped provider acceptance with a designated synthetic recipient and associate a real receipt with that attempt.

These are remaining implementation/activation requirements, not tests run or promised working behavior. Future sessions should verify the installed transport/source and current provider contract before implementing them.
