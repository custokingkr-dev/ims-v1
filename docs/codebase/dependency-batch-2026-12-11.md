# Dependency batch review — 2026-12-11

This batch starts at `2020708e06bcc83163fe8f77b885ef0d573c506c` on `dev`. It consolidates eight applicable dependency proposals, preserves Node 24 / npm 11 / Java 25 and the gateway's OpenTelemetry JS SDK 2 contract, and includes the two existing Guava pin corrections described below. Local verification does not establish deployed adoption or authorize promotion to `main`.

## Included proposals

| Dependabot PR | Owning manifest | Previous version | Selected version |
| --- | --- | --- | --- |
| #405 | [Frontend Dockerfile](../../frontend/Dockerfile) | nginx 1.31.7-alpine3.24 | 1.31.8-alpine3.24, immutable index `sha256:fed7e14be83cbd2661a75cdc5b872d936cf155d46c327084d30b8df19ae88d72` |
| #399 | [Frontend package](../../frontend/package.json) | axios 1.21.0 | 1.21.1 |
| #398 | Frontend package | Vite declaration ^6.4.4, lock 6.4.5 | 6.4.6 |
| #372 | Frontend package | @playwright/test 1.64.1 | 1.65.0, including playwright and playwright-core |
| #369 | Frontend package | lucide-react 1.60.0 | 1.70.0 |
| #389 | [Java parent](../../pom.xml) | Google Cloud libraries BOM 26.90.0 | 26.93.0 |
| #388 | Java parent | OpenTelemetry GCP auth extension 1.61.0-alpha | 1.62.1-alpha |
| #387 | Java parent | Google auth library 1.54.0 | 1.57.0 |

The frontend declarations retain their `^` ranges; [package-lock.json](../../frontend/package-lock.json) selects exactly the table's targets. Existing ExcelJS 4.4.0, scoped glob 14.0.9 / unzipper 0.12.5 overrides, SheetJS vendor archive and gateway manifests are unchanged. npm's unconstrained refresh initially selected newer minors; the final lock was regenerated from the original lock with the requested versions and checked after a clean install.

## Artifact and compatibility evidence

