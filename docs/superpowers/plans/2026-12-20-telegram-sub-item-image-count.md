# Telegram "Nth image per Sub Item" Implementation Plan

**Status:** Tasks 1 to 5 and the documentation are implemented on the branch. Nothing is merged or deployed, so the rollout steps in Task 6 are still open.
**Branch:** `feat/telegram-sub-item-image-count`, from dev `a2213e01e6018c9f85814c057c7c5503770fdc68`.

**Goal:** an Operator Superadmin can set a Telegram rule that fires when the 4th design image is uploaded for any one Sub Item of an order. Replacement images count towards the 4.
**Architecture:** School Core adds the per-Sub-Item upload number to the event it already emits. Platform rules gain a scope that selects which number to compare. The notebook uploader records which Sub Item a file belongs to. No new service, endpoint or migration.
**Tech stack:** existing Java/Spring/JdbcClient/PostgreSQL, React/TypeScript and the Telegram automation queue. No new dependencies.
**Supersedes:** the per-order count in `docs/superpowers/specs/2026-12-15-design-history-telegram-rules-design.md` (lines 13 and 94), for rules that choose the new scope only.

## Why the rule alone is not enough

1. **The count is per order today.** `CatalogAutomationOccurrences.image` increments counters on `catalog_orders`, and `TelegramAutomationRules.matches` compares them with `nthUpload`.
2. **Notebook uploads do not say which Sub Item they are for.** Designing Activity (`DesignFilesBlock`) posts to `/assets`, which has no `lineKey` parameter. A per-Sub-Item rule would never fire for these files.
3. **An order holds at most 4 current design files** (`DesignDraftRules.MAX_FILES`). With two or more Sub Items, one Sub Item can only reach 4 by taking every slot or through replacements.

Tasks 1 to 3 fix the first point, Task 4 the second and Task 5 the third.

## Behaviour after the change

| Case | Result |
|---|---|
| 4th image on Sub Item 1 | One message for Sub Item 1 |
| Later, 4th image on Sub Item 2 | A second message, for Sub Item 2 |
| 5th image on the same Sub Item | Nothing |
| Replace an image, or remove one and upload another | The new image counts; the old one still counts |
| Same file again, or a retried request | Not counted |
| PDF or CDR, or a school upload | Not counted |
| Shared artwork (no Sub Item) | Never matches a Sub Item rule; still counts for order-wide rules |
| Operator Superadmin upload | Counts only if the rule includes admin uploads |
| 4th image while the order is still a draft | No message; `OrderAutomationPolicy` suppresses drafts today |
| Rules that already exist | Unchanged: they stay order-wide |

Files already uploaded without a Sub Item stay shared and are not counted. Files already attached to a Sub Item by Operations count if `uploaded_role` was recorded (catalogue V46 onwards).

## File limit decision

The SOP set 4 files and 25 MB in total per order (`docs/product/item-order-workflows-sop-v1.md`, D26 and D45). On 2026-12-20 the product owner approved **4 current files per Sub Item, with the 25 MB order total unchanged**. Shared artwork is its own group of 4.

## Design decisions

- **Derive the count; do not store it.** Count retained rows in `catalog_order_assets` inside the upload transaction, under the existing order row lock. Originals are never deleted, so replacements and removals count correctly. A counter on `catalog_order_lines` would be lost, because draft edits delete and reinsert those rows (`CatalogOrderFormService`, line 231).
- **Missing scope means order-wide.** Published rule versions are immutable JSON without this field. `uploadScope` must be a nullable `String`, not a primitive: a missing primitive record component fails to deserialize under the installed Jackson 3.1.7.
- **New event fields are omitted when null.** Platform fingerprints the serialized event and returns 409 if a redelivery differs. `@JsonInclude(NON_NULL)` keeps fingerprints of already captured events the same.
- **Use the existing `/design-revisions` endpoint for Sub Item uploads.** It already accepts `lineKey` for `DESIGN_DRAFT` and needs no API change.

## Shared interfaces

`order.automation.v1` payload, for `OPERATIONS_IMAGE_UPLOADED` only. Both fields are absent for shared artwork:

```
subItemUploadNumber            Operations images on this Sub Item, including this one
subItemUploadNumberWithAdmins  the same, plus Operator Superadmin images
```

