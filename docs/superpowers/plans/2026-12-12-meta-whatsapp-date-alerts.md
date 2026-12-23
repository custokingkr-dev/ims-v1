# Direct Meta WhatsApp Date Alerts Implementation Plan

> **For agentic workers:** Use superpowers:executing-plans to implement task-by-task in this session, followed by an independent whole-branch review. Use fail-first tests for behavior. No implementation agent commits or publishes independently.

**Goal:** Deliver the approved low-cost direct Meta alert integration, ready for explicit provider setup while dev remains live-disabled.

**Architecture:** Operations atomically captures date changes and resolves its current recipient policy through Identity/School Core. Platform owns idempotent delivery work, reservations, Meta HTTP and signed receipts. Existing relays, services and PostgreSQL run the feature; the gateway admits only the exact public callback and normal authenticated UI routes.

**Tech Stack:** Existing Java25/Spring/Jackson/PostgreSQL/HTTP, Node gateway, React/TypeScript/OpenAPI generation/Vitest/Playwright. No new dependency or paid service.

**Spec:** `docs/superpowers/specs/2026-12-12-meta-whatsapp-date-alerts-design.md`.

## Global constraints

- Baseline b5a1fbe344dfe51f08702afef1651a747a206d7d. Preserve the primary workspace's .vscode/settings.json; use the owned feat/meta-whatsapp-date-alerts worktree.
- User approved direct Meta, the written design and proposed defaults: INR100/month estimated Meta budget, 100 live attempts/day, one sender, default live-disabled. Date trigger confirmed: alert only when the displayed completion date changes, including a different first planning target replacing required-by.
- No production promotion, new subscription, real Meta request with credentials, business-account registration or provider send. Missing provider configuration must not prevent normal disabled-mode startup.
- Current Superadmin/Operator Superadmin credential/creation boundaries, notebook QC, quotes, attendance, broadcasts and MSG91 live guards remain unchanged.
- Fix each event's logical recipients on first successful resolution. Suppress obsolete identities and cancelled/missing orders; never automatically resend an uncertain submission or add new recipients on replay.
- Events expire after24h. Disabled/dry-run history cannot later become live. Bound batches10 and explicit rejected rate-limit retry max5.
- Native implementation and one independent whole-branch review; the existing verified application baseline is recorded in deployment-evidence.md. No redundant full baseline builds for a docs-only difference from that baseline.

## Review focus

- Concurrent drains must not exceed either shared spending counter or send the same event/phone twice (Task4 database race test).
- Preference/assignment/contact changes between preparation and submission must suppress stale recipients without leaking a new account's phone (Tasks1/3/4 policy-change tests).
- A callback before the HTTP response, timeout after acceptance, or crash in SUBMITTING must not cause a duplicate paid send or downgrade READ (Task4 receipt/unknown tests).
- Public callback exceptions must not admit aliases, encoded siblings, missing signatures or attacker-supplied user/service headers (Task5 actual gateway/filter tests).
- Switching from disabled/dry run to live must not send historical events or make missing secrets break startup (Task4 activation/Task6 deployment fixtures).

---

### Task 1: Identity staff contacts and trusted recipient lookup

**Files:** Create `services/identity-service/src/main/java/com/custoking/ims/identityservice/application/StaffWhatsappContacts.java`, matching persistence repository and public/internal controllers, V16 staff-contact migration, focused application/persistence/HTTP tests. Modify applicable `MachineCallerFilter`, ACL/boundary expectations, OpenAPI contract(s); root regenerates clients after all contracts settle.

**Interfaces:** Public own contact GET/PUT `/api/v1/users/me/whatsapp-contact`; bounded OSA list/update under `/api/v1/users/whatsapp-contacts`. Contact JSON `{userId,fullName,role,phone,enabled,version,consentedAt}`; PUT `{phone,enabled,expectedVersion,consentConfirmed}`. Only self OPERATIONS/OPERATOR_SUPERADMIN, or OSA targeting ordinary OPERATIONS; no role/password/email/session changes. New internal POST `/api/v1/internal/operator-directory/whatsapp-recipients` body `{schoolId,catalogCategory,operatorUserId}` returns `{userId,fullName,role,phone,enabled,version}` for the current eligible assigned Operator and active OSAs, including explicit missing-contact candidates. Caller is Operations only, not a browser or names lookup.

