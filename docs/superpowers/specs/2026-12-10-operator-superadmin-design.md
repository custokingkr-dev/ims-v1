# Operator Superadmin and notebook workflow corrections

Status: approved by the user on 2026-12-10 ("proceed"); implementation in progress.

Reviewed source: `007d81a858d0f60818bab346e2033057439d4c2d` on `dev`. The unrelated pre-existing `.vscode/settings.json` edit remains local. Orientation: [codebase index](../../codebase/INDEX.md).

## Requirements and intent

The [requirements document](https://docs.google.com/document/d/1x_x71765zkNGhFNrlfXSmb6uNSOVRilBy_tYwW9ALg0/edit) was read as text and HTML, including its three screenshots, on 2026-12-10. It requests an Operator Superadmin responsible for operational administration, transfer of student import/export and workflow setup, compact order numbers, hiding zero-count notebook sizes, and correct Production Planning book/page quantities.

The user explicitly clarified **Entire Workspace**: Superadmin must see only Order approvals, All orders and Order workflows. This applies across all navigation sections, including Schools, Urgent Procurement and Analytics.

The remaining details below are implementation proposals, not additional requirements claimed to have been agreed.

## Approach

Use a distinct `OPERATOR_SUPERADMIN` platform role and explicit permissions at the gateway and owning services. `SUPERADMIN` becomes a bounded order role. Reuse the existing React workspace, Identity RBAC, authenticated user context and owner APIs.

The alternatives do not meet the role boundary: hiding navigation leaves existing direct APIs usable, and treating the new role as an alias for the current unconditional Superadmin bypass makes future restrictions ineffective. Do not globally replace Superadmin checks with a union of both roles; distinguish platform scope, setup authority and order decision authority.

This is a cross-service authorization change plus notebook corrections, implemented as one coordinated feature with separately reviewable commits. No new frontend framework or authorization library is needed.

## Role and capability matrix

| Area | Superadmin | Operator Superadmin | Existing school/operator roles |
| --- | --- | --- | --- |
| Order approvals | Cross-school read, approve and reject | Cross-school read, approve and reject | Preserve existing school/operator scope |
| All orders | Cross-school list/detail and existing order-management actions supported there | Same, including operational administration | Preserve assigned scopes |
| Order workflows | Cross-school read and actions on an existing order, including existing approval/sign-off/assignment behavior | Same | Preserve scoped read/action/claim rules |
| Workflow setup | Denied, including direct APIs | Exclusive setup authority: templates/SLA settings, designer/vendor directories, group-link configuration/import and operator assignments | Ordinary operators may read contacts/groups/options needed to work their assigned orders, but cannot administer setup |
| Student photo import and student data/photo export | Denied | Cross-school operational access, subject to existing module, consent, storage and export safeguards | Remove these two operational tabs/capabilities from ordinary OPERATIONS; school-admin student CSV/XLSX bulk import and other ERP permissions retain their existing policy |
| New order request and invoices | No standalone panels; deny create/invoice APIs outside retained order actions | Full operational access | Preserve current finance/school policies |
| School accounts and school/zone/operator administration | Denied as standalone administration; allow only minimal school/operator lookup data required by retained screens | Operational administration and audited account management | Preserve school/zone boundaries |
| Urgent Procurement | No panel or direct management access | Existing cross-school administration | Preserve school workflow and approval rules |
| ERP activity, invoice analytics and catalog management | Denied | Existing platform features | Preserve existing school access |
| Authentication, own session/logout and necessary order assets | Available as needed for retained features | Available | Preserve existing behavior |

The three retained Superadmin screens must not provide alternate entry points into removed capabilities. For example, All orders must hide/block New order request and invoice creation/editing when the caller lacks those capabilities. Existing order-specific read information may remain visible when necessary to understand an order. Approval retry stage preconditions remain enforced.

Operator Superadmin owns the former platform administration panels and also has the three order panels, making it able to oversee the operator journey end to end. This transfer of all former platform panels follows the user's entire-workspace restriction and was approved with the design.

## Identity, access and data scope

1. Add the new role and its explicit permission grants in a forward-only Identity migration. Replace the broad Superadmin grants with a reviewed allowlist for its three screens. Remove operational import/export grants from OPERATIONS without changing unrelated school roles.
2. Carry the distinct role through account storage, login, refresh, introspection, JWT types, gateway principal normalization and authenticated downstream headers. Current `IdentityAuthService.responseFor` uses `app_users.role` for the primary role as well as assignment-derived permission lists; role changes must keep these consistent.
3. Separate cross-school scope from universal permission bypass. Both platform roles can read eligible orders across schools; only the relevant permissions and domain role checks authorize writes. Operator Superadmin is not a school-scoped OPERATIONS assignment and must not acquire access through fabricated `operatorSchools` values.
4. Replace affected literal role gates and unconditional bypasses in Identity, School Core, Operations, Platform and Billing. Review database context/RLS and gateway checks alongside controllers and service rules. Do not broaden unrelated school, category or machine-caller privileges.
5. Introspection must enforce the new effective policy even for sessions issued before the change. Revoke sessions when the primary role is changed. Denial must occur before a write, export job or storage operation is created.
6. Setup mutations require the new role and the specific permission. Superadmin and ordinary operators receive 403, including through compatibility aliases. Reads needed for order execution remain available to the appropriate retained roles without opening setup mutation.
7. Retain service credentials, machine-route caller checks, audit actor stamping, module entitlements, owner row locks and existing approval preconditions.

Enforce the Superadmin feature boundary even where permission codes are shared. Giving `school:read` or `report:read` for a necessary order lookup must not open school administration, ERP reports or generic procurement approvals. Use narrow order-support reads and domain authorization, including aliases; limit lookup responses to the data those screens need. A stale permission list or extra assignment must not restore removed authority to a principal whose effective primary role is `SUPERADMIN`.

### Account creation and activation

Provide audited provisioning for a platform `OPERATOR_SUPERADMIN` account, with unique normalized email, existing password validation/hash handling, no school/zone binding, matching primary role and active platform assignment. Existing operator management must not allow an ordinary operator to promote itself or assign platform roles through a school-scoped endpoint.

Do not silently convert existing Superadmins, assign the new role to everyone or embed a password in a migration. Initial activation needs one explicitly designated account. Prepare a bounded operator bootstrap command with a dry-run that identifies exactly the proposed account/assignment changes, validates current role/state and records the actor/reason. The operator selects an exact account before rollout, deploys the coordinated migration and owner policies, then applies the guarded activation. The user delegated dev test-account selection on 2026-12-10; account ID 1 and its exact assignment/version were verified and dry-run validation rolled back. Account selection is a release prerequisite, not a blocker to implementing and testing with synthetic identities.

## Workspace behavior

- Add `OPERATOR_SUPERADMIN` to the typed role model and role label. Give it its own navigation and platform bootstrap behavior without requiring a school assignment.
- Superadmin navigation is exactly `orders`, `sa-all-orders`, `nb-work`; default to Order approvals. Removed deep links must resolve to an allowed panel, and removed panel components must not mount or issue their data requests.
- Operator Superadmin gets the transferred platform sections and the order screens; default to the workflow worklist. Imports and exports select a school explicitly.
- Replace uses of the broad `isPlatformAdmin` flag where authority differs. Shared platform layout/scope may be reused, but capability checks control panel mounts, buttons, loaders and API calls.
- Match current workspace styling and components. No visual redesign or unrelated layout work is part of this request.

## Compact order numbers

Required user-facing format: `NB-SCS_HYD-2612100010`, equivalent to the old `NB-SCS_HYD-26-12-10-0010`. CK IDs remain the stable entity keys. Preserve the placement date in the school's timezone, the existing per-item/calendar-year counter, minimum four-digit serial and widening beyond 9999.

Proposed compatibility policy:

- New placements mint and store the compact format.
- Existing application-generated order numbers display in compact form across order lists, details, workflow summaries and generated order references, including the example in the requirements.
- Resolve both legacy and compact pasted numbers to the same CK ID, including case/whitespace normalization and valid-date checks. Apply the same compatibility in search and deep links.
- Preserve already-stored immutable historical numbers and audit text. Normalize their public representation and lookups rather than disabling the catalog immutability trigger or rewriting historical orders, workflow snapshots and reports. Free-text notes are not rewritten.
- Reject malformed numbers and ensure the compact/legacy equivalence is unambiguous. Do not reset or renumber counters.

The user approved this compatibility policy with the design. Source: `OrderNumbers.format`, `OrderNumberAllocator.mint`, frontend `parseOrderNumber`, and catalog migration V37's immutability trigger.

## Notebook display and Production Planning

Verified current implementation: `SummaryRow.QuantityTiles` renders every notebook size, and both `TitleCardQuantitiesBlock` and `SavedTitleCardsBlock` render every returned row. `CatalogOrderFormService.trackerSummary` includes source `bookCount` and `pageCount`, but the notebook Production Planning template shows only the aggregate title-card block. The document's screenshots show differing Long counts; they do not establish the cause of that mismatch or whether both screenshots show the same order.

1. Reproduce the discrepancy using saved order lines and workflow summary output before claiming a numerical bug or changing calculations. Use deterministic fixtures for all selected sizes, multiple rulings/page counts, and zero-count entries; only use hosted reads scoped to the referenced order if needed.
2. Expose the placed notebook line specifications in Production Planning: size, ruling/type, pages per book and number of books from the persisted order. Keep pages per book separate from book quantity and title-card print sheets.
3. Derive totals, size tiles and title-card calculations from the same persisted placed lines. Fix any confirmed inconsistent mapping, stale source or classification; record the actual reproduced cause.
4. Hide zero-count notebook size tiles and zero-notebook title-card rows in both planning and later saved-quantity views. Retain total/progress/estimated-completion information and positive unmatched sizes.
5. Preserve the existing agreed sheet/wastage formula: King/Jumbo King and Long use `ceil(books / 8) + 13`, Jumbo Long and FA use `ceil(books / 4) + 25`, with zero sheets for zero books. Do not substitute page counts into these formulas or merge different placed line specifications in the source line table.

## Source map

| Concern | Entry points to verify during implementation |
| --- | --- |
| Identity roles/permissions | `services/identity-service/src/main/resources/db/migration/V4__seed_default_rbac_permissions.sql`, V5/V6/V7/V12; `IdentityAuthService.responseFor`; `RbacReadRepository`; `IdentityUserProvisioningRepository`; Identity `TenantContext` and `TenantScope` |
| Gateway | `services/api-gateway/authentication.js`, `routing.js`, `transport.js`, principal/header handling and `policy-modules.test.js` |
| Workspace | `frontend/src/types/auth.ts`; `pages/workspace/config.ts`; `useWorkspaceNavigation`; `useWorkspaceBootstrap`; `WorkspacePanels`; `SupplyOrdersPanels`; `contexts/AuthContext.tsx` |
| Workflow authorization | Operations `OrderWorkflowAccess.role/requireScope`, `OrderWorkflowService`, `application/orderworkflow/rules/Role`, workflow settings/vendor/operator directory callers |
| Student operations | School Core `PhotoImportService.requireAccess`, `StudentExportController`, `TenantScope`; Identity photo-import/export grants |
| Numbering | School Core `catalog/domain/OrderNumbers`, `persistence/OrderNumberAllocator`; catalog V37; frontend `features/orders/shared/orderLabel.ts`; Operations/Platform order-number snapshots and presentation |
| Notebook quantities | School Core `CatalogOrderFormService.trackerSummary/quantities/titleCards`, `TitleCardQuantities.compute`; Operations `workflow-templates/NOTEBOOK_ORDER_TRACKER.json`; frontend workflow `SummaryRow`, `blocks/QuantityBlocks`, summary adapter/types |

## Validation and acceptance

Use failing-before/passing-after regressions for authorization and quantity/number changes. Run the smallest relevant selections first, then complete affected service checks before publishing.

- Identity: migration with exact role grants; login/introspection/refresh for both platform roles; role change/session invalidation; platform provisioning; denied school-scoped escalation; no implicit account conversion.
- Gateway and service tests: positive new-role requests and Superadmin/ordinary-operator denials for every transferred feature family and relevant alias. Include forged headers, stale permissions and no-side-effect assertions.
- Operations: both platform roles work an existing order; only Operator Superadmin changes setup; ordinary operators retain school/category/assignee restrictions. Preserve approval retry conflicts and ownership checks.
- Frontend: exact three-item Superadmin navigation, deep-link denial, no removed-panel requests, new role bootstrap without a school, transferred tabs/buttons, and no invoice/create/setup bypass from retained screens. Verify with authenticated browser tests using both platform identities.
- Numbers: new compact format, legacy and compact lookups/deep links/search, invalid dates, year/timezone boundary, counter widening, concurrency and unchanged CK IDs/immutable history.
- Notebook: mixed sizes and page counts, positive/unmatched quantities, hidden zero sizes, source line count/page readback and existing sheet formula. Compare header, planning and saved views against the same fixture.
- Database access: runtime-role/RLS integration for cross-school order access and denial of unrelated actions; forward migration compatibility; no generic role bypass introduced.
- Run generated route/client checks if API shapes change, relevant build/tests and dependency audit if package files change. Update affected codebase notes and their reviewed baseline with observed commands/results.

No product code or tests have been changed or run for this design yet. The prior codebase guide's test counts are historical evidence, not verification of this new role.

An independent builder review read this design and checked the current navigation, order actions, workflow access and notebook quantity implementation. It reported no important unanswered planning questions. The user subsequently approved the access matrix and compatibility policy with "proceed".

## Rollout and boundaries

Prepare migration, service and frontend changes with a documented compatibility order. Legacy services that still treat Superadmin as unrestricted must be drained before claiming the reduced role policy is enforced. Do not expose a new-role session to an incompatible owner or claim safe mixed-revision behavior without tests. A broad legacy rollback would reopen removed Superadmin capabilities, so require coordinated rollback or a compatible policy build.

Dev remains the release target under the existing session preference. Account activation and hosted acceptance use explicitly designated or synthetic identities; no existing account is promoted by inference. The activation runbook must identify the named operator administrator before removing the last administrative path. Production promotion is outside the current authorization.

Implementation details left to the builder: names of capability helpers, exact test selectors, internal factoring, and additive response fields needed to expose persisted notebook lines. Changes to product scope, retrospective stored-number rewrites, or implicit promotion of existing users are not builder choices.