`npm view <package>@<selected-version> version engines peerDependencies dist.integrity --json` returned all four requested versions. Vite's published Node range accepts Node 24, Playwright requires Node >=20, and lucide-react's React peer range includes the installed React 18. The [Axios release](https://github.com/axios/axios/releases/tag/v1.21.1) raises the follow-redirects floor to 1.16.2 and corrects adapter types; [Vite](https://github.com/vitejs/vite/releases/tag/v6.4.6), [Playwright](https://github.com/microsoft/playwright/releases/tag/v1.65.0) and [Lucide](https://github.com/lucide-icons/lucide/releases/tag/1.70.0) publish the selected releases. The application transport's Axios interceptors and imported Lucide exports passed TypeScript compilation and their unit/browser consumers.

Maven Central returned HTTP 200 for the selected [Cloud BOM](https://repo.maven.apache.org/maven2/com/google/cloud/libraries-bom/26.93.0/libraries-bom-26.93.0.pom), [GCP auth extension](https://repo.maven.apache.org/maven2/io/opentelemetry/contrib/opentelemetry-gcp-auth-extension/1.62.1-alpha/opentelemetry-gcp-auth-extension-1.62.1-alpha.pom) and [Google auth library](https://repo.maven.apache.org/maven2/com/google/auth/google-auth-library-oauth2-http/1.57.0/google-auth-library-oauth2-http-1.57.0.pom) POMs. Reactor `dependency:tree` selected auth 1.57.0 and the extension 1.62.1-alpha in all five services; Cloud BOM consumers selected Pub/Sub 1.160.0 and Storage 2.78.0. The full Maven suites retain the existing dependency-convergence checks and exclusions.

`docker buildx imagetools inspect nginx:1.31.8-alpine3.24@sha256:fed7e14be83cbd2661a75cdc5b872d936cf155d46c327084d30b8df19ae88d72` confirmed the immutable official image index and Linux amd64 manifest. The final frontend image built from the repository Dockerfile with `SECURITY_PATCH_EPOCH=2026-12-11` and ran nginx 1.31.8 as uid/gid 101 (`nginx`).

### Existing Guava pins

[School Core](../../services/school-core-service/pom.xml) and [Operations](../../services/operations-service/pom.xml) explicitly pinned Guava 33.7.2-jre; Identity, Platform and Billing already pinned and selected 33.8.0-jre. The Cloud BOM still imports an older 33.6.0-jre default through first-party-dependencies 3.72.0 and the [GAPIC 2.82.0 BOM's parent](https://repo.maven.apache.org/maven2/com/google/api/gapic-generator-java-pom-parent/2.82.0/gapic-generator-java-pom-parent-2.82.0.pom), so explicit protection remains necessary. Guava's [33.8.0 release](https://github.com/google/guava/releases/tag/v33.8.0) identifies the HashBiMap / LinkedHashMultimap hash-flooding fix for CVE-2026-118042; [Google's Gerrit upgrade](https://gerrit.googlesource.com/gerrit/+/3365fa5731496ec7cc01304c68aabee1c30c22ef) independently identifies that fix. Both existing pins are now 33.8.0-jre, preserving explicit runtime protection without a waiver. The earlier CVE-2026-102554 was already fixed by 33.7.2; it is a separate advisory.

Neither affected service imports Guava or subclasses the ForwardingMap types mentioned in the release's compatibility note. The final dependency tree and affected full suites are recorded below.

## Proposals excluded from this batch

| PR | Evidence and disposition |
| --- | --- |
| #373, WebAuthn | `services/identity-service/pom.xml` has no `com.yubico:webauthn-server-core`. Commit `b082e088b38af8ce7840959d47e7583b0069c618` intentionally removed passkeys and that library; `76631a1b323163c539f01f5266d8d2adbcf8d72c` preserved Guava after removal. Current tests describe removed step-up behavior, and the final dependency tree has no WebAuthn artifact. Reintroducing it would reverse an explicit product decision. |
| #390, gateway OpenTelemetry | Proposes the SDK 3 graph through API 1.10 / auto-instrumentation 0.83. The gateway's existing SDK 2 contract stays in place. |
| #386, GitHub Actions | Belongs to the separately reviewed CI optimization batch; no workflow file is changed here. |
| #371 / #366 / #365 | Their proposed Cloud BOM 26.90.0 / Google auth 1.54.0 / GCP auth extension 1.61.0-alpha were already in the starting parent POM. Those old proposals are superseded by this batch's later targets. |

## Fresh-install workbook harness correction

Before any dependency edits, `npm ci --prefix frontend` succeeded and the full unit suite reported 909 passed / 1 failed. `src/test/workbookArchive.test.mjs` expected `AdmissionNo`, `Class`, `A-14` and `7`, but the Node streaming reader returned unresolved `{ sharedString: n }` objects. A direct ten-workbook probe reproduced this on seven iterations with the unchanged ExcelJS 4.4.0 / unzipper 0.12.5 lock.

The installed unzipper `Parse` implementation emits `end` from writable `finish` while readable metadata entries can still be buffered. An event probe observed data delivery for the first three entries, seven more entries pushed into the paused readable buffer (including shared strings), then `finish`, `end` and reader completion without those metadata data events. ExcelJS 4's `lib/utils/iterate-stream.js` treats that event as completion, allowing its streaming reader to miss trailing shared strings. A native ZIP iterator read all ten expected entries. This finding does not establish that the unused ExcelJS Node streaming reader is repaired.

The browser callers in [BulkImportPanel](../../frontend/src/pages/workspace/panels/BulkImportPanel.tsx), `extractXlsxPhotos` and `downloadImportTemplate`, use `ExcelJS.Workbook` document APIs. The corrected [archive harness](../../frontend/src/test/workbookArchive.test.mjs) retains the streaming ZIP writer and shared-string fixture, extracts actual ZIP XML through the overridden unzipper, checks the string-table values and shared/numeric cell representations, then uses the production document reader and asserts the same exact row values. No application implementation or value assertion was weakened. Independent read-only review found no blocking issue with this test-only scope correction, the dependency lock or the version evidence; a minor BOM comment correction was applied.

## Observed checks

Local tools: Windows, Node 24.15.0, npm 11.12.1, JDK 25.0.3, wrapper Maven 3.10.0 and Docker Desktop engine 29.9.3. Maven commands use the repository wrapper and disposable PostgreSQL 16 Testcontainers. Services run sequentially.

| Command / check | Observed result |
| --- | --- |
| Clean `npm ci --prefix frontend`, followed later by `npm ci --prefix frontend --offline --no-audit --include=dev --no-fund` | Both completed with local worktree node_modules; no junction or shared installed tree. |
| `npm --prefix frontend ls axios vite @playwright/test lucide-react exceljs unzipper` | Exact selected frontend targets; ExcelJS 4.4.0 / unzipper 0.12.5 preserved. |
| `npm --prefix frontend audit --audit-level=moderate --json` | Zero vulnerabilities at every severity on 2026-12-11. |
| `npm --prefix frontend test -- --run` | 119 files, 910 tests passed, zero skips. |
| Archive + group-link workbook selectors, repeated 10 times, then after the second fresh install | Seven tests passed in each run. |
| `npm --prefix frontend run build` | Exit 0; TypeScript and Vite production bundle completed. Existing >500 kB chunk advisory remains. |
| `npx playwright install chromium`; `PLAYWRIGHT_USE_PREBUILT=1 CI=true npm run test:e2e -- --workers=2 --reporter=line` in frontend | Playwright 1.65.0 Chromium revision 1254; 126 tests passed (production-bundle and source-security), zero skips. |
| `npm ci --prefix services/api-gateway`; `npm --prefix services/api-gateway test` | 132 tests passed, zero skips. Gateway dependency files are unchanged. |
| `docker build --build-arg SECURITY_PATCH_EPOCH=2026-12-11 -t ims-frontend-dependency-batch:local frontend` | Exit 0. Local image index `sha256:0644a6a3dc5dd15b399ebe9943d96dbca305b92441b2932c81a6e172127205a8`. |
| Disposable local frontend image smoke | `/frontend-health`: 200 and UP; `/login`: 200 and SPA shell; CSP and nosniff present; absent asset: 404; `nginx -t`: success; nginx 1.31.8, uid/gid 101. Container removed afterward. |
| `mvnw.cmd -B -f services/identity-service/pom.xml test --no-transfer-progress` | 247 tests reported, zero failures/errors, one optional benchmark skipped; 246 executed. |
| `mvnw.cmd -B -f services/operations-service/pom.xml test --no-transfer-progress` | 589 tests passed, zero failures/errors/skips, with Guava 33.8.0-jre. |
| `mvnw.cmd -B -f services/platform-service/pom.xml test --no-transfer-progress` | 556 tests passed, zero failures/errors/skips. |
| `mvnw.cmd -B -f services/billing-service/pom.xml test --no-transfer-progress` | 105 tests passed, zero failures/errors/skips. |
| `mvnw.cmd -B -f services/school-core-service/pom.xml test --no-transfer-progress` | Final Guava 33.8.0-jre run: 1,282 tests reported, zero failures/errors, one Windows symlink-privilege skip; 1,281 executed and passed. Full rerun completed in 7m52s after the pin change. |
| `mvnw.cmd -B dependency:tree -Dincludes=com.google.auth:google-auth-library-oauth2-http,io.opentelemetry.contrib:opentelemetry-gcp-auth-extension,com.google.cloud:google-cloud-storage,com.google.cloud:google-cloud-pubsub,com.google.guava:guava,com.yubico:webauthn-server-core --no-transfer-progress` | Exit 0 across the reactor; all five services select Guava 33.8.0-jre, auth 1.57.0 and extension 1.62.1-alpha; no WebAuthn artifact. |

The five final Java suites report **2,779 tests: 2,777 passed, two skipped, zero failures/errors**. Identity's `AuthoritativeAuthLocalBenchmarkTest.measuresAuthoritativeSessionPermissionAndSharedQuotaHttpRoundTrips` requires the absent `readiness.benchmark=true` property. School Core's `CatalogOrderAssetStorageTest.rejectsSymbolicParentsAndEncodedTraversal` aborts because Windows cannot create the symbolic link (`OS symlink privilege unavailable`). The benchmark and the symbolic-parent assertion remain unverified locally; the skips are not evidence that either behavior passed.

The browser suite uses its declared fixture APIs. Local image checks establish packaging and static serving, not hosted upstream availability. Cloud credentials, live provider delivery, hosted deployment, image signing and the CI release image scan are outside these local results. Production was not promoted.

## Hosted adoption

[PR #418](https://github.com/custokingkr-dev/ims-v1/pull/418), rebased as `f2518092ede32da7576bc9a94016ffb4ecc32932` onto the optimized CI baseline, passed [run 48779235201](https://github.com/custokingkr-dev/ims-v1/actions/runs/48779235201). Five Java jobs reported 2,779 tests: **2,778 passed, one optional Identity benchmark skipped, zero failures/errors**. School Core's 1,282 tests ran with zero skips on Linux, covering the symbolic-parent assertion unavailable locally. Frontend's 119 files / 910 tests, production build and 126 browser tests passed; both CodeQL analyses, schema-role invariants, privacy and static gates passed.

The PR merged to dev as `831ab8478238039a21da7a39228ecc63715bbce4`. [Release 48780511675](https://github.com/custokingkr-dev/ims-v1/actions/runs/48780511675) reused actual proof artifact `16521850183` from that CI run; the source verifier independently returned `verified=true`, `reason=EXACT_TREE_CI`. Repeated static, service, secret and CodeQL jobs were skipped, and six affected images built successfully once. That attempt stopped before deployment on the empty-table adapter error. Full recovery `48783500679` subsequently passed all seven scan/rollout/serving/smoke checks, then hit Rekor HTTP 500. Signing-only run `48794208278` passed signature verification and all approval tags without repeating application work. [Exact serving digests and archive evidence](deployment-evidence.md#dependency-and-ci-release-in-dev). Gateway runtime dependencies were unchanged. No application promotion to main or production deployment was requested.
