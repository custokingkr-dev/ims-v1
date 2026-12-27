# Quotation and billing: quotation for workflow item orders

Status: implemented on the `feat/quotation-billing` branch (PR 1 of 3); the workflow stage was added on `feat/quotation-stage` (PR 3 of 3); order invoices are PR 2 (`feat/quotation-invoices`). Nothing in this note is a claim about a deployed environment.

## What it does

A placed order in one of the six workflow item categories (notebooks, fliers, flex, bill books, standees, certificates) is priced through one GST quotation instead of the old per-line quote. Custoking staff draft the quotation from the order, mark it sent, and the school accepts it. Acceptance writes the agreed totals onto the order. The category codes that count are `NOTEBOOKS`, `FLIERS`, `FLEX`, `BILLBOOKS`, `BILL_BOOKS`, `STANDEES` and `CERTIFICATES` (the bill-book category is spelt two ways) in `CatalogOrderQuotationService.CATEGORIES`. Medals, trophies, ties and every other category keep the old per-line quote. For an eligible category the old quote endpoint refuses with 409 "This order is priced through its quotation" (`CatalogOrderFormService`), and the quotation endpoints refuse an ineligible category.

A quotation exists only for a placed order: a DRAFT order has nothing to quote and a CANCELLED order is closed (`CatalogOrderQuotationService.writable`). A quotation on a cancelled order stays readable, and the screen says the order is cancelled so the quotation can no longer change (`ProductOrderDetail.tsx`, `quotationLock`). Staff are offered one-time lines prefilled from the order while no quotation is saved; schools never see the prefill.

## Who can do what

