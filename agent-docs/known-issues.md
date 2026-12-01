# Known issues

Agent diagnostic index. Match the signature before changing code. Record reusable issues as: severity, status, signature, cause, fix, and verification.

## Severity

| Level | Use when |
|---|---|
| Critical | Security compromise, irreversible data loss/corruption, or widespread production outage without a workaround |
| High | Production-critical behavior is unavailable or materially incorrect |
| Medium | CI, delivery, or a non-critical workflow is repeatedly blocked or unreliable |
| Low | Harmless noise or a narrow inconvenience with no behavior or delivery impact |

## Single-file formatting creates empty backend trees inside modules

- **Status:** Resolved 2026-10-25
- **Severity:** Low
- **Signature:** Modules contain empty paths such as `backend/domain/backend/gateway/core/src/main/scala/io/mesazon/gateway/service`. Fourteen original trees were created together on 2026-10-15; they contain no files.
- **Cause:** `scalafmtOnly` aggregates by default and resolves each explicit file path against each project's `baseDirectory`. Running it from the root with a repository-relative `backend/gateway/core/.../SomeFile.scala` path sends that path to every module. The failed reads create parent directories even though the files do not exist there. Reproduced with `scalafmtOnly backend/__directory_probe__/NoSuch.scala`, first in `gateway-core` and then from `app` across the aggregated modules.
- **Fix:** Set `scalafmtOnly / aggregate := false` in the common settings in `build.sbt`. Remove the leftover trees using empty-directory removal only.
- **Prevention:** Select `app` for repository-relative paths: `sbt "project app; scalafmtOnly backend/gateway/core/src/main/scala/io/mesazon/gateway/utils/SpreadsheetTool.scala"`. If selecting a module, use a path relative to that module. Use `runFmt` for all modules.
- **Verify:** Run that root-project single-file command and `sbt "runLint"`; both must succeed without recreating nested `backend` trees.

## Scala 3.9.0 bump makes Smithy4s-generated sources fail the build on a fatal warning

- **Status:** Resolved 2026-09-14
- **Severity:** Medium
- **Signature:** After bumping `scalaVersion` to `3.9.0` (and `smithy4s-sbt-codegen` to `0.19.12`), compilation of `backendGatewayCore` fails on a warning-turned-error inside Smithy4s-generated sources under `src_managed`, diagnostic id `E230`. The same code compiled warning-free on the prior Scala/Smithy4s versions; no hand-written source is implicated.
- **Cause:** `project/Settings.scala`'s `ScalaCompiler` settings apply `-Wunused:all` (via `tpolecatScalacOptions`) to every backend module, including the one with `Smithy4sCodegenPlugin` enabled, so Smithy4s's generated code is compiled under the same strict flags as hand-written code. `sbt-tpolecat` escalates warnings to fatal errors in its CI-detected mode. Scala 3.9.0 newly raises the `E230` diagnostic against Smithy4s's generated output, and being fatal, it breaks the build.
- **Fix:** Added a narrowly-scoped suppression to `project/Settings.scala`'s main `tpolecatScalacOptions`, matching Smithy4s's own guidance for this warning: `-Wconf:id=E230&src=.*/src_managed/.*:s`. Scoped to `src_managed` only — it does not weaken `-Wunused:all` or fatal-warnings for hand-written code.
- **Prevention:** After a Scala or Smithy4s version bump, if a fatal warning appears only in generated (`src_managed`) sources, suppress the specific diagnostic id scoped to `src_managed`, rather than relaxing `-Wunused:all` or tpolecat's fatal-warnings mode globally.
- **Verify:** `sbt "clean; compile"` succeeds with no `E230` failure; `sbt "runLint"` passes; `sbt "gateway-build"` (or `checkLint; testFull` on the affected aggregate) reproduces the CI-equivalent fatal-warnings path and passes.

## Removed Smithy shape keeps compiling from `src_managed`

- **Status:** Workaround 2026-09-28
- **Severity:** Low
- **Signature:** After deleting or renaming a Smithy shape, `sbt compile` still compiles its old generated file under `target/.../src_managed/main/smithy4s/...` (e.g. `OrganizationAddressEntryRequest.scala` after it was replaced by `AddressEntryRequest`), so references to the removed type keep compiling locally or a stale type clashes with the new one.
- **Cause:** smithy4s incremental codegen writes new/changed shapes but does not delete generated files for shapes that no longer exist.
- **Fix:** Run `sbt "gateway-core/clean; smithy4sCodegen; compile"` after removing or renaming a Smithy shape.
- **Verify:** `src_managed/.../smithy/` no longer contains the removed shape's file and the clean compile succeeds (a clean CI build never sees the stale file).

## Acceptance client sends a Smithy enum as an object and the gateway rejects the request

- **Status:** Workaround 2026-09-30
- **Severity:** Medium
- **Signature:** After a Smithy request gains a member whose type is a new Smithy enum (e.g. `AddressType` inside `AddressEntryRequest`), acceptance tests that send it fail intermittently with a 400 / empty stored rows — only when the sampled request actually contains the enum (e.g. a non-empty `addresses` list), so a different set of tests fails on each run.
- **Cause:** `gateway-it`'s `GatewayClient` derives its request codecs with jsoniter `JsonCodecMaker.make`. Without a codec for the enum in scope, jsoniter encodes it as a discriminator object (`{"type": "Shipping"}`) instead of the wire string, and the gateway's decoder rejects it.
- **Fix:** Declare a hand-written `given JsonValueCodec[smithy.<Enum>]` in `GatewayClient`, before the request codecs that use it, like the existing `OnboardStage`, `CustomerType` and `AddressType` codecs.
- **Verify:** Run the affected acceptance spec twice; both runs pass with non-empty generated values.

## Standalone acceptance runner or test compile fails on a stale sbt server