- [x] Read current account-target protection, operator eligibility, SQL assignments and controller tests.
- [x] Add failing tests for self/OSA/Operator/primary-Superadmin boundaries, E164/consent/version validation, inactive/retired assignments and contact-version changes; observe intended failures.
- [x] Implement a separate Identity-owned contact table/repository; authenticated actor/consent timestamps, optimistic updates, canonical international phones, no credentials side effects. Bound lists and mask/limit unrelated public details as appropriate.
- [x] Add exact signed caller admission and tests for recipient lookup; preserve eligibility preference/scope rules and active OSA selection.
- [x] Run focused new tests and existing account/directory tests; save observed commands/counts. Root checkpoints task source after review.

### Task 2: School Core's narrow immutable order context

**Files:** Modify `api/internal/CatalogTrackerMachineController.java` and its owner repository/service; existing machine-caller filter. Add focused machine-context tests and boundary inventory.

**Interfaces:** GET `/api/v1/internal/catalog-orders/{id}/whatsapp-context`, Operations caller only, returns `{orderId,schoolId,schoolName,contactPhone,requiredByDate,status}` for the exact order. Missing order404; no student/guardian fields. Existing id/name identity-directory remains unchanged. Operations `SchoolCoreCatalogClient.whatsappContext(String orderId)` consumes it outside locked mutations.

- [x] Read current internal tracker routes and draft required-date editing guards.
- [x] Write/observe failing exact owner/caller/context/404 tests; cover international/missing historical phones without broadening existing validation.
- [x] Implement read-only bounded context under owner bypass/RLS pattern; no new public contact read and no status mutation.
- [x] Run focused context and existing tracker-machine security tests. Save results and reviewed symbols.

### Task 3: Operations date facts, consent, policy and reliable relay

**Files:** Add focused `application/whatsapp/` policy/event classes, persistence outbox/consent repositories and workflow V26 migration. Modify `OrderWorkflowService.saveStepData`, `OutboxRelayTriggerController`, `OperatorDirectoryClient`, `SchoolCoreCatalogClient`, internal/public workflow controllers, applicable machine filter and order-workflow contract. Add integration/policy/peer/HTTP tests.

**Interfaces:** Event `{eventId,orderId,schoolId,categoryCode,stepOrder,stepTitle,stepVersion,oldDate,newDate,actorId,occurredAt}`; dates ISO local-date nullable and immutable, stable UUID event id. Internal GET `/api/v1/internal/order-workflows/{orderId}/date-alerts/{eventId}/policy` called by Platform returns event rendering context, catalog cancellation/missing outcome, fixed logical recipient candidates plus current phone/consent/version/eligibility. Public scoped order alert status and school-consent GET/PUT under `/workflows/item-orders/{orderId}/whatsapp...`; use current canSetContacts/read scope. School consent PUT includes enabled, expectedPhone, expectedVersion and consentConfirmed; hash/validate against current effective contact, never trust arbitrary destination input.

- [x] Read date merge/version/permission and contacts paths, current tracker locks and relay tests. Wait for the user's date-trigger answer before writing the dependent comparison; record it in spec/ledger.
- [x] Add failing tests for changed vs unchanged/stale/rollback, confirmed precedence/first entry, contact consent binding/version, unauthorized read/write and per-order event isolation.
- [x] Implement pure date comparison plus atomic immutable outbox append. If required, fetch immutable placed catalog fallback after authorization preflight and before the locked mutation; repeat normal authorization/version in the transaction.
- [x] Implement school consent/policy and fresh Identity recipient resolution outside SQL locks. Bind the logical recipient set once; suppress missing/cancelled/retired/changed assignments and contacts on rechecks without adding new people to old events.
- [x] Implement the Platform event-enqueue client with fixed purpose and signed caller; extend existing relay with batch10, bounded retries/expiry and same-event replay after lost enqueue response. No provider HTTP in Operations.
- [x] Run focused real-DB transactional/policy/peer/relay tests and relevant workflow cases, save exact results.

### Task 4: Platform ledger, spending, Meta transport and receipts

**Files:** Create focused `application/whatsapp/`, `persistence/whatsapp/`, `infrastructure/whatsapp/` classes and public/internal controllers; notification V19 operational-alert migration and ACL. Modify async drain, config, exact machine admissions and notification contract. Reuse existing bounded raw-body helper/JSON and native HTTP patterns; keep the generic guardian pipeline unchanged.

