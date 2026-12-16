# Client reference review: Medal, Trophy and Tie AutoSync

[Index](INDEX.md) · [Current ordering](frontend-orders.md) · [Current configurable workflows](workflow-configurator.md) · [Design history and Telegram](design-history-telegram-automations.md)

Reviewed **16 December 2026**, against repository commit **`0606cea0f7d0055df9bc4a293af698057170415b`**. This is an analysis of client-supplied implementations, not authorization to adopt their rules or a claim that these workflows are deployed. No application code, deployment, shared data or messaging configuration was changed. Existing `.vscode/settings.json`, the audit paragraph in `INDEX.md` and `docs/audits/` were preserved.

## Inputs and source identity

The initial package review inventoried 28 files: three Python servers, three HTML applications, three Excel samples, nine CSVs, seven READMEs and three Windows launchers. The two separately supplied workbooks are reviewed in [Additional client workbooks](#additional-client-workbooks); 30 supplied files have now been inventoried. Sources are outside the repository under these exact inner directories:

| Reference name used below | Original directory |
| --- | --- |
| Medal | `C:/Users/Shubham-Work/Downloads/Custoking_Medal_AutoSync/Custoking_Medal_AutoSync` |
| Trophy | `C:/Users/Shubham-Work/Downloads/Custoking_Trophy_AutoSync (1)/Custoking_Trophy_AutoSync` |
| Tie | `C:/Users/Shubham-Work/Downloads/Custoking_Tie_AutoSync3/Custoking_Tie_AutoSync` |

Each source reference below is relative to the corresponding directory. A later session must verify those external inputs still exist and match, rather than assume this note describes replacement copies. Private manifests, disposable copies, checks and screenshots are under ignored `artifacts/client-autosync-review-2026-12-16/`; those inputs and artifacts are not committed with this note.

| Reference | `custoking_server.py` SHA256 | `index.html` SHA256 |
| --- | --- | --- |
| Medal | `9fe1b162dd9f61bc87fbd8a3c81a420c90746d76df189a05d409b2c9e2a63399` | `16927383e4399cfe6a3a38ce4a108a609da022e5dc6d2113e5b530be0d6b51c4` |
| Trophy | `c35dff270f7bda683d9635a4298aec599c52de0abc8e203b8bba87607f3a2fd1` | `1677b82c2e098c598de944e501b71fb32956b03d69da9655b0ad65207a34a336` |
| Tie | `29e57ca1dc95b914b92597fe98bb5248538ba9aae92e1ef04251b99862788601` | `7a144d3078b2a25e20b28f3669dbc41be88700ca7c43280a88d8757087c341e3` |

Workbook hashes are recorded in `input-manifest.json`: Medal `f9657540b174944d6d8943e482aa2839d9d28ab6f9a0dcaaa81afe7f6722cce5`; Trophy `9699eee8cb18250e6345e00e0f72f8f0846f5a03ce055f91bba8caf6b6164802`; Tie `7ca8bbe420022556fa7fb7ba085f347487609faa5d7655e4ef1f2048c1c729bc`.

## What the three implementations are

They are standalone Windows/local workflow prototypes: a single HTML/CSS/JavaScript page and a Python standard-library HTTP server, with `openpyxl` for reading Excel. There is no React build, central application database, user directory, authenticated role enforcement or connection to this repository's APIs in the supplied code. The header's named Operations user is static page content.

`start_custoking.bat` changes into its own directory, checks for `openpyxl`, installs it with unpinned `pip install openpyxl` if absent, then runs `custoking_server.py`. The READMEs ask for Python 3.10+. `main()` binds only `127.0.0.1`: Medal **8767**, Trophy **8766**, Tie **8769**. They are not hosted/public deployments. Review used ephemeral localhost ports on copies, not those original folders/ports.

### Shared execution order

1. `index.html` loads prior browser state and renders the selected stage. Medal uses localStorage key `custokingMedalPrototype`; Trophy `custokingTrophyPrototype`; Tie `custokingTiePrototype`, with separate objects under `store.data` for its three types.
2. `fetchOrderFromBackend` calls **`GET /api/orders`** on initial load and every **30 seconds**, including the browser's currently remembered `orderId` and `school` in the query.
3. `Handler.handle_orders` calls `find_latest_workbook`: choose the most recently modified non-`~$` `.xlsx` directly in `orders/`. This is one selected workbook per server, not an order catalogue or integration that retrieves order uploads from the portal.
4. `parse_workbook` reads `data_only=True`, finds explicit school/order labels in the first 25 rows, and falls back to an early nonempty cell for the school. It scans worksheets until the first matching table. Both header discovery and data reading are limited to the first **300 rows** of that sheet. Repeated matching headers are skipped.
5. Parsed rows are aggregated for totals and ribbon/code/tie-type summaries. `resolve_school_mapping` finds a school code by matching order ID **or** school name in `order_id_mapping.csv`, then finds its group URL in `school_group_chats.csv`.
6. The same GET rewrites `school_orders.csv` with the observed order mapping. The browser replaces its visible row/quantity data and records refresh activity locally. It does not write updated quantities back into Excel.
7. Stage fields, checklist ticks, notes, communication records, approvals, vendor selections and timestamps are saved only to the browser's localStorage. The Python server has no stage/progress persistence API.
8. `canComplete` controls the local completion button; the completion handler appends the stage number and starts the next timestamp. Other stage buttons can inspect/edit forms, including reached/approved forms; navigation alone does not mark a stage complete.

### Files and endpoints

| Endpoint | Actual behavior |
| --- | --- |
| `GET /api/orders` | Read current latest workbook, resolve school/group mapping, rewrite CSV history and return parsed JSON. Missing workbook: 404; parsing failure: 400 with the parser message. |
| `GET /api/orders/download` | Download the exact bytes of whichever workbook is latest when the download occurs. No order ID is required. This is an original workbook download, not a newly generated export/PDF. |
| `GET /api/design-files?orderId=...` | List local files by modification time and number them Version 1, 2, etc. Tie additionally filters by `type`. |
| `POST /api/design-files` | JSON/base64 upload, 25 MiB decoded limit per file. Sanitizes order/file names, adds `_2`, `_3`, etc. for duplicate names, and writes local files. |
| Other GET paths | `SimpleHTTPRequestHandler` serves the working directory, including HTML, CSVs, workbooks and uploaded files. |

Medal/Trophy files go under `uploads/design_activity/<sanitized-order-id>/`. Tie adds `/<type>/`, with uploads exposed in its Satin Designing screen. They are append-style file lists, not revisions associated with a particular Sub Item, uploader identity or exact approval decision. Original duplicate-name files were retained in local checks. The picker lists extensions, but the server does not enforce a type allowlist; a harmless `.html` upload was accepted through the API on copies. No token/login was needed to read a mapping CSV or upload.

### Communication, SLA and other shared controls

- School introduction: enter a name, copy a template to clipboard, open a mapped group URL, and paste/send manually. Vendor and internal approval buttons use a single hardcoded WhatsApp invite URL. Vendor names are hardcoded sample directories; selections are saved for reference and do not filter the directory to selected vendors.
- These packages have **no Telegram integration, bot API, automated WhatsApp delivery, background message scheduler or delivery receipts**. Opening a group is navigation, not evidence a message was sent. No real groups were opened and no messages were sent during review.
- Stage SLAs are hardcoded continuous 24/7 hours. Browser timestamps survive refresh in the same storage context. The estimated completion is first local workflow-start timestamp plus the total SLA; it does not read an order's required-by date or the portal's original placement timestamp.
- Communication is a manually entered call/discussion log. Invoice status is a local selector (`Not initiated`, `Initiated`, `Sent`, `Paid`), not invoice creation, payment collection or reconciliation. Tasks labelled today/tomorrow are predefined text, not a scheduling engine.
- No synchronization between two browser profiles/computers was found: fresh browser contexts showed zero progress for the same workbook while the first context had completed its workflow.

## Medal

Primary source: `custoking_server.py` → `parse_workbook`, `extract_row_images`; `index.html` → `stages`, `orderItemsTable`, `byRibbonTable`, `workspace`, `canComplete`, `bindCenter`.

The table recognizes Category, Medal Image, Ribbon Type, Gold, Silver and Bronze. A matching table needs Gold and at least Silver or Bronze; absent individual quantities become zero. A row remains if at least one medal quantity is positive. Embedded pictures are extracted by anchored row into `medal_images/<workbook-stem>/row_<row>.<extension>`; an HTTP(S) value in the image cell is the fallback. Only one mapped image is retained per row. Ribbon groups aggregate the sum of gold + silver + bronze across matching ribbon text.

Supplied `orders/annual_day_medal_orders.xlsx`, `Sheet1!A3:G9`: **6 item rows, 18 Gold + 18 Silver + 18 Bronze = 54 medals, 5 ribbon types, 6 embedded pictures**. All six pictures extracted and rendered in Chromium. The README identifies these pictures as placeholders. There is no order-ID cell; the first API response uses `annual_day_medal_orders` rather than automatically adopting predefined `MD-2026-0011` from the mapping CSV.

| Stage, in actual execution order | SLA | Main controls and actual completion gate |
| --- | --- | --- |
| 1. Order Details | 2h | Medal/image/ribbon/quantity table, original Excel download, optional PDF/form link, school introduction. No mandatory intake check in `canComplete`. |
| 2. Production Planning | 24h | Availability checkbox per row, overall availability checkbox, medal/ribbon and sticker vendor selections. These do not block completion. |
| 3. Designing | 72h | School/vendor links and multiple local design/sticker proof uploads. No file-presence completion gate. |
| 4. Design Submission for Approval | 4h | Save a valid HTTP(S) final design URL, then submit. Submission flag required to complete. Uploaded files alone are not the submitted approval artifact. |
| 5. Head Approval | 2h | Approve or request changes; cannot approve before submission. Completion requires local `approvalStatus = Approved`. No authenticated approver role. |
| 6. Pre-Print Quality Check | 24h | Three checks: quantity, sticker type, medal type. Completion checks ticks but omits the reviewer-sign-off field displayed as mandatory. |
| 7. Production Followup | 48h | Five checks: stickers printed; medals ready for pasting; stickers ready; pasting complete; packed. None is tested by `canComplete`. |
| 8. Final Approval | 4h | Local Approve/Request changes, comments and prompted approver name. Approved status required. |
| 9. Delivery & Invoicing | 4h | Transport/date/proof and invoice selector. Only local consignment sign-off blocks completion. |

Total **184h = 7 days 16 hours**. The code's leading comment still calls this an eight-stage flow; the actual array/README contain nine. Medal-specific intent: stickers apply to medals, not ribbons.

## Trophy

Primary source: `custoking_server.py` → `parse_workbook`; `index.html` → `stages`, `orderItemsTable`, `byCodeTable`, `workspace`, `canComplete`.

Reads Category, Trophy Code and Quantity; accepts the supplied misspelled **`TOPHY CODE`** header. Requires Category + Quantity headers; an item requires nonblank category and positive numeric quantity. Groups by the literal trimmed trophy code, producing piece totals and row counts per code. The screen labels this as mould/die planning, but the implementation does not establish a physical mould-to-code relationship. It does not extract embedded trophy pictures.

Supplied `orders/annual_day_trophy_orders.xlsx`, `Sheet1!A2:D42`: **39 item rows, 49 pieces, 8 distinct code strings**. The serial sequence skips 33; a repeated header is skipped. This is not 40 imported items. No formula cells were present in any supplied workbook. Trophy-code totals:

| Code | Pieces | Item rows |
| --- | --- | --- |
| 9256-A | 18 | 8 |
| 9256-B | 14 | 14 |
| 9921- C | 4 | 4 |
| 9290-A | 4 | 4 |
| 9775-C | 3 | 3 |
| 9921- B | 2 | 2 |
| 9713-B | 2 | 2 |
| 9045-C | 2 | 2 |

Its **nine stages and SLAs are the same as Medal**, total **184h**. Planning verifies availability per code instead of per medal row; directories are trophy/medal and sticker/printing vendors. QC wording becomes trophy/memento quantity, sticker type and sticker/trophy count; production tracks nameplate/sticker printing, pasting and packing. The same missing planning/reviewer/follow-up gates, stale approved-link state and weak dispatch completion were reproduced for both implementations. Some README wording refers to a retired “Engraving Text & Design Approval” stage; the actual stages are Designing, Design Submission and Head Approval.

## Tie: three independent paths in one dashboard

Primary source: `custoking_server.py` → `canonical_tie_type`, `parse_workbook`; `index.html` → `TYPES`, `store`, `STAGE_BUILDERS`, `canComplete`, `sampleVerificationForm`, `countValidationForm`.

Reads Tie Type + Quantity, with optional size/category and serial. Normalizes recognized aliases into `readymade`, `cotton`, `satin`; recognizes “Sartin” as Satin and applies loose substring fallback. Unknown types are silently skipped if other valid rows remain; all-invalid input returns a parser error. The three tabs have independent completion, timers, vendors, notes and approval fields, with an order-wide quantity summary in each. There is no persisted aggregate order-completion decision across the three paths.

Supplied `orders/annual_day_tie_orders.xlsx`, `Tie Orders!A3:D11`: **8 rows / 456 ties**: Readymade **275** (3 rows), Cotton Stitched **150** (2), Satin **31** (3).

| Type | Stage sequence with hardcoded hours | Total |
| --- | --- | --- |
| Readymade | Order Details 2 → Planning 24 → Tie Procurement 72 → Count Validation 24 → Delivery/Invoicing 4 | **126h / 5d 6h** |
| Cotton Stitched | Order Details 2 → Planning 24 → Fabric Procurement 48 → Embroidery/Cutting 48 → Production Followup 48 → Count Validation 24 → Delivery/Invoicing 4 | **198h / 8d 6h** |
| Satin | Order Details 2 → Planning 24 → Designing 72 → Sample Verification 24 → Production Followup 48 → Count Validation 24 → Delivery/Invoicing 4 | **198h / 8d 6h** |

- Readymade procurement has three enforced checklist ticks: procured, sizes checked, quality checked.
- Cotton enforces fabric procurement, embroidery/cutting and production follow-up checklists.
- Satin Designing offers reference URL/local uploads; sample form offers four checklist ticks, evidence URL and Approved/Changes requested status. The completion gate checks only Approved status, omitting those four ticks and evidence.
- All three count stages enforce three ticks but **do not require a produced count, equality to the ordered count or a validation report**. The UI warns about a mismatch; actual browser walks completed with produced quantity **1** versus 275, 150 and 31.
- All three planning stages allow completion without saved availability or vendor selection. Delivery completion needs only sign-off, just as Medal/Trophy.

## Verified defects and limits in the supplied implementations

These are findings in the client references, not claims about equivalent defects in the portal.

| Finding | Evidence and observed boundary |
| --- | --- |
| Different orders can inherit old identity/progress | All three API checks selected a new latest workbook while honoring old `orderId`/`school` query values. Actual Medal/Trophy browser refresh selected `new-order.xlsx` while retaining the previous order ID and all nine completed stages. Storage keys are per application/type, not per order. |
| Approved final link can change without fresh approval | Medal/Trophy: approve v1, navigate back, save v2; `approvalStatus` remains Approved and `finalDesignSubmitted` remains true. No approval binds an immutable file/version or authenticated user. |
| Displayed “mandatory” checks are not all completion gates | Actual browser walks reproduced unverified planning, QC without reviewer, empty Medal/Trophy follow-up, Satin sample without checks/evidence and Tie count mismatch. Some other checks do block as described above; this is not a claim all validation is absent. |
| Dispatch button stays disabled after saving sign-off | `saveDelivery` saves the state/header but does not rerender the center/button. Leaving and reopening the stage enables completion. Observed for Medal/Trophy; Tie uses the same save-without-center-render pattern. |
| Large/multiple-sheet workbooks are incomplete imports | Source `max_scan = min(ws.max_row, 300)` bounds item processing, not just header search; it breaks after the first matching sheet. Typed reader-boundary fixtures confirmed both limits for all three parsers. No real long or multi-sheet customer workbook was provided. |
| Invalid/summary rows need explicit handling | Tie reader fixture silently omitted a 100-piece Bow Tie row. Trophy reader fixture counted a numeric `TOTAL` row as an extra item. Positive fractional quantities are also accepted by these parsers; no integer-only rule is enforced. |
| Stale/failed refresh is easy to miss | Initial/automatic `fetchOrderFromBackend(false)` catches and logs errors to console without a visible error banner; existing displayed data remains. Mapping fields are updated only when nonblank, so a removed mapping can leave a remembered old group. This latter behavior was source-reviewed, not separately browser-tested. |
| Local file list is not per-item design history | Versions are computed from current modification-time ordering. No Sub Item ID, authenticated uploader, approval-linked revision or immutable metadata is recorded. Medal images belong to Excel rows; other uploaded files are download entries, not the portal's latest-design gallery. |
| Local hosting has no production access boundary | Only loopback is bound, but inside that boundary there is no login/role check or file-type enforcement. Anonymous local API upload and CSV GET both succeeded. The unpinned launcher dependency is also not a reproducible release specification. |
| UI is a workflow reference, not a complete portal | Desktop and 390px views render; measured document width was 390px for all three mobile samples. Long order tables/step bars use inner scrolling. Search filters local stages/current order text, not a remote order list. Some sidebar task/due labels run together visually. No exhaustive accessibility or device audit is claimed. |

## Additional client workbooks

The user subsequently supplied the files below for the same review. They are an order workbook and a form specification, not additional executable implementations. Literal field labels and YES/NO prompts are treated as supplied data; they do not authorize changes to the portal or establish unfilled choices as completed answers. Source bytes were preserved.

| File under `C:/Users/Shubham-Work/Downloads/` | SHA256 | Inspected structure |
| --- | --- | --- |
| `anuuall day trophy orders-FINAL (1).xlsx` | `d2a2dda18eb758991f6f68582420af132011d373fedb2780e1ef79d159b1faed` | One sheet, `Sheet1!A1:E40`; 39 data rows; no formulas, embedded pictures/media parts or data validation. |
| `MEDALS FORM.xlsx` | `61f545af5746644cfccc90b35c85a3d4fe502e1e59d2827695a54a3da694a0ed` | One sheet, `Sheet1!A1:B15`; vertical field/options layout; no formulas, embedded pictures/media parts or data validation. |

### Final Trophy workbook

Columns are **S.NO, CATEGORY, TOPHY CODE, QUANTITY, ONLY STICKER NEEDED**. The misspelled TOPHY header is present in the source and accepted by the supplied parser.

- All 39 category/code/quantity rows equal the corresponding rows from the packaged Trophy sample after its parser's normal text handling. Total remains **49 pieces / eight model-size codes**, with serial 33 absent. The code totals in the Trophy section above remain valid.
- The additional **ONLY STICKER NEEDED** column is a per-row choice. Every supplied row contains **NO** (`E2:E40`). There are no YES rows from which to verify the intended sticker-only production branch.
- The actual Trophy `parse_workbook` returns only `sno`, `category`, `code` and `qty` for each item. It imports the 49 pieces but silently omits the new flag. Its JSON/UI cannot distinguish a later YES row from NO without a change.
- The school-name row and repeated header present in the packaged sample are absent. This file contains no school name, order ID or required-by date. `parse_workbook` returned empty school/order metadata. A direct `resolve_school_mapping(filename-stem, "")` check returned empty school, school code and group link; the supplied mapping files do not resolve this filename as an order ID. The application would need an explicitly supplied order/school context. A previously remembered browser identity is not reliable evidence of the workbook's owner.
- No uploaded-design image is contained in this workbook. This finding concerns these supplied bytes; it does not imply that no separate design file exists elsewhere.

### Medal form specification

This file describes fields to collect rather than a completed medal order:

| Field/range | Actual supplied content |
| --- | --- |
| `A2` | SAMPLE IMAGE label; no embedded image or file link supplied. |
| `B3:B8` | Six ribbon choices: **SARTIN 0.5 INCH; SARTIN 1 INCH; SARTIN 2 INCH; MULTICOLOR 12 MM; MULTICOLOR 16 MM; MULTICOLOR 20 MM**. Preserve the supplied SARTIN spelling when discussing the reference. |
| `A9:A11` | QUANTITY OF GOLD, QUANTITY OF BRONZE, QUANTITY OF SILVER. Corresponding `B9:B11` cells are blank, so no medal quantity total can be calculated. |
| `A12:B14` | Separate ONLY STICKERS NEEDED FOR GOLD / BRONZE / SILVER fields, each containing the literal **YES/NO** prompt. None is a completed selection. |
| `A15:B15` | RIBBON HOOK NEEDED, also the literal **YES/NO** prompt. |

The ribbon entries are ordinary text cells, not an Excel dropdown with a selected answer. No school name, order identity or required-by date is supplied. The Medal sample's 54-piece total and six placeholder pictures belong to the earlier demonstration workbook; they must not be attributed to this blank form.

Running the actual Medal `parse_workbook` on this file returned the expected incompatibility error: **“Could not find a header row with GOLD / SILVER / BRONZE quantity columns in any worksheet.”** Its current parser expects a horizontal table and has no support for this vertical form, per-colour sticker-only flags or a ribbon-hook choice.

### Effect on a future integration

The requirements inventory must retain Trophy's per-item sticker-only choice, Medal's three independent sticker-only choices, ribbon option/width, ribbon-hook choice and an explicit sample/design attachment. The earlier prototype cannot be adopted as the complete form specification because it drops or lacks those fields. Whether sticker-only work changes procurement, quantities, pricing or stages still needs an explicit business rule; these workbooks do not define that behavior.

Private `additional-workbooks.json` records **16 confirmed assertions** from read-only typed workbook inspection, comparison with the original sample, actual client parser/mapping calls, and before/after hashes. No workbook was edited or recalculated. Targeted tracked Java/SQL/TypeScript search for `ONLY_STICKER`, `STICKER_ONLY`, `RIBBON_HOOK`, `stickerOnly`, `ribbonHook` and `SARTIN` returned no matches; this is source evidence, not a read of live/custom category configuration. The earlier 83 assertions remain separately recorded and were not rerun unnecessarily.

## Comparison with the current repository

The repository observations below are **source/seed behavior**, not a fresh read of live category assignments, workflow publications or timings.

| Area | Verified repository behavior | What adoption would involve |
| --- | --- | --- |
| Trophy catalogue | [`TrophyCatalogue`](../../frontend/src/features/catalog/trophies/TrophyCatalogue.tsx), [`catalogue.ts`](../../frontend/src/features/catalog/trophies/catalogue.ts), [`catalogue.json`](../../frontend/src/features/catalog/trophies/catalogue.json) and catalog [`V25`](../../services/school-core-service/src/main/resources/db/migration/catalog/V25__trophy_catalogue.sql) already contain all eight sample model/size combinations. `9256-A` corresponds to existing variant `T_9256_A`, etc.; whitespace normalization is needed for `9921- C/B`. | Reuse existing catalogue identity. Add award/category descriptions, code-level procurement availability, workbook intake only if explicitly wanted, and a reviewed Trophy production workflow. The prototype's category-row information is richer than a model/size cart. |
| Trophy workflow | Catalog [`V37`](../../services/school-core-service/src/main/resources/db/migration/catalog/V37__order_numbers.sql) seeds TROPHIES with no workflow; a configured generic workflow can be activated later. No dedicated Trophy shipped family exists in [`WorkflowTemplates`](../../services/operations-service/src/main/java/com/custoking/ims/operationsservice/application/orderworkflow/template/WorkflowTemplates.java). | Do not claim live Trophy has no assigned workflow without checking its current category/configuration. The proposed nine-stage flow differs in order/checklists from the generic template. |
| Medal catalogue | Targeted tracked production-source search found the `TROPHIES_MEDALS` vendor category, but no dedicated MEDALS product form/workflow seed. Editable custom categories may exist at runtime; they were not queried. | Define an order model for per-award gold/silver/bronze, ribbon type and images, with authoritative quantity summaries and workflow policy. A vendor category alone is not a product-order implementation. |
| Existing Tie options | Catalog [`V20`](../../services/school-core-service/src/main/resources/db/migration/catalog/V20__tie_order_form.sql) has Satin with logo, Satin, Cloth and Readymade, plus lengths 10/11/12/14/16 inches and Long Tie 48 inches. [`ProductOrderDetails.from`](../../services/school-core-service/src/main/java/com/custoking/ims/schoolcoreservice/catalog/domain/ProductOrderDetails.java) preserves type/length. | Confirm whether Cloth becomes Cotton Stitched; the supplied parser currently rejects Cloth. Confirm whether Satin with logo and Satin intentionally share one path; the parser merges both. Retain existing size meanings rather than substitute sample class/age labels without a requirement. |
| Existing Tie execution | [`V42`](../../services/school-core-service/src/main/resources/db/migration/catalog/V42__print_order_details_and_tie_workflows.sql) enrolls open/new ties in GENERAL. Frozen [`bootstrap-v1/TIES.json`](../../services/operations-service/src/main/resources/workflow-configuration/bootstrap-v1/TIES.json) has one nine-stage path: details → design → CDR → head approval → planning → QC → follow-up → final approval → delivery; base SLA sum 206h. These are defaults, not verified live timings. | Three simultaneous type-specific paths need explicit order/line workflow identity and aggregate completion, beyond changing the stage labels. |
| Configurator | [`WorkflowConfigurationModel.Scope`](../../services/operations-service/src/main/java/com/custoking/ims/operationsservice/application/orderworkflow/configuration/WorkflowConfigurationModel.java) keys family + category + notebook variant; all other categories use STANDARD. [`WorkflowConfigurationPolicy`](../../services/operations-service/src/main/java/com/custoking/ims/operationsservice/application/orderworkflow/configuration/WorkflowConfigurationPolicy.java) protects existing Tie design/head-approval milestones. [`V8`](../../services/operations-service/src/main/resources/db/migration/workflow/V8__notebook_order_tracker.sql) has a unique tracker per order ID. | Readymade's design-free path and three subtype workflows cannot be achieved by deleting protected stages in the current configuration editor. A reviewed domain/runtime change and historical migration plan would be required. |
| Shared features | Existing order intake, Sub Item design history/reopen protection, authenticated roles/vendor setup, required-date-first estimate, versioned timings, PDF export and Telegram queues are already traced in the linked notes. | Reuse those owners. Do not import localStorage state, bypass approval roles, restore retired school PDF inputs/Excel export, or reintroduce WhatsApp redirects as implicit requirements. Those conflict with prior user instructions unless explicitly changed. |

Before an implementation, resolve: (1) adopt the exact proposed stages/checklists/SLAs or adjust them; (2) Medal product/category and whether Excel intake is actually required; (3) Tie type mappings, mixed-type aggregate completion and delivery/invoice handling; (4) authenticated reviewer roles at the new milestones; (5) treatment of existing open orders through reviewed migration. These are integration decisions, not blockers to this completed review.

Relevant existing regressions to read before edits: `frontend/e2e/trophy-orders.spec.ts`, `frontend/src/features/catalog/trophies/TrophyCatalogue.test.tsx`, `frontend/src/features/orders/configuration/WorkflowConfigurator.test.tsx`, and Operations `WorkflowConfigurationCompilerTest`, `WorkflowConfigurationIntegrationTest`, `PrintedWorkflowPolicyTest` plus the design-history tests linked above. They were inspected/discovered for orientation, not rerun for a documentation-only review.

## Verification and handoff

- `python artifacts/client-autosync-review-2026-12-16/review_harness.py`: **44 assertions confirmed**, final exit 0 after explicit stop. Uses actual supplied server code on copies, actual sample XLSX files and original-byte download checks, HTTP upload/filtering checks, plus clearly labelled typed reader-boundary fixtures for parser edge cases. Reader installed privately: **openpyxl 3.1.5**; no global package installation or supplied-file changes.
- `node artifacts/client-autosync-review-2026-12-16/browser_review.cjs`: **39 assertions confirmed**, exit 0. Chromium completed both nine-stage walks and all three Tie paths, observed the gate defects above, tested a separate storage context, and recorded desktop/mobile captures. No uncaught page errors were observed. Assertions include reproduced bad behavior; the count is not a claim that these are production-ready acceptance passes. Initial runner module path was corrected before this successful run.
- `node --check` on each of the three extracted inline scripts: exit 0; all three Python servers passed `ast.parse`. The installed TypeScript parser also found zero parse diagnostics.
- `catalogue-comparison.json` confirmed all eight supplied Trophy model/size pairs exist in tracked catalogue data.
- `original-preservation.json`: every supplied file hash and file set unchanged in all three folders. All temporary local servers stopped. Private artifacts retain the review copies/screenshots without copying client workbooks into tracked docs.
- Not verified: actual WhatsApp group access, delivery/read receipts, real vendors, live ERP category assignments/configuration, physical production, actual invoices/payments, production operation, native Excel editing/recalculation, corrupted/very large uploads or a complete accessibility audit. No such action was required to identify and test these supplied local implementations.

Refresh this note when client input hashes, the repository's workflow scope/instance model, catalogue options, design owners or messaging requirements change. Reopen the specific source symbols named above; this reference is not an active deployment declaration.