- **Status:** Workaround 2026-09-30
- **Severity:** Low
- **Signature:** Any of: the documented standalone-runner `set backendGatewayIt / Test / run / forkOptions := …` expression fails with `Not found: $Wrap… is not a legal path`; `gateway-core/Test/compile` reports main packages missing (`value clients is not a member of io.mesazon.gateway`) right after a `reload`; or a build that just compiled reports `Ambiguous given instances` in `json/tapir.scala` after a `sbt --no-server "gateway-core/console"` probe. The standalone runner's own `set backendGatewayIt / Test / run / forkOptions := …` re-applies the session settings like a `reload`, so the first runner invocation after source edits can hit the `value clients is not a member` signature too (seen 2026-11-10).
- **Cause:** Stale state in the long-running sbt server (the same family as the action-cache and Docker-context issues below).
- **Fix:** `sbt shutdown`, then rerun the same command. For the runner case, run `sbt "gateway-core/Test/compile"` after the shutdown and before rerunning the runner.
- **Verify:** The rerun compiles and the runner reaches the tests.

## Acceptance compile cannot find gateway-core test arbitraries after an sbt shutdown

- **Status:** Workaround 2026-11-10
- **Severity:** Low
- **Signature:** Right after `sbt shutdown`, `runLint` or the standalone acceptance runner fails compiling `gateway-it` with `Not found: type CatalogueSmithyArbitraries` / `Not found: type RepositoryArbitraries`, including in specs the change did not touch (for example `UserTokenRefreshApiSpec`).
- **Cause:** `gateway-it` depends on `gateway-core % "test->test"`; after the server restart the `gateway-core` test classes are not on the `gateway-it` classpath until they are rebuilt. Same stale-state family as the entry above. Unconfirmed: another project's sbt process running on the same machine (seen once, `hubio-gateway`) may compete for shared sbt caches; this was not reproduced.
  On 2026-11-10 the same `Not found` failure (`CustomerBookSmithyArbitraries` / `RepositoryArbitraries`) persisted even after `gateway-core/Test/compile` and `sbt shutdown` succeeded. `gateway-it` resolves `gateway-core`'s test classes from the packaged `gateway-core_3-latest-tests.jar`, and that jar appeared stale (a single check of its contents, not re-verified).
- **Fix:** `sbt "gateway-core/Test/compile"`, then rerun the failing command. If it still fails, repackage the tests jar through the `gateway-it` classpath with `sbt "export gateway-it/Test/dependencyClasspath"`, then rerun.
- **Verify:** The rerun compiles `gateway-it` and the runner reaches the tests.

## Customer batch (businesses/individuals) closes HTTP connection

- **Status:** Resolved 2026-08-24 (recurred on `/insert/customer-individuals` after the 2026-07-29 businesses fix; root cause now fixed at the shared generator)
- **Severity:** Medium
- **Signature:** `POST /insert/customer-businesses` or `POST /insert/customer-individuals` fails before any response with `HTTP/1.1 header parser received no bytes` and `EOF reached while reading`. Expected auth errors include missing-organization `BadRequest` and `InternalServerError` for a user outside the organization. Ignore the dynamic Testcontainers port.
- **Cause:** Two layers. (1) `arbInsertCustomerBusinessesPostRequest` originally used uncapped `Gen.resultOf` for nested lists — one captured request had 94 businesses, 4,564 contacts, 4,810 emails, 4,645 phones, 2,472,295 JSON bytes, exceeding the former 2 MiB Smithy entity limit. (2) The 2026-07-29 fix capped the top-level batch count and added per-endpoint minimal-data test helpers, but missed that the shared `genEntriesWithSingleDefault` (emails/phones for both customers and organizations) still used unbounded `Gen.listOf` underneath — so `/insert/customer-individuals`' auth-gate tests, which never got a minimal-data helper, kept generating up to 50 individuals × ~100 emails/phones each and reproduced the same signature.
- **Fix:** `genEntriesWithSingleDefault` (`GatewayArbitraries.scala`) now caps its list at 0–5 entries — the actual root cause, shared by every email/phone list in the codebase, not just customer-businesses. This alone bounds `/insert/customer-individuals`' auth-gate tests (which never got a per-endpoint minimal-data helper the way businesses did) without needing one. Businesses fix (10-business cap, `SmithyMaxEntitySize` 5 MiB) stays in place.
- **Prevention:** Bound nested collection arbitraries **at the shared generator**, not just at each call site — a per-endpoint fix can miss siblings using the same underlying generator. Keep encoded requests comfortably below 5 MiB. Engineering Manager analysis must cover body/resource limits and test-data scale.
- **Verify:** Run `sbt "gateway-core/testOnly *CustomerBookRequestValidatorSpec"`, `sbt "gateway-core/testOnly io.mesazon.gateway.fun.CustomerBookServiceSpec"`, `sbt "gateway-it/test"`, and `sbt "runLint"`. On recurrence, capture request bytes and gateway logs; check for `EntityTooLarge`, HTTP 413, or a close at 5 MiB.

## Catalogue batch rejection closes the connection before an HTTP response

