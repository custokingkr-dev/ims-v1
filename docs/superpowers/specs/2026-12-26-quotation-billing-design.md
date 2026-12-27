# Quotation & Billing for workflow item orders: design

Date: 26 December 2026. Status: **approved by the owner in chat** ("build it on dev with those choices"; invoice numbers "use CK/2026-27/0001"). Source of the requirement: the client's prototype `Custoking_Quotation_Billing_Update4.zip` (SHA-256 `66636c0a137a30b45ff783f386424b2e7c6a3314089dc66cd42198f8d226dd68`), module `highlightfix/billing*` and `README_QUOTATION_BILLING.txt`. The prototype is a single-computer Python app that stores JSON files; none of its code is reused. It is the behavioural specification.

## Intent

Custoking prices an order, sends the school a quotation, gets the school's acceptance, and only then converts the design and produces. Once accepted, the quotation becomes a GST tax invoice with a permanent number and a PDF. Today IMS has a single-price-per-line quote that never gates production, flat GST typed by hand, no acceptance record, and invoices typed separately in the Invoices screen at a fixed 12 %.

## Goals

1. A quotation per placed order for NOTEBOOKS, FLIERS, FLEX, BILLBOOKS, STANDEES and CERTIFICATES. Lines are prefilled from the order once (description, quantity, rate blank, or the old quote's unit price when one exists), freely editable, addable and removable.
2. GST treatment none, CGST + SGST or IGST at 0, 5, 12, 18 or 28 %; discount as a percentage or a flat amount (flat wins, capped at subtotal); untaxed shipping and handling added after GST. All arithmetic in paise, round half up, computed and stored by the server. The browser preview uses the same formula.
3. Status DRAFT → SENT → ACCEPTED → INVOICED. Saving a sent quotation returns it to draft. Accepted is locked; Reopen returns it to draft until it is invoiced. The school admin accepts a sent quotation in IMS; Operator Superadmin or Superadmin may mark it accepted on the school's behalf (from draft or sent) with an optional note. IMS records who accepted and how.
4. Quotation PDF at any status for staff, and for the school once sent.
5. "Generate invoice" from an accepted quotation: permanent number per Indian financial year, a frozen snapshot of seller, buyer, lines and totals, a PDF, and payment status Awaiting payment / Paid. One invoice per order.
6. Custoking's seller details (name, address, GSTIN, PAN, state and code, phone, e-mail, bank name, account, IFSC, default due days, terms) entered once by Operator Superadmin and snapshotted on each invoice. Nothing is invented; an empty field prints as "—".
7. A new workflow stage "Quotation & Billing" right after Designing Activity (after Order Details for wholesale notebooks, which have no design stage) for orders placed after release. It cannot be completed until the quotation is accepted, so CDR Conversion and production wait for acceptance.
8. The Invoices screen lists both the existing billing invoices and the new order invoices, and its totals cover both.

## Non-goals and anti-goals

- Medals, Trophies, Ties and every other category keep the existing quote and manual invoice exactly as today.
- No automatic sending (WhatsApp, e-mail, SMS). "Mark sent" records that staff sent it.
- No new service-to-service permission or Cloud Run IAM change. Anything that needs one is out of scope.
- No change to orders already placed beyond what their screens show: their workflow keeps its current steps; staff may still quote and invoice them from the order.
- No invented legal, tax or company data. No e-invoicing (IRN) or e-way bill.
- Anti-goal: an invoice that can change after issue, or a total the browser can set.

## Constraints found in the code (26 December 2026, `origin/dev` 7866b2db)

- Order workflows are pinned to immutable revisions. Built-in `bootstrap-v1` revisions are hash-checked at startup and cannot change; `workflow-templates/*.json` no longer drives live orders. New stages reach new orders only through a configured revision assigned to the category scope (`WorkflowRuntimeResolver.forPlacement`). Inserting a stage into open orders has no precedent and the migration planner refuses orders already past the insertion point.
- Billing-service accepts calls only from the gateway; no peer may invoke it (`configure-runtime-service-accounts.ps1` invoker matrix). Its invoice table is single-line, whole-rupee, editable and numbered `INV-<calendar year>-0<n>` used as a URL key.
- School-core already holds the order, its lines and old quote in paise, has OpenPDF 1.4.2 with embedded Noto fonts that cover ₹, an outbox, and a machine channel from operations-service (`CATALOG_TRACKER_CALLER_SERVICE_ACCOUNTS`).
- Gate evaluation that needs school-core data must call it outside any transaction and re-check under the order lock (the `DESIGN_FILES_PRESENT` pattern in `OrderWorkflowService`).
- A new catalog table needs RLS with FORCE and a policy, grants to `app_rt`, and the `afterMigrate` resync to `ims_school_core_rt`.

## Approaches considered

| Approach | Trade-off | Decision |
| --- | --- | --- |
| A. Quotation in school-core, invoice in billing-service, school-core calls billing to issue | Keeps "billing owns invoices", but needs a new peer channel: billing has no machine route for it, school-core cannot invoke billing, and both dev and prod need Cloud Run IAM and manifest changes. Two-phase issue across services. | Rejected: infrastructure and release risk; violates the no-IAM-change non-goal. |
| B. Quotation, invoice, seller details and PDFs in school-core with the order; Invoices screen reads both ledgers | One transaction locks the quotation and issues the invoice; reuses OpenPDF and fonts; no new peer permission. The Invoices and Revenue screens merge two lists and two statistics. | **Chosen.** |
| C. Invoice in the frontend from the accepted quotation into billing's existing create endpoint | No backend work in billing, but the browser would set totals and the single-line, editable, 12 % table cannot hold the snapshot. | Rejected: violates the anti-goal. |

For the stage: a new built-in version (`bootstrap-v2`) would need new physical definitions and changes everywhere built-in revisions are assumed to share the family definition. **Chosen:** a shipped configured revision per eligible scope, published once at operations-service startup through the existing configurator publish path when the scope has no assignment yet, plus a system palette stage so an Operator Superadmin can keep or re-add it in their own configured workflow. Scopes that already have an operator-published workflow are left alone and logged.

## Decisions (owner-approved in chat unless marked "our call")

- **Who accepts:** school admin (role ADMIN or SCHOOL_ADMIN with `order:approve`) for its own school's sent quotation; Operator Superadmin or Superadmin on the school's behalf. Accountant and Viewer can read a sent quotation and its PDF.
- **Production waits:** the stage gate `QUOTATION_ACCEPTED` passes when the quotation is ACCEPTED or INVOICED.
- **One way to issue order invoices:** for the six categories, the order's invoice comes only from its accepted quotation; the old quote endpoint refuses them (409) and the All orders "Send invoice" opens the quotation. Existing billing invoices keep their numbers and stay listed.
- **Roles:** no Accounts role. Quotation editing: Operator Superadmin and Superadmin with `catalog:quote` (parity with today's quote). Invoice issue, payment status and seller details: Operator Superadmin only (`invoice:create` / `invoice:read`), matching today's billing.
- **Rounding:** to the paisa, half up, CGST and SGST rounded separately, as in the prototype.
- **Categories:** the six named by the client; Medals, Trophies and Ties unchanged.
- **Wholesale notebooks (our call):** the stage sits after Order Details because they have no Designing Activity.
- **Existing open orders (our call):** keep their current workflow; an Operator Superadmin may move an order that is still at Order Details or Designing Activity with the existing reviewed migration.
- **Old quote prices (our call):** the one-time prefill uses an order line's saved unit price as the rate when the old quote set one.
- **Billing address prefill (our call):** "city, state" from the school record, editable; GSTIN blank unless typed.
- **Due date (our call):** issue date plus the seller profile's due days (default 15, from the prototype).
- **Mirroring (our call):** on acceptance the order's subtotal (grand total minus GST), GST, total and `pricing_status = QUOTED` are updated so existing lists, approvals and reporting show the agreed amount; Reopen sets `PENDING_PRICING` and zero totals.
- **Invoice number:** `CK/<financial year>/<4-digit sequence>`, e.g. `CK/2026-27/0001` (15 characters, within the 16-character limit of CGST Rule 46(b)); sequence per financial year (1 April to 31 March, Asia/Kolkata date), a fifth digit only past 9,999. Owner decision in chat on 26 December 2026, replacing the prototype's 19-character `CK/INV/2026-27/0001`.
- **Pre-existing bug fixed alongside (our call):** All orders seeds a manual invoice from the order total, which already includes GST, and adds 12 % again. The seed uses the order subtotal instead.

## Data model (school-core, catalog schema)

- `catalog.order_quotations`: `order_id` PK and FK to `catalog_orders (id, school_id)`, `school_id`, `status` CHECK (DRAFT, SENT, ACCEPTED, INVOICED), `version`, buyer name/code/address/GSTIN, `gst_mode` CHECK (NONE, CGST_SGST, IGST), `gst_rate` CHECK (0, 5, 12, 18, 28), `discount_basis_points` (0–10000), `discount_paise`, `shipping_paise`, `notes`, computed totals (`subtotal_paise`, `discount_value_paise`, `taxable_paise`, `cgst_paise`, `sgst_paise`, `igst_paise`, `gst_total_paise`, `grand_total_paise`), sent/accepted/reopened metadata (`accepted_via` SCHOOL or ON_BEHALF, note), created/updated by and at. RLS `tenant_isolation` like the order.
- `catalog.order_quotation_lines`: `order_id`, `line_no`, `description` (≤300), `quantity` (1–1,000,000), `rate_paise` (≥0), `amount_paise`; PK `(order_id, line_no)`; at most 200 lines, the same limit as an order.
- `catalog.order_invoices`: `id` uuid, `order_id` unique, `school_id`, `invoice_number` unique, `financial_year`, `sequence_no`, `issued_on`, `due_on`, `snapshot` jsonb (seller, buyer, lines, totals, notes, order number), grand total and GST total columns, `payment_status` (AWAITING_PAYMENT, PAID), `paid_at`, `paid_by`, created by/at. A trigger refuses DELETE and any UPDATE except payment status columns.
- `catalog.invoice_number_counters`: `financial_year` PK, `last_sequence`; `INSERT … ON CONFLICT DO UPDATE … RETURNING` under the issuing transaction.
- `catalog.invoice_seller_profile`: one row (`id = 1`), the fields in goal 6, `version`, updated by/at. Readable by any authenticated caller of school-core; written only with platform bypass.
- Outbox: `catalog-order.quotation-accepted.v1` and `catalog-order.invoice-issued.v1`, both inbox-only in Platform; the existing `catalog-order.upserted.v1` carries the mirrored total.

## API (school-core; gateway prefix `/api/v1/supply/`)

| Route | Who | Purpose |
| --- | --- | --- |
| GET `orders/{id}/quotation` | staff; school users of the order once sent | quotation, invoice summary, one-time prefill (staff, none saved), capabilities |
| PUT `orders/{id}/quotation` | staff | save draft with `version` (null for the first save) |
| POST `orders/{id}/quotation/send`, `/reopen` | staff | status changes with `version` |
| POST `orders/{id}/quotation/accept` | school admin (SENT) or staff on behalf | accept with `version`, optional note |
| GET `orders/{id}/quotation/download` | staff; school once sent | quotation PDF |
| POST `orders/{id}/quotation/invoice` | Operator Superadmin | issue the invoice from the accepted quotation |
| GET `orders/{id}/invoice/download` | Operator Superadmin; school users of the order | invoice PDF |
| GET `order-invoices`, `order-invoices/stats` | Operator Superadmin | list and statistics for the Invoices screen |
| PUT `order-invoices/{invoiceId}/payment-status` | Operator Superadmin | Awaiting payment / Paid |
| GET, PUT `invoice-seller-profile` | Operator Superadmin | seller details |
| GET `/api/v1/internal/catalog-orders/{orderId}/quotation-status` | operations-service (existing tracker caller list) | `{status, accepted}` for the gate |

Superadmin's path ceilings (gateway `platform-role-policy.js` and school-core `PlatformRolePolicy`) admit the quotation routes and not the invoice or seller routes. Every change returns 409 on a stale `version`. Contracts, route inventory and generated clients are regenerated.

## Workflow stage (operations-service)

- New block type `QUOTATION`, new gate type `QUOTATION_ACCEPTED`, a `quotationAccepted` gate fact fetched from school-core outside transactions and re-checked under the order lock, conservative "unmet" when school-core cannot answer.
- System stage `QUOTATION_BILLING`: title "Quotation & Billing", description from the prototype, phase INTAKE, default timer 24 hours, icon Receipt, tabs Work and Activity, the quotation card, and the gate. Not Superadmin-only: anyone who can work the order may complete it once the gate passes.
- `ShippedWorkflowRevisionSeeder` publishes, once per eligible scope without an assignment, the seed document with the stage inserted, as system actor 0, idempotent across instances.
- The compiler accepts `sys:QUOTATION_BILLING` only in eligible scopes, at most once, with its controls unchanged; the palette offers it there.
- Frontend: the stage's card embeds the same quotation panel as the order screen.

## Screens (frontend)

- Order detail for the six categories replaces the old per-line quote with the quotation panel: buyer details, line table, discount, shipping, GST, notes, totals, and actions by role and status; the invoice section with Generate invoice, number, dates, total, payment status and PDF.
- School view: read-only sent quotation with Accept (school admin) and PDF; invoice PDF once issued.
- Invoices screen: merged list (source shown), merged statistics, "Invoice details" form for seller details, Mark paid for order invoices. Revenue uses the merged statistics.
- Craft: house tokens and components, lucide icons, no emoji, plain labels.

## Verification

Unit tests for the money formula (including the prototype's examples), status rules, permissions and prefill; PostgreSQL integration tests for persistence, RLS, freezing trigger, counters, acceptance by role and school, invoice issue; PDF smoke tests; operations tests for the gate, compiler acceptance and the seeder; frontend tests for the panel, school view, Invoices merge; existing suites and CI audits. Dev acceptance by reading the dev database read-only after deploy (seeded revisions, migrations) and the hosted screens where sign-in allows.

## Delivery

Three pull requests into `dev`, merged one at a time after each dev deploy: (1) quotation, (2) invoice and Invoices screen, (3) workflow stage. Nothing goes to production without the owner's release request.
