# Quotation & Billing, PR 1: order quotation — Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** A server-priced, versioned quotation per placed order in six categories, accepted by the school admin or by staff on its behalf, with a PDF, shown on the order screen.

**Architecture:** New catalog tables and a `CatalogOrderQuotationService` in school-core beside `CatalogOrderFormService`, a controller under `/api/v1/supply/orders/{id}/quotation`, a seller-profile table read by the PDF, and a `QuotationPanel` React component mounted in `ProductOrderDetail`. Totals are computed by one formula implemented twice (Java authoritative, TypeScript preview) and pinned by the same vectors.

**Tech Stack:** Java 25 / Spring Boot (school-core), Flyway, PostgreSQL with RLS, OpenPDF 1.4.2, React + TypeScript + Vitest, Node scripts for route inventory and OpenAPI clients.

**Spec:** `docs/superpowers/specs/2026-12-26-quotation-billing-design.md`

## Global Constraints

- Eligible category codes: `NOTEBOOKS`, `FLIERS`, `FLEX`, `BILLBOOKS`, `BILL_BOOKS`, `STANDEES`, `CERTIFICATES`. Every other category keeps today's quote untouched.
- Money is integer paise everywhere in storage and APIs; rounding is half up; CGST and SGST are each `round(taxable × rate / 200)`; IGST is `round(taxable × rate / 100)`.
- GST modes `NONE`, `CGST_SGST`, `IGST`; rates exactly `0, 5, 12, 18, 28`; mode `NONE` stores rate 0.
- Discount: `discountPaise > 0` wins, else `round(subtotal × discountBasisPoints / 10000)`; capped at subtotal. Shipping is added after GST and never taxed.
- Limits: at most 200 lines (the order's own line limit); description 1–300 characters after trim; quantity integer 1–1,000,000; rate 0–1,000,000,000 paise; discount basis points 0–10,000; discount and shipping 0–1,000,000,000 paise; notes ≤ 1,000; buyer name ≤ 200, code ≤ 50, address ≤ 500; GSTIN empty or `^[0-9]{2}[A-Z]{5}[0-9]{4}[A-Z][1-9A-Z]Z[0-9A-Z]$` after upper-casing.
- Status values `DRAFT`, `SENT`, `ACCEPTED`, `INVOICED` (`INVOICED` is written by PR 2; this PR must treat it as locked). Acceptance `via` values `SCHOOL`, `ON_BEHALF`.
- Staff = `TenantContext.isPlatformOrderAdmin()` plus permission `catalog:quote`. School acceptor = role `ADMIN` or `SCHOOL_ADMIN` plus `order:approve`, scoped through `CatalogOrderFormService.load(id, true)` semantics. Accountant/Viewer read only.
- Migration file `services/school-core-service/src/main/resources/db/migration/catalog/V49__order_quotations.sql`. Do not edit any applied migration. New tables: RLS enabled and FORCED, policy `tenant_isolation` (same predicate as `catalog_order_lines`, V10 L54-69), grants to `app_rt` in the `IF EXISTS pg_roles` block.
- No user-visible emoji or Unicode-glyph icons; lucide icons; house components (`Field`, `Modal`, `Alert`, `ck-btn`, `ck-table`).
- No live sending of anything. Do not touch `deploy/`, Terraform, or any `targets-*.yaml`.
- Heavy runs (Testcontainers suites, full Vitest, Playwright) only outside 19:25Z–20:25Z on 25 December 2026 (a peer's release gate).

## Review Focus

- Two staff save the same quotation from stale screens: the second gets 409 and the panel says to reload, never overwrites (Task 3 test `staleVersionIsRefused`, Task 6 test `staleSaveShowsReloadMessage`).
- A school admin of another school calls accept on this order: refused like any cross-school order access (Task 3 test `otherSchoolCannotReadOrAccept`).
- Rupee input such as `12.345`, `1,200` or `-5` in the panel: rejected inline before any request; the server accepts only integer paise (Task 6 test `rejectsInvalidRupeeInput`, Task 2 test `rejectsFractionalPaise`).
- The order is cancelled after the quotation was sent: accept and every write return 409 (Task 3 test `cancelledOrderRefusesWrites`).
- Reopening an accepted quotation must not leave the old agreed amount on the order lists and approvals (Task 3 test `reopenClearsMirroredTotals`).

---

### Task 1: The money formula, twice, pinned by shared vectors

**Files:**
- Create: `services/school-core-service/src/main/java/com/custoking/ims/schoolcoreservice/catalog/domain/QuotationMath.java`
- Create: `frontend/src/features/catalog/quotation/money.ts`
- Create: `contracts/fixtures/quotation-math-vectors.json` (shared vectors; both tests read it)
- Test: `services/school-core-service/src/test/java/com/custoking/ims/schoolcoreservice/catalog/domain/QuotationMathTest.java`
- Test: `frontend/src/features/catalog/quotation/money.test.ts`

**Interfaces:**
- Produces (Java): `record QuotationMath.Line(long quantity, long ratePaise)`; `record QuotationMath.Totals(long subtotalPaise, long discountValuePaise, long taxablePaise, long cgstPaise, long sgstPaise, long igstPaise, long gstTotalPaise, long shippingPaise, long grandTotalPaise)`; `static Totals compute(List<Line> lines, long discountBasisPoints, long discountPaise, String gstMode, int gstRate, long shippingPaise)` — throws `ArithmeticException` on overflow; `static long lineAmount(Line)`.
- Produces (TS): `computeQuotationTotals(input: {lines: {quantity: number; ratePaise: number}[]; discountBasisPoints: number; discountPaise: number; gstMode: 'NONE'|'CGST_SGST'|'IGST'; gstRate: 0|5|12|18|28; shippingPaise: number}): QuotationTotals` with the same field names as the Java record; `parseRupeesToPaise(text: string): number | null` (accepts `"12"`, `"12.5"`, `"12.50"`; rejects `""`, `"12.345"`, `"1,200"`, `"-5"`, `"abc"`); `formatRupees(paise: number): string` using `en-IN` with exactly two decimals and the `₹` sign.

- [ ] **Step 1: Write the vectors file** with these cases (input → expected totals):
  1. lines `[{100, 2550}]`, bp 1000, discount 0, `CGST_SGST` 18, shipping 50000 → subtotal 255000, discount 25500, taxable 229500, cgst 20655, sgst 20655, igst 0, gst 41310, shipping 50000, grand 320810.
  2. lines `[{3, 33333}]`, bp 0, discount 0, `IGST` 12, shipping 0 → subtotal 99999, discount 0, taxable 99999, igst 12000, gst 12000, grand 111999.
  3. lines `[{1, 10000}]`, bp 5000, discount 15000, `CGST_SGST` 18, shipping 2500 → discount 10000, taxable 0, gst 0, grand 2500.
  4. lines `[{1, 100}]`, bp 0, discount 0, `CGST_SGST` 5, shipping 0 → cgst 3, sgst 3, gst 6, grand 106 (half-up on 2.5).
  5. lines `[{2, 500}, {1, 333}]`, bp 1000, discount 0, `NONE` 0, shipping 0 → subtotal 1333, discount 133, taxable 1200, gst 0, grand 1200.
- [ ] **Step 2: Write `QuotationMathTest.vectorsMatch`** (parameterised over the file) and `money.test.ts` `matches shared vectors`, plus `parseRupeesToPaise` cases above and `formatRupees(320810) === '₹3,208.10'`, `formatRupees(12345678) === '₹1,23,456.78'`.
- [ ] **Step 3: Run both and see them fail.** `.\mvnw.cmd -o -f services/school-core-service/pom.xml clean '-Dtest=QuotationMathTest' test` → compilation failure; `npm.cmd --prefix frontend test -- --run src/features/catalog/quotation/money.test.ts` → module not found.
- [ ] **Step 4: Implement both.** Integer arithmetic with `Math.multiplyExact`; half-up division helper `(n * 2 + d) / (2 * d)` for non-negative values. TS uses `Number` with `Number.isSafeInteger` checks; `NONE` forces rate 0.
- [ ] **Step 5: Run both; PASS. Commit** `feat(catalog): quotation money formula with shared vectors`.

### Task 2: Schema, persistence and validation

**Files:**
- Create: `services/school-core-service/src/main/resources/db/migration/catalog/V49__order_quotations.sql`
- Create: `.../schoolcoreservice/persistence/CatalogOrderQuotationRepository.java`
- Create: `.../schoolcoreservice/catalog/domain/QuotationDraft.java` (validated input record)
- Test: `.../schoolcoreservice/catalog/domain/QuotationDraftTest.java`

**Interfaces:**
- Produces: tables `catalog.order_quotations` (columns per the spec's data model, plus `sent_by`, `sent_at`, `accepted_by`, `accepted_at`, `accepted_via`, `accept_note` ≤ 300, `reopened_by`, `reopened_at`, `created_by`, `created_at`, `updated_by`, `updated_at`), `catalog.order_quotation_lines`, `catalog.invoice_seller_profile` (single row `id = 1` CHECK; columns `name` default `'Custoking'`, `address_line1`, `address_line2`, `gstin`, `pan`, `state_name`, `state_code`, `contact_phone`, `contact_email`, `bank_name`, `bank_account_number`, `bank_ifsc`, `default_due_days` default 15 CHECK 1–365, `terms` default the prototype's three lines, `version`, `updated_by`, `updated_at`; RLS policy: SELECT for everyone, INSERT/UPDATE only when `app.bypass_rls = 'on'`; seeded with the default row).
- Produces: `record QuotationDraft(String buyerName, String buyerCode, String billingAddress, String buyerGstin, List<DraftLine> lines, long discountBasisPoints, long discountPaise, long shippingPaise, String gstMode, int gstRate, String notes)` with `static QuotationDraft parse(Map<String,Object> body)` that enforces every Global Constraints limit and throws `IllegalArgumentException` with a field-specific message; `record DraftLine(String description, long quantity, long ratePaise)`.
- Produces: `CatalogOrderQuotationRepository` methods `Optional<QuotationRow> find(String orderId, boolean forUpdate)`, `List<LineRow> lines(String orderId)`, `void upsert(String orderId, long schoolId, QuotationDraft draft, QuotationMath.Totals totals, long actor, Long expectedVersion)` (throws a 409 `ResponseStatusException` when the version does not match or when a row exists and `expectedVersion` is null), `void setStatus(...)` variants for send/accept/reopen, `SellerProfile sellerProfile()`.

- [ ] **Step 1: Write `QuotationDraftTest`**: `rejectsFractionalPaise` (rate `12.5` → IAE), `rejectsTooManyLines` (201), `rejectsBadGstin` (`"22AAAAA0000A1Z"` short), `uppercasesGstin`, `noneModeForcesZeroRate`, `rejectsUnknownRate` (`10`), `trimsDescriptionAndRejectsBlank`.
- [ ] **Step 2: Run; FAIL (class missing).**
- [ ] **Step 3: Write V49** following V10/V45 conventions: FK `(order_id, school_id)` to `catalog.catalog_orders(id, school_id)` ON DELETE CASCADE; lines FK to quotation `order_id` ON DELETE CASCADE; RLS + FORCE + policies; `app_rt` grants (table and sequence if any).
- [ ] **Step 4: Implement `QuotationDraft` and the repository** (JdbcClient, as `CatalogOrderFormService` does). Strict integer parsing: a JSON number with a fractional part or a string is rejected.
- [ ] **Step 5: Run `QuotationDraftTest`; PASS. Commit** `feat(catalog): quotation schema and validated drafts`.

### Task 3: Quotation service — read, prefill, save, send, accept, reopen

**Files:**
- Create: `.../schoolcoreservice/persistence/CatalogOrderQuotationService.java`
- Modify: `.../schoolcoreservice/persistence/CatalogOrderFormService.java` (refuse `quote` for eligible categories; expose package-visible helpers the new service needs: `load`, the line-label builder used by `compatibility()`, `emit`)
- Test: `services/school-core-service/src/test/java/.../CatalogOrderQuotationIntegrationTest.java` (real PostgreSQL, same base/fixtures as `CatalogOrderFormIntegrationTest`)

**Interfaces:**
- Consumes: Task 1 `QuotationMath`, Task 2 repository and `QuotationDraft`.
- Produces: `Map<String,Object> view(String orderId)` returning `{orderId, orderNumber, categoryCode, applicable: true, quotation: {...}|null, prefill: {...}|null, capabilities: {edit, send, accept, acceptOnBehalf, reopen, download}}` where `quotation` has `status, version, buyer{name, code, billingAddress, gstin}, lines[{lineNo, description, quantity, ratePaise, amountPaise}], discountBasisPoints, discountPaise, shippingPaise, gstMode, gstRate, notes, totals{...Totals fields}, sentAt, sentBy, acceptedAt, acceptedBy, acceptedVia, acceptNote, updatedAt`; `void save(String orderId, Map<String,Object> body)` (body has `version` null or number plus the draft); `void send(String orderId, long version)`; `void accept(String orderId, long version, String note)`; `void reopen(String orderId, long version)`; `static boolean eligible(String categoryCode)`.
- Rules: non-eligible category → 409 `"Quotations apply to notebook, flier, flex, bill book, standee and certificate orders"`; order `DRAFT` or `CANCELLED` → 409 for every write; school users see `quotation` only when status is not `DRAFT` and never see `prefill`; save allowed when absent, `DRAFT` or `SENT` (result `DRAFT`); send from `DRAFT` or `SENT` and needs ≥ 1 line and grand total > 0; school accept only from `SENT`; staff accept from `DRAFT` or `SENT`; reopen from `SENT` or `ACCEPTED` by staff; `INVOICED` refuses all of these. Prefill = one line per order line: description from the existing line-label builder (falling back to the category's display name), quantity `book_count`, rate `unit_price_paise` or 0; buyer from `tenant_school.schools` name, short code and `"city, state"` (omit blanks).
- Acceptance mirrors onto `catalog.catalog_orders`: `subtotal = grand − gstTotal`, `gst = gstTotal`, `total_amount = grand`, `pricing_status = 'QUOTED'`, `quoted_at = now()`, `quoted_by = actor`, `version = version + 1`, then `emit(orderId)`; reopening an accepted quotation sets `pricing_status = 'PENDING_PRICING'`, the three totals to 0, bumps the order version and emits. Acceptance appends outbox `catalog-order.quotation-accepted.v1` (key `CatalogOrderQuotationAccepted:<orderId>:<version>`, aggregate `CatalogOrder`) with `{orderId, schoolId, actorId, via, grandTotalPaise, gstTotalPaise}`.

- [ ] **Step 1: Write the integration tests**: `staffPrefillUsesOrderLinesAndOldUnitPrice`, `saveComputesTotalsServerSide` (client-sent totals are ignored), `staleVersionIsRefused` (409), `schoolSeesNothingWhileDraft`, `schoolAdminAcceptsSentQuotation` (via `SCHOOL`, order total mirrored, pricing `QUOTED`), `accountantCannotAccept` (403), `staffAcceptsOnBehalfFromDraft` (via `ON_BEHALF`, note kept), `otherSchoolCannotReadOrAccept`, `acceptedIsLockedUntilReopened` (save → 409), `reopenClearsMirroredTotals`, `cancelledOrderRefusesWrites`, `ineligibleCategoryIsRefused` (TROPHIES → 409), `oldQuoteRefusedForEligibleCategory` (PUT `/quote` on a FLIERS order → 409), `oldQuoteStillWorksForTrophies`, `acceptanceAppendsOutboxEvent`.
- [ ] **Step 2: Run them; FAIL.** `.\mvnw.cmd -f services/school-core-service/pom.xml clean '-Dtest=CatalogOrderQuotationIntegrationTest' test` (outside the gate window).
- [ ] **Step 3: Implement the service.** Writes in one `@Transactional` method each, loading the order with `load(id, true)` first (RLS, operator hiding, module check), then the quotation `FOR UPDATE`.
- [ ] **Step 4: Run; PASS. Also run `CatalogOrderFormIntegrationTest` to prove the old quote still works for other categories. Commit** `feat(catalog): order quotation lifecycle`.

### Task 4: HTTP surface, Superadmin ceilings, contracts and event disposition

**Files:**
- Create: `.../schoolcoreservice/api/CatalogOrderQuotationController.java` (`@RequestMapping("/api/v1/supply/orders")`)
- Modify: `.../schoolcoreservice/security/PlatformRolePolicy.java` and its test `PlatformRolePolicyTest.java`
- Modify: `services/api-gateway/platform-role-policy.js` and `platform-role-policy.test.js`
- Modify: `contracts/openapi/catalogClient.v1.openapi.json`; regenerate `frontend/src/generated/catalogClient.ts` and `services/api-gateway/api-route-inventory.json`
- Modify: Platform `ReportingEventInboxProcessor` `INBOX_ONLY` (add `catalog-order.quotation-accepted.v1`) and the list in `BillingInvoiceProjectionIntegrationTest` L198-202
- Test: `.../api/CatalogOrderQuotationControllerTest.java` (MockMvc, mocked service)

**Interfaces:**
- Routes: GET `/{id}/quotation` (`requireToken(token, "order:read")`), PUT `/{id}/quotation` and POST `/{id}/quotation/send`, `/{id}/quotation/reopen` (`"catalog:quote"`), POST `/{id}/quotation/accept` (`"order:approve"`), GET `/{id}/quotation/download` (`"order:read"`, `application/pdf`, filename `Quotation-<orderNumber or id>.pdf`). Request bodies: `{version, …draft}`, `{version}`, `{version, note}`.
- Superadmin ceilings admit exactly these five paths for `SUPERADMIN` in both policy files.

- [ ] **Step 1: Write controller tests** for status codes and token scopes, and the two policy tests (`superadminMayUseQuotationRoutes`, `superadminStillDeniedBilling`).
- [ ] **Step 2: Run; FAIL.**
- [ ] **Step 3: Implement**, then `node scripts/generate-api-route-inventory.js` and `node scripts/generate-openapi-typescript-client.js`.
- [ ] **Step 4: Run** the controller and policy tests, `node --test scripts/tests/generate-api-route-inventory.test.js scripts/tests/generate-openapi-typescript-client.test.js services/api-gateway/api-contract.test.js services/api-gateway/platform-role-policy.test.js`, `node scripts/generate-api-route-inventory.js --check`, `node scripts/generate-openapi-typescript-client.js --check`, and `python -m unittest scripts.tests.reporting_event_dispositions_test`; all PASS. **Commit** `feat(catalog): quotation routes and contracts`.

### Task 5: Quotation PDF

**Files:**
- Create: `.../schoolcoreservice/catalog/domain/QuotationPdf.java` (same package as `OrderExportFonts`)
- Modify: `CatalogOrderQuotationService` (`byte[] pdf(String orderId)`: read in a read-only transaction, render after it closes)
- Test: `.../catalog/domain/QuotationPdfTest.java`

**Interfaces:**
- Produces: `static byte[] QuotationPdf.render(QuotationDocument doc)` where `record QuotationDocument(SellerProfile seller, String orderNumber, String orderId, String status, LocalDate date, Buyer buyer, List<LineRow> lines, Totals totals, String gstMode, int gstRate, String notes)`.
- Layout: A4; title "QUOTATION / ESTIMATE"; seller name and any set seller fields (blank ones omitted, GSTIN/PAN printed as "—" when empty); "Quotation for" buyer block; order number; status and date; table `#`, Description, Qty, Rate, Amount; totals rows Subtotal, Discount, Taxable value, CGST @ r/2 % and SGST @ r/2 % or IGST @ r %, Shipping & handling, Grand total; notes; footer "This is a quotation, not a tax invoice." Amounts via the same `₹` en-IN two-decimal format.

- [ ] **Step 1: Write `QuotationPdfTest.rendersTotalsAndRupee`**: render vector 1 and assert, with OpenPDF `PdfTextExtractor`, that page 1 text contains `"QUOTATION / ESTIMATE"`, `"₹3,208.10"`, `"CGST @ 9%"`, the order number, and that bytes start with `%PDF`.
- [ ] **Step 2: Run; FAIL. Step 3: Implement. Step 4: Run; PASS. Commit** `feat(catalog): quotation PDF`.

### Task 6: Quotation panel in the order screen

**Files:**
- Create: `frontend/src/features/catalog/quotation/api.ts`, `QuotationPanel.tsx`, `QuotationPanel.test.tsx`, `quotation.css` (or rules in `frontend/src/styles.css` beside the order detail styles)
- Modify: `frontend/src/features/catalog/ProductOrderDetail.tsx` (eligible categories render `QuotationPanel` instead of the per-line quote inputs; others unchanged)
- Test: `frontend/src/features/catalog/ProductOrderDetail.test.tsx` (existing; add eligibility cases)

**Interfaces:**
- Consumes: Task 1 `money.ts`; Task 4 routes (call through `api` from `frontend/src/services/api` or the regenerated `catalogClient`).
- Produces: `<QuotationPanel orderId={string} categoryCode={string} onChanged?={() => void} />` (PR 3 embeds the same component in the workflow stage); `QUOTATION_CATEGORIES` exported from `api.ts` with the Global Constraints list.
- Behaviour by `capabilities`: staff see buyer fields, the line table with "Add line" and per-row remove (lucide `Plus`, `X`, `aria-label="Remove line N"`), discount %, discount ₹, shipping ₹ ("no GST"), GST treatment select (No GST, CGST + SGST (intra-state), IGST (inter-state)) and rate select (disabled for No GST), notes, live totals (`InvoiceTotals`-style `dl`), and buttons Save draft, Mark sent to school, Mark accepted on school's behalf (opens a `Modal` with an optional note), Reopen for editing, Download PDF. A one-time `Alert` (info) says the lines were filled in from the order when `prefill` is used. School users see a read-only summary, status, Download PDF, and Accept quotation when `capabilities.accept`. Locked states show an `Alert` explaining why. 409 shows "Someone else changed this quotation. Reload to see the latest version." with a Reload action.

- [ ] **Step 1: Write tests**: `staffEditsAndSavesPaise` (typing `25.50` × 100 sends `ratePaise: 2550`, totals show `₹3,208.10` for vector 1 inputs), `rejectsInvalidRupeeInput` (`12.345` shows an inline error and Save is disabled), `addAndRemoveLines`, `schoolAdminSeesAcceptWhenSent`, `accountantSeesNoAccept`, `lockedAfterAcceptanceShowsReopen`, `staleSaveShowsReloadMessage`, `nonEligibleCategoryKeepsOldQuote` (ProductOrderDetail for TROPHIES still shows "Save quote").
- [ ] **Step 2: Run; FAIL. Step 3: Implement. Step 4: Run** the new tests, `ProductOrderDetail.test.tsx`, `npx --no-install tsc --noEmit -p frontend`; PASS. **Commit** `feat(frontend): quotation panel on product orders`.

### Task 7: Documentation and whole-PR checks

**Files:**
- Modify: `docs/codebase/school-core.md`, `docs/codebase/frontend-orders.md`, `docs/codebase/INDEX.md`
- Create: `docs/product/quotation-billing.md` (what it does, who can do what, money rules, status rules, what is not included yet: invoice in PR 2, stage in PR 3)

- [ ] **Step 1: Write the docs** with file links, no hosted claims.
- [ ] **Step 2: Run** `.\mvnw.cmd -f services/school-core-service/pom.xml clean test` (outside the gate), full `npm.cmd --prefix frontend test -- --run`, the Task 4 node and python checks; all PASS.
- [ ] **Step 3: Commit** `docs: quotation for workflow item orders`.