Telegram rule, on create, edit, preview and read:

```
uploadScope: "ORDER" | "SUB_ITEM" | null     null or missing = ORDER
```

The API default is `ORDER`. The portal form defaults new image rules to `SUB_ITEM`.

## Constraints

- Follow `AGENTS.md`: read callers and tests before editing, and report the command and observed result of each check.
- Run Maven from an isolated source snapshot (`git archive`), not the primary target; the VS Code Java builder can overwrite it.
- Dev only. Do not change live Telegram settings or recipients during acceptance, and keep the bot token out of source, logs and screenshots.

## Task 1: School Core emits the per-Sub-Item number

**Files:** `services/school-core-service/src/main/java/com/custoking/ims/schoolcoreservice/persistence/CatalogAutomationOccurrences.java` and `CatalogOrderFormService.java` (call at line 644).
**Tests:** `CatalogDesignRevisionIntegrationTest`.

- [x] Add failing tests:
  - Interleaved uploads to two Sub Items give each its own 1, 2, 3, 4 while `uploadNumber` keeps counting across the order.
  - A replacement counts, and so does remove then upload. A no-op, retry or rolled-back upload does not.
  - An admin upload raises only the admin-inclusive number. PDFs and files with no `uploaded_role` do not count.
  - A shared upload carries neither new field.
  - Two concurrent uploads to one Sub Item produce one event with number 4.
- [x] Pass `association` (the line key) into `image(...)` and add the counts after the order counters are updated:

```sql
SELECT count(*) FILTER (WHERE upper(uploaded_role)='OPERATIONS') AS ops, count(*) AS with_admins
FROM catalog.catalog_order_assets
WHERE order_id=:id AND line_key=:key
  AND asset_kind IN ('DESIGN','DESIGN_DRAFT','PRINT_REFERENCE')
  AND content_type IN ('image/png','image/jpeg','image/webp')
  AND upper(uploaded_role) IN ('OPERATIONS','OPERATOR_SUPERADMIN')
```

- [x] Run `./mvnw.cmd -o -f services/school-core-service/pom.xml "-Dtest=CatalogDesignRevisionIntegrationTest,NotebookTrackerIntegrationTest" test`.

## Task 2: Platform matches on the chosen scope

**Files**, under `services/platform-service/src/main/java/com/custoking/ims/platformservice/`:

- `application/telegram/TelegramAutomation.java`
- `application/telegram/TelegramAutomationRules.java`
- `application/telegram/TelegramAutomations.java`
- `persistence/TelegramAutomationRepository.java`

**Tests:** `TelegramAutomationRulesTest`, `TelegramAutomationsTest`, `TelegramAutomationRepositoryIntegrationTest`, and the `Event` constructor call in `OperationsAutomationPolicyClientTest`.

- [x] Add failing tests:
  - A `SUB_ITEM` rule matches only when that Sub Item's number is exactly 4; order number 4 alone does not match.
  - A shared upload never matches a `SUB_ITEM` rule.
  - The admin filter selects the admin-inclusive number.
  - A stored rule with no `uploadScope` still behaves as order-wide.
  - Two Sub Items each reaching 4 create two pieces of work, and redelivery creates none.
  - An event captured without the new fields has the same fingerprint after the change.
  - An unknown scope is rejected.
- [x] Add `String uploadScope` after `nthUpload` in `Change` and `Rule`. Append the two nullable `Long` fields to `Event`, each with `@JsonInclude(NON_NULL)`.
- [x] In `validate(Change)`, default a missing scope to `ORDER` for image rules, and store null for other triggers.
- [x] Use one helper for both `matches` and the `{upload_number}` field in `render`, so the message always shows the number that matched:

```java
private static Long ordinal(Rule r, Event e) {
    if ("SUB_ITEM".equals(r.uploadScope()))
        return r.includeAdmins() ? e.subItemUploadNumberWithAdmins() : e.subItemUploadNumber();
    return r.includeAdmins() ? e.uploadNumberWithAdmins() : e.uploadNumber();
}
```

- [x] Preview: fill the new fields in `previewEvent`, carry them through the `Event` copy in `TelegramAutomations.preview`, change the sample Sub Item from `"1"` to `"Sub Item 1"`, and update the tracking note to cover both scopes.
- [x] Run `./mvnw.cmd -o -f services/platform-service/pom.xml "-Dtest=TelegramAutomation*Test,OperationsAutomationPolicyClientTest" test`.