| Person | Can |
| --- | --- |
| Operator Superadmin or Superadmin (with `catalog:quote`) | Read at any status, send, reopen, download the PDF. With `order:approve` also accept on the school's behalf (a note of up to 300 characters is stored). Only Operator Superadmin may save the quotation. |
| School admin (role `ADMIN` or `SCHOOL_ADMIN`, with `order:approve`, of the order's own school) | Read and download once the quotation is sent, and accept a sent quotation. |
| Accountant, Viewer | Read (and download) a quotation that has been sent. |

A school never sees a DRAFT quotation. Until staff send one, the order detail page tells the school that Custoking has not sent a quotation yet (`QuotationPanel.tsx`). Nothing is sent from the system: marking a quotation sent only records it, and staff share the downloaded PDF themselves.

## Status rules

`DRAFT` to `SENT` to `ACCEPTED` to `INVOICED` (`catalog.order_quotations.status`, migration `V49__order_quotations.sql`).

- Save is allowed from DRAFT or SENT and the result is DRAFT (a sent quotation that is edited goes back to draft). An accepted or invoiced quotation cannot be saved; reopen first.
- Send is allowed from DRAFT or SENT (a re-send refreshes the sent fields) and needs at least one line and a total above zero.
- The school accepts only from SENT. Staff accept from DRAFT or SENT.
- Reopen is allowed from SENT or ACCEPTED and returns the quotation to DRAFT.
- INVOICED is locked: it cannot be saved, sent, reopened or accepted. Issuing the invoice sets it (see Order invoices).
- Every write carries the stored `version`; a stale or missing version is a 409 and the screen asks to reload.

On accept, the totals are mirrored onto the order: subtotal, GST and total amount, with pricing status `QUOTED`. Reopening an accepted quotation returns the order to `PENDING_PRICING` with zero totals, so no list or approval shows an amount nobody agreed. An accepted quotation emits the `catalog-order.quotation-accepted.v1` outbox event.

## Money rules

All money is stored and computed in integer paise, rounding half up. The server formula is `QuotationMath`; the screen's live preview (`money.ts`) must agree, and both are pinned by `contracts/fixtures/quotation-math-vectors.json`.

- Line amount is quantity times rate. Subtotal is the sum of line amounts.
- Discount: a flat amount in paise wins over a percentage (in basis points); either is capped at the subtotal. Taxable is subtotal minus discount.
- GST mode is `NONE`, `CGST_SGST` or `IGST`; the rate is 0, 5, 12, 18 or 28. `NONE` forces rate 0.
- CGST and SGST are each round(taxable x rate / 200). IGST is round(taxable x rate / 100).
- Shipping is added after GST and is never taxed. Grand total is taxable plus GST plus shipping.
- Limits (`QuotationDraft`, `V49`): up to 200 lines; a description of 1 to 300 characters; a quantity of 1 to 1,000,000; each rate, flat discount and shipping amount up to 1,000,000,000 paise; discount basis points 0 to 10,000; buyer name up to 200, buyer code 50, billing address 500, notes 1,000 characters; the buyer GSTIN, when given, must be a valid 15-character GSTIN. Totals sent by a client are ignored, and a total beyond the supported amount is refused.

## Transition behaviour

Open orders in the six categories that were priced earlier with the old quote now show the quotation panel instead of the old quote controls. Their order totals are not changed until a quotation is accepted, so lists keep showing the old totals. A school opening such an order sees "not sent yet" on the detail page until staff send a quotation.

## Order invoices (PR 2)

An Operator Superadmin turns an ACCEPTED quotation into one frozen GST tax invoice. Issuing sets the quotation INVOICED in the same transaction (`CatalogOrderInvoiceService`). Nothing is sent to anyone: the invoice is only recorded, and staff share the downloaded PDF themselves.

- **Who.** Only an Operator Superadmin holding `invoice:create` issues an invoice, sets its payment status, or edits the seller details; `invoice:read` lists. Superadmin is denied: the gateway and school-core role caps allow the quotation paths only up to `download`, so the invoice paths are not allowed, and the service refuses it too. An Operator Superadmin, or a school user of the order who can read orders, may download that order's invoice PDF; other staff may not.
- **Number.** `CK/<financial year>/<sequence>`, e.g. `CK/2026-27/0001` (`InvoiceNumber`). The financial year (April to March) comes from the issue date in Asia/Kolkata. The sequence has four digits, gets wider past 9,999, restarts each financial year and is never reused. It comes from a per-year counter row (`catalog.invoice_number_counters`) locked inside the issuing transaction, so concurrent issues queue; a refused issue burns no number. Existing billing-service invoices keep their own numbers.
- **One invoice per order**, issued only from ACCEPTED (an already invoiced order answers 409). The invoice stores a snapshot of seller details, buyer, lines and totals. The PDF (`InvoicePdf`, titled TAX INVOICE) is printed only from that snapshot, so later edits to the quotation or the seller details never change an issued invoice. The due date is the issue date plus the seller's default due days (1 to 365, 15 by default). Text the PDF fonts cannot draw is refused before a number is taken, and so is a field taller than one PDF page (about 59 lines, such as long seller terms or notes); seller terms that would not fit are refused when they are saved.
- **Frozen.** A database trigger lets only `payment_status`, `paid_at` and `paid_by` change after issue. Invoices are never deleted (a tax record): runtime roles lose DELETE and TRUNCATE on `order_invoices`, `invoice_number_counters` and `order_quotations` (V50, `scripts/create-app-rt-role.sql`, `scripts/audit-app-rt-privileges.sql`). Payment status is `AWAITING_PAYMENT` or `PAID`.
- **Seller details.** One versioned profile row (`catalog.invoice_seller_profile`). The V49 seed row holds only defaults: name "Custoking", 15 due days and standard terms. Address, GSTIN, PAN, state and state code, phone, e-mail and bank details are empty, so an Operator Superadmin must enter them (Invoices screen, "Invoice details") before the first invoice.
- **Screens.** The quotation panel offers Generate invoice (with a confirmation, and no preview of the next number), Download invoice, and Mark paid or Mark awaiting payment. The Invoices screen shows two ledgers with a Source column, `Order invoice` or `Manual`; each loads independently, the merged stats say when one side failed, and the order list is limited to 500 with a "partial" note beyond that. Revenue merges both totals (the order ledger only for an Operator Superadmin). In All orders, a form version 2 order in a quotation category shows its invoice number, or a Quotation link; legacy form version 1 orders and other categories keep the manual invoice, now seeded from the order subtotal (the earlier double GST on that seed is fixed). The workflow and production order screens show "View quotation" for quotation categories to staff with a platform role and `catalog:quote`.
- **Event.** `catalog-order.invoice-issued.v1` goes to the outbox and is registered in Platform as inbox-only (no projection).

Existing manual billing-service invoices are untouched.

## The workflow stage (PR 3)

A configured workflow stage, "Quotation & Billing", makes production wait until the school has accepted the quotation. It sits after Designing Activity (after Order Details for wholesale notebooks), and its gate "The school has not accepted the quotation yet." clears when the quotation is ACCEPTED or INVOICED. Operations reads that from school-core (`GET /api/v1/internal/catalog-orders/{orderId}/quotation-status`, machine callers only); if school-core cannot answer, the stage action returns 503 rather than passing. The stage card shows the same quotation panel as the order screen (`QuotationBlock.tsx`). It applies to the six categories above, not to medals, trophies, ties or any other. Tracing: [configurator](../codebase/workflow-configurator.md#quotation--billing-stage), [operations](../codebase/operations.md#quotation--billing-gate).

- Orders already open keep their pinned workflow and do not get the stage. An Operator Superadmin can move an order still at Order Details or Designing Activity onto a revision with the stage using the existing reviewed migration.
- New placements get the stage from revisions that `ShippedWorkflowRevisionSeeder` publishes at operations startup for eight scopes that have no assignment yet. A scope with an operator-published workflow is left alone, and so is a scope whose shipped draft id another create request already holds; both are logged as WARN, and in the second case an Operator Superadmin should publish a workflow for that scope.
- Roll forward only. Once an operations revision with this change has started successfully, rolling back below it is not supported: older code cannot read the shipped revisions and drafts, so it cannot publish a replacement for these scopes or read orders placed on a shipped revision. If a rollback is unavoidable, first publish a revision without the stage for each of the eight scopes on the current code, and accept that orders placed on shipped revisions return 500 until operations is rolled forward.
- While the previous operations revision still serves after the seeder commits (seconds), tracker creation for these categories fails and is retried by school-core's queue; after a deploy check that the backlog drains with no dead letters. The first start holds the eight scope locks for about a second; configurator publications, open-order migrations and timing edits for these scopes wait behind it, and placing an order in these categories may wait about a second on the first start after a deploy.

## Access and API

Invoice routes are listed in the school-core guide. Quotation routes sit under `/api/v1/supply/orders/{id}/quotation` (the role cap also names the `/catalog/orders` form of the path): GET, PUT (save), GET `/download` (PDF), POST `/send`, `/reopen`, `/accept`. The controller is `CatalogOrderQuotationController`: reads need `order:read`, save needs Operator Superadmin and `catalog:quote`, send/reopen need `catalog:quote`, accept needs `order:approve`. Both Superadmin role caps exclude PUT while permitting the other quotation paths in `PlatformRolePolicy.java` and `services/api-gateway/platform-role-policy.js`.

## Changing the money fixture

`contracts/fixtures/quotation-math-vectors.json` is the contract. `frontend/e2e/fixtures/quotation-math-vectors.json` must be a byte-identical copy; `QuotationMathTest.frontendCopyMatchesContract` fails otherwise. After editing the contract, copy it over the frontend copy and run `QuotationMathTest` and `money.test.ts`.
