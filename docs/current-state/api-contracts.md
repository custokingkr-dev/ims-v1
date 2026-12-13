# API Contracts and Client Migration

At application commit `80d57ef7`, `generate-openapi-typescript-client.js --check` verifies **20 clients/191 canonical operations**; `generate-api-route-inventory.js --check` verifies 543 endpoints, 91 compatibility mappings and 12 diagnostic aliases. [Telegram messaging and scoped date-alert history](../codebase/telegram-operations.md#portal-and-targeted-browser-contracts-task4) traces the 13 new operations, their mounted callers and role boundaries. The tables below retain the dated original inventory.

At `f687339f` on 2026-12-09 the generators verified **165 canonical operations across 16 browser clients**. The gateway inventory scanner found zero matching direct compatibility calls in browser source. Retained aliases can still have external callers. [Gateway reconciliation](../codebase/gateway.md) · [Browser method and caller index](../codebase/frontend-clients.md)

## Contract coverage

| Contract | Operations | Workflow |
| --- | ---: | --- |
| Identity | 6 | Login, refresh, logout and password reset |
| Fees | 6 | Stable-key collection, JSON/PDF receipt, collection/overdue reports, reminders |
| Students | 40 | Directory/detail/history, create/update/roster/photos, import preview/confirmation/progress/evidence, promotions, reviews and confirmed erasure |
| Drive photo-import | 15 | Scoped context/batches, creation/provisioning, reviewed scan/freeze/execute/cancel, row review, recovery/progress, private JPEG and CSV |
| Attendance | 3 | Read/save register and submit section |
| Billing | 1 | Complete invoice statistics and reporting period |
| Broadcasts | 8 | Draft/list, capabilities, policy preview, fingerprint approval, explicit live confirmation, dry-run/live outcomes |
| Quotation documents | 4 | Capabilities, private upload/download/removal |
| Catalog | 20 | Paginated orders, statistics, status/delivery, annual plans, tracker handoff, assets, workbook preview and catalogue administration |
| Order workflows | 37 | Template stages, worklist, assignments, approvals, calls, vendors, school and item group links, import and history |
| Vendor directory | 5 | Vendor categories, vendors and contact details |
| Operator administration | 5 | User provisioning, operator scope and role assignment |
| Tenant schools | 3 | Superadmin school directory, create and edit |
| Reporting | 7 | Workspace, command-center dashboard, fee defaulters, low-attendance sections/students, vendor dues and reorder signals |
| Firefighting creation | 2 | Stable-key request and quotation creation |
| Workflow decisions | 3 | Read versioned instance, approve/reject with the reviewed expectedVersion |

2026-11-12: the seven passkey operations under `/api/v1/auth/passkeys/**` (status, registration
options/verify, assertion options/verify, recovery request/approve) were removed from the identity
contract, its generated client and the gateway. The identity row and the total above reflect that.

Specifications live in `contracts/openapi/*.openapi.json`; generated TypeScript
clients live in `frontend/src/generated`. These are critical workflow contracts,
not complete schema coverage of every controller. Extensible map responses are
marked explicitly. Selected Java records are bound to schemas for field/type drift
checks; behavioral tests cover repository-backed maps and permission boundaries.

## Generation and verification

From the API gateway directory:

```powershell
npm run contracts:generate
npm run contracts:check
```

From the repository root:

```powershell
node scripts/generate-api-route-inventory.js
node scripts/generate-openapi-typescript-client.js
node scripts/generate-api-route-inventory.js --check
node scripts/generate-openapi-typescript-client.js --check
node --test scripts/tests/generate-api-route-inventory.test.js scripts/tests/generate-openapi-typescript-client.test.js services/api-gateway/api-contract.test.js
```

The dependency-free generator validates canonical service/controller ownership,
public gateway routing, local schema references, path parameters, response types,
Java record bindings and generated output freshness. It rejects compatibility and
internal operations, unsupported media and ambiguous success representations.
Per-operation controller ownership supports domains spanning multiple controllers.

Clients share the configured authenticated Axios transport. They return response
bodies, encode path segments, pass query filters through Axios parameters, build
multipart FormData without overriding its boundary, and request Blob downloads.
Internal service tokens are absent from browser contracts. Existing refresh,
credential and authentication behavior remains in the shared transport.

The always-run PR architecture job and release static gate verify inventory/client freshness.
The PR job runs contract generator/routing tests independently of the affected-service matrix.
Typed operations are resolved through the actual runtime table in `services/api-gateway/routing.js`,
so a current generated inventory cannot hide a runtime route-owner or precedence mismatch.
Spring consumes/produces/header metadata is excluded from path extraction, including pathless mappings.
Frontend tests exercise the real generated clients with mocked transport, including
lost-response replay identity, scoped filters, page envelopes, multipart/binary
operations and reviewed broadcast/annual-plan fingerprints.

## Compatibility and upgrade boundary

All 95 identified browser compatibility calls have canonical replacements with
reviewed request/response behavior. Pagination and Operations scope are preserved;
status authorization is strengthened to match the old superadmin-only route.
See `docs/product/canonical-api-migration-2026-09-26.md` for exact mappings.

Fee collection and firefighting request/quotation creation require a stable
idempotency key, including on compatibility routes. Retain the original key and
payload after an uncertain result; payload mismatch returns 409. Annual-plan
confirmation requires the reviewed fingerprint and returns a saved immutable
revision with notificationStatus=NOT_SENT. Older clients need these request
updates; aliases do not bypass integrity checks.

Broadcast capabilities are school-scoped. LIVE queueing requires an explicit
`{mode: "LIVE", previewFingerprint}` request after the current audience is reviewed;
dry runs send `{}`. Approval and dispatch modes remain attached to each saved
broadcast, so a configuration change cannot convert a dry run into live delivery.
Provider acceptance is not delivery: only confirmed `DELIVERED` rows count as
such. `SUBMITTING`, `UNKNOWN`, and conflicting reports require outcome refresh and
reconciliation using the same broadcast ID; the browser never resends them.

No alias deletion or sunset date is introduced. Route removal still needs external
consumer evidence and separate review. Broader payload coverage can expand one
reviewed workflow at a time without weakening authorization or inventing equivalent
response shapes.

The photo-import client opts into bounded request options: signal, timeout and onDownloadProgress. Generation rejects other options; runtime calls select only these fields so caller config cannot override paths, authentication headers, query scope or Blob handling. The panel and school-folder retry share the authenticated Axios transport. See [the photo-import findings and fix plan](photo-import-contracts-dev-2026-10-12.md).
