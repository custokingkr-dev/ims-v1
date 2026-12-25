# Quotation & Billing, PR 2: invoices from accepted quotations — Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Operator Superadmin turns an accepted quotation into a frozen, numbered GST tax invoice with a PDF; the Invoices screen lists these alongside existing billing invoices; Custoking's seller details are edited once.

**Architecture:** school-core gains `catalog.order_invoices` (frozen by trigger except payment status), a per-financial-year counter, an invoice service beside `CatalogOrderQuotationService`, routes under `/api/v1/supply/`, an invoice PDF next to `QuotationPdf`, and seller-profile endpoints for the V49 table. The frontend adds the invoice section to `QuotationPanel`, merges two ledgers on the Invoices and Revenue screens, and adds an "Invoice details" form.

**Tech Stack:** Java 25 / Spring Boot (school-core), Flyway/PostgreSQL with RLS, OpenPDF 1.4.2, React + TypeScript + Vitest, OpenAPI client generator.

**Spec:** `docs/superpowers/specs/2026-12-26-quotation-billing-design.md`

## Global Constraints

- Invoice number `CK/<financial year>/<sequence>`: financial year from the issue date in Asia/Kolkata, `2026-27` for 1 April 2026 – 31 March 2027; sequence zero-padded to 4 digits (`CK/2026-27/0001`), wider only past 9,999; sequence restarts at 1 each financial year; numbers are never reused.
- Issue only from status `ACCEPTED`; issuing sets the quotation to `INVOICED` (repository `markInvoiced`) in the same transaction; one invoice per order (second issue → 409); only Operator Superadmin with `invoice:create` may issue, set payment status or edit seller details; `invoice:read` to list. Superadmin is denied all invoice and seller routes.
- Invoice snapshot (JSON, frozen): seller (every `invoice_seller_profile` field), buyer (quotation buyer), lines, totals, gstMode, gstRate, notes, orderId, orderNumber, quotation version. Issue date = Asia/Kolkata today; due date = issue date + seller `default_due_days`.
- Frozen: a trigger refuses DELETE and any UPDATE except `payment_status`, `paid_at`, `paid_by`. Payment status values `AWAITING_PAYMENT`, `PAID`.
- School users of the order may download its invoice PDF; staff other than Operator Superadmin may not.
- Money in paise; PDF amounts `₹` en-IN two decimals (reuse `QuotationPdf`'s formatter).
- No invented legal text or company data: empty seller fields print "—" (GSTIN, PAN) or are omitted.
- Existing billing-service invoices are untouched and keep their numbers. The Invoices screen shows both, with a "Source" column (`Order invoice` / `Manual`).
- Pre-existing bug fix: All orders seeds a manual invoice from the order **subtotal** (pre-GST), not the GST-inclusive total.
- No `deploy/`, Terraform or `targets-*.yaml` changes.

## Review Focus

- Two Operator Superadmins click Generate invoice at once: one invoice, one number, the other gets 409 (Task 2 test `concurrentIssueCreatesOneInvoice`).
- Issue on 31 March 23:50 IST vs 1 April 00:10 IST: financial year follows the IST date (Task 1 test `financialYearFollowsIndianDate`).
- An operator edits seller details after an invoice was issued: the old invoice's PDF still shows the old details (Task 3 test `invoiceKeepsSellerSnapshot`).
- Reopen after invoicing is refused and the frozen row cannot be changed even by SQL as the runtime role (Task 2 tests `reopenRefusedOnceInvoiced`, `invoiceRowIsFrozen`).
- Invoices screen when one ledger fails to load: the other still shows, with an error notice for the failed one (Task 5 test `oneLedgerFailingStillShowsTheOther`).

---

### Task 1: Schema and invoice numbering

**Files:** Create `.../db/migration/catalog/V50__order_invoices.sql`; `.../catalog/domain/InvoiceNumber.java`; test `InvoiceNumberTest.java`; migration integration test.
- [ ] Tests: `financialYearFollowsIndianDate` (2027-03-31 IST → `2026-27`; 2027-04-01 IST → `2027-28`; an instant of 2027-03-31T18:40Z, which is 1 April 00:10 IST, → `2027-28`), `formatsFourDigits` (1 → `CK/2026-27/0001`), `widensPastNineNineNineNine` (10000 → `CK/2026-27/10000`), migration: RLS forced, `tenant_isolation`, trigger freezes, counter increments per year.
- [ ] Implement `static String InvoiceNumber.financialYear(LocalDate istDate)`, `static String format(String fy, long seq)`; V50 tables `order_invoices` (id uuid PK, order_id unique + FK `(order_id, school_id)`, school_id, invoice_number unique, financial_year, sequence_no, issued_on date, due_on date, snapshot jsonb, gst_total_paise, grand_total_paise, payment_status CHECK, paid_at, paid_by, created_by, created_at) and `invoice_number_counters(financial_year PK, last_sequence)` (global to Custoking, no `school_id`, so no RLS; the next number is taken with one `INSERT … ON CONFLICT (financial_year) DO UPDATE SET last_sequence = invoice_number_counters.last_sequence + 1 RETURNING last_sequence` inside the issuing transaction, so a rolled-back issue never burns a number); freeze trigger; grants to `app_rt` in the same `IF EXISTS pg_roles` block style as V49 (`order_invoices`: SELECT, INSERT, UPDATE; counters: SELECT, INSERT, UPDATE).
- [ ] Commit `feat(catalog): order invoice schema and numbering`.

### Task 2: Issue invoice, payment status, seller details service

**Files:** Create `.../persistence/CatalogOrderInvoiceService.java`, `CatalogOrderInvoiceRepository.java`; modify `CatalogOrderQuotationRepository` (seller profile update with version), `CatalogOrderQuotationService.view` (adds `invoice` summary `{id, invoiceNumber, issuedOn, dueOn, grandTotalPaise, paymentStatus}` and capabilities `issueInvoice`, `downloadInvoice`, `markPaid`); the service takes an injectable `java.time.Clock` (production: system clock; the IST date is `LocalDate.now(clock.withZone(ZoneId.of("Asia/Kolkata")))`) so the financial-year tests use fixed clocks; outbox `catalog-order.invoice-issued.v1` (key `CatalogOrderInvoiceIssued:<orderId>`, payload `{orderId, schoolId, invoiceId, invoiceNumber, grandTotalPaise, gstTotalPaise, actorId}`).
- [ ] Tests (integration): `issuesFromAcceptedQuotation`, `refusesUnlessAccepted`, `concurrentIssueCreatesOneInvoice`, `onlyOperatorSuperadminIssues` (Superadmin 403, school 403), `reopenRefusedOnceInvoiced`, `invoiceRowIsFrozen` (as `ims_school_core_rt`), `paymentStatusUpdates`, `schoolSeesOwnInvoiceSummaryOnly`, `sellerProfileVersioned` (stale 409), `numbersRestartPerFinancialYear`.
- [ ] Commit `feat(catalog): issue invoices from accepted quotations`.

### Task 3: Routes, contracts, invoice PDF

**Files:** Create `.../api/CatalogOrderInvoiceController.java` (`POST /api/v1/supply/orders/{id}/quotation/invoice` scope `invoice:create`; `GET /api/v1/supply/orders/{id}/invoice/download` `order:read`; `GET /api/v1/supply/order-invoices` and `/stats` `invoice:read`; `PUT /api/v1/supply/order-invoices/{invoiceId}/payment-status` `invoice:create`; `GET`/`PUT /api/v1/supply/invoice-seller-profile` `invoice:read`/`invoice:create`), `.../catalog/domain/InvoicePdf.java` (title `TAX INVOICE`, invoice number, invoice date, due date, seller block with GSTIN, PAN, state and code, "Bill to" buyer with GSTIN, lines, totals as in the quotation, bank details, terms, notes); OpenAPI operations and schemas (extend `OrderQuotation` with `invoice` and the three capabilities); regenerate inventory and clients; Platform `INBOX_ONLY` for the new event.
- [ ] Tests: controller statuses/scopes; Superadmin path ceilings in both `PlatformRolePolicy` (Java) and `services/api-gateway/platform-role-policy.js` deny every new invoice and seller path (including `/quotation/invoice`) while still admitting the quotation paths; `InvoicePdfTest.rendersNumberTotalsAndSeller` (text contains `TAX INVOICE`, `CK/2026-27/0001`, `₹3,208.10`, `CGST @ 9%`, the seller GSTIN when set and `—` when not); `invoiceKeepsSellerSnapshot`; stats `issuedThisMonth` uses the IST month.
- [ ] Commit `feat(catalog): invoice routes, contracts and PDF`.

### Task 4: Invoice section in the quotation panel

**Files:** Modify `frontend/src/features/catalog/quotation/QuotationPanel.tsx` and tests.
- [ ] Accepted + `capabilities.issueInvoice`: "Generate invoice" (confirm `Modal` with no next-number preview, because another operator may issue first; the dialog says "Generate the invoice? It gets the next number for this financial year, and the quotation can no longer be changed after this."); invoiced: invoice number, dates, total, payment status pill, "Download invoice" and, for `markPaid`, "Mark paid"/"Mark awaiting payment"; school users: invoice number and Download once issued.
- [ ] Tests: `generatesInvoiceAfterConfirm`, `schoolDownloadsInvoice`, `markPaidToggles`.
- [ ] Commit `feat(frontend): invoice from the quotation panel`.

### Task 5: Invoices screen, Revenue, All orders, seller details

**Files:** Modify `frontend/src/pages/workspace/panels/SaInvoicesPanel.tsx`, `SaRevenuePanel.tsx`, `SaAllOrdersPanel.tsx`, `invoiceMoney.ts`; create `InvoiceDetailsForm.tsx`; tests.
- [ ] Invoices: merged list (Source column), merged stats (counts add; totals in rupees: legacy whole rupees + order paise/100), each ledger loads independently with its own error `Alert`; "Invoice details" button opens the seller form (fields per spec, GSTIN/PAN/IFSC format hints, version conflict message). Revenue uses the merged totals. All orders: eligible categories show the order invoice number or "Quotation" link instead of "Send invoice"; other categories keep the manual invoice, seeded from the order subtotal.
- [ ] Tests: `listsBothLedgers`, `oneLedgerFailingStillShowsTheOther`, `statsAddBothLedgers`, `sellerDetailsSaveAndConflict`, `manualInvoiceSeedsFromSubtotal` (an order with subtotal ₹1,000 and GST ₹180 seeds rate 1,000, not 1,180), `eligibleOrderHidesManualInvoice`.
- [ ] Commit `feat(frontend): order invoices on the Invoices screen`.

### Task 6: Documentation and whole-PR checks

- [ ] Docs: `docs/product/quotation-billing.md` (invoice section), `docs/codebase/school-core.md`, `docs/codebase/billing.md` (two ledgers), `docs/codebase/INDEX.md`.
- [ ] Run school-core full suite, frontend full Vitest, static checks; commit `docs: order invoices`.