- **Status:** Resolved 2026-11-11 for Smithy endpoints (first seen in CI on 2026-10-21); Tapir parity open
- **Severity:** Medium
- **Signature:** A `CatalogueApiSpec` batch auth-gate case raises `SttpClientException.ReadException`, `HTTP/1.1 header parser received no bytes`, and `EOF reached while reading` instead of the expected 401/403/500. Seen on the sequential case for a user outside the organization ([CI run](https://github.com/mesazon-org/app/actions/runs/39596309311)) and on the parallel missing-token middleware case. The ScalaTest throwable-serialization warning that follows is secondary.
- **Cause:** Confirmed 2026-11-11. `ServerMiddleware` rejected auth before Smithy read the JSON body. In http4s 0.23.38 Ember, `ServerHelpers.runConnection` writes the response and then calls `drain`. For a fixed-length body that did not fit in the first socket read, `Parser.Body.parseFixedBody` returns `None`, so Ember closes the socket with unread bytes, while still sending `Connection: keep-alive`. The kernel answers that close with a TCP RST. In gateway-it the Testcontainers socat ambassador gets the reset and closes the client side cleanly, so the 401 is lost and `java.net.http` sees EOF with no bytes. Only the batch body is large enough to span reads. Upstream has no server-side fix: http4s #4486 is open, and #7853 is ember-client only.
- **Evidence:** Every green `CatalogueApiSpec` run before the fix logged 4–6 socat `E write(5, …, 8192): Connection reset by peer` lines, each within milliseconds of a middleware rejection. A scratch harness that mimics Ember behind the same socat image reproduced the exact signature on about 1–2% of large requests, sequential or parallel. Half-closing and draining first gave 0 failures in 2,400 requests. A sequential `ZIO.collectAll` does not avoid it, and it adds a second failure: the next request reuses the dead `keep-alive` connection. This was not the customer-batch 5 MiB overflow, a gateway crash, or a stale pooled connection.
- **Fix:** `ServerMiddleware` drains the unread request body, bounded by `EntityLimiter` (5 MiB) and `DrainTimeout` (5 s), before re-raising the original auth error. Rules: [Authentication](project/authentication.md#rejected-request-bodies). Tapir `securedEndpoint` uploads still reject before the body is read. Giving them the same drain is on hold by the user's decision (2026-11-12). Until then, a rejected upload in the parallel middleware tests of `CatalogueFileApiSpec` (and the single-upload ones in `OrganizationManagementFileApiSpec` and `CustomerBookFileApiSpec`) can flake with this signature. Report such a failure; do not retry or go sequential ([Middleware section shape](project/acceptance-testing.md#middleware-section-shape)).
- **Prevention:** Never reject a request with a body before reading it without draining the body first. Do not add client retries or weaken expected errors for this signature.
- **Verify:** `sbt "gateway-core/Test/testOnly io.mesazon.gateway.fun.ServerMiddlewareSpec"` (5 tests). Then publish the gateway image and run the focused nested runner on `CatalogueApiSpec`. Follow the socat ambassador container's logs (`alpine/socat`) during the run: it must show 0 `Connection reset by peer`. On 2026-11-11, after the fix, the spec passed 5/5 and three consecutive runs each passed 81/81 with 0 resets (4–6 per run before). Related signature: [Client integration spec fails mid-suite with `EOF reached while reading`](#client-integration-spec-fails-mid-suite-with-eof-reached-while-reading).

## Client integration spec fails mid-suite with `EOF reached while reading`

- **Status:** Mitigated 2026-10-30 with a shared test backend; cause not confirmed
- **Severity:** Medium
- **Signature:** A `gateway-core` client integration spec fails intermittently with `sttp.client4.SttpClientException$ReadException` wrapping `java.io.EOFException: EOF reached while reading`, raised inside `java.net.http`'s `Http2Connection$Http2TubeSubscriber.onComplete`. Observed in `AIClientDataExtractionSpec`'s "extractFromCsv should decode one AI result per batch, in batch order" on the trailing `wiremockClient.requestsDetails.zioValue`: the business assertions had already passed and the failing call is only the last request the test makes, against Wiremock's `__admin` endpoints rather than the code under test.
- **Cause:** Not confirmed. Two candidates were checked against the library's own source and ruled out. (1) `HttpClientZioBackend.layer()`'s scoped finalizer does run before the test body — `ZIOTestOps.zioValue` runs an `IO` with no `Scope` — but it cannot damage the backend, because `HttpClientZioBackend.apply` passes `closeClient = false` (sttp client4 4.1.0 `HttpClientZioBackend.scala:163`, identical in 4.0.26), so `HttpClientBackend.close()` returns unit. (2) Even with `closeClient = true`, `close()` only calls `shutdown()` on a `java.util.concurrent.ThreadPoolExecutor`, and `layer()`'s client is built on `zio.Executor#asJava`, which is `Executor.Interop`, a plain `Executor`. A probe that took a backend from `.provide(HttpClientZioBackend.layer()).zioValue` and sent 30 requests after that scope closed answered 30 of 30. What the specs did do is create one JDK `HttpClient` per `provide` call site — `withContext` runs per `beforeAll`, per `afterEach`, and per test, so a suite built dozens of clients, each with its own selector thread and connection pool and none ever closed explicitly. That remains the most plausible contributor to an intermittent connection teardown and is the condition the fix removes.
- **Fix:** Every test call site takes the shared `io.mesazon.testkit.base.SttpTestBackend.live` instead of `HttpClientZioBackend.layer()`: one `HttpClient` per JVM, wrapped with `HttpClientZioBackend.usingClient` so `close()` cannot tear it down, exposed as a non-scoped `ZLayer.succeed`. Rules for authors: [External client](project/external-client.md). Production `SttpBackend.live` already used `usingClient` and is unchanged. `gateway-it` instead uses `SttpTestBackend.liveScoped` in `GatewayItContext.live`: one `HttpClient` per layer (per test via `withContext`), closed when that layer is released.
- **Prevention:** Never hand a test a backend whose lifetime is a scope the test does not hold, and never build an `HttpClient` per test. Before attributing an `EOFException` to a backend being closed, check the vendor's `closeClient` value and the client's executor type — both make `close()` a no-op here.
- **Verify:** `sbt "gateway-core/testOnly *AIClientDataExtractionSpec"` (22 tests) four consecutive times, plus `*TwilioClientSpec` and `*EmailClientSpec`, passed with no `EOFException`. The signature is intermittent, so green runs do not prove it fixed. Related signature: [Catalogue batch rejection closes the connection before an HTTP response](#catalogue-batch-rejection-closes-the-connection-before-an-http-response).

## Oversized Tapir upload can hang the request instead of failing fast

- **Status:** Open 2026-08-01
- **Severity:** Medium
- **Signature:** A real HTTP client uploading a file past `HttpApp.TapirMaxEntitySize` (20 MB) to a Tapir streaming upload endpoint (the organization-logo upload, whose address is in [Organization Management](features/organization-management.md#logo-upload), and `/catalogue/file/upload/image/item`) never receives a response; the client eventually raises its own read-timeout (`java.net.http.HttpTimeoutException: request timed out`). The gateway logs show no activity for that request at all — not even `FileScanner`/`FileService` log lines — so the request never reaches application code. Leaving such a connection open can also delay unrelated requests on the same gateway instance. User-facing effect: the upload shows no progress and no answer, so the person cannot tell whether it is still working or already lost. The Organization Onboarding (logo) and Catalogue (item image) epics describe this in their oversized-upload scenario as today's behaviour; it is a defect to fix, not an open product decision.
- **Cause:** Not yet root-caused. `HttpApp.scala` wraps the Tapir routes in `org.http4s.server.middleware.EntityLimiter` at 20 MB; the hang appears to originate in that middleware (or its interop with `ZHttp4sServerInterpreter`'s streaming body) before `FileScanner.scan` is ever invoked, independent of `FileScanner`'s own size handling.
- **Fix:** None yet. `FileScanner.scan` fully drains its input stream (instead of stopping the moment the byte cap is hit) so it does not itself abandon a request body mid-read (design: [Streaming uploads](project/streaming-uploads.md)), but this did not change the reproduction above — the hang happens upstream of `FileScanner` entirely.
- **Prevention:** Do not add a real end-to-end acceptance test that uploads a file past the entity limit over live HTTP; it reproduces this hang and can destabilize the rest of the acceptance suite. Cover oversized-file rejection at the unit level (`FileScannerSpec`) and functional level (`FileServiceSpec`, mocked `FileScanner`) instead, as both upload endpoints already do.
- **Verify:** N/A until root-caused. To reproduce: send a real HTTP POST with a body > 20 MB to either upload endpoint with valid auth/headers and observe the hang.

## sbt 2 action cache replays a stale compile failure indefinitely

- **Status:** Resolved 2026-08-02
- **Severity:** Medium
- **Signature:** A compile fails with real-looking Smithy-generated `Not found: type X` errors (e.g. in `WahaWebhookMessageInput.scala`, `UserSignUpService.scala`) followed by `sbt.util.CachedCompileFailure$$anon$1: Compilation failed` at `sbt.util.ActionCache$.cache`. The failure reproduces identically across `sbt clean`, killing and restarting the sbt server, and rerunning `smithy4sCodegen` by hand — none of which should leave a stale failure behind.
- **Cause:** Before sbt 2.1, the action cache persists to disk at `~/Library/Caches/sbt/v2/ac` (content store at `.../cas`), independent of the project's `target/` directory. Once a task run is cached as failed under a given input hash, `sbt clean` (which only clears `target/` in those versions) does not invalidate it, so a later invocation with the same inputs replays the cached failure instead of recompiling — even though the actual current source state compiles fine.
- **Fix:** sbt 2.1 adds cache invalidation to the affected module's `clean` followed by compilation ([upstream change](https://github.com/sbt/sbt/pull/9752)). The current stable pin is 2.0.11, so do not assume it has this 2.1 behavior. If the failure is established as a stale action-cache replay on that version, remove only the affected action-cache directory, leaving `cas` and `proc`.
- **Prevention:** If a `clean` invocation and a killed/restarted sbt server both fail to clear a persistent-looking compile error — especially one citing Smithy-generated sources unrelated to the current change — suspect the action cache before suspecting the code. Do not spend time re-diagnosing the Smithy/TASTy content of the error; check for `CachedCompileFailure` in the stack trace first.
- **Verify:** The same command that previously failed now recompiles (visible `compiling N Scala sources ...` output) and succeeds.

## sbt 2 compile cannot overwrite a cache-linked SemanticDB file

- **Status:** Resolved 2026-10-15 with sbt 2.1.0-RC1 and a one-time clean; the fix is also in the current stable 2.0.11 pin
- **Severity:** Medium
- **Signature:** `gateway-core/compile` or `gateway-core/Test/compile` fails after an ordinary source edit with `(gateway-core / Compile / compileIncremental) java.nio.file.AccessDeniedException: .../target/out/jvm/scala-3.9.0/gateway-core/meta/META-INF/semanticdb/.../<File>.scala.semanticdb` (or `test-meta/...` for `Test / compileIncremental`). The named file can be the edited source or an unrelated one (generated Smithy sources, `HttpApp.scala`). Rerunning without a clean reproduces it.
- **Cause:** sbt 2 restores cached outputs under `target/` as symlinks into its content store (`~/Library/Caches/sbt/v2/cas/sha256-...`). sbt 2.0.10 made those blobs read-only to prevent cache corruption; Scala's SemanticDB writer overwrites files in place through the symlink and is denied. Downgrading to 2.0.8 does not remove the read-only blobs from the shared cache. This matches [upstream issue #9877](https://github.com/sbt/sbt/issues/9877).
- **Fix:** Keep sbt 2.0.11 or a later release containing [#9878](https://github.com/sbt/sbt/pull/9878): restore `.semanticdb` outputs as writable copies. The fix was initially verified here on 2.1.0-RC1 and was subsequently included in [stable 2.0.11](https://github.com/sbt/sbt/releases/tag/v2.0.11). Run `sbt "clean; runLint"` once from the root project after upgrading to remove links already left in `target/` by older versions. Changing the version alone can leave these old links in place and still fail. No shared-cache deletion or permission changes are required.
- **Prevention:** Keep the upstream fix when moving to a stable sbt release. Do not make CAS blobs writable: writing through a restored symlink can corrupt shared cached content. If a clean compile fails with `error while loading <Type>` against generated `.tasty` files, see [Generated Smithy TASTy cannot be loaded after codegen](#generated-smithy-tasty-cannot-be-loaded-after-codegen).
- **Verify:** After the one-time clean, compile a module, remove only its generated output directory without running `clean`, and compile again to force disk-cache restoration. Check that restored `.semanticdb` files are writable regular files, then change a compiler option temporarily and confirm a real recompile succeeds. A clean build alone does not exercise the original failure sequence; sbt 2.1 `clean` invalidates the cache.
- **Evidence:** On 2026-10-15, `domain/compile` restored 61 writable regular SemanticDB files with 100% disk-cache hits and no recompilation. Adding a temporary `-Wconf` option then recompiled all 60 domain sources successfully. Root `sbt "clean; runLint"` also passed, including gateway main/test compilation.

## Stale sbt server produces a Docker context missing a numbered layer directory

- **Status:** Resolved 2026-08-02
- **Severity:** Medium
- **Signature:** `gateway-core / Docker / publishLocal` (or any `gateway-it` acceptance run that packages the image) fails during `docker buildx build` with `ERROR: failed to calculate checksum of ref ...: "/4/opt/docker/lib": not found`, even though the Dockerfile's prior `COPY 2/opt/docker/lib/ jars/` step succeeds (often shown as `CACHED`). Reproduces identically across `sbt clean`, deleting `target/docker`, removing the `local/gateway-core:latest` image, `docker buildx prune -af`, and even a full Docker Desktop restart — none of those clear it.
- **Cause:** The long-running sbt server (thin-client mode keeps one alive across invocations) held a stale in-memory/on-disk staging result for `Docker/stage` from an earlier interrupted or cache-corrupted run (see the action-cache known issue above — the two can compound). sbt-native-packager splits the app's jars into numbered layer directories (`2/...`, `4/...`); the server kept serving a context missing the `4/` group while still emitting a Dockerfile that references it.
- **Fix:** Kill the sbt server process (`ps aux | grep sbt-launch`, then `kill <pid>`) and clear the action cache (`rm -rf ~/Library/Caches/sbt/v2/ac`) together, then rerun. A fresh server re-stages the Docker context correctly. Clearing only one of the two was insufficient in practice.
- **Prevention:** If a Docker packaging failure survives `clean` + image removal + a Docker daemon restart, suspect the sbt server's own stale state next rather than the Docker/BuildKit side. Restarting the sbt server is a normal recovery step after this repo's known sbt 2 action-cache issue, not just a last resort.
- **Verify:** `gateway-core / Docker / publishLocal` completes (`Built image gateway-core with tags [latest, latest]`) and a subsequent `gateway-it/testOnly *GatewayAcceptanceSpec` run reports a non-zero test count with the expected pass/fail split.

## Testcontainers shutdown hook cannot load `PathUtils`

- **Status:** Resolved 2026-07-16
- **Severity:** Low
- **Signature:** A successful container-backed suite prints `NoClassDefFoundError: org/testcontainers/utility/PathUtils` during forked-JVM shutdown.
- **Cause:** Testcontainers 2.0.5 registers a `MountableFile.deleteOnExit` hook; sbt 2 can close the forked classloader before the hook lazily loads `PathUtils`.
- **Fix:** `DockerComposeBase` installs an uncaught-exception handler that suppresses only `NoClassDefFoundError` containing `org/testcontainers/utility/PathUtils`. All other uncaught exceptions retain stack traces.
- **Prevention:** Do not broaden the predicate. Remove the workaround only after a Testcontainers or sbt upgrade proves it obsolete. Do not substitute logging/env settings, `Tests.Setup`, classloader layering, eager loading, or disabled forking.
- **Verify:** Run a container-backed suite. Confirm exit status is unchanged, the `PathUtils` trace is absent, and unrelated uncaught exceptions remain visible.

## Generated Smithy TASTy cannot be loaded after codegen

- **Status:** Mitigated 2026-07-29
- **Severity:** Medium
- **Signature:** Gateway compilation fails in an otherwise unrelated source such as `FileServiceEndpoints.scala` with `Could not read TASTy file` or `cannot be loaded from .../smithy/<Type>.tasty` immediately after Smithy code generation. A clean invocation can pass and a later incremental invocation can reproduce the same failure.
- **Cause:** Incremental build outputs can retain generated Smithy classes that no longer match the classpath used to compile an inlined dependent endpoint. The issue can recur after a successful clean build when a later invocation incrementally recompiles shared test or generated sources.
- **Fix:** Run each affected verification as one clean invocation (`sbt "clean; <target>"`) so Smithy sources and every dependent module are regenerated and compiled together.
- **Prevention:** After switching between branches that change Smithy contracts or generated domain dependencies, or when the signature recurs between verification commands, prefix the affected target with `clean`. Do not edit the endpoint named in the failure unless a clean invocation reproduces it.
- **Verify:** The clean invocation reaches and completes the intended target; a non-clean follow-up may still reproduce the incremental-build issue and does not invalidate the clean result.

## Gateway Docker packaging crashes in Dottydoc

- **Status:** Mitigated 2026-07-30
- **Severity:** Medium
- **Signature:** `gateway-core / Docker / publishLocal` or a dependent `gateway-it` test fails before containers start with `RuntimeException: InvocationTargetException`, caused by a `NullPointerException` in `dotty.tools.scaladoc.translators.SignatureBuilder`.
- **Cause:** Local Scala 3.8.4 documentation generation can crash while Native Packager resolves the gateway documentation artifact. Application/test compilation is already successful; the failure is in an unused Docker documentation artifact.
- **Fix:** Keep the setting local to the verification invocation: `sbt "set backendGatewayCore / Compile / packageDoc / publishArtifact := false; gateway-it/testOnly *GatewayAcceptanceSpec"`. Do not commit a build change solely to hide the compiler-tooling failure. Confirmed 2026-09-09: the same crash can recur on a different module's `Compile / doc` on the next run (seen on `domain`, then `waha-core`) once the first module's artifact is disabled — the failure isn't pinned to one module. Disabling `packageDoc` per-module one at a time is whack-a-mole; use the project-wide form instead: `sbt "set every Compile / packageDoc / publishArtifact := false; gateway-it/testOnly *GatewayAcceptanceSpec"`.
- **Prevention:** Use the repository-pinned Temurin runtime/full JDK rather than an older Homebrew Java patch release when possible. If the pinned runtime still reproduces the signature, retain the invocation-scoped workaround.
- **Verify:** The gateway image builds, the real containers start, and `GatewayAcceptanceSpec` reports a non-zero test count. An sbt success that says `No tests were executed` is not verification.

## Focused nested acceptance selection executes no tests

- **Status:** Mitigated 2026-09-13
- **Severity:** Medium
- **Signature:** `gateway-it/testOnly *GatewayAcceptanceSpec -- -z /extract/customers` (the old customer-extraction route, since replaced by `/customer-book/file/ai/extract`) builds the images and reports success, but executes zero tests. Running a nested spec such as `OrganizationManagementFileApiSpec` directly instead bypasses the parent context initialization. Running ScalaTest's standalone runner from the repository root can also abort with `Unable to parse YAML file` / missing `compose.yaml` before starting tests.
- **Cause:** sbt's ScalaTest wildcard test selector targets the selected parent's own test names, not its nested specs. The compose harness also depends on the gateway-it working directory. Nested suite selection is supported by the standalone [ScalaTest runner](https://www.scalatest.org/user_guide/using_the_runner), not sbt's suite-argument parser.
- **Fix:** After publishing the current gateway and WireMock images, select the nested file suite through its parent and set the forked runner's working directory for this invocation only:
  ```sh
  sbt "set backendGatewayIt / Test / run / forkOptions := Def.uncached((backendGatewayIt / Test / run / forkOptions).value.withWorkingDirectory(Some((backendGatewayIt / baseDirectory).value))); gateway-it/Test/runMain org.scalatest.tools.Runner -o -s io.mesazon.gateway.it.harness.GatewayAcceptanceSpec -i io.mesazon.gateway.it.OrganizationManagementFileApiSpec"
  ```
- **Prevention:** `Test/runMain` does not invoke the build's test-entrypoint Docker publish hooks; publish fresh images first. Do not count a successful zero-test command as proof, run a child without its parent, or assume adding `-z` to this nested selection narrows the suite: the verified invocation with `-z` still ran the entire file suite.
- **Verify:** The shared stack starts and the runner reports a non-zero passing count: 11 organization-logo cases on 2026-11-10 (then named `FileApiSpec`; `OrganizationManagementFileApiSpec` since issue 607). No shared harness/build changes are required.

## DigitalOcean deploy fails readiness with connection refused despite a healthy app

- **Status:** Resolved 2026-08-24
- **Severity:** Medium
- **Signature:** A DO App Platform deploy fails with `Readiness probe failed: ... connect: connection refused` on the readiness port (8082). Gateway logs show the JVM starting and Hikari connecting fine, but Ember-Server does not bind 8080/8081/8082 until ~40+ seconds after container start — after the probe already gave up.
- **Cause:** `health_check` in `terraform/modules/app-service/main.tf` budgeted `initial_delay_seconds=5` + `period_seconds=10` × `failure_threshold=3` = 35s before DO marks the app unhealthy. JVM cold start (JIT/class-loading after the DB pool is ready) has been observed taking ~44s to bind the readiness port, so the probe expires before the app ever gets to answer.
- **Fix:** Widened the budget to `initial_delay_seconds=20` + `period_seconds=10` × `failure_threshold=5` = 70s.
- **Prevention:** If startup time regresses again (e.g. from a dependency/JDK bump), widen this window rather than assuming the app itself is broken — check whether Ember actually binds in the logs before treating a readiness failure as a real crash. If the readiness window is widened, keep the liveness `initial_delay_seconds` plus 3 × `period_seconds` beyond it, so liveness never restarts an app that readiness is still waiting for.
- **Verify:** Redeploy and confirm the app reaches a healthy state; check deploy logs for the Ember bind timestamp relative to container start and confirm it lands inside the new budget.

## Catalogue image golden exhausts the request timeout

- **Status:** Resolved 2026-11-23. With 600 seconds per attempt, the issue 607 capture run at high effort (2026-11-22, about 10 minutes for all 10 cases) and the run at default effort (2026-11-23, 7 min 16 s for all 10) both answered every case, `image-2.jpeg` included, with no timeout.
- **Signature:** `CatalogueFileAiExtractFromImageGoldenSpec` fails after about three minutes with `Unable to send message to AI` → `SttpClientException.TimeoutException` → `java.net.http.HttpTimeoutException: request timed out` for `/v1/chat/completions` (recorded before the issue 607 move; the same failure now names `/v1/responses`).
- **Cause:** Each attempt exceeded the golden's 60-second read deadline; the client allowed two retries with exponential delay. The exception does not identify whether provider latency, request complexity, or connectivity caused the delay. No completion reached JSON decoding.
- **Adjustment:** The catalogue image manual golden first moved to 180 seconds per attempt, and on 2026-11-17 to 600 seconds, because `CatalogueFileAiExtractFromImageGoldenSpec/image-2.jpeg` (125 priced rows) timed out on every 180-second attempt. It keeps two retries, so a timeout-only case can take roughly 30 minutes. The shared production default stays 180 seconds per attempt, with the existing environment override and client retry/error behavior retained.
- **Verify:** Compile/lint the spec without sending data. A person can then run it with their configured key and asset to observe whether a complete response arrives within the longer deadline; canceled or timed-out runs are not extraction-quality evidence.
- **Issue 607 rework (done):** `CatalogueFileAiExtractFromImageGoldenSpec` is deleted. Its image cases are in `golden/CatalogueFileAiExtractGoldenSpec` (`image-2.jpeg` keeps its name and bytes), which uses 600 seconds with two retries for every case, so the same failure now names that spec. The signature above was recorded from the old spec.

## Acceptance seeding collides on a leftover organization slug

- **Status:** Fixed (issue 607)
- **Severity:** Medium
- **Signature:** An acceptance test fails intermittently while seeding an organization with `PSQLException: ERROR: duplicate key value violates unique constraint "uq_organization_details_slug"`. Seen in `CatalogueApiSpec`, `CatalogueFileApiSpec`, `CustomerBookApiSpec` and `CustomerBookFileApiSpec` once every seeded membership had to insert its organization row first (`fk_organization_user_organization_details`).
- **Cause:** those specs truncated `organization_user` but not `organization_details` before each test, so organization rows piled up across the suite. `arbSlugPredicate` (`backend/test-kit/.../IronRefinedTypeArbitraries.scala`) can draw short slugs (one to five segments of one to ten characters), so a new random slug eventually matched a leftover one.
- **Fix:** each of those specs adds `repositoryConfig.organizationDetailsTable` to its per-test `truncateTable` list, as the Organization Management and Sign In specs already did.
- **Prevention:** a spec's per-test truncate lists every table its tests seed, parents included ([Acceptance testing](project/acceptance-testing.md)).
- **Verify:** `sbt "gateway-it/testFull"` passed 331/331 after the fix.

## Several arbitrary users in one test collide on the unique phone number

- **Status:** Fixed
- **Severity:** Medium
- **Signature:** A test that inserts more than one arbitrary `UserDetailsRow` (or several `Some(arbitrarySample[PhoneNumber])`) fails intermittently while seeding with `PSQLException: ERROR: duplicate key value violates unique constraint "uq_user_details_phone_number"` and `Key (phone_number_e164)=(+44…) already exists`. Seen in `UserForgotPasswordApiSpec`'s middleware stage test; `UserOnboardApiSpec`'s stage test (two users with a phone) collided about one run in five.
- **Cause:** `arbPhoneNumber` (`backend/test-kit/.../GatewayArbitraries.scala`) produced only five fixed numbers, while `user_details.phone_number_e164` is unique.
- **Fix:** `arbPhoneNumber` now generates random valid mobiles: CY `+357 9[4-79]` plus six digits, GB `+44 77[1-7]` plus seven digits. Every value passes `PhoneNumberDomainValidator` (libphonenumber `isValidNumber`, region CY/GB, national number and E.164 unchanged). `arbPhoneNationalNumber` and `arbPhoneNumberE164` stay fixed because they feed no unique column.
- **Prevention:** When a test needs two values that must differ, hand-write two distinct fixed values (for example two literal `PhoneNumber`s built with `PhoneRegion.assume`/`PhoneCountryCode.assume`/`PhoneNationalNumber.assume`/`PhoneNumberE164.assume`, as `PhoneNumberDomainValidatorSpec` does), so they differ by construction. Do not draw until different with `Iterator.continually(arbitrarySample[...]).dropWhile(...)`; it is not used (user decision, issue 607; `UserManagementServiceSpec`, `UserManagementApiSpec` and `UserDetailsRepositorySpec` follow this, older specs such as `UserOnboardApiSpec` still use the draw). Between arbitrary rows a collision is possible but negligible.
- **Verify:** `UserOnboardApiSpec` passes repeatedly (27/27), and the phone validator specs pass with the generated numbers.

## sbt forked test JVM crashes while reporting many AI-client failures

- **Status:** Workaround available (seen 2026-11-16, issue 607 Responses migration red step)
- **Severity:** Low
- **Signature:** a `gateway-core` `testOnly` run of `it.AIClientDataExtractionSpec` with many expected failures logs `Unable to serialize throwable of type io.mesazon.domain.gateway.ServiceError$InternalServerError$UnexpectedError`, then `Fatal: ... after 3 failing attempts to read event from server socket`, then `sbt server disconnected`; no test summary is printed.
- **Cause (suspected, not isolated):** the forked test JVM serializes each failure's throwable back to sbt. Failures whose `UnexpectedError` carries an sttp-ai `OpenAIException` cause (for example a WireMock `404` because no `/v1/responses` stub matched) cannot be serialized, and enough of them break the fork's event channel. Passing runs are unaffected.
- **Fix:** collect red-step evidence with ScalaTest's standalone runner instead of `testOnly`, after publishing the WireMock image: `sbt "gateway-core/Test/runMain org.scalatest.tools.Runner -o -s io.mesazon.gateway.it.AIClientDataExtractionSpec"`. Green runs can use `testOnly` as usual.
- **Prevention:** do not read a crashed fork as a pass or as a count; the runner's own summary is the evidence.
- **Verify:** the standalone runner prints a full summary (34 cases: 2 passed, 32 failed in the red step of 2026-11-16).

## `gateway-core/testOnly` runs no tests when Docker is not running

- **Status:** Workaround available
- **Severity:** Low
- **Signature:** `sbt "gateway-core/testOnly io.mesazon.gateway.fun.<Spec>"` fails before any test starts with `failed to connect to the docker API at unix:///Users/<user>/.docker/run/docker.sock`, even though the functional specs use no containers.
- **Cause:** `gateway-core` sets `Settings.testAfterDockerPublish(backendWiremock / Docker / publishLocal)` (`build.sbt`), so the `Test / test*` tasks first publish the WireMock image.
- **Fix:** Start Docker, or run the same specs through `Test / testOnly`, which skips the Docker publish: `sbt "gateway-core/Test/testOnly io.mesazon.gateway.fun.CustomerBookFileServiceSpec"`.
- **Prevention:** The `CLAUDE.md` command `gateway-core/testOnly io.mesazon.gateway.fun.*` ("no containers") needs Docker for the image publish. Use the `Test/testOnly` form when Docker is down; acceptance (`gateway-it/test`) always needs Docker.
- **Verify:** With Docker stopped, the `Test/testOnly` command runs the spec (`CustomerBookFileServiceSpec` has 56 tests) and reports `All tests passed`.

## Converting an XLSX spreadsheet rewrites the source file

- **Status:** Resolved 2026-11-23 (issue 607, slice 5S)
- **Severity:** Low
- **Signature:** After a run of `golden/CatalogueFileAiExtractGoldenSpec` that converts `spreadsheet-3.xlsx`, `git status` shows `backend/gateway/core/src/test/resources/assets-test/CatalogueFileAiExtractGoldenSpec/spreadsheet-3.xlsx` modified, its size changing from 6,693 to 7,030 bytes (observed 2026-11-22 in the issue 607 capture run). The CSV records read from it are unaffected, because they are read before the file is written.
- **Cause (proven by the fix's red test, which failed for `.xlsx` only):** `SpreadsheetTool.convertExcelToCsvFile` opens the workbook with `WorkbookFactory.create(File)`, which opens it read-write. On `workbook.close()`, Apache POI saves an XLSX package opened read-write back to its file. In production the file is the uploaded scan's temp file, so only that temp copy is rewritten, with no user-visible effect. The golden spec passes the committed asset's source-tree path straight to `SpreadsheetTool`, so it rewrites the committed asset. `SpreadsheetToolSpec` and the acceptance specs work on temp copies.
- **Fix:** `SpreadsheetTool` opens the workbook read-only, `WorkbookFactory.create(file, null, workbookReadOnly)`: no password (`null`), and a named `inline val` for the read-only flag (issue 607 round 3). The arguments are positional because POI's Java overload has no parameter names (`x$0..x$2`), so the constant carries the meaning the named-Boolean rule in [Scala](standards/scala.md) asks for.
- **Verify:** `SpreadsheetToolSpec` "leave the .xlsx/.xls workbook file unchanged after converting it" (byte-identical before and after, records unchanged; only the `.xlsx` case can go red, because HSSF never writes `.xls` on close, so the `.xls` case is a guard against a later change); `CatalogueFileApiSpec` and `CustomerBookFileApiSpec` XLS/XLSX success cases still pass. After any golden run, `git status` shows no change under `assets-test/`.

## A new Scala file passes local lint but fails CI `checkLint`

- **Status:** Workaround available (issue 607, 2026-11-23)
- **Severity:** Medium
- **Signature:** CI (or `ENABLE_SCALA_LINT_ON_COMPILE=false sbt "checkLint"`) fails with `scalafmt: …/<NewSpec>.scala isn't formatted properly!` and `(<module> / Test / scalafmtCheck) scalafmt: 1 files must be formatted`, although `sbt "runLint"` reported no change before the file was committed. Seen on `golden/CustomerBookFileAiExtractGoldenSpec.scala` after 44fb6bd.
- **Cause:** `.scalafmt.conf` sets `project.git = true`, so scalafmt formats and checks only files git tracks; a new, untracked file is skipped by `runLint`, `checkLint` and format-on-compile alike, so "no change" proves nothing for it. Once the file is tracked, local compiles reformat it silently, because `build.sbt` turns `scalafmtOnCompile`/`scalafixOnCompile` on unless `ENABLE_SCALA_LINT_ON_COMPILE=false`, while CI sets that variable to `false` (`.github/workflows/job-scala-build.yml`) and only checks.
- **Fix:** once the file is tracked, run `sbt "runLint"` and commit the formatting it produces.
- **Prevention:** a slice that adds a new Scala file is not lint-verified until the file is tracked. Agents never stage, so the check runs in the slice after the commit that adds the file: `ENABLE_SCALA_LINT_ON_COMPILE=false sbt "checkLint"`, and any formatting goes into that next commit.
- **Verify:** `ENABLE_SCALA_LINT_ON_COMPILE=false sbt "checkLint"` exits 0.

## Manual AI golden check ignores the API key given on the command line

- **Status:** Workaround available (observed 2026-11-22, issue 607 slice 1)
- **Severity:** Medium
- **Signature:** `AI_CLIENT_DATA_EXTRACTION_API_KEY=<key> sbt "gateway-core/testOnly io.mesazon.gateway.golden.CatalogueFileAiExtractGoldenSpec"` reports every case `CANCELED` ("Set AI_CLIENT_DATA_EXTRACTION_API_KEY to run this manually") although the key was set. The reverse also happens: a run with no key set still uses a key from an earlier session.
- **Cause:** sbt 2's thin client hands the command to an already-running sbt server. The forked test JVM inherits the **server's** startup environment, not the shell's, so a key set on the client command line is never seen. A server started while a key was set keeps that key until it stops.
- **Fix:** Stop any running server, then run in one standalone process: `sbt shutdown`, then `AI_CLIENT_DATA_EXTRACTION_API_KEY=<key> sbt --server "gateway-core/testOnly io.mesazon.gateway.golden.CatalogueFileAiExtractGoldenSpec"`. The same applies to the model and effort overrides (`AI_CLIENT_DATA_EXTRACTION_*`).
- **Prevention:** Always use the `sbt shutdown` plus `sbt --server` form for live golden runs ([AI response performance: Running](project/ai-response-performance.md#running)). After a run with a real key, run `sbt shutdown` so no server keeps it.
- **Verify:** Never use a dummy key: every golden now exists, so a dummy key gets past the golden check and sends the asset to OpenAI. Without a key, all 33 cases cancel.