**Interfaces:** Internal POST `/api/v1/internal/notifications/order-date-alerts` with Task3 event; idempotent replay returns `{eventId,status}`, conflict409 on different content. Internal exact event GET for Operations returns bounded status/counts/recipients with masked phones/reasons. OSA settings GET/PUT `/api/v1/notifications/order-date-alerts/settings` exposes mode DISABLED/DRY_RUN/LIVE, caps, estimated usage and human-readable configuration checks, never secrets. Actual public Meta callback is defined in Task5. Operations policy client consumes Task3 route using Platform identity.

- [x] Add failing real-DB replay/conflict/reservation/concurrent-drain tests. Reserve global daily attempts and monthly estimated fee atomically before provider HTTP. INR100/month, 100/day defaults, fixed-point money and configured INR0.1150 estimate; unknown attempts retain possible-charge reservation.
- [x] Implement durable event/recipient/attempt/counter/settings records, bounded claims, current-policy rechecks and expiry. Distinguish blocked/disabled/dry-run/submitting/accepted/delivered/read/failed/unknown/suppressed states. Live activation boundary excludes old events.
- [x] Add failing HTTP transport tests for six-parameter approved-template payload, fixed Graph host/v26.0, bounded calls/JSON, acceptance id parsing, explicit rejection vs ambiguous timeout/5xx, no automatic unknown retry. Implement native Meta client without new SDK/dependency; max5 safe rejected-rate-limit retries.
- [x] Add failing signed webhook tests: GET challenge, invalid HMAC, strict/bounded JSON, sender/account/recipient/attempt binding, unknown receipt, duplicate/out-of-order/early callbacks and READ monotonicity. Implement raw-body HMAC verification and idempotent durable receipt recording. Missing DB returns retryable503, no false acknowledgement.
- [x] Add activation/configuration tests: disabled startup without secrets, dry-run no external HTTP/budget, admission flag required for LIVE, complete approved Utility template/account readiness required, zero/invalid limits rejected, no late activation replay.
- [x] Integrate batch10 into existing async drain; run focused new suites and relevant existing drain/security tests. Save results and state transitions.

### Task 5: Gateway and frontend integration

**Files:** Modify gateway `authentication.js`, `transport.js`, actual HTTP/routing tests and inventory. Create `frontend/src/features/whatsapp/` contacts/settings components and tests; extend `UnifiedWorkspacePage`, workspace config/panel wiring, `SchoolVendorTab` and workflow alert status. Add/extend canonical client contracts and regenerate clients/inventory with existing scripts.

**Interfaces:** Exact public GET/POST `/api/v1/notifications/provider-reports/meta/whatsapp`; preserve HMAC header/raw bytes, normal injected Platform credential and existing Cloud Run auth. Public UI uses only Task1/3/4 APIs; no arbitrary destination/template/URL/secret send endpoint.

- [x] Add failing gateway tests for exact callback methods/path, aliases/siblings/encoded paths, streamed size limit and signature preservation; ensure internal routes remain unreachable through public/diagnostic prefixes. Implement the smallest policy change and check application request logging avoids verify-token query data.
- [x] Regenerate typed clients/controller inventory; verify Java record-binding/type consistency before consuming new fields.
- [x] Add failing frontend tests for own preference dialog, OSA-only admin/settings access, protected primary-role paths, stale-version reread, missing provider/consent/budget/unknown states and current-order status isolation.
- [x] Implement existing-component UI with explicit opt-in/attestation and international phone labels. Preserve item-only Operator workspace restrictions while exposing their own contact dialog. Never label accepted/dry-run as delivered.
- [x] Add desktop/mobile Playwright fixtures and inspect representative screenshots/overflow once; no real Meta request. Run focused tests/typecheck/build, then final full frontend/browser suites once stable.

### Task 6: Deployment configuration, evidence and dev release

**Files:** Existing Cloud Run manifests/targets/local configuration, runtime invoker matrix, machine-boundary audits/tests, docs/codebase notes/index, new Meta setup runbook and this execution ledger. No workflow redesign or production application promotion.

