# Quotation & Billing, PR 3: "Quotation & Billing" workflow stage — Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** New orders in the six quotation categories get a "Quotation & Billing" stage after Designing Activity (after Order Details for wholesale notebooks) that cannot be completed until the order's quotation is accepted.

**Architecture:** operations-service gains a `QUOTATION` card, a `QUOTATION_ACCEPTED` gate fed by a school-core machine route, and a system palette stage `QUOTATION_BILLING` that the configurator compiler accepts in eligible scopes. A startup seeder publishes one configured revision per eligible scope that has no assignment yet, through the existing publish path, so only orders placed afterwards are affected. The frontend renders the card with PR 1's `QuotationPanel`.

**Tech Stack:** Java 25 / Spring Boot (operations-service, school-core), Flyway/PostgreSQL, React + TypeScript + Vitest, OpenAPI client generator.

**Spec:** `docs/superpowers/specs/2026-12-26-quotation-billing-design.md`

## Global Constraints

- Eligible scopes `(family, category, notebook variant)`: `(NOTEBOOK_ORDER_TRACKER, NOTEBOOKS, customised)`, `(NOTEBOOK_ORDER_TRACKER, NOTEBOOKS, standard)`, `(FLIER_ORDER_WORKFLOW, FLIERS)`, `(FLEX_ORDER_WORKFLOW, FLEX)`, `(BILL_BOOK_ORDER_WORKFLOW, BILLBOOKS)`, `(BILL_BOOK_ORDER_WORKFLOW, BILL_BOOKS)`, `(GENERAL_ITEM_ORDER_WORKFLOW, STANDEES)`, `(GENERAL_ITEM_ORDER_WORKFLOW, CERTIFICATES)`. No other scope may contain the stage.
- Stage spec (exact): code `QUOTATION_BILLING`; key `sys:QUOTATION_BILLING`; title `Quotation & Billing`; description `Share a price quotation with the school, then generate the invoice once it's accepted.`; phase `INTAKE`; sla `{ "value": 24, "unit": "HOURS" }`; customisedOnly false; superadminCompletes false; icon `Receipt`; tabs `WORK`, `ACTIVITY`; blocks `[{ "type": "QUOTATION", "title": "Quotation & Billing" }]`; no fields, no checklists; gates `[{ "type": "QUOTATION_ACCEPTED" }]`.
- Position: immediately after `DESIGNING_ACTIVITY`; for the standard (wholesale) notebook variant immediately after `ORDER_DETAILS`.
- Gate failure code `QUOTATION_ACCEPTED`, message `The school has not accepted the quotation yet.` Passes when school-core reports status `ACCEPTED` or `INVOICED`.
- Never modify `workflow-configuration/bootstrap-v1/*`, its `SHA256SUMS`, or `workflow-templates/*.json`.
- The school-core route is `GET /api/v1/internal/catalog-orders/{orderId}/quotation-status`, response `{ "orderId": string, "status": "DRAFT"|"SENT"|"ACCEPTED"|"INVOICED"|null, "accepted": boolean }`, authorised by the existing `CATALOG_TRACKER_CALLER_SERVICE_ACCOUNTS` list. No new environment variable, no `deploy/` change, no IAM change.
- Peer calls happen outside SQL transactions and are re-checked under the order lock; when school-core cannot answer, the gate stays unmet (completion returns 503 like design files; read views show it unmet).
- Seeder actor id `0`; deterministic draft id `UUID.nameUUIDFromBytes(("shipped-quotation-stage-v1|" + scope.lockKey()).getBytes(UTF_8))`; skips any scope that already has an assignment and logs `Quotation stage not shipped for <scope>: an operator-published workflow is assigned`.
- `MachineCallerFilter` must stay byte-identical across all five service copies (`python scripts/check-duplicate-class-drift.py`).
- Heavy runs only outside 19:25Z–20:25Z on 25 December 2026.

## Review Focus

- School-core times out while staff click Complete on the stage: the order is unchanged, 503 is returned, no stage moves (Task 2 test `completeReturns503WhenSchoolCoreUnavailable`).
- Head Approval requests changes after the quotation stage completed: Designing Activity reopens and the quotation stage relocks; completing it again needs the gate again (Task 2 test `reopenedDesignRelocksQuotationStage`).
- An operator edits a configured workflow and drags the quotation stage before Designing Activity or into Tie's workflow: the compiler refuses (Task 3 tests `refusesStageInIneligibleScope`, `refusesStageBeforeDesign`).
- Two operations instances start at once: exactly one revision per scope is published (Task 4 test `concurrentSeedingPublishesOnce`).
- An order placed before release (pinned to its built-in workflow) keeps its nine or twelve steps (Task 4 test `existingOrdersKeepTheirWorkflow`).

---

### Task 1: Card and gate types, the school-core client, and the machine route

