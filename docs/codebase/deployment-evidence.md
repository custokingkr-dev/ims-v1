# Deployed feature settings and activity

The baseline below was observed on 2026-12-09 before the dev release, using read-only Cloud Run, Cloud SQL, Storage, Pub/Sub, Scheduler, Logging and Monitoring queries in `custoking-dev` and `custoking-prod`. Each listed Cloud Run service sent 100% of traffic to one revision in `asia-south2`. The [index](INDEX.md#verification) records local checks. The [runtime map](system.md#feature-switches-and-access-gates) describes application defaults, manifests and tenant-specific gates.

## Direct Meta WhatsApp date alerts in dev

[Feature PR #438](https://github.com/custokingkr-dev/ims-v1/pull/438) merged reviewed head `e34a9c603d40e0148baacb682f872683f88fe6b9` as `eae67d616bff645ec05a028421609199d859d4e9`. [Packaging PR #439](https://github.com/custokingkr-dev/ims-v1/pull/439) merged head `8c60f9f57d110eea14bc46cd117b448d8b903878` as deployed dev cut **`a31561812acbbada2655f8c1a40870a3c1038c15`**. Both merged trees match their checked heads. [Execution trace](whatsapp-date-alerts.md) · [Setup and activation runbook](../runbooks/meta-whatsapp-date-alerts.md) · [Execution ledger](../superpowers/plans/2026-12-12-meta-whatsapp-date-alerts.md).

[Feature CI48988000293](https://github.com/custokingkr-dev/ims-v1/actions/runs/48988000293) succeeded. Downloaded proof artifact **16623115297**, ZIP SHA-256 `65e6c06b6422f06e4f926287e4ab99b89980cca6a2c19af25907925e3bc88afe`, binds PR438/head/base and tested tree `b1cbb82bbecc91f036516622ed89b6909d5862fd`; the merged tree matches. [Packaging CI48989727176](https://github.com/custokingkr-dev/ims-v1/actions/runs/48989727176) also succeeded. Local full-suite results, reproduced failures, runtime-ACL and packaging regressions are recorded in the feature trace.

Initial [CD48988874093](https://github.com/custokingkr-dev/ims-v1/actions/runs/48988874093) stopped before migrations/rollout when the gateway image smoke found a missing explicit Docker COPY. The regression was reproduced with a staged image-context test, then fixed and verified by **146 gateway tests** and an actual Docker build. Six successful source-image builds were retained. Narrow automatic CD48990297545 was cancelled by the cumulative recovery's environment concurrency, avoiding a gateway-only rollout that would omit the rest of the feature.

[Cumulative dev CD48990297703](https://github.com/custokingkr-dev/ims-v1/actions/runs/48990297703) **succeeded**, using `target_environment=dev` and `comparison_base_sha=74f49a7e5f42ed3b55fcaf8249fdbd9126fd5ec9` with no commit/full/signing override. Existing guards selected all seven services and reran the required cumulative checks. Only the corrected gateway image was rebuilt; the six other image jobs reused their source images. Exact-digest Trivy gates passed, Cloud Deploy dependency groups completed, all seven revisions were ready at 100% traffic, public frontend returned HTTP200 and gateway was `UP`. Private-owner HTTP smoke fields remain null by the existing verifier policy; authenticated hosted feature checks provide separate execution evidence.

Owner migration receipts bind the release commit and runtime digests. **Identity V16, workflow V26 and notification V19 each applied once**. Existing schemas remained tenant_school V31, student V39, attendance/fee V11, catalog V42, firefighting V14, reporting V37, audit V3 and billing V10, each with zero new migrations. All seven immutable images were signed and approved. Issuer: `https://token.actions.githubusercontent.com`; workflow identity: `https://github.com/custokingkr-dev/ims-v1/.github/workflows/build-release.yml@refs/heads/dev`. Registry approval records do not deploy production.

Release artifact **16624094611**, ZIP SHA-256 **`588a471c7b9afe4c015f3df87d1a8a3d3fbdd7820cc857d0d549cba3d7f2ea05`**. Independent verification downloaded the ZIP, checked its checksum, commit/environment, exact seven-image set, scans, signatures, approvals, twelve schema-version receipts, service readiness and gateway health, then bound every serving image/revision to `runtimeRef`.

| Changed service | Ready dev revision, 100% traffic | Runtime image digest |
| --- | --- | --- |
| api-gateway | `custoking-api-gateway-dev-mxkklc1g` | `sha256:bf11f4d155716c7803577175c17046f2659e29cc09ce799658a230aefd3cd9a7` |
| billing-service | `custoking-billing-service-dev-mxkkxrs7` | `sha256:3f4cbc2a49516008a11e631b749e300c417c23bc2703264393461d9ec37bf08b` |
| frontend | `custoking-frontend-dev-mxkkq7dv` | `sha256:9e9bb93a36c0c27f3dcc778051d86fb68c285cc5e98ebeeb86904640a3b3493f` |
| identity-service | `custoking-identity-service-dev-mxkknsa3` | `sha256:dcc4f65af0ea895f20eeda8d98d114cbfc8c92f2be4297a2d1629c8f40719086` |
| operations-service | `custoking-operations-service-dev-mxkkwekj` | `sha256:29f792d32b2ee527cd096bc96f11e4d68780eb449a632a185ebe3bd87fb4ff13` |
| platform-service | `custoking-platform-service-dev-mxkl0mib` | `sha256:39623426d28165085fdbed8b20b3635e7d9749288256d2ba1b9c36544f5f2743` |
| school-core-service | `custoking-school-core-service-dev-mxkksmos` | `sha256:6e6e1cc2873d797d8e7cc703a34e5dfa0bceab6b899bd197680448c022c2d409` |

At **21:21:59 IST on 12 December 2026**, `node artifacts/meta-whatsapp-date-alerts/hosted-synthetic-recheck.mjs` exited 0, completing the original `node artifacts/meta-whatsapp-date-alerts/hosted-synthetic-acceptance.mjs wa-20261212-a1` run against the same owned order **`CK-1058`**. The original run observed real consent writes/stale conflicts and natural Scheduler relay, then failed only because its private assertion rejected the documented masked-phone format. Its cleanup completed; a separate guarded continuation checked that journal before proceeding and did not replay order creation. No product fix was needed.

The hosted immutable event **`8782682c-8017-418a-9bdc-df788924f8ca`** records first displayed date **15→18 December**, handoff `RELAYED` and recorded mode `DRY_RUN`. School and the opted-in synthetic Operator Superadmin reached `DRY_RUN`; one Operator and one other Operator Superadmin were `BLOCKED/MISSING_PHONE`. Every recipient had **zero provider attempts**, and the settings counters showed **zero estimated reserved INR**. The checks confirmed masked history, stale contact/date HTTP409, one event after saving the same target, dry-run retry HTTP409, Superadmin scoped history/consent reads and global-settings HTTP403. The original account's staff/school consent was withdrawn; sender settings returned to **DISABLED**, live admission false, ₹100/month and 100/day defaults retained. Synthetic OSA accounts **186 and 187** were disabled and fresh login returned401; fixture and Root logout each returned204 followed by bearer-only401. The marked order and immutable dry-run history remain for audit because managed workflows expose no cancellation command. No provider call, real recipient or paid delivery was used.

Actual Meta account/sender, approved Utility template/language, credentials, ingress verification-query log controls and an explicitly designated consented live acceptance/receipt remain external activation steps. Dry-run is not evidence of provider acceptance or delivery. [Activation procedure](../runbooks/meta-whatsapp-date-alerts.md).

Independent `python scripts/ci/scan_deployed_images.py --inventory-only --output-dir artifacts/meta-whatsapp-date-alerts/serving-after-release` exited 0 at **21:14:19 IST on 12 December 2026**. All seven dev image/revision/traffic tuples matched the release and were at 100%; all **eight production tuples were unchanged**. Only the reviewed dev Operations-to-Platform service invoker edge was added. No production application promotion, main update, provider registration or real message occurred. Private evidence is retained under `artifacts/meta-whatsapp-date-alerts/`.

## Printed-item details and tie workflows in dev

[Feature PR #435](https://github.com/custokingkr-dev/ims-v1/pull/435) merged reviewed source `c5818a610b534422db0fcf3ca9b5f12226d35ad4` as `f51848968e478d47e82ac448320ac8fe89ec6e2a`. [Packaging/recovery PR #436](https://github.com/custokingkr-dev/ims-v1/pull/436) merged reviewed source `e64337d44170a3d8edaf4074e8160162a9b748d4` as the deployed dev cut **`74f49a7e5f42ed3b55fcaf8249fdbd9126fd5ec9`**. Both merged trees match their reviewed heads. [Feature trace](print-order-details.md) · [Execution ledger](../superpowers/plans/2026-12-12-print-order-details.md) · [Cumulative recovery control](cicd-efficiency.md#cumulative-dev-recovery-after-a-failed-rollout).

[Feature CI48957973748](https://github.com/custokingkr-dev/ims-v1/actions/runs/48957973748) passed Operations **618**, School Core **1293**, frontend **985** and browser **156**, plus static/security gates. Its proof artifact **16609464889**, ZIP SHA-256 `31f7aeedf5e799fb035a14a2bfc8fbed1e5c34cbfdefb3b325c3e5f2edaf0879`, was downloaded and bound to the reviewed merge tree. [Hotfix CI48960534151](https://github.com/custokingkr-dev/ims-v1/actions/runs/48960534151) passed the affected frontend/static/Windows checks; proof artifact **16610724180**, SHA-256 `da63b4a9fab8a9181c937e3749e3d70f19a6975562c9cc78e89e2201223ef2e9`.

The initial [CD48958768807](https://github.com/custokingkr-dev/ims-v1/actions/runs/48958768807) failed before rollout because the frontend Docker build omitted a JSON fixture imported by a source test included in TypeScript checking. Both backend images built, but release/migrations were skipped. The actual container failure was reproduced locally; copying `e2e/fixtures` into the build stage corrected it. The local fixed image served health/index HTTP200 as nginx, without the fixture directory in the served runtime. The succeeding hosted build also passed; no typecheck was removed. Narrow frontend-only automatic run48960977701 was cancelled before build/rollout because it would omit the still-undeployed owner changes.

[Cumulative dev CD48961044892](https://github.com/custokingkr-dev/ims-v1/actions/runs/48961044892) **succeeded on attempt 2**, dispatched on dev with `target_environment=dev` and `comparison_base_sha=d730c286ca89954dfd876f37587dd41bc853957a`; other overrides remained empty/default. It selected exactly three services, safely reran cumulative validation, reused the two existing backend source images and built the corrected frontend. Attempt 1 passed School Core/frontend/browser/static/security checks but Operations dependency collection hit Maven Central HTTP429 before compilation/tests. Only failed/dependent jobs were retried; Operations then passed all **618** tests. All **three fresh exact-digest Trivy scans** passed. School Core applied **catalog V42 once**; tenant_school V31, student V39, attendance/fee V11 were unchanged. Operations verified workflow V25/firefighting V14 with zero new migrations. All migration receipts bind the release commit and deployed runtime image digest.

The release verified each changed revision ready at 100% traffic, public frontend HTTP200 and gateway `UP`, then signed and approved all three immutable images. Private owner HTTP status fields are null in `services-smoke.json` by the existing `verify-cloudrun-release.ps1` policy; their authenticated feature reads below passed through the gateway. Signature issuer is `https://token.actions.githubusercontent.com`; identity is `https://github.com/custokingkr-dev/ims-v1/.github/workflows/build-release.yml@refs/heads/dev`. Registry approval tags do not deploy production.

Release artifact **16612017984**, ZIP SHA-256 **`e3367e546864a1c5a7f9a9c69508bfdd141260561f4d4dd47925ea2d13fd4cc7`**. The downloaded checksum, commit/environment, exact three-image set, scan results, signatures, approvals, migration receipts and readiness bindings were independently checked. Serving comparisons use the manifest's `runtimeRef`, not the registry index digest.

| Changed service | Ready dev revision, 100% traffic | Runtime image digest |
| --- | --- | --- |
| frontend | `custoking-frontend-dev-00083-xp2` | `sha256:c441bec3aeedfc7593360a7dab6ef1e719c01edf028753379c328b0d1552bdc9` |
| operations-service | `custoking-operations-service-dev-00053-srk` | `sha256:fb1ecdf30a19ef33311fa71946790857327149fdd4f83f78153c418b461e0c3b` |
| school-core-service | `custoking-school-core-service-dev-00104-gg5` | `sha256:c3faf8ec341c970e96efecfa05e6b3c7e27805f8c626ce26aa1d04b1656bc7cb` |

At **15:54:45 IST on 12 December 2026**, `node artifacts/print-order-details/hosted-read-check.mjs` exited 0. A fresh Superadmin session verified GENERAL/BELTS/TIES/FLUTE PDF policy, belt/tie QC school groups, preserved CERTIFICATES PDF policy, dedicated flier/flex details and PDF divergence, live S6/Custom/custom INTEGER/PC choices, retired combined numbering with individual choices preserved, and the exact whitelist of a live one-line flute-board summary. Its complete **45-order** listing contained **one open tie**, managed with a reported workflow; that GENERAL/TIES workflow read succeeded. No open unmanaged ties appeared. The helper made **zero business-data writes**, sent no WhatsApp message and confirmed logout/bearer revocation. It did not create a new live tie or mutate quote/completion/terminal orders; populated migration, owner and browser tests cover those paths and preservation rules.

Independent `python scripts/ci/scan_deployed_images.py --inventory-only --output-dir artifacts/print-order-details/serving-after-release` exited 0 at **15:55:46 IST**. All **seven dev services** were ready at **100% traffic**; exactly the three changed runtime images/revisions matched the release. All **eight production image/revision/traffic tuples** were unchanged from the before-release inventory. No production application promotion or main update occurred. Private evidence is retained under `artifacts/print-order-details/`, including the ZIP, selected records, binding check, live read and before/after inventories. At this printed-item release checkpoint, [WhatsApp date alerts](whatsapp-date-alerts.md) were preparation only. The later direct Meta implementation and its separate release evidence are recorded above.

## Bill-book and workflow changes in dev

[PR #431](https://github.com/custokingkr-dev/ims-v1/pull/431) merged reviewed source `e15745c09f43e1f12b1d75f05b6ed025bbe2ac95` as **`d730c286ca89954dfd876f37587dd41bc853957a`** with an identical tree. [Feature trace](bill-book-workflows.md) ? [Execution ledger](../superpowers/plans/2026-12-12-bill-book-workflows.md).

[CI 48875838354](https://github.com/custokingkr-dev/ims-v1/actions/runs/48875838354) passed full Linux Operations **614**, School Core **1284**, frontend **949** and browser **138**, with zero failures/skips, plus static/security gates. School Core initially stopped before tests on Maven Central HTTP 429; only failed/dependent jobs were retried. Evidence artifact `16568984486` has ZIP SHA-256 `beab148c3e88b0b99bfbaa20ee806f85c1bd4d800b7828bf8a8ba6560ba8e6ee`; its tested tree matches the merge.

[CD 48878157483](https://github.com/custokingkr-dev/ims-v1/actions/runs/48878157483) succeeded using that CI proof, building only Frontend, Operations and School Core. All three fresh exact-digest Trivy scans passed. Operations applied **workflow V25** (one migration; firefighting remains V14); School Core migration verified existing schemas with zero new migrations. The release verified service readiness, 100% traffic and gateway `UP`, then signed and approved all three immutable images. Signature issuer is `https://token.actions.githubusercontent.com`, workflow identity `https://github.com/custokingkr-dev/ims-v1/.github/workflows/build-release.yml@refs/heads/dev`. Approval tags identify tested dev images; they do not constitute a production deployment.

Release artifact **`16570727852`**, ZIP SHA-256 **`c7c13f5653997cdb1dbf20ef7092fcbba6a584ddfc8bf2e8406b0fa089ddf7f1`**. Downloaded checksum, commit/environment, image set, signatures, approvals, migration records and health bindings were checked. Artifact-registry manifest references and Cloud Run runtime child digests differ; serving comparisons use `runtimeRef`.

| Changed service | Ready dev revision | Runtime image digest |
| --- | --- | --- |
| frontend | `custoking-frontend-dev-00082-2v4` | `sha256:103b378ea22a1a3f46a85e4c44f924f90c699599a9e8506d6942748dc5c5427c` |
| operations-service | `custoking-operations-service-dev-00052-6vz` | `sha256:044e5af9c4470d3b08ef1f56e2c5f97d47de76fb24d5b131951bc07df65bcb03` |
| school-core-service | `custoking-school-core-service-dev-00103-qjz` | `sha256:693cff73861845271c4b0fa675a8bc552eb7b380c99cb72a66f65a45064b5d39` |

At **02:59:46 IST on 12 December 2026**, a fresh Superadmin session read the served bill-book Order Details/Planning blocks, absent PDF/folder requirements, exact eight-check gate and notebook delivery binder block. It also verified a live one-line bill-book summary's required whitelisted fields. The helper made **zero business-data writes** and confirmed logout. Positive role-separated QC/Head Approval mutations and migrated historical checklist state were exercised in real-database integration and browser tests, not live shared orders.

At **03:02 IST on 12 December 2026**, independent Cloud Run inventory verified all **seven dev services ready at 100% traffic**, exactly the three changed runtime digests matching the release manifest, and all **eight production serving image/revision/traffic tuples unchanged** from the before-release inventory. No production application promotion occurred. Private local evidence is retained under `artifacts/bill-book-workflows/`; this section records the durable artifact identifiers/checksums and scope.

## Workflow review controls and categories in dev

[PR #429](https://github.com/custokingkr-dev/ims-v1/pull/429) merged reviewed head `cfde64509fa668481cfcbac2a89a71a8d88bf439` as **`a2879b9c5110ca797ad469c31408bbc169e8bf4b`**. The merged tree equals the reviewed tree. [Feature trace](workflow-review-controls.md) ? [Check ledger](../superpowers/plans/2026-12-11-workflow-review-controls.md).

[CI 48807032815](https://github.com/custokingkr-dev/ims-v1/actions/runs/48807032815) passed all selected checks: frontend 931, browser 132, Identity 249 (one optional benchmark skip), Operations 605 and gateway 133, plus both CodeQL languages and security/static/migration-role checks. Validation artifact **16533824471**, SHA-256 `4965b13d06a4716691438eb6223a6c9d37ffe9d27ea8f701c4a976dba47b5fa0`, binds that head. The source-only superseded run 48806942644 was cancelled before service/CodeQL jobs executed; it is not passing evidence.

[Dev CD 48808240807](https://github.com/custokingkr-dev/ims-v1/actions/runs/48808240807) **succeeded**, reusing the exact-tree CI proof and skipping duplicate validation. It built four images, passed exact-digest Trivy gates, ran the two owner migration jobs, deployed/verified four changed services, passed gateway health, and signed/approved four immutable image references. Signature identity is the dev `build-release.yml` workflow and issuer `https://token.actions.githubusercontent.com`. These registry approval tags do not promote application code to production.

Release artifact **16535881615**, SHA-256 `5b1f695cbbfe33f724923c66926bcae8c9f2eb46b6c79da396af529cf0d43b91`, was downloaded and checksum-verified. Independent checks bound its source/environment, signatures/approvals and four runtime references to the serving inventory. Its migration receipts show Identity **V15** (one applied), workflow **V24** (one applied), firefighting V14 (zero applied), all successful for this cut.

| Updated dev service | Ready revision, 100% traffic | Serving runtime SHA-256 |
| --- | --- | --- |
| api-gateway | `custoking-api-gateway-dev-00064-jnl` | `5800422dbf9821a5b337bf56e195654ef4202e7a07243c95247e2c31e8c03ea3` |
| frontend | `custoking-frontend-dev-00081-ql2` | `ddaa01d83a4683ad519b90def12368b0eb11e733e07b8bad18fadaf40cc95cdc` |
| identity-service | `custoking-identity-service-dev-00049-nvb` | `f1a67f8d978089d012a550ab10a5cddf39894c2d7ee36a6c5d5c8cd49b484f9d` |
| operations-service | `custoking-operations-service-dev-00051-594` | `95692155a9bf8fa0234cbf61cb85437382919e736b806235ed6178db0b05f19e` |

Independent inventory at **2026-12-11 20:40 IST** covered 15 serving digests: seven dev and eight production. Each dev service was ready with 100% serving traffic. Billing, Platform and School Core retained their preceding ready revisions/digests. All eight production digests matched the earlier inventory; no production application deployment was performed.

A fresh Superadmin session at 20:38 IST observed `vendor-category:manage` without `workflow:setup`, all 31 supplied labels/order, 36 total categories including the five archived original seeds, invalid category-create 400 and design-decision 403. It made zero business-data changes and the helper logged out. Live category creation and three-role workflow mutations were not performed; positive CRUD, request/decision, stale/unauthorized writes, automatic QC tick/invalidation and historical selection preservation are established by the database-backed service and browser tests above.

Private ignored evidence: `artifacts/workflow-review-controls/release-evidence/`, `release-binding-check.json`, `hosted-category-check.json`, and `serving-after-release/inventory.json`. The inventory-only command used the existing `scripts/ci/scan_deployed_images.py --inventory-only`; it performed no vulnerability scans or environment mutations.

## Dependency and CI release in dev

[Dependency PR #418](https://github.com/custokingkr-dev/ims-v1/pull/418) passed CI `48779235201` and merged as `831ab847`. Its first release built six images but was blocked before deployment by the clean-table adapter error. [Correction #423](https://github.com/custokingkr-dev/ims-v1/pull/423) supplied the deployed application cut **`2f602f8a12dad5f6b71aaa23332c4de5c243e6bd`**. [Full recovery 48783500679](https://github.com/custokingkr-dev/ims-v1/actions/runs/48783500679) passed all validation, reused all seven source images with zero Docker builds, scanned seven exact digests and completed all Cloud Deploy rollout groups, serving verification and gateway smoke. Flyway owner jobs completed; no new application migration was introduced by this dependency batch. That workflow then failed on an external Rekor HTTP 500 during signing; its overall result remains failed.

[Signing-only recovery 48794208278](https://github.com/custokingkr-dev/ims-v1/actions/runs/48794208278), using reviewed automation `d3f49401`, **passed**. It validated the prior artifact and rechecked exactly the same seven ready revisions with a read-only adapter, then verified seven exact dev-workflow signatures (one reused) and approved all seven immutable digests. Tests, builds, scans, migrations and deployments were skipped. Bounded signing retries recovered external failures without another rollout. Artifact **16527860594** has SHA256 `54f63b0006198436bc86eaade0b6fc13bfc62e7cae398ccf5ac2d1d1144ed324`; the successful pre-sign source artifact **16524546622** has SHA256 `64d5a0d8b281acacd3acb791f109101a1b74542210489190f51523ac568aa954`. Both downloaded archive hashes and all manifest/signature/approval bindings were independently checked. [Recovery protocol and limits](cicd-efficiency.md#signing-only-finalization).

The independent read-only inventory at `2026-12-11T13:03:48Z` matched every ready runtime digest to `images.json.runtimeRef`; the later signing-only live check matched the same exact revisions. Six dev image digests changed; gateway's digest stayed unchanged while its full rollout created a new revision. All eight production services retained their previous revisions and images. Workflow-only main updates generated no production deployment.

| Service | Serving revision | Runtime digest | Traffic/readiness |
| --- | --- | --- | --- |
| api-gateway | `custoking-api-gateway-dev-mxizcxj3` | `sha256:54bd39820ff76d6b909a5e855a8edbdea2311ab6d90b5c3cf6a7c05261060de2` | 100% / ready |
| billing-service | `custoking-billing-service-dev-mxizoidl` | `sha256:b7ef0cf615c5aa8c1a74a906804868fcca473570aab4a430e8e965ddb4009cab` | 100% / ready |
| frontend | `custoking-frontend-dev-mxizho7e` | `sha256:3b3b639b0c3c453dad2b8a384eef220e37875c29e8dbab5f46bd6e102ad923d7` | 100% / ready |
| identity-service | `custoking-identity-service-dev-mxizfi6h` | `sha256:fdad34827d4b3f7e7464f8fa2cfaece15985aeebda92f955bb64e1b25b48501d` | 100% / ready |
| operations-service | `custoking-operations-service-dev-mxizna8z` | `sha256:28ea08f3494b8a35fb8cf0cb380fc09ded489d541415bcf77e0f3110f37cc222` | 100% / ready |
| platform-service | `custoking-platform-service-dev-mxizrqll` | `sha256:6744d6ac4f6534ae91d3d38287e78c6e8ff4d933df8a35bb9fbf91ba9441ab6b` | 100% / ready |
| school-core-service | `custoking-school-core-service-dev-mxizk59c` | `sha256:bc904cb512ef0e00384d7b33b9dffea9ffba352a8a4c44d8bbacd560ff00c2cb` | 100% / ready |

The application source and images were not promoted to main/prod. [Daily hosted scan](cicd-efficiency.md#verification-and-refresh) separately found zero HIGH/CRITICAL findings in dev's seven prior serving images and 147 occurrences / 36 distinct vulnerability IDs in production. The release scan validated the new selected digests before rollout. This is dated scanner evidence, not a claim that future vulnerability databases remain unchanged.

## Separate platform accounts in dev

PR [#414](https://github.com/custokingkr-dev/ims-v1/pull/414) merged as **`82d6efe953f33a152643a9e33c84e41f2443d513`**. [CI 48756751481](https://github.com/custokingkr-dev/ims-v1/actions/runs/48756751481) and [both CodeQL analyses 48756751455](https://github.com/custokingkr-dev/ims-v1/actions/runs/48756751455) passed on reviewed head `17789480fcc6c386f64c2e90be28ddfc66d9eae5`. Linux CI passed all 126 browser cases. [Execution trace](separate-platform-accounts.md).

[Dev release 48757620473](https://github.com/custokingkr-dev/ims-v1/actions/runs/48757620473) passed the three service suites, static/secret gates, image builds, exact-digest HIGH/CRITICAL scans and SARIF generation. It applied Identity V14, verified ready serving images and passed frontend/gateway smoke. Its first attempt failed afterwards at `Sign dev-tested image digests`: the Rekor transparency-log POST failed after two attempts. The second attempt passed signing and dev-approval tagging with all guards retained; it reused the same three serving digests. Successful artifact **16511215876**, created `2026-12-11T10:04:42Z`, has archive digest `sha256:cd6a410887cbd688997aa2d4b49e9e977812d349c87c72525424da0fce648e8b`. Its downloaded archive hash and three runtime references were independently matched. Select this artifact by ID: both attempts retain the same artifact name. Artifact **16511285172** (archive `sha256:a5f54095df0af1a61df21500eba37bee1798b154ece16878cb6025078b401dad`) records the first attempt's successful rollout/migration/scan evidence.

Live revision readback matched each image below to `images.json.runtimeRef`. All seven latest dev revisions were ready at 100% traffic; the other four service revisions are unchanged from the preceding release. V14 executed one migration and changed grants only, with no account/password/session conversion.

| Service | Serving revision | Runtime digest | Traffic/readiness |
| --- | --- | --- | --- |
| `api-gateway` | `custoking-api-gateway-dev-00062-qrq` | `sha256:54bd39820ff76d6b909a5e855a8edbdea2311ab6d90b5c3cf6a7c05261060de2` | 100% / ready |
| `frontend` | `custoking-frontend-dev-00079-4fq` | `sha256:6c2c25138c0677602074c1a7c2f28573e057a849f1b4544430649e5b6a7819d0` | 100% / ready |
| `identity-service` | `custoking-identity-service-dev-00047-75v` | `sha256:f661e9d57b9b23457a6d6374b88f0b6fd136ddeeb3adfd82614f52bc9946dea2` | 100% / ready |

On 2026-12-11, dev principal 1 (`superadmin@custoking.com`) was restored to SUPERADMIN through the existing audited RBAC operation. Its original password still authenticated successfully, its previous session returned 401, its order read returned 200, its operational read returned 403, and fresh-session logout was confirmed. This supersedes the earlier conversion described below; the original Superadmin is not the Operator Superadmin account.

Hosted run **`role-20261211-a1`** exercised the new hierarchy through the dev gateway: Superadmin created separate synthetic Operator Superadmin **184**, which authenticated with its own random in-memory password and distinct user ID. Six operational reads succeeded; peer creation and reserved-role assignment returned 403. Superadmin retained its three order reads, twelve removed APIs returned 403, and the school lookup remained minimal. The fixture was disabled, fresh login returned 401, and its logout/bearer revocation was confirmed. An additional root read returned 200 after fixture cleanup; root logout and a second fresh login with the existing Superadmin credentials also passed. Notebook CK-1025 still matched compact/historical aliases and independent persisted pages/books to tracker quantities.

The fixture and audit history remain; no permanent Operator Superadmin credentials were invented or shared. Raw journals contain no passwords/tokens and stay ignored under `artifacts/operator-superadmin/role-20261211-a1.json` and `artifacts/separate-platform-accounts/`. The UI's browser tests use API fixtures; the hosted check above verifies real creation/authentication, while the release digests bind that API and the shipped browser bundle. Root takeover failures were tested against disposable PostgreSQL rather than attempting to change the live root's credentials. Production was not promoted.

## Operator Superadmin release in dev

The reviewed application commit is **`00814e481a51bd87dd09c35a7b091767d3905ecf`**. [Role PR #411](https://github.com/custokingkr-dev/ims-v1/pull/411) and [packaging correction #412](https://github.com/custokingkr-dev/ims-v1/pull/412) passed required CI and both CodeQL analyses. The corrected [all-service dev release 48557742445](https://github.com/custokingkr-dev/ims-v1/actions/runs/48557742445) completed successfully on its second attempt. Its seven service test jobs, exact-digest gates, owner migrations, serving-image checks, gateway smoke, image signing and dev-approval tags passed. Identity applied V13; no account was promoted by that migration. [Role execution trace](operator-superadmin.md)

The successful release artifact is **16413571657**, created at `2026-12-10T14:01:15Z`, with archive digest `sha256:15dafd3588982c5b750f6314e556cefdf3393335cbf54ee4013a9c8c6f359722`. Select this artifact when downloading evidence: the same workflow run also retains the failed first-attempt artifact with the same name. Its service smoke was recorded at `2026-12-10T13:58:56.2627663Z`. Each recorded runtime image equals the corresponding `images.json` runtime reference; a fresh traffic read also found all seven latest revisions ready, at 100%, without older tagged routes.

| Service | Serving revision | Runtime digest | Traffic/readiness |
| --- | --- | --- | --- |
| `api-gateway` | `custoking-api-gateway-dev-00061-5mv` | `sha256:cbf734b89ac48ce75b90856364063ef59b2b71a408874e6348f372c06a3e5790` | 100% / ready |
| `billing-service` | `custoking-billing-service-dev-00042-gcq` | `sha256:8c5a615eac29c1b1ba29b04e5e94b689489b1a9608b7bea28cd476271deab0c6` | 100% / ready |
| `frontend` | `custoking-frontend-dev-00078-kv5` | `sha256:15caa41d8b892fad8102ca64b4324272e1f47b363551bdfdac3b64007e03346f` | 100% / ready |
| `identity-service` | `custoking-identity-service-dev-00046-hfs` | `sha256:4bfa8c0e1b2071569ccc4a838fc3e3e675b792502cbc62ce1070d257799c9a8d` | 100% / ready |
| `operations-service` | `custoking-operations-service-dev-00049-nsw` | `sha256:7e939c28b7961aff0d60f2d279e9a7e68632d2efe5f2b58ae1e74c1a2319ffd9` | 100% / ready |
| `platform-service` | `custoking-platform-service-dev-00055-lqf` | `sha256:6925fa0e23d9f689257d08b616fe2b6172cb9eca0dda2fd8f050924fd80589cb` | 100% / ready |
| `school-core-service` | `custoking-school-core-service-dev-00101-7tt` | `sha256:8ffe7bc3f1cb65918c932d9c54947f79bc8bdf6f5d4122d64a5dc2665ddb96f3` | 100% / ready |

The first application release stopped before owner migrations because the gateway image omitted `platform-role-policy.js`. The new real-server image smoke reproduced that failure and passed after the copy correction. The corrected recovery release then refused its preflight because that failed revision remained latest-created. A gateway-only deployment of the corrected, security-verified digest restored ready LATEST100; rerunning the failed release job completed the coordinated rollout. No release guard was loosened. The recovery's first attempt scanned one new digest and reused six recent digest-bound verdicts; the successful rerun validated all seven cached verdicts.

After successful rollout, guarded bootstrap execution `ims-role-bootstrap-20261210-sc4cf` changed only the explicitly selected dev test principal ID 1 from SUPERADMIN to OPERATOR_SUPERADMIN, revoked assignment 1 and 20 sessions, advanced credential version 0 to 1 and committed the audit. The user had delegated test-account selection. Independent read `ims-role-bootstrap-20261210-pmgp4` confirmed active, unscoped primary role OPERATOR_SUPERADMIN, version 1 and one matching global assignment ID 191. The original normalized email remains only in ignored activation evidence. The temporary bootstrap/readback job was deleted and its absence verified.

`node scripts/verify-dev-operator-superadmin.mjs role-20261210-a1` completed against the real dev gateway. Six operational reads succeeded; synthetic principal 183 was provisioned, bounded to SUPERADMIN and verified with three retained reads and twelve removed API requests returning 403. Its school lookup contained only ID/name/city. The fixture was disabled and read back; both fixture/root logout checks proved the former bearers returned 401. Notebook CK-1025 resolved through both compact and historical numbers and matched its independent persisted form selections/books/pages to the tracker (one line, one book), including title-card totals. A separate authenticated read confirmed the Production Planning template serves “Placed notebook specifications” and then confirmed logout.

Raw evidence remains ignored under `artifacts/operator-superadmin/`; no credentials were saved in the runner journal or published. Local regression suites cover the 80-book SIZE/ruling classification bug and zero-size presentation; the hosted fixture above establishes its own lineage and deployed API behavior. The 124 browser cases use API transport fixtures. Live provider delivery and production promotion were outside this release scope.

## Dev configuration reconciliation

On 2026-12-09 the dev reconciliation applied the targets and pipelines at `0bdf98718b0485c16c92c00d674b273f3dc48185`. The School Core target readback returned `catalog_product_form_enabled=true` with update time 13:42:29 UTC. The workflow operated on dev and completed successfully. Application rollout has a separate workflow and evidence artifact. [Configuration PR](https://github.com/custokingkr-dev/ims-v1/pull/406) · [Dev reconciliation](https://github.com/custokingkr-dev/ims-v1/actions/runs/48315199210)

## Application release in dev

### December 10 follow-up

The reviewed application commit is **`ab6ad026005723847ae62340b5601a0b944c3c69`**. [Dev release 48520300035](https://github.com/custokingkr-dev/ims-v1/actions/runs/48520300035) completed successfully. Its four service test jobs, exact-digest security gates, migrations, rollout checks, smoke tests and image signing passed. Platform applied reporting migration V37; School Core validated its existing schema versions without a new migration. Production was not promoted.

| Service | Dev revision receiving 100% | Release result |
| --- | --- | --- |
| Gateway | `custoking-api-gateway-dev-00058-v2z` | New revision |
| School Core | `custoking-school-core-service-dev-00100-bj5` | New revision |
| Platform | `custoking-platform-service-dev-00054-rws` | New revision |
| Frontend | `custoking-frontend-dev-mxg7n41x` | Rebuilt and tested; resulting runtime digest was already serving, so deployment was skipped |
| Identity | `custoking-identity-service-dev-mxg7knxy` | Unchanged |
| Operations | `custoking-operations-service-dev-mxg7sw0n` | Unchanged |
| Billing | `custoking-billing-service-dev-mxg7ugcy` | Unchanged |

At 10:16:05 UTC, `services-smoke.json` recorded all four selected services ready at 100% traffic and the frontend returning HTTP 200. Their image references matched `images.json`. Gateway health returned `UP` at 10:16:09 UTC. Image approvals were recorded at 10:17:33 UTC. The other three services retained their December 9 revisions in a separate Cloud Run readback. [Release evidence artifact](https://github.com/custokingkr-dev/ims-v1/actions/runs/48520300035/artifacts/16394055436)

### December 9 baseline

On 2026-12-09, development received the application changes at `77cf89ea23c4d9802251d11327e61f2d208c6b7f`. A Cloud Run readback in `custoking-dev/asia-south2` returned one revision with 100% of traffic for each service below. [Application PR](https://github.com/custokingkr-dev/ims-v1/pull/407) · [Dev release](https://github.com/custokingkr-dev/ims-v1/actions/runs/48317674694)

| Service | Dev revision receiving 100% |
| --- | --- |
| Gateway | `custoking-api-gateway-dev-mxg7hw51` |
| Identity | `custoking-identity-service-dev-mxg7knxy` |
| Frontend | `custoking-frontend-dev-mxg7n41x` |
| School Core | `custoking-school-core-service-dev-mxg7pv9o` |
| Operations | `custoking-operations-service-dev-mxg7sw0n` |
| Billing | `custoking-billing-service-dev-mxg7ugcy` |
| Platform | `custoking-platform-service-dev-mxg7xfwf` |

The release workflow passed the seven service test jobs, exact-digest scans, migration and rollout gates, revision checks and signing. The archived `services-smoke.json` matched the seven runtime image references in `images.json` and the revisions above. The frontend returned HTTP 200, and `gateway-smoke.json` recorded `UP` at 14:26:46 UTC. A separate post-release request also returned `UP`. At 14:28:30 UTC, `dev-approvals.json` recorded the approval tags for the seven immutable images. [Release evidence artifact](https://github.com/custokingkr-dev/ims-v1/actions/runs/48317674694/artifacts/16296966172) · [Release job and individual gates](https://github.com/custokingkr-dev/ims-v1/actions/runs/48317674694/job/148357792674)

The School Core revision had `CATALOG_PRODUCT_FORM_ENABLED=true`. Platform had `BROADCAST_DISPATCH_MODE=DRY_RUN`, `BROADCAST_LIVE_ENABLED=false` and `MSG91_DRY_RUN=true`. The local [browser](frontend.md#reproduce-a-browser-write-and-postgresql-readback) and [settlement](platform.md#dashboards-command-center-and-approvals) checks used synthetic data. For a hosted order, look up its owner record by order ID, then follow the tracker or payment references its workflow uses. External message delivery requires the provider receipt for that message.

## Synthetic acceptance on 2026-12-10

The application follow-up merged to `dev` as `ab6ad026005723847ae62340b5601a0b944c3c69` in [PR #409](https://github.com/custokingkr-dev/ims-v1/pull/409). Its [PR CI](https://github.com/custokingkr-dev/ims-v1/actions/runs/48519118415) and [CodeQL analysis](https://github.com/custokingkr-dev/ims-v1/actions/runs/48519118254) completed successfully for source commit `6104342491b91a7234c533b33ca30b20e958b8f6`.

| PR check | Observed result |
| --- | --- |
| School Core `mvn -B test --no-transfer-progress` | 1,269 tests, zero failures/errors/skips. |
| Platform `mvn -B test --no-transfer-progress` | 547 tests, zero failures/errors/skips. |
| Gateway `npm test` | 125 passed, zero failed/skipped. |
| Frontend `npm run test:coverage`, `npm run build`, `npm run test:e2e` | 842 unit tests and 118 browser tests passed; production build succeeded. |
| Frontend `npm audit --audit-level=high` | Zero vulnerabilities reported. |
| Four affected Docker builds and image scans | Gateway, frontend, Platform and School Core passed the configured HIGH/CRITICAL vulnerability gates. |
| Static architecture, reporting dispositions, acceptance guards, privacy, secrets, runtime roles and deployment configuration | All selected checks passed. The Maven-wrapper matrix was skipped because wrapper inputs did not change. |

The authorized scope is shared-dev synthetic fixtures, dry-run messaging and an isolated synthetic restore. Production promotion, a copy of shared-dev data, and a live provider receipt are outside that scope. The working branch starts at `5bdc94b0c05a33729372281a756f72eefbd2e0ad`; the checks below initially used the seven December 9 serving revisions above. Their results do not establish every school's configuration.

The [feature runner](../../scripts/verify-dev-feature-flows.mjs) uses the fixed dev gateway, verifies active school 1 is `Local Demo School`, and records mutation intents before sending. Run `node scripts/verify-dev-feature-flows.mjs feature-20261210-a1` from the repository root to resume the existing local journal at `artifacts/feature-acceptance/feature-20261210-a1.json`. A new run ID creates new synthetic business records. Credentials stay in memory, uncertain creates require exact ownership reconciliation, and sessions are logged out in `finally`. Retain the journal when retrying. Synthetic orders and settlement evidence remain for audit.

| Journey | Observed evidence |
| --- | --- |
| Managed Drive folder | School 1 provisioning returned `READY` for `ay_2026_27`. This verifies the hosted runtime's access for this school and year. |
| Notebook placement and callback | `CK-1025`, number `NB-LDS_BEN-26-12-10-0013`, resolved to `NOTEBOOK_ORDER_TRACKER`. Completing the synthetic first checklist advanced to `PRODUCTION_PLANNING` with one completed step. The owner status/progress matched Operations and `trackerPending=false`. The synthetic checklist did not send a message. |
| Certificate placement | `CK-1026`, number `CF-LDS_BEN-26-12-10-0001`, resolved to `GENERAL_ITEM_ORDER_WORKFLOW` at `ORDER_DETAILS`. The owner, number lookup and tracker summary agreed with `trackerPending=false`. |
| Broadcast dry run, repeat and withdrawal | Run `product-20261210-a1` used owned synthetic student `9911153`. Broadcast `0610f814-e3c7-4856-8c8b-31840167e38f` reached `DRY_RUN_COMPLETE` with exactly one synthetic attempt, five suppressed recipients and zero delivered. Queue replay kept that same one attempt. After consent withdrawal, broadcast `55b4688a-1ce0-4319-8bd5-b602394527ec` suppressed all six recipients; the synthetic reason was `SCHOOL_COMMUNICATIONS_NOT_GRANTED`. Cleanup confirmed withdrawn consent and denied policy, and logout succeeded. The synthetic guardian and audit history remain. |
| Procurement settlement | Before the fix, `FF-017` reached owner state `FULFILLED` with a 63-rupee winner, but event 41 overwrote the fact after event 44 and removed the winner. After V37 and the new Platform revision, the guarded replay of only `operations:44` committed at 10:19:06 UTC. The resumed runner observed a 6,300-paise due, persisted vendor payment, and observed the due disappear after projection. |
| Approval retries | Separate fixture `FF-018` returned 428 without `expectedStatus`. A valid bursar approval succeeded once; repeating that stage returned 409 immediately and again after the projection advanced. The owner remained `AWAITING_PRINCIPAL`. The runner then rejected its fixture and confirmed `REJECTED`. |

The ordering regression now checks producer outbox sequence before replacing a procurement fact. Operations emits `operations:<outbox id>` while holding the request lock. Reporting migration V37 adds `source_event_sequence`; legacy facts use occurrence time until a sequenced event is accepted. A sequenced fact rejects older and unsequenced snapshots. A database trigger also rejects an old projector's update that omits or fails to advance the stored sequence; raising SQLSTATE 40001 keeps the inbox event available for a compatible consumer's retry. A rollback must retain a sequence-aware projector. No historical inbox is automatically replayed. The PostgreSQL test first failed on the observed stage regression, then `FirefightingFactProjectionIntegrationTest,ReportingFactRlsIntegrationTest,ReportingEventInboxProcessorRetryTest` passed **28 tests with zero skips** after the ordering and mixed-revision regressions first failed. [Emitter](../../services/operations-service/src/main/java/com/custoking/ims/operationsservice/outbox/OutboxRelay.java) · [Projector](../../services/platform-service/src/main/java/com/custoking/ims/platformservice/application/projection/FirefightingFactProjector.java) · [Guard](../../services/platform-service/src/main/java/com/custoking/ims/platformservice/persistence/FirefightingFactReadRepository.java) · [Migration](../../services/platform-service/src/main/resources/db/migration/reporting/V37__firefighting_projection_sequence.sql) · [Regression](../../services/platform-service/src/test/java/com/custoking/ims/platformservice/application/FirefightingFactProjectionIntegrationTest.java)

The acceptance helper's logout now includes the dev browser Origin required by the gateway. `node --test scripts/run-dev-workflow-acceptance.test.mjs` passed **14 tests**, including session revocation headers and journal replay guards. `node --test scripts/tests/verify-dev-feature-flows.test.mjs` passed **2 fixture tests** proving a completed run performs no further mutation and a lost final rejection response resumes without another approval or duplicate fixture. The hosted `node scripts/verify-dev-feature-flows.mjs feature-20261210-a1` run exited 0 with `completed=true` and `logoutConfirmed=true`, recording all the results above in its durable journal.

The one-event replay required the dev database, successful reporting migration V37, exact school/title/status/winner ownership for `FF-017`, no owner event newer than 44, and the matching already-processed inbox payload. A failed guard would abort the transaction. It reset only that inbox row for the normal consumer, preserving its event ID and payload. Temporary Cloud Run execution `ims-feature-read-20261210-jpflr` exited 0 and logged COMMIT. No other historical event was replayed. The temporary diagnostic/replay job was deleted after acceptance.

The broadcast command was `powershell.exe -NoProfile -ExecutionPolicy Bypass -File scripts/run-dev-broadcast-acceptance.ps1 -StudentId 9911153 -RunId product-20261210-a1 -PolicyEvidenceSource PublicManifest -Apply`. It made 36 bounded HTTP requests and nine cloud reads. Natural Scheduler ticks and Platform drain requests both returned 200 at 09:37 and 09:38 UTC on `custoking-platform-service-dev-mxg7xfwf`; the runner did not invoke a drain. Its journal is `artifacts/product-dev-release-2026-09-26/product-20261210-a1-broadcast-journal.json` (the directory retains its historical name). The PowerShell policy/logout fixture suite passed **20 checks** after a failing-before/passing-after logout-Origin regression. [Broadcast runner](../../scripts/run-dev-broadcast-acceptance.ps1) · [Offline guard checks](../../scripts/tests/dev-broadcast-public-policy-test.ps1)

## Pre-release serving revisions

Form a revision name as `custoking-<service>-<environment>-<suffix>`. For example, production school core was `custoking-school-core-service-prod-muiz4roa`.

| Service | Dev suffix | Prod suffix |
| --- | --- | --- |
| frontend | 00076-gnn | muizuynr |
| api-gateway | 00056-lfz | muizqz00 |
| identity-service | 00044-99k | muiz9560 |
| school-core-service | 00098-vcv | muiz4roa |
| operations-service | 00047-lvd | muizdih5 |
| platform-service | 00052-fch | muizm9b1 |
| billing-service | 00040-qf6 | muizhw15 |
| dashboard | No service listed in this region | 00012-jg4 |

## What the revisions enable

| Feature | Dev | Prod |
| --- | --- | --- |
| Gateway | Auth `enforce`, upstream auth `auto`, local JWT precheck `disabled` | Auth `enforce`, upstream auth `auto`, local JWT precheck `enabled` |
| Approval caller identity | Platform, Operations and School Core each granted the gateway runtime account `roles/run.invoker` on the service. Each serving revision listed the gateway in `USER_CONTEXT_CALLER_SERVICE_ACCOUNTS`. The Platform account was absent from those lists. | The gateway had service-level invoker grants on all three services. The three serving revisions had no explicit user-context caller list. Verify the deployed binary and its effective policy before making a production trust claim. |
| Password recovery | Public frontend `GET /api/v1/auth/password-reset/capabilities` returned HTTP 200 and `enabled=false` | Same observed result |
| Drive photo import | Drive enabled, service-account mode, root binding present | Same settings. Folder contents and per-school Drive access need a scoped application session. |
| Structured orders and tracker | `CATALOG_PRODUCT_FORM_ENABLED=true`, tracker base URL present. On Dec 6, Operations returned 201 to a tracker creation POST and school core returned 204 to a status callback PUT on the revisions above. | **Form flag true.** The [production target](../../deploy/clouddeploy/targets-prod.yaml) sets false. The serving revision had no `CATALOG_TRACKER_BASE_URL` binding. Check both revision settings and the chosen category's workflow before inferring tracker availability. |
| Broadcasts and generic notification delivery | Dispatch `DRY_RUN`, worker ready, live disabled, provider `logging`, MSG91 dry-run true | Dispatch `OFF`, worker unready, live disabled, provider `logging`, MSG91 dry-run true |
| Attendance absentee delivery | `dry-run` | `dry-run` |
| Erasure journal | Enabled. The current control object's generation and SHA-256 matched the serving revision. The body matched its configured lineage, epoch, project, source instance and database, with state `ACTIVE`. | No journal-enabled or journal-bucket binding on the serving revision. The [checkout default](../../services/school-core-service/src/main/resources/application.yml) is disabled. |
| Reporting projections | No `REPORTING_EVENT_PROJECTION_ENABLED` override on the serving revision. The [checkout default](../../services/platform-service/src/main/resources/application.yml) is true. See push evidence below. | Same observation |

The per-user role, school entitlements and category configuration are application data. A revision setting alone leaves these conditions open. [Workspace visibility](frontend.md#who-sees-each-panel)

The historical target placed `catalog_product_form_enabled` on Identity. The School Core manifest uses a literal `true` when its own target supplies no substitution. That explains how the production revision could serve `true` despite the documented hold. Commit `8aaac128` restored the intended production value to `false` pending a dev order walkthrough. Commit `944695fe` places each environment's value on School Core and makes the renderer require an explicit boolean there. Reconciliation changes a Cloud Deploy target. A subsequent School Core rollout applies its value to a serving revision. [Production hold](https://github.com/custokingkr-dev/ims-v1/commit/8aaac12837c4ce1832971681ec5b290c5d8c1f30) · [Target correction](https://github.com/custokingkr-dev/ims-v1/pull/406) · [Manifest](../../deploy/cloudrun/school-core-service.yaml) · [Renderer](../../scripts/render-clouddeploy-targets.ps1)

The August production migration recorded read, list and write access to the configured Drive root under the runtime identity. The September dev acceptance recorded a private synthetic quotation upload, matching download digest and completed cleanup. It also recorded a broadcast reaching `DRY_RUN_COMPLETE` with one logging attempt, no confirmed deliveries and no additional attempt on replay. These observations belong to their stated releases. [Drive migration evidence](../current-state/gaps-and-drift.md) · [Dev acceptance](../product/dev-release-acceptance-2026-09-26.md)

## Storage, scheduler and messaging

| Boundary | Observed evidence | What it establishes |
| --- | --- | --- |
| PostgreSQL | Each project listed its `custoking-db-<environment>` instance as `POSTGRES_16`, `RUNNABLE`, activation `ALWAYS`. | Cloud SQL instance status. The [browser verification](frontend.md) addresses application persistence separately. |
| Object storage | Both school-core revisions bound their environment's student-photo bucket. Both Operations revisions bound their quotation-document bucket. All four buckets existed in `ASIA-SOUTH2` with uniform bucket-level access and enforced public-access prevention. The bucket policies granted School Core `storage.objectAdmin` on photos and Operations the custom `quotationDocumentRuntime` role on quotations. Dev's journal bucket had two conditional School Core role bindings. | Monitoring showed successful `WriteObject` and `ReadObject` for **both** photo buckets in the window below. The metrics aggregate callers and object prefixes. Quotation buckets showed metadata/list activity in that window. The dated dev quotation acceptance and local adapter tests identify individual operations. |
| Erasure and recovery | Read the dev control object at the generation returned by Storage and compared the bytes with the deployed digest. Earlier [runtime permission evidence](../security-remediation/acceptance-dev-erasure-journal-runtime-permissions.json) identifies the writer and allowed operations. Earlier [synthetic photo erasure evidence](../security-remediation/acceptance-live-durable-photo-erasure.json) identifies its release and outcome. | Current control state and historical dev checks. Restoring a new clone and replaying intents requires the [recovery procedure](school-core.md#student-erasure-and-recovery). |
| Reporting events | All three outbox owners in each environment referenced the corresponding `ims-reporting-events-v1-<environment>` topic. Each reporting push subscription was ACTIVE and targeted Platform's `/api/v1/pubsub/reporting-events`. Both had positive `ack_204` push counts in the observation window. | Reporting messages reached an acknowledging HTTP handler in both environments. To establish a particular projection, correlate its event ID with the inbox and fact. [Event consumers](background.md) |
| Notifications | Both notification push subscriptions were ACTIVE and targeted Platform's `/api/v1/pubsub/notifications`. Both environments configured separate notification/reporting dead-letter topics, 10 delivery attempts and 10–600 s retry backoff. The Monitoring query found no positive notification push counts in the window. | The subscription exists. An inbox acceptance, dry-run completion and external delivery receipt each have their own evidence. Live delivery is disabled on both serving revisions. [Dispatch and receipts](platform.md#broadcasts-and-sender-setup) |
| Schedulers and drains | In `asia-south1`, school core, Operations, Billing and Platform each had an enabled async relay job in both projects. Dev also had an enabled Identity relay. Scheduler showed attempts on Dec 9. Cloud Run logged HTTP 200 for the Platform drain at 13:14 UTC in each project. | The Platform handlers accepted invocations. Work completed per invocation depends on what was queued. The public password-reset capability remained disabled in both environments. |

Monitoring window was 2026-11-09 00:00 through 2026-12-09 00:00 UTC. Queries used `pubsub.googleapis.com/subscription/push_request_count` and `storage.googleapis.com/api/request_count` with daily sums, selecting the named subscriptions or buckets and positive samples. The request-log checks used the service, exact method, path pattern, 2xx status and timestamp. The two dev tracker requests show activity on the two legs independently. An order-level round trip needs a shared order ID or trace. [Monitoring query pattern](../../scripts/read-dev-capacity-evidence.ps1) · [Tracker handoff](school-core.md#catalog-orders-assets-and-operations-workflows)

## Local integration checks

On 2026-12-10, `StudentErasureJournalIntegrationTest` passed 11 cases with zero skips. Its synthetic restore case uses `pg_dump -Fc` before erasure, restores that archive with `pg_restore --exit-on-error` into a second disposable PostgreSQL 16 container, and then calls `StudentReadRepository.reconcileErasure` with the generation-pinned intent created after the backup. The restored target disappears, the unrelated student stays, and repeated replay leaves one receipt, one photo-cleanup entry and one deletion event. The journal store and photo adapter are fixtures. This verifies a database restore and owner replay in the user-approved synthetic scope. [Restore test](../../services/school-core-service/src/test/java/com/custoking/ims/schoolcoreservice/erasure/StudentErasureJournalIntegrationTest.java)

Run the Maven wrapper from the repository root with `-o -f services/<service>/pom.xml '-Dtest=<selectors>' test --no-transfer-progress` to repeat the recorded selections in a populated checkout.

- **Platform.** `PubSubPushControllerTest,Msg91BroadcastLiveProviderTest,Msg91NotificationDeliveryProviderTest,BroadcastDispatchRepositoryIntegrationTest` passed 42 tests. These cover push admission, provider contract behavior with test doubles, and durable queue, retry and deduplication behavior against disposable PostgreSQL. External delivery was disabled on both observed revisions. [Push entry](../../services/platform-service/src/main/java/com/custoking/ims/platformservice/api/internal/PubSubPushController.java) · [Database test](../../services/platform-service/src/test/java/com/custoking/ims/platformservice/persistence/BroadcastDispatchRepositoryIntegrationTest.java)
- **School core.** `GcsErasureJournalStoreTest,StudentPhotoStorageTest,CatalogOrderAssetStorageTest` passed 32 tests. One catalogue local-path check skipped because this Windows session lacks the symbolic-link privilege. These exercise the journal SDK contract with a mock, portrait handling and the catalogue local adapter. [Journal test](../../services/school-core-service/src/test/java/com/custoking/ims/schoolcoreservice/erasure/GcsErasureJournalStoreTest.java) · [Catalogue asset test](../../services/school-core-service/src/test/java/com/custoking/ims/schoolcoreservice/infrastructure/CatalogOrderAssetStorageTest.java)
- **Database state.** `PhotoImportRecoveryRepositoryIntegrationTest,ProductOrderWorkflowIntegrationTest` passed 26 tests against disposable PostgreSQL. They exercise photo application/recovery and outbox state, order numbering, workflow handoff and repair. The tracker peer and photo source in these cases are test fixtures. [Photo recovery](../../services/school-core-service/src/test/java/com/custoking/ims/schoolcoreservice/photoimport/PhotoImportRecoveryRepositoryIntegrationTest.java) · [Order workflow](../../services/school-core-service/src/test/java/com/custoking/ims/schoolcoreservice/persistence/ProductOrderWorkflowIntegrationTest.java)
- **GCS adapter round trips.** Operations' `QuotationDocumentGcsIntegrationTest` and School Core's `CatalogOrderAssetGcsIntegrationTest` each passed once with zero skips. Each used the real HTTP Storage SDK against a disposable Storage Testbench v0.67.0 and verified a synthetic PNG, private/no-store metadata, exact byte readback, cleanup and HTTP 404 on subsequent adapter read. The quotation case also covered required bucket privacy and duplicate creation. These two tests need Docker. [Quotation test](../../services/operations-service/src/test/java/com/custoking/ims/operationsservice/infrastructure/QuotationDocumentGcsIntegrationTest.java) · [Order asset test](../../services/school-core-service/src/test/java/com/custoking/ims/schoolcoreservice/infrastructure/CatalogOrderAssetGcsIntegrationTest.java)

## Repeat a targeted read

1. Pass the project explicitly. In the service's region, run `gcloud run services describe SERVICE --project=PROJECT --region=asia-south2 --format="table(status.traffic.revisionName,status.traffic.percent)"`. Inspect each revision receiving traffic. Keep its name with the result.
2. Inspect only the setting relevant to the question. In PowerShell, the following example displays the product-form flag on the observed production revision. An empty result means the variable was absent. Consult the corresponding image/configuration before inferring an effective default.

   ```powershell
   $revision = gcloud run revisions describe custoking-school-core-service-prod-muiz4roa --project=custoking-prod --region=asia-south2 --format=json | Out-String | ConvertFrom-Json
   $revision.spec.containers[0].env | Where-Object name -eq CATALOG_PRODUCT_FORM_ENABLED | Select-Object name,value
   ```

3. For infrastructure readback, use `gcloud sql instances list`, `gcloud storage buckets describe gs://BUCKET`, `gcloud pubsub subscriptions describe SUBSCRIPTION` or `gcloud scheduler jobs describe JOB --location=asia-south1` against the same project. For a delivery question, select the subscription and response class in Monitoring, or select the service, method, path and HTTP status in request logs. A provider delivery claim needs a receipt associated with that attempt. [Release evidence runbook](../runbooks/deployment-evidence.md)


## Notebook bill-book and belt corrections in dev

Observed **13 December 2026, Asia/Kolkata**. [PR #441](https://github.com/custokingkr-dev/ims-v1/pull/441) released application **`d094b694ee8c2d535d43e923b2d087f9e0a8ccbe`**, from head `c905119724f223509c5563391705de0784c140b6` and base `333412ce12df5be2719795e4075481a03278e31f`; merged/tested tree `aa4b60364ec941da14a6066bfa3633dd6ba9ddda` matched. [Feature trace](workflow-corrections-2026-12-13.md) records notebook retirement/old-revision fencing, custom pages/comments and category-scoped belt checks.

[CI run 49033142014](https://github.com/custokingkr-dev/ims-v1/actions/runs/49033142014) passed, attempt2. Evidence artifact **16642058238**, SHA-256 `93c4d2aa75fcfce0505a79e2bec579ee35d21e97940044193c4491903f5fe765`, binds exact head/base/tree and required jobs. Linux Operations **685** and School Core **1302** passed with zero skips/failures/errors; frontend/gateway, role invariants, privacy, static audits and both CodeQL jobs passed. Local frontend **1020**, production build, full browser **160** and contract tests **33** passed. One Maven bootstrap download failed before privacy tests; retry ran only that job and dependent summary. No successful service suite was restarted.

[Automatic dev CD run 49034121146](https://github.com/custokingkr-dev/ims-v1/actions/runs/49034121146) reused CI, skipped duplicate validation and built/deployed the four affected images. Release artifact **16643130591**, SHA-256 `ef5561b3ed3405436aba3564f4611af8a93b5f53a58be7a4f72a07a19d836e2c`, binds immutable/runtime digests, exact-image HIGH/CRITICAL scan success, GitHub OIDC signatures, dev approval tags, migration/health evidence and source IDs. The private verifier downloaded/hash-checked the archive and compared serving inventories.

| Updated service | Ready revision | Runtime digest |
| --- | --- | --- |
| api-gateway | `custoking-api-gateway-dev-00066-r2x` | `sha256:2e6ce105b12bdaa7ac047edb5c0896924abb92b6e0aeae11b93fd625fa94505d` |
| frontend | `custoking-frontend-dev-00085-xvg` | `sha256:45f6a68b1d2972fa478a6660850c269196e51929843005cf20872b06c3de0a43` |
| operations-service | `custoking-operations-service-dev-00055-bxr` | `sha256:5385fe70cd10f6a074279c0e9a005a6acd465f1bed94f58514a26a952f5925dd` |
| school-core-service | `custoking-school-core-service-dev-00106-zjp` | `sha256:190b06664854eb7fa223f195a7a4e7bb305c0b00efc1f62985788ea2353a1a7a` |

Owner evidence: workflow **V29**, three migrations applied; firefighting V14 unchanged. School Core catalog **V43**, one applied; tenant_school V31/student V39/attendance V11/fee V11 unchanged. All seven dev services served 100% traffic. All eight production image/revision/traffic tuples were unchanged, compared with the saved pre-release inventory. Production application code was not promoted.

Hosted fixtures under Local Demo School (ID 1): **CK-1062** verified five-stage non-custom notebook/Binder-only policy, three/seven replacement checks and old-key HTTP400; **CK-1063** verified custom pages 72?96 through reload/edit/place/summary and four/four replacement checklists; **CK-1064** used a fresh actual hosted browser to save/complete intake with no PDF, inspect its saved table/school QC group and read all five belt checks. Hosted screenshot inspected. Complete lifecycle, permission, ordinary-owner/mixed-revision migration and asynchronous callback coverage comes from owner tests; no full hosted multi-stage production lifecycle is claimed.

Synthetic Operator Superadmin **188** was disabled and its login rejected; browser/staff/root logouts were confirmed. Marked managed orders remain for audit because no cancellation API exists. Live WhatsApp remained DISABLED; provider attempts and reserved INR cost had zero delta. External Meta activation and a designated real receipt remain separate prerequisites.

Private retained evidence: `artifacts/dec13-workflow-corrections/` (CI/release bindings and archives, before/after inventories, hosted journal/screenshot, exact commands/logs and local reports). `workspace-completion.json` records the final primary-workspace sync/artifact-preservation handoff. The original screenshot session's precise cause remains unknown; the current fresh hosted path passed. Primary `.vscode/settings.json` remains excluded.

## Printed workflow checks, saved tables and stale-template recovery in dev

Dev application commit **`f1494542b482f022ef1a397aae82fed4b581d7cf`** ([PR #443](https://github.com/custokingkr-dev/ims-v1/pull/443)) implements the ten 13 December 13:26 proposals. [Feature trace](print-workflows-2026-12-13-1326.md) reconciles flex CDR/ribits, flute cutting/typed multiline quantities, standee pasting, every managed non-notebook table/PDF policy and cache recovery without replay. Baseline `f27e531c5f7c2bc2557ccfb2eb2c49b92d43fb45`; PR head `08e51a40dbfae75169daa219491297e0596a1082`; tested and merged tree **`cda9aab734627ef226ffae7c88826a87c2ea58b6`** matched exactly.

[CI 49093432229](https://github.com/custokingkr-dev/ims-v1/actions/runs/49093432229) passed, attempt2. Evidence artifact **16668460292**, SHA-256 `c43789b33f534be4547113d4bb139d18f95cd3d04012b1109f904f945bf5a2e6`, binds head/base/tree/scope and required jobs. Linux Operations **690**, School Core **1309** and frontend **1031** passed; full browser **170** passed. No Linux owner tests skipped. Role invariants, privacy, static audits, secret scan and both CodeQL jobs passed. Initial school-core dependency resolution failed on Maven Central HTTP429 before tests; only failed jobs/dependent summary were rerun. Successful suites were retained. Local gateway 146 and contract 33 checks passed; frontend audit reported zero vulnerabilities. Independent whole-branch review approved with no findings.

[Automatic dev CD 49094668953](https://github.com/custokingkr-dev/ims-v1/actions/runs/49094668953) succeeded and reused exact-tree CI, skipping duplicate validation. It built only frontend, Operations and school-core; the contract-description edit did not change the gateway runtime. Release artifact **16668009110**, SHA-256 `932df58da5e0929b0c79e7e6c5ff74650fb7f41ec1b3dd74d354388546ab3bd1`, was downloaded and hash-checked. The private verifier bound exact image digests/source IDs, HIGH/CRITICAL scan success, GitHub OIDC signatures, dev approval tags, migration results and readiness to the commit.

| Updated service | Ready revision | Runtime digest |
| --- | --- | --- |
| frontend | `custoking-frontend-dev-00086-bnl` | `sha256:1ac95cbb982057c0e1cf6e979fdf0a7c2d178bf4fbbb736eb9cbd77434c5c554` |
| operations-service | `custoking-operations-service-dev-00056-46m` | `sha256:08cb047ce5f665292474c64169ef165cb4376b4b6d9cc644e94840d70c53e56f` |
| school-core-service | `custoking-school-core-service-dev-00107-26d` | `sha256:a627708cf2894a350772e1901369475f06886f81337e60d557b0ac08a8c2158b` |

Workflow **V30**, one migration applied; firefighting V14 unchanged. School Core catalog **V43**, zero new migrations; tenant_school V31/student V39/attendance V11/fee V11 unchanged. At `2026-12-13T09:58:52Z` (**15:28:52 IST**), all seven dev services served 100% traffic. All eight production image/revision/traffic tuples matched the saved pre-release inventory. No production application promotion occurred.

Hosted run `print-20261213-p1326` used Local Demo School (ID 1) and four explicitly marked fixtures. Live template reads reconciled all ten managed non-notebook categories and the retained notebook PDF. **CK-1068 FLEX**, **CK-1069 FLUTE_BOARDS**, **CK-1070 STANDEES** and **CK-1071 CERTIFICATES** were created/placed and opened through actual hosted All orders search/View. Each showed saved tables and no PDF control. Flex 3 CDR/4 QC/ribits follow-up, flute cutting and standee pasting were visible. Flute boards saved/completed intake without a retired PDF payload and showed 200 at 1x1.5ft plus 50 at 4x3ft, total 250, in intake/planning; mobile 390px planning table and no-page-overflow assertions passed. Desktop intake/mobile planning screenshots were visually inspected. These are hosted observations, not fixture-backed browser replies.

Synthetic OSA **189** was disabled and its login was rejected. Browser/staff/root logouts were confirmed. All journaled writes have confirmed outcomes. Marked managed orders remain for audit because no cancellation API exists. Live WhatsApp remained **DISABLED** with zero provider-attempt and reserved-INR-cost delta; no external group was opened or real provider send requested.

The exact original screenshot-session cause remains unknown. Local tests explicitly reproduce its stale-PDF-template/current-owner400 condition, recover without replay and require a normal user retry. Full hosted multi-stage production lifecycle is not claimed: owner tests cover permissions, migrations/mixed revisions and subsequent gates. Meta account/sender/template activation and a designated real receipt remain external prerequisites.

Retained private evidence: `artifacts/dec13-print-workflows-1326/` (CI/release archives and bindings, inventories, journals/screenshots, commands/reports and independent review). `workspace-completion.json` records the final primary sync, preserved evidence and owned-worktree cleanup. Primary `.vscode/settings.json` remains excluded.

## Telegram operations messaging in dev

Application **`80d57ef7d95195e129327ca1efeb0b185b5a7f52`** is deployed to dev from [PR #445](https://github.com/custokingkr-dev/ims-v1/pull/445). Review covered `7a6de6fb` through `df5e4a3b`; the merged tree `2ac629ad05a2e8db30f738540dee9b73d4f0d646` equals the tested feature tree. The single fresh review found no Critical issues and four Important issues, all reproduced and fixed with regression tests. [Feature trace](telegram-operations.md) · [Bot setup](../runbooks/telegram-operations.md).

[CI run 49119797308](https://github.com/custokingkr-dev/ims-v1/actions/runs/49119797308) passed on attempt 2. Operations initially failed dependency collection with Maven Central 429 before tests; only failed work was retried. Linux owner suites passed Platform 718, Operations 697, Identity 273 (one skipped), School Core 1,309 and Billing 105; Gateway 147 tests passed. Frontend passed 1,061 tests in 127 files, production build and all 177 authenticated browser cases, including seven Telegram journeys. Scope-required static/privacy/role/Windows/CodeQL checks passed. Artifact `16679320752` (SHA256 `266b47d96caafd4dc4bf6dce22e6d79465e5eaf4494e3259cbf0439dd88be460`) was downloaded and checked against the exact head/base/tree/scope and required results. CD reused it, skipping duplicate validation. Local final checks additionally passed 59 production-bundle cases, contract/client parity, authorization/deployment audits, guarded-class parity and Gitleaks across all six feature commits.

[CD run 49120992567](https://github.com/custokingkr-dev/ims-v1/actions/runs/49120992567) completed successfully. Release artifact `16679988405`, SHA256 `db13835c16f476325a349d5804dc163e3c527bc3a64b2b5cdcc5f1ab454f9f79`, was independently downloaded and bound to all seven scanned/signed/approved images, ready serving revisions, gateway health and five owner migration reports. Full Cloud Deploy configuration rollout applied the new server settings and caller allowlist. Identity V17 and notification V20 each executed one migration; workflow V30/catalog V43 and other schema versions were unchanged. Signed image approvals are evidence for a possible later promotion; no production deployment occurred.

All seven dev services were ready at 100% traffic. The independent serving inventory at **2026-12-13 20:15:38 IST** matched these runtime digests and revisions; all eight production image/revision/traffic tuples were unchanged from the pre-release inventory.

| Service | Ready dev revision | Runtime digest |
| --- | --- | --- |
| api-gateway | `custoking-api-gateway-dev-mxlxyrb8` | `sha256:dfd88f04c87f03a0dbf39408a8f141c43668f7669b58ac3fca24b9b8173dc906` |
| billing-service | `custoking-billing-service-dev-mxlyav31` | `sha256:c0f51f30efcfca0d8a45ecce474259ad74f8b9f69c557f49f4b7152fe0522172` |
| frontend | `custoking-frontend-dev-mxly3np6` | `sha256:e71658c9acf48888226e89df7ef69c12c1b78ec48f827cac61d7ab4a022907cd` |
| identity-service | `custoking-identity-service-dev-mxly1cun` | `sha256:94201dbe2c99cc6358a5f65ee8ee0b9186aa9b4c4821ef49eb125607c63c2030` |
| operations-service | `custoking-operations-service-dev-mxly9jig` | `sha256:2e9fed8e6b1961463a5f700ad83e3159deac93422cf08616c2039017f91c2b2f` |
| platform-service | `custoking-platform-service-dev-mxlydnay` | `sha256:cb29e1d9f3789b59ad91b5e258a0209121e396a618dfbb3c7f7dadc2a9f14400` |
| school-core-service | `custoking-school-core-service-dev-mxly6b18` | `sha256:f31709600429c7a593b3b3e649e7dbe5c15fb77535a3266af81f59bfe0f2e55a` |

Only the dev Identity service's `roles/run.invoker` edge for `ims-platform-dev@custoking-dev.iam.gserviceaccount.com` was added; before/after comparison confirmed every existing binding was preserved. A bounded temporary Cloud Run Job used that actual Platform principal and a signed audience-bound token: health 200, active synthetic OSA Telegram authority 200/allowed, absent identity 200/denied and invalid capability 400. The job was deleted. No bot token or provider call was involved.

Hosted run `tg-20261213-final` used the guarded Local Demo School (ID 1), synthetic OSA 190 and marked notebook **CK-1079**. Superadmin's global Telegram read returned 403; OSA could read setup and save DRY_RUN. Missing-bot verification/LIVE/invitation returned 409, registration sync processed 0, arbitrary destination creation returned 404 and stale settings returned 409. Actual Scheduler processing relayed one first displayed-date change **15→18 December** into the independent Telegram consumer. It recorded DRY_RUN/SUPPRESSED/NO_ENROLLED_RECIPIENTS with zero messages because no destinations were enrolled. A stale save conflicted, an unchanged save preserved one event, and Superadmin could read this scoped history. This verifies hosted handoff/policy/history, not real enrollment or sending.

The fresh hosted frontend displayed company-bot instructions, disabled verification and no password/token input at desktop 1440 and mobile 390 widths. The first resize capture caught the navigation transition; a separate fresh 390px browser session waited for the drawer to be off-canvas and confirmed the final DISABLED view with no document overflow. Final captures were inspected. OSA 190 and the mobile-only OSA 191 were self-disabled and their logins rejected; browser/staff/root sessions logged out. Telegram settings were restored to **DISABLED**, version 2, with deployment live admission false. WhatsApp stayed **DISABLED**, with zero attempt/reserved-cost delta. No destinations or Telegram messages were created. CK-1079 remains explicitly marked for audit because managed orders have no cancellation API; no contact or vendor work was requested.

Remaining external setup is explicit: the company bot does not exist yet. Create it through BotFather, securely bind a pinned managed secret, verify actual personal/group enrollment, then perform designated live acceptance. Real Telegram acceptance/delivery, a real outage-lateness scenario and provider-side Stop/removal are not hosted observations; local protocol/owner tests cover these code paths, including the approved 15-minute cutoff. No live provider outcome is claimed.

Private evidence is retained under `artifacts/telegram-operations/`: CI/release archives and binding checks, serving/IAM inventories, command logs, owner reports, hosted journals, signed-authority execution proof and screenshots. `preservation-manifest.json` records copied hashes; `workspace-completion.json` records final primary sync and preserved settings. The owned worktree is retained with ignored scratch/evidence; unrelated worktrees remain untouched.