## Task 3: Contract and rule form

**Files:** `contracts/openapi/telegramClient.v1.openapi.json`, generated `frontend/src/generated/telegramClient.ts`, `frontend/src/features/telegram/automationApi.ts` and `Automations.tsx`.
**Tests:** `Automations.test.tsx`, `frontend/e2e/telegram-automations.spec.ts`.

- [x] Add optional, nullable `uploadScope` to `TelegramAutomationChange` and `TelegramAutomationRule`, then regenerate with `node scripts/generate-openapi-typescript-client.js`.
- [x] Add a **Count images** choice next to **Upload number**: "For each Sub Item" (default for new rules) or "Across the whole order".
- [x] `readAutomation` reads a missing scope as `ORDER`. Editing an older rule must show and save "Across the whole order" unless the user changes it; add a test for this.
- [x] Show the scope in the rules list, for example "Upload 4 per Sub Item". Under the choice, say that shared artwork is not counted per Sub Item.
- [x] Run the generator with `--check`, `npx vitest run src/features/telegram`, and the Telegram automations browser test.

## Task 4: Notebook uploads record their Sub Item

**Files**, under `frontend/src/features/orders/workflow/`: `blocks/DesignFilesBlock.tsx`, `DesignManagement.tsx`, `api.ts`; reuse `designRevisionApi.ts`.
**Tests:** `workflow.test.tsx`, `DesignManagement.test.tsx`, `blocks/LatestDesignBlock.test.tsx`, `revision-api.test.ts`, `frontend/e2e/order-workflows.spec.ts`.

- [x] In Designing Activity, add a required **Design for** choice listing each Sub Item and "Shared order artwork". Load the Sub Items with `readRevisionOrder(orderId, 'DESIGN_DRAFT')`. Preselect when there is only one Sub Item; otherwise keep Upload disabled until the user chooses.
- [x] Give `uploadDesignFile` an optional `lineKey`:
  - Without it, keep the current `/assets` call.
  - With it, call `readRevisionOrder` and then `saveDesignRevision`, with a new `requestId`, the captured workflow revision and the reason "Added in Designing Activity".
  - Read the order again before each file, because every upload raises the order version by one.
- [x] Keep the current one-by-one upload, the stop on conflict, and the server's refusal text.
- [x] Show the Sub Item, or "Shared", beside each listed file.
- [x] In `DesignRevisionDialog`, stop preselecting "Shared order artwork" when adding a design; require a choice using the same preselection rule. Replacements keep their original Sub Item, and production tracks (`allowedLineKeys`) are unchanged.
- [x] If the Sub Items cannot be loaded, show the error with a retry. Do not fall back to a shared upload.
- [x] Run `npm ci`, `npx vitest run src/features/orders`, `npm run build`, and the order workflow browser test.

## Task 5: File limit per Sub Item

**Files:** `DesignDraftRules.java`, `CatalogOrderFormService.java` (lines 618-622), `designFiles.ts`, `DesignFilesBlock.tsx`, and the SOP (D26, D45 and the caption at line 486).
**Tests:** `DesignDraftRulesTest`, `NotebookTrackerIntegrationTest`, `model.test.tsx`, `designFiles.test.ts`, `workflow.test.tsx`.

- [x] Count current files in the same group, and keep the byte total across the order:

```sql
SELECT count(*) FILTER (WHERE line_key IS NOT DISTINCT FROM CAST(:line AS uuid)) AS files,
       coalesce(sum(size_bytes),0) AS bytes
FROM catalog.catalog_order_assets
WHERE order_id=:id AND asset_kind='DESIGN_DRAFT' AND superseded_at IS NULL
```

- [x] Reword the refusal and caption to "Up to 4 files per Sub Item · 25 MB in total". Show usage for the selected Sub Item.
- [x] Test a 5th file on one Sub Item (refused), a 1st file on another (accepted), shared files as their own group, and the 25 MB total across Sub Items.
- [x] Record the changed decision in the SOP instead of silently rewriting D26 and D45.

## Task 6: Documentation, rollout and dev acceptance