**Files:**
- Modify: operations `application/orderworkflow/template/GateType.java`, `BlockType.java`, `WorkflowTemplateLoader.java` (`GATE_KEYS`, `BLOCK_KEYS`, parse cases), `rules/Gates.java` (explicit `QUOTATION_ACCEPTED` case), `rules/GateFacts.java` (+ `boolean quotationAccepted`, every constructor call site)
- Modify: operations `infrastructure/CatalogOrderGateway.java` (+ `QuotationStatus quotationStatus(String orderId)`), `infrastructure/SchoolCoreCatalogClient.java`
- Modify: all five `MachineCallerFilter.java` copies (map the route to `CATALOG_TRACKER_CALLER_SERVICE_ACCOUNTS`), `contracts/openapi/orderWorkflowClient.v1.openapi.json` and `workflowConfigurationClient.v1.openapi.json` enums; regenerate clients
- Test: operations `rules/GatesTest` (new cases), `TemplateLoaderTest` (new block and gate parse), a `SchoolCoreCatalogClient` test against a stub server (`quotationStatusParsesResponse`, `quotationStatusFailureThrowsIllegalState`)
- The school-core controller for the route is Task 5 (it needs PR 1's quotation tables).

**Interfaces:**
- Produces: `GateType.QUOTATION_ACCEPTED`, `BlockType.QUOTATION`; `record CatalogOrderGateway.QuotationStatus(String status, boolean accepted)`; `GateFacts.quotationAccepted()`.

- [ ] **Step 1: Write failing tests**: `GatesTest.quotationGateUnmetUntilAccepted` (facts false → failure code `QUOTATION_ACCEPTED`, message per constraints; true → no failure), `TemplateLoaderTest.parsesQuotationBlockAndGate`, and the two client tests.
- [ ] **Step 2: Run; FAIL. Step 3: Implement. Step 4: Run** the tests, `python scripts/check-duplicate-class-drift.py`, `node scripts/generate-openapi-typescript-client.js --check`; PASS. **Commit** `feat(workflow): quotation card, gate and school-core client`.

### Task 2: Evaluate the gate in the engine

**Files:**
- Modify: operations `application/OrderWorkflowService.java` — generalise the `designFilesFor` pre-fetch (L860-875) and the `finish` post-commit refresh (L1581-1602) into one peer-facts fetch that returns the design-file count and quotation acceptance only for gates present on the relevant step(s); `mutate` (L1547-1564) rebuilds `GateFacts` with both; `assemble` (L1604-1702) assumes `false` inside the transaction like the design count.
- Test: `OrderWorkflowServiceIntegrationTest` (new cases, using the existing fake `CatalogOrderGateway`)

**Interfaces:**
- Consumes: Task 1 gateway method and facts field.

- [ ] **Step 1: Write failing tests** on a revision containing the stage (build it with the compiler from Task 3's spec resource, or a test template with the same block and gate): `quotationStageBlocksUntilAccepted` (complete → 409 `GATE_UNMET` with code `QUOTATION_ACCEPTED`; after the fake reports accepted → completes and the next stage activates), `completeReturns503WhenSchoolCoreUnavailable`, `readViewRefreshesQuotationGateAfterCommit` (unmet list empty once accepted), `reopenedDesignRelocksQuotationStage`, `designFilesGateUnchanged` (an existing design-files test still passes).
- [ ] **Step 2: Run; FAIL. Step 3: Implement. Step 4: Run** the new tests and the whole `OrderWorkflowServiceIntegrationTest`; PASS. **Commit** `feat(workflow): enforce the quotation gate`.

### Task 3: The system palette stage in the configurator

**Files:**
- Create: operations `src/main/resources/workflow-configuration/system-stages/QUOTATION_BILLING.json` (the exact stage spec)
- Modify: `configuration/WorkflowConfigurationPolicy.java` (`static boolean quotationStageAllowed(Scope)`; `StepSpec quotationStage()` loaded once from the resource), `configuration/WorkflowConfigurationCompiler.java` (`seed(scope)` inserts the stage at the constrained position for eligible scopes; `compile` treats `sys:QUOTATION_BILLING` as a protected original in eligible scopes and refuses it elsewhere, refuses duplicates and placement before `DESIGNING_ACTIVITY` / `ORDER_DETAILS`), the palette builder behind `/palette` (offer the stage in eligible scopes), and `WorkflowMigrationPlanner` only if needed so an `ADDED` quotation stage is not treated as external evidence
- Test: `WorkflowConfigurationCompilerTest`, `WorkflowPaletteTest`, `WorkflowMigrationPlannerTest`

**Interfaces:**
- Produces: `WorkflowConfigurationCompiler.seed(Scope)` documents that already contain the stage for eligible scopes (Task 4 publishes them).

- [ ] **Step 1: Write failing tests**: `seedInsertsQuotationAfterDesign` (FLIERS: codes order `ORDER_DETAILS, DESIGNING_ACTIVITY, QUOTATION_BILLING, CDR_CONVERSION, …`, 10 stages), `seedInsertsQuotationAfterIntakeForWholesaleNotebooks`, `seedUnchangedForTies` (9 stages, no quotation), `refusesStageInIneligibleScope`, `refusesStageBeforeDesign`, `refusesDuplicateStage`, `refusesChangedQuotationControls` (removing the gate → bad request), `paletteOffersQuotationOnlyInEligibleScopes`, `bootstrapHashesUnchanged` (existing `SHA256SUMS` check still passes).
- [ ] **Step 2: Run; FAIL. Step 3: Implement. Step 4: Run** the configuration test classes; PASS. **Commit** `feat(workflow): quotation stage in configured workflows`.

### Task 4: Ship the stage to new orders

**Files:**
- Create: operations `configuration/ShippedWorkflowRevisionSeeder.java` (runs after `WorkflowBootstrapSeeder`, same startup-transaction style: `aware()`, `app.bypass_rls`), using `WorkflowConfigurationRepository.createOnce` + `publish`
- Test: `ShippedWorkflowRevisionSeederIntegrationTest`

**Interfaces:**
- Consumes: Task 3 seeds; repository `createOnce(UUID, Scope, Document, Protection, long, String)`, `publish(UUID, long, UUID, long, WorkflowConfigurationCompiler)`, `assigned(Scope, null)`.

- [ ] **Step 1: Write failing tests**: `publishesOneRevisionPerEligibleScope` (8 assignments; each revision's codes contain `QUOTATION_BILLING` at the constrained position), `secondRunIsNoOp`, `skipsScopeWithOperatorAssignment`, `concurrentSeedingPublishesOnce` (two threads), `newOrderUsesShippedRevision` (an order placed after seeding has 10 instance steps for FLIERS), `existingOrdersKeepTheirWorkflow` (an order created before seeding keeps 9 steps and its pin).
- [ ] **Step 2: Run; FAIL. Step 3: Implement. Step 4: Run** the seeder test, `WorkflowConfigurationCompilerTest` and `OrderWorkflowServiceIntegrationTest`; PASS. **Commit** `feat(workflow): ship the quotation stage to new orders`.

### Task 5: School-core status route, frontend card, configurator and labels

Runs after PR 1 is merged into `dev` and this branch is rebased onto it.

**Files:**
- Create: school-core `api/internal/CatalogQuotationMachineController.java`; modify `CatalogOrderQuotationService` (PR 1) with `Map<String,Object> machineStatus(String orderId)` (bypass RLS inside its read-only transaction, 404 for unknown order)
- Modify: `scripts/audit-service-authorization-boundaries.ps1` (`$iamOnlyControllerContracts`), `scripts/tests/service_authorization_machine_proof_test.py`; regenerate `services/api-gateway/api-route-inventory.json`
- Test: school-core `CatalogQuotationMachineControllerTest.returnsStatusAndAccepted` (ACCEPTED → accepted true; INVOICED → true; SENT → false; none → status null, accepted false; unknown order → 404)
- Modify: `frontend/src/features/orders/workflow/blocks/Block.tsx` (case `QUOTATION` renders `QuotationPanel` from `features/catalog/quotation/QuotationPanel` with the order's id and category; `onChanged` refreshes the runtime so the gate list updates), `StageIcon.tsx` (ensure `Receipt`), `frontend/src/pages/workspace/panels/AdminOrdersPanel.tsx` L17 (add `QUOTATION_BILLING` to the processing codes), `features/orders/vendors/codes.ts` (labels stop stating a step count), generated client types
- Test: `frontend/src/features/orders/workflow/workflow.test.tsx` (new case `rendersQuotationCardAndUnmetGate`), configurator test `offersQuotationStage`

- [ ] **Step 1: Write failing tests. Step 2: Run; FAIL. Step 3: Implement. Step 4: Run** the school-core controller test, the two frontend test files, `npx --no-install tsc --noEmit -p frontend`, `python -m unittest scripts.tests.service_authorization_machine_proof_test`, `node scripts/generate-api-route-inventory.js --check`; PASS. **Commit** `feat: quotation status route and stage card`.

### Task 6: Documentation and whole-PR checks

**Files:**
- Modify: `docs/codebase/workflow-configurator.md`, `docs/codebase/operations.md` (gate list), `docs/product/quotation-billing.md` (stage section), `docs/codebase/INDEX.md`

- [ ] **Step 1: Write the docs. Step 2: Run** `.\mvnw.cmd -f services/operations-service/pom.xml clean test`, school-core focused tests, full frontend Vitest, and the static checks from Task 1; PASS. **Step 3: Commit** `docs: quotation stage`.
