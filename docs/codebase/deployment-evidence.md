# Deployed feature settings and activity

The baseline below was observed on 2026-12-09 before the dev release, using read-only Cloud Run, Cloud SQL, Storage, Pub/Sub, Scheduler, Logging and Monitoring queries in `custoking-dev` and `custoking-prod`. Each listed Cloud Run service sent 100% of traffic to one revision in `asia-south2`. The [index](INDEX.md#verification) records local checks. The [runtime map](system.md#feature-switches-and-access-gates) describes application defaults, manifests and tenant-specific gates.

## Dev configuration reconciliation

On 2026-12-09 the dev reconciliation applied the targets and pipelines at `0bdf98718b0485c16c92c00d674b273f3dc48185`. The School Core target readback returned `catalog_product_form_enabled=true` with update time 13:42:29 UTC. The workflow operated on dev and completed successfully. Application rollout has a separate workflow and evidence artifact. [Configuration PR](https://github.com/custokingkr-dev/ims-v1/pull/406) · [Dev reconciliation](https://github.com/custokingkr-dev/ims-v1/actions/runs/48315199210)

## Application release in dev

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