- [x] Add necessary Operations→Platform peer invocation (Platform→Operations already present), exact route caller envs and local fixture settings. Keep live admission false and avoid references to uncreated Meta secrets. Test rendered dev/prod manifests and disabled startup.
- [x] Document setup: business sender/account, INR billing, approved template/language, system-user token/app secret/verify token stored via existing secret controls, callback registration and designated authorized acceptance recipient. Record any platform-managed handshake query logging limitation/setup requirement; do not claim app code controls upstream logs.
- [x] Run each affected Java owner full suite once after focused passes; gateway, contracts/inventory/audits, frontend build/unit/browser, deployment config/boundary checks. Record original failures and scoped fixes; no duplicate suites without changes/failures.
- [x] Independently review whole branch, fix material findings, then publish one concrete dev PR. Require passing scoped CI, merge exact reviewed head, monitor changed-owner migrations/scans/rollout/health/signing and verify production unchanged.
- [x] Perform authorized hosted read-only/dry-run checks only; no paid/provider send. Refresh guide with exact source/release evidence. Workspace synchronization and artifact-preserving cleanup are recorded in the private completion ledger after the docs-only follow-up merges.

## Execution ledger

- 12 December: provider choice confirmed; full design saved at5493061b. Fresh builder review's recipient-snapshot/cancellation questions resolved explicitly in design. User approved written design and proposed spending defaults. Date-trigger choice remains pending; other tasks can proceed.
- Planning scope self-check: all spec sections map to Tasks1–6. Review-focus races/policy/callback/routing/activation have explicit owning tests. Proposed APIs above are new and must be added to contracts/inventory, not assumed to exist. Baseline application checks come from successful CD48961044892; no current product-code test or Meta send is claimed at this checkpoint.

- Task1:10 expected HTTP404 failures before implementation; new signed-caller positive admission also failed before registration. Initial10 GREEN, focused62 GREEN; full Identity264 tests/0 failures/0 errors/1 optional benchmark skip, exit0. Extra malformed-category hypothesis was not reproduced: existing global advice already returned400, so no unnecessary fix was made. Contact writes serialize first updates and preserve credential fields. Canonical generation513 endpoints/17 domains/171 operations. Exact skipped case and logs in private progress.json.

- User confirmed the displayed completion-date trigger, including the15?18December first planning example. Revised-date precedence hides unrelated target edits; no dependent producer ambiguity remains.

- Task2: new context HTTP tests observed2 intended404 failures/1 passing404 negative case; registered-caller table observed2 admission failures before source mapping. Added the six-field read-only owner context with existing Ops-only IAM/caller boundary. Initial combined65 run had1 fixture mismatch: an earlier existing test had cleared the school phone. Explicit new-test input restored isolation; final65 tests passed0 failures/errors/skips, exit0 (catalog-context-green-final.log). Full School Core deferred to final stable integration. Inventory514 endpoints; clients17/171 unchanged.

- Task3 capture checkpoint: first7 intended missing-outbox failures; initial24 passed. New two-save/cross-stage regressions then exposed a duplicate-key error and missing conflict: instance versions order stage changes, not date saves. Use resulting stepVersion for uniqueness, DB event_sequence for queue order, and every step version plus stage-progress version for preflight revalidation. Final focused28 passed/0 skipped (capture11/helper7/catalog client10), exit0. Atomic insert failure rolls back the date; unavailable required fallback returns503 unchanged. Consent/policy/relay remain in progress.

- Task3 full Operations passed657 tests,0 failures/errors/skips,exit0 at a8bd819f. Public status/retry integration is deferred into Task4/5 after the owner ledger API exists; Task3 is not declared complete yet.
- Task4 ledger checkpoint: API-missing compilation RED, then10 real runtime-role database tests passed. Added monthly race, rollback, max5 rejected-rate retry and per-order ordering cases:13 passed/1 expected ordering failure. Database enqueue sequence/predecessor fencing corrected it;14 passed0 skipped (platform-ledger-order-green.log). Provider/worker/controllers/configuration/signature tests remain pending.

- Task4 adapter checkpoint: missing-API RED then10 local HTTP/configuration checks passed. Stronger contradictory-response, internal-error400 and wrong-destination tests observed3 failures; corrected classifications/bindings. Combined13 adapter/configuration +14 ledger tests passed27/0 skips (meta-client-binding-green.log). Worker, HTTP endpoints, HMAC receipts, settings and runtime mappings remain pending.