- [x] Update `docs/codebase/design-history-telegram-automations.md`, `docs/codebase/INDEX.md`, `docs/runbooks/telegram-operations.md` and `docs/tutorials/telegram-operations.md`. Add a superseding note to the 2026-12-15 spec.
- [ ] Deploy to dev. `scripts/invoke-clouddeploy-release.ps1` releases the frontend, then School Core, then Platform.
- [ ] **Create or edit Sub Item rules only after the new Platform revision is live.** An older Platform ignores `uploadScope` and saves the rule as order-wide.
- [ ] Accept with synthetic orders in Dry run:
  - A notebook with two Sub Items, with four images on each, produces two History entries.
  - Repeat with a replacement as the 4th image.
  - A 5th image adds nothing.
- [ ] With the owner's approval, set up these four rules. Each uses the same single group as its only destination and no recipient roles:

| Rule | Trigger | Settings |
|---|---|---|
| Order placed | Order placed | All categories |
| 4th design image | Operations image upload | Upload 4, per Sub Item, category `NOTEBOOKS` |
| Estimated completion breached | Estimated Completion overdue | All categories |
| Order completed | Order completed | All categories |

Decide at setup whether Operator Superadmin uploads count towards the 4. The default is Operations uploads only.

**Rollback:** disable `SUB_ITEM` rules before rolling Platform back; the older version would treat them as order-wide. Rolling back School Core or the frontend is safe, but Sub Item rules stop matching.

## Review focus

1. Existing order-wide rules and captured events behave exactly as before.
2. Concurrent or retried 4th uploads on one Sub Item create one event and one message per rule and destination.
3. No upload path silently records a Sub Item design as shared.
4. An event captured by the old Platform and redelivered after the upgrade can conflict on fingerprint if School Core already sent the new fields. This needs a crash between capture and acknowledgement during the rollout; check for a stuck inbox row afterwards.

## Evidence gathered before implementation

Checked on 2026-12-20 in an isolated snapshot of `a2213e01`:

- **Platform baseline passed (16 tests):** `TelegramAutomationRulesTest` and `TelegramAutomationRepositoryIntegrationTest`.
- **School Core baseline plus a temporary probe passed (20 tests).** The probe used a placed notebook:
  - The order number reached 4 while Sub Item 1 had only 3 images.
  - The next Sub Item 1 image was refused by the 4-file limit.
  - After one removal and a new upload, the Sub Item count was 4 and the order number 5.
- **A second probe passed:** `reviseDesign` accepts `DESIGN_DRAFT` with a Sub Item on a placed notebook and raises the order version by one per upload.
- **Jackson 3.1.7 was checked directly** for the missing-field, unknown-field and null-omission behaviour above.

## Execution record

Run on 2026-12-20 against the working tree just before it was committed. Java ran from an isolated snapshot whose service files match the working tree.

- **School Core, full suite:** 1,383 tests, 0 failures, 1 skipped (`CatalogOrderAssetStorageTest`, not changed here).
- **Platform, full suite:** run three times on this branch. The second and third runs passed all 768 tests. The first had 3 failures, all in `Msg91BroadcastReportHttpIntegrationTest`: dropped connections had not freed their slots within the roughly one second that `onlyTwoActiveEmailBodiesAreAllowedAndDisconnectReleasesBoth` allows, and two other tests in the class then also got 503.
  - That class does not use the Telegram code. Alone, it passed 3 of 3 times on this branch and on `a2213e01`, and it also passed in two full runs on `a2213e01`.
  - It looks like a timing failure, but it was not reproduced on the original code, so the cause is not proven. Watch for it in CI.
  - The two full runs on `a2213e01` had 3 unrelated errors, because that snapshot held only part of the repository.
- **Frontend:** 1,205 unit tests, type check and production build pass.
- **Browser, against the built bundle:** all 95 tests in ten related specs pass across two runs. The first run had one failure, in the new phone-width test; after that test was corrected, the order-workflow and Telegram specs were run again and passed.
- **Contracts:** generated client and route inventory are current; 32 contract tests pass.
- **Added beyond the plan:** a test that an operator limited to one item can read the Sub Items and upload under one.
- **Found, not fixed:** at 375px the existing "Open … Group Chat" button makes the workflow page scroll sideways. The new test checks only the upload card.

Not run: Operations tests (no Operations code changed), the remaining browser specs, CI, and anything hosted. No real Telegram message was sent.
