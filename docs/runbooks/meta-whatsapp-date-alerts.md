# Direct Meta WhatsApp date-alert setup

[Trace](../codebase/whatsapp-date-alerts.md) · [Approved design and official references](../superpowers/specs/2026-12-12-meta-whatsapp-date-alerts-design.md)

Live admission/template approval are false and database mode defaults DISABLED. Startup needs no Meta secret. Current authorization covers dev synthetic/dry-run checks, not account registration, template submission or paid/live recipient contact. No provider credentials were supplied.

## Cost and prerequisites

Reuse existing services, PostgreSQL and Scheduler; no new subscription, worker service or queue. Outbound utility templates can incur Meta charges. Application defaults are ₹100/month **estimated Meta fees**, 100 live attempts/day; tax, number/account/hosting charges and rate/category/destination differences are excluded. Set the estimate from the sender account's current rate before activation; this is not a provider-invoice cap. Known pre-acceptance rejection releases the monthly reservation; uncertain acceptance keeps it. Counters use India calendar boundaries.

An authorized owner must select/register a Meta business app, WhatsApp business account and sender, complete applicable provider/billing requirements, and obtain a six-parameter **UTILITY** template approval. Use ordinary Cloud API templates; Direct Send eligibility is not assumed. Graph **v26.0** is pinned and was checked against official version/message/webhook docs on 12 December 2026. Review support/implementation before changing it.

Draft template: `workflow_target_date_changed_v1`, language `en`:

> Order {{1}} for {{2}}: the completion date at {{3}} changed from {{4}} to {{5}}. Updated by {{6}}. Please review the order plan.

Six trusted parameters: order number, school name, triggering stage title, old/new displayed dates, actor name. Samples: `NB-DEMO-2612150001`, `Demo School`, `Production planning`, `15 Dec 2026`, `18 Dec 2026`, `Demo Operator`. This draft is not an approved Meta asset. Confirm category/language/rate after approval.

## Runtime inputs

Platform `application.yml` maps `notification.meta`:

| Environment variable | Default / purpose |
| --- | --- |
| `META_WHATSAPP_LIVE_ADMISSION` | `false`, independent deployment gate |
| `META_WHATSAPP_GRAPH_VERSION` | `v26.0`, only verified version accepted |
| `META_WHATSAPP_BUSINESS_ACCOUNT_ID` / `META_WHATSAPP_PHONE_NUMBER_ID` | Empty, account/sender IDs |
| `META_WHATSAPP_TEMPLATE_NAME` / `META_WHATSAPP_TEMPLATE_LANGUAGE` | `workflow_target_date_changed_v1` / `en` |
| `META_WHATSAPP_TEMPLATE_CATEGORY` / `META_WHATSAPP_TEMPLATE_APPROVED` | `UTILITY` / `false` |
| `META_WHATSAPP_ESTIMATED_UNIT_FEE_INR` | `0.1150`, up to four fractional places |
| `META_WHATSAPP_ACCESS_TOKEN` | Empty; managed system-user token |
| `META_WHATSAPP_APP_SECRET` | Empty; 32 hex characters, raw HMAC key |
| `META_WHATSAPP_VERIFY_TOKEN` | Empty; independent visible ASCII 32–256 chars, distinct from access/app/service secrets |

Store actual secrets via existing managed-secret controls, grant Platform runtime only the required access, then update reviewed secret matrix/bindings. Do not commit values, enter them in chat/URLs or reference uncreated secrets in deployed manifests. Gateway uses existing notification credential and needs no Meta secret.

Operations needs `OPERATIONS_PLATFORM_BASE_URL`/`OPERATIONS_PLATFORM_CLOUD_RUN_AUTH=auto`; Platform uses existing `OPERATIONS_URL`. Dedicated date-policy callers permit Platform only; dedicated date-delivery callers permit Operations only. Add missing service-scoped Operations → Platform `run.invoker`; preserve existing Platform → Operations and Operations → Identity/School Core edges. Do not broaden guardian/catalog capabilities. Existing manifests keep live admission/template approval false; actual activation needs reviewed secret/non-secret binding changes.

## Callback, consent and activation

Before registering a real callback token, configure query-token log exclusion/redaction across **all managed ingress/request logging layers**. Application logger/traces avoid it; Cloud Run/load-balancer/provider logging is outside app control. Verify exclusions independently with a non-secret synthetic query. Do not infer platform logging behavior from app tests.

Register HTTPS gateway origin plus exact `/api/v1/notifications/provider-reports/meta/whatsapp`, not a private service/diagnostic alias. GET accepts Meta `hub.mode`, `hub.verify_token`, `hub.challenge`; gateway moves token out of upstream URL into its private header. POST verifies `X-Hub-Signature-256: sha256=…` over raw bytes. Subscribe the app/account to message/status webhooks using Meta's current instructions. Correlated receipts bind account, sender, destination, provider ID and attempt UUID. Valid processed batches get 200; DB failure gets retryable 503.

First use synthetic fixtures/DRY_RUN: changed displayed date → atomic event → signed handoff → fixed eligibility → observable dry-run status, zero provider calls. Staff opt in through **My WhatsApp**; OSA manages ordinary Operators/self. School & vendor binds consent to saved canonical school number. Replacement invalidates consent; reassignment suppresses an old logical recipient instead of adding a new assignee to an old event.

Actual live acceptance needs a separately authorized, designated consented test recipient. After actual setup verification, deploy reviewed secret bindings/admission/template approval. OSA reviews readiness and limits, then enables LIVE. A new activation never sends old disabled/dry-run/prior-activation events. Generate one newly authorized change and correlate its attempt to a **signed delivery receipt**; provider acceptance alone is not delivered evidence.

## Pause and retry

OSA DISABLED stops new submissions; deployment admission can also be removed. Matched receipts continue with sending off. Known auth/template rejection automatically pauses/audits the current episode; fix setup before explicit re-enable. Old/unbound/READ-contradicting failures cannot pause a new healthy episode.

UNKNOWN may already be accepted: investigate provider records/receipts, never blindly resend, clear reservations or manually edit attempts. Accepted/Delivered/Read destinations cannot retry. Only current-eligible known pre-submission blocked/suppressed recipients, within 24 hours and original LIVE activation, can be explicitly requeued through authorized order retry. Conflict requires reread; no automatic write retry. Retained masked reasons/state support investigation.