- Task4 receipt checkpoint: missing API RED; parser/HMAC/adapter20 passed. New/legacy HTTP/parser combined25 had one new fixture-size failure (200 minimal statuses below32KiB); a300-status fixture corrected input only. Final new HTTP/parser15 passed; existing generic4/MSG91 email6 HTTP tests passed with shared-reader default202 preserved. Runtime-role ledger/actual receipt-service15 passed (meta-receipt-service-db.log). Callback registered in source/inventory519, not yet public through gateway or deployed. Worker/settings/event-enqueue/status/retry remain pending.

- Task4 worker checkpoint: missing APIs RED; initial peer/worker31 had one expected late-acceptance failure. Added recovery-lease/cancellation/work-bound cases:28 DB tests/4 intended failures. Fixed them; first correction had one local-variable naming compiler error, then34 DB/peer passed. Trigger missing API RED followed by a reproduced missing-contact reason overwrite. Final65 focused DB/worker/peer/Meta/parser/HTTP/trigger tests passed0 skipped (meta-worker-final.log). Worker is connected to the existing async trigger; event intake/settings/status/retry/gateway/runtime/frontend remain pending.

- Task4 APIs checkpoint: missing-service/controller RED; initial36 administration/command/ledger tests had1 failure/2 errors from untyped JDBC TIMESTAMPTZ casts. Explicit row mapping fixed them;36 passed. HTTP/caller/real-DB combined53 passed0 skipped (meta-api-green.log). Dedicated Ops-only purpose mapping updated in all5 shared machine filters. Runtime wiring, generated browser settings contract and Operations scoped status/retry remain pending.

- Task4 final interface refinement: a fixed-clock activation replay regression failed, then UUID activation fencing passed37 DB tests. Missing recordedMode assertion RED followed by42 passing DB/controller checks; status wire is now(eventId,orderId,recordedMode,status,recipients). Runtime/full suite/consumers remain to verify.

- Task3 complete: scoped status/retry+peer+controller50 tests passed0 skipped, with pending/unavailable status, recorded mode, authorization and intent audit covered. Strict reason-code guard reproduced/fixed one wire failure. Contracts527 endpoints/18 domains/175 operations current. Full Operations rerun remains for final stable integration.
- Platform full suite at bf41b73c passed634/0 failures/errors/skips. Follow-up global configuration-pause tests found2 expected failures out41 DB cases; synchronous bad configuration still allowed another event submission and asynchronous known template failure did not pause. Fix remains in progress; no release/provider send has occurred.

- Task4 complete: known configuration failures now atomically pause the current activation with SYSTEM actor0 audit and non-secret failure code. Recipient-only/old/unbound/READ-contradicting failures do not pause. Mixed-batch lock-order check reproduced missing prelock, then passed. Large error-code probe already passed (no product fix); documented200-299 error range failed then fixed. Final100 focused tests passed0 skips (meta-platform-final-focused.log). Canonical settings contract generated;19 domains177 operations. Latest full Platform suite running before Task5 integration.

- Settings client generation initially rejected a missing notification gateway-owner declaration; corrected before commit/publication. Generation and inventory checks then passed19 domains177 operations/527 endpoints.

- Task5 complete: gateway144 passed; private-header callback9 passed; frontend full1001 passed, then final focused53 passed after malformed-history/mobile fixes; production build passed; full production/source browser158 passed, including new desktop/mobile fixtures and inspected screenshots. Inventory527/client19domains177ops current. Platform full643 and Operations full666 passed. School Core full1296 passed, one skip (exact case pending extraction). Runtime config, exact authorization audit contracts and invoker matrix prepared; authorization/runtime-secret26 tests and deployment/runtime audits passed. No provider request or publication.
- Ruling: move Meta verify token into a stripped/re-injected private header before upstream proxy and exclude verification URLs from automatic HTTP/Undici spans. This avoids application URL traces; managed ingress query logs still need explicit handling before real callback registration. Bound-buffer only Meta callbacks (2MiB) so native fetch can return an owner401 for a non-replayable incoming stream. Stream iterator preserves the response socket for413.

- Task6 local pre-review: fullbrowser158 passed; School Core1296, one Windows symlink-privilege assumption skip in CatalogOrderAssetStorageTest.rejectsSymbolicParentsAndEncodedTraversal. Rendered-target10/contract31/finalIdentityMachine12/BillingMachine11 passed. Runtime manifests remain live-disabled; only new IAM edge is Ops to Platform. Whole-branch independent review and dev release/hosted evidence remain.

- Fresh independent whole-branch review at1737444b: no Critical; one Important confirmed gateway ceiling omitted scoped Superadmin consent/history/retry; two Minor findings (required active opted-in OSA count absent, stale Operations note). One fix pass: policy regression RED then fullgateway145 green; narrow OSA notification-read Identity aggregate (no phones), realDB405 RED then15 green, frontend missing-count RED then15 green. Canonical528/19domains178ops. Added summary shares existing active-role predicate; ordinary Operators/Root denied. Documentation corrected. Full Identity/frontend + final audit checks running; same reviewer rechecking only fixes.

- Review fix pass verified: fullIdentity265/one optional benchmark skip, fullfrontend1003, gateway145, productionbuild, affectedbrowser2, authorizationmutation24/contract31 passed. Same reviewer confirmed all3findings addressed with no remaining issue. Exact single dev Ops->Platform invoker binding applied after reviewing existing IAM; no other IAM/resource/secret changed. Ready to publish one dev PR.

- First CI48986765719 exposed missed Billing two-route parity, four synthetic-HMAC scanner findings and missing new immutable-table repair ACL registrations. Cancelled ongoing work once failures were conclusive. Fresh DB immutable-identities regression reproduced t|t|t|t; migration nowrevokes inheriteddefaults. Create/audit blocks add9relations/36columns identically. Full real-migration role suite44 passed (182.523s); Billing11, Meta76, Opscapture24, ten-class drift and matching8.24.3historical Gitleaks passed. Four exceptions are exact historical fixture fingerprints, with no rule/path exclusion; current keys generated at runtime. Same independent reviewer found no correction regression. Commit and rescan before one CI update.

- PR438 merged exact-tree-tested head after CI48988000293 success; devcommit eae67d616bff645ec05a028421609199d859d4e9. CD48988874093 failed gateway image smoke: explicitCOPY omittednewproviderpolicy helper, beforedeployment/migrations;6otherbuildsretained. Nativepackagingfix on fix/meta-whatsapp-gateway-image: addshelperCOPY and CIstagedruntimeprobe. Initialprobe inheritedNODE_TEST_CONTEXT and falselydidnotrun child; clearingit+TAP1test/1pass assertions reproducedmissingmoduleRED. FixedCOPY fullgateway146+actualDockerbuildgreen. Same reviewer narrowrechecknoissue. Ruling: narrowdevPR followedbyguardedcumulative devrelease from74f49a7e5f42ed3b55fcaf8249fdbd9126fd5ec9 to deployentirecut/reuse6builtimages; no productionpromotion.

- Task6 release complete: PR439 CI48989727176 passed and merged as a31561812acbbada2655f8c1a40870a3c1038c15. Narrow automatic CD48990297545 cancelled; cumulative CD48990297703 succeeded with all seven owners, six image reuses and one gateway rebuild. Verified artifact16624094611 SHA256588a471c7b9afe4c015f3df87d1a8a3d3fbdd7820cc857d0d549cba3d7f2ea05 binds exact runtime images, scans, signatures, approvals, twelve schema receipts, health and7dev100%/8produnchanged. IdentityV16/workflowV26/notificationV19 applied once each.
- Hosted synthetic complete: original wa-20261212-a1 reached natural relay for CK-1058 (15→18December) and school/OSA DRY_RUN, but its private leading-plus mask assertion was wrong. Source/test confirmed +********last4; fixed only the private assertion. Guarded wa-20261212-a1-recheck continued the fully reconciled original order without replay, exited0 at21:21:59IST. Zero provider attempts/reservedINR; stale409/no-op/dryretry409/root-boundaries pass. Settings DISABLED, liveAdmissionfalse; consent withdrawn; synthetic users186/187 disabled/freshlogin401; logout/bearerrevocation confirmed. Real Meta setup/approved template/credentials/ingress-query logging/live receipt remain external and unverified. Docs-only evidence follow-up and artifact-preserving primary synchronization complete the workspace handoff.
