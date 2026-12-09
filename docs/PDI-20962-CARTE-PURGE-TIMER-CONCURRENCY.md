# PDI-20962: Carte purge timer concurrency hardening and log store purge endpoint

This document records the high-concurrency purge-timer failure modes tracked by PDI-20962, the `ScheduledExecutorService` and null-safety changes across `kettle-core` and `kettle-engine`, the new `/kettle/purgeLogStore` endpoint, and the benchmark and stress-test evidence used to validate them on `master` (11.1).

## Relationship to ESR-7956 and sibling tickets

PDI-20962 originated from the heap-dump investigation in `ESR-7956`, where a customer running high-concurrency jobs hit `OutOfMemoryError: Java heap space` on both Carte nodes and Pentaho Server:

- **Carte OOM (this ticket, PDI-20962):** The Carte heap dump (`carte_8383.7z`) had no live `CartePurgeTimer` thread and retained unpurged `JobTracker` references in `JobMap`.
- **Pentaho Server OOM (separate tickets):** The Pentaho Server heap dump was dominated by Jackrabbit `XASessionImpl` / finalizer-queue retention caused by repeated repository connections per job execution; this is tracked separately in `BISERVER-15769` and `PDI-20652`.
- **Repository reference cleanup (`BACKLOG-48081`):** Commit `7fde0a76261` on `master` clears `TransMeta`/`JobMeta` repository references during Carte purge, but did not address the unguarded `Timer` thread death or concurrent-removal `NullPointerException`s fixed here.

## 1. The problem

Carte relies on three daemon background `java.util.Timer` threads to keep in-memory state bounded:

1. `CartePurgeTimer` (`CarteSingleton.installPurgeTimer`) — purges finished/stopped transformations and jobs from `TransformationMap` and `JobMap` after `objectTimeout` minutes.
2. `LoggingRegistryPurgeTimer` (`LoggingRegistry.installPurgeTimer`) — evicts stale `LoggingObjectInterface` entries when the registry exceeds `KETTLE_MAX_LOGGING_REGISTRY_SIZE`.
3. Unnamed log-cleaner timer (`KettleLogStore.replaceLogCleaner`) — removes expired log lines from `LoggingBuffer` every 10 seconds.

All three used `java.util.Timer` with a `TimerTask.run()` that had **no `catch` block**. In Java, if any `RuntimeException` or `Error` escapes `TimerTask.run()`, `TimerThread` terminates permanently and cancels all future scheduled executions. Because `TimerThread` does not log through Kettle's `LogChannelInterface`, the thread dies silently in Carte's logs.

Under high concurrency, multiple concrete races could trigger an uncaught `NullPointerException` inside the purge cycle:

### 1.1 `JobMap` TOCTOU NPE in `CarteSingleton`

`CarteSingleton.installPurgeTimer` fetched `Job job = jobMap.getJob( entry )` and checked `job != null`, but later re-queried `jobMap.getJob( entry ).getLogChannelId()`. If another request (such as `RemoveJobServlet`) removed the entry between those two calls, the second lookup returned `null` and threw a `NullPointerException`, killing `CartePurgeTimer`.

```mermaid
sequenceDiagram
  participant Timer as CartePurgeTimer (java.util.Timer)
  participant Map as JobMap
  participant Servlet as RemoveJobServlet

  Timer->>Map: getJobObjects() -> [entryA, entryB]
  Timer->>Map: getJob(entryA) -> jobA (non-null, expired)
  Servlet->>Map: removeJob(entryA)
  Timer->>Map: getJob(entryA).getLogChannelId()
  Map-->>Timer: null -> NullPointerException!
  Note over Timer: No catch block -> TimerThread dies permanently
  Note over Map: entryB and all future jobs accumulate until OOM
```

### 1.2 `TransformationMap` concurrent-removal NPE

`TransformationMap.getTransformation(CarteObjectEntry)` executed `transMap.get( entry ).getTrans()` without checking whether `transMap.get( entry )` was `null` (and `getConfiguration(CarteObjectEntry)` had the same pattern). Both `CarteSingleton` and `GetStatusServlet` snapshot `getTransformationObjects()` and check `if ( trans != null )`, expecting `null` when an entry was concurrently removed. Instead, concurrent removal threw `NullPointerException` inside `TransformationMap`, killing `CartePurgeTimer` before it reached `JobMap` and returning HTTP 500 on `/kettle/status`.

### 1.3 `LoggingRegistry` and `KettleLogStore` hazards

- `LoggingRegistry.purgeRegistry()` called `registerPurgeQueue.removeIf( it -> !map.containsKey( it.getLogChannelId() ) )` and `purgeObject(...)` called `!obj.getLogChannelId().isEmpty()` without guarding against `null` `logChannelId` (`ConcurrentHashMap.containsKey(null)` throws `NullPointerException`).
- `LoggingRegistry.installPurgeTimer()` passed `purgeTimeout` directly to `Timer.schedule`, which fails with `IllegalArgumentException` if `purgeTimeout == 0`.
- `KettleLogStore.replaceLogCleaner()` computed `maxLogTimeoutMinutes * 60 * 1000` in 32-bit `int` arithmetic (overflows above 35,791 minutes) and did not guard against `appender` becoming `null` during `reset()`.

## 2. Solution

### 2.1 Resilient `ScheduledExecutorService` purge lifecycle

All three background purge timers are migrated from `java.util.Timer` to named daemon `ScheduledExecutorService` instances (`CartePurgeTimer`, `LoggingRegistryPurgeTimer`, `KettleLogStoreCleaner`) scheduled with `scheduleWithFixedDelay`.

```mermaid
flowchart TD
  Tick["ScheduledExecutorService tick (scheduleWithFixedDelay)"] --> OuterTry["runPurgeCycle() - outer try/catch (Exception)"]
  OuterTry --> TransLoop["For each entry in TransformationMap snapshot"]
  TransLoop --> TransTry["purgeStaleTransformation() - per-entry try/catch (Exception)"]
  TransTry -->|"null-safe lookup / local logDate"| TransClean["clearTransformationRepository() + remove + discardLines"]
  TransTry -->|"exception on 1 entry"| LogTransErr["logPurgeError() -> continue to next entry"]
  TransLoop --> JobLoop["For each entry in JobMap snapshot"]
  JobLoop --> JobTry["purgeStaleJob() - per-entry try/catch (Exception)"]
  JobTry -->|"local job logChannelId / local logDate"| JobClean["removeFileWriterBuffer + clearJobRepository() + remove + discardLines"]
  JobTry -->|"exception on 1 entry"| LogJobErr["logPurgeError() -> continue to next entry"]
  OuterTry -->|"unexpected Exception"| LogOuterErr["logPurgeError() (defensively wrapped)"]
  LogOuterErr --> NextTick["Future scheduled cycles continue uninterrupted"]
  JobLoop --> NextTick
```

Key invariants:

- **No silent task cancellation on exceptions:** `ScheduledExecutorService` suppresses all future runs if an uncaught exception escapes its `Runnable`. Each scheduled task therefore wraps both the outer cycle and its error-logging fallback in `try/catch (Exception)`, while letting fatal JVM `Error`s propagate normally rather than swallowing them.
- **No overlapping sweeps:** `scheduleWithFixedDelay` guarantees sequential execution without needing an `AtomicBoolean busy` guard.
- **Per-entry isolation (`CarteSingleton`):** `purgeStaleTransformation` and `purgeStaleJob` isolate each entry in its own `try/catch (Exception)` and extract repository cleanup into `clearTransformationRepository` and `clearJobRepository`. A failure on one transformation or job is logged and never prevents remaining entries from being purged.
- **Null-safety & TOCTOU fixes:**
  - `CarteSingleton`: uses `job.getLogChannelId()` from the local `job` reference instead of re-querying `jobMap.getJob(entry)`; captures `getLogDate()` once per entry; computes elapsed minutes with `(System.currentTimeMillis() - logDate.getTime()) / 60_000L`; guards null `TransMeta`, `JobMeta`, and `logChannelId`.
  - `TransformationMap`: `getTransformation(CarteObjectEntry)` and `getConfiguration(CarteObjectEntry)` return `null` when `transMap.get(entry)` is `null`.
  - `LoggingRegistry`: guards `null` elements and `null` `logChannelId` in `purgeRegistry()` and `purgeObject(...)`; falls back to `DEFAULT_PURGE_TIMER` when `purgeTimeout <= 0`; shuts down the previous executor in `reset()` and `installPurgeTimer()`.
  - `KettleLogStore`: captures `appender` locally with a null check, uses `60_000L` long arithmetic, and shuts down `logCleanerExecutor` on `replaceLogCleaner` and `reset()`.
- **Proper logging:** All errors are logged via `LogChannelInterface` / `LogChannel.GENERAL.logError` (never `printStackTrace()`).

### 2.2 On-demand log store purge endpoint (`/kettle/purgeLogStore`)

Added `PurgeLogStoreServlet` (registered in `kettle-servlets.xml` as `purgeLogStore` and annotated with `@CarteServlet`) to allow operators to free `KettleLogStore` memory on demand without restarting Carte:

| Parameter | Behavior |
| --- | --- |
| *(none)* | Clears all lines in `KettleLogStore.getAppender()`. |
| `olderThanMinutes=<N>` (`N >= 0`) | Removes buffered lines older than `N` minutes via `removeBufferLinesBefore(...)`. |
| `id=<logChannelId>` | Removes buffered lines for the channel and all its descendant channels in a single buffer pass (`LoggingBuffer.removeChannelsFromBuffer(Collection<String>)`) and clears their `tailMap` entries **without** unregistering them from `LoggingRegistry` so active executions continue logging normally. |
| `xml=Y` | Returns `<webresult>` XML (`OK` / `ERROR`); otherwise returns HTML with `Encode.forHtml` escaping. |

Security and routing behavior:

- **HTTP method enforcement & CSRF protection:** State-changing purges require `HTTP POST`. `GET`, `HEAD`, `PUT`, and `DELETE` return `405 Method Not Allowed` with `Allow: POST`. When an `Origin` header is present on `POST`, cross-origin requests are rejected with `403 Forbidden`.
- **Configurable role-based authorization:** In standalone Carte (Jetty mode), `PurgeLogStoreServlet` defaults to requiring the `Administrator` or `Admin` role (`KETTLE_CARTE_PURGE_LOG_STORE_ROLES`, default `Administrator,Admin`) and returns `403 Forbidden` otherwise. Operators can configure a comma-separated list of allowed roles, set `KETTLE_CARTE_PURGE_LOG_STORE_ROLES=*` to allow any authenticated Carte user, or set an empty value to disable access. In non-Jetty deployments (such as Pentaho Server), authorization is deferred to the host container's security configuration (e.g. `<sec:intercept-url pattern="\A/kettle/purgeLogStore.*\Z" access="Administrator,SysAdmin" />` in `applicationContext-spring-security.xml`) unless `KETTLE_CARTE_PURGE_LOG_STORE_ROLES` is explicitly configured.
- **Non-Jetty dispatcher compatibility:** Because `CarteServlet` routes `POST` requests to `plugin.doGet()` in non-Jetty deployments (e.g. Pentaho Server), `PurgeLogStoreServlet.doGet()` checks `"POST".equalsIgnoreCase(request.getMethod())` and forwards to `doPost()`, while still rejecting other methods with `405`.
- **Encoding & sanitization:** `setContentType` and `setCharacterEncoding(Const.XML_ENCODING)` are set before `response.getWriter()`. Raw request parameters are never reflected in responses or logs.

## 3. Validation

### 3.1 Unit tests, Checkstyle, and SonarQube

Focused local run across `kettle-core` and `kettle-engine`:

```text
mvn -o test checkstyle:check -pl core,engine \
  -Dtest=LoggingRegistryTest,KettleLogStoreTest,LoggingBufferTest,CarteSingletonTest,TransformationMapTest,PurgeLogStoreServletTest,JobMapConcurrencyTest,TransformationMapConcurrentTest,GetStatusServletTest \
  -Dsurefire.failIfNoSpecifiedTests=false
```

- **Local unit tests:** 63 tests passed (`kettle-core`: 21, `kettle-engine`: 42), 0 Checkstyle violations.
- **Wingman CI (PR #10841):** 4,596 tests run, 0 failures.
- **SonarQube Quality Gate:** Passed (`OK`) — 0 new issues, Security A, Reliability A, Maintainability A, 86.8% new-code coverage, 0.0% duplicated lines.
- **Orca Security & JFrog Frogbot:** All checks passed (0 SAST/SCA/secret findings).

### 3.2 Integration tests (`-DrunITs`)

```text
mvn -o --batch-mode -pl engine -DrunITs \
  -Dtest=NoUnitTests -Dsurefire.failIfNoSpecifiedTests=false \
  -Dit.test="ExecuteFileSchemesIT,RegisterPackageServletIT,KitchenLoggingLevelsIT,PanLoggingLevelsIT,JobIT" \
  -Dfailsafe.failIfNoSpecifiedTests=false verify
```

- **Failsafe reports (`engine/target/failsafe-reports`):** 17/17 tests passed, 0 failures, 0 errors, 0 skipped.

### 3.3 Single-node Carte benchmark (Before vs. After)

Live embedded Carte Jetty server (`-Xms512m -Xmx1024m`, `objectTimeoutMinutes = 1`), 12 concurrent worker threads (8 HTTP `/kettle/status/?xml=Y` + 4 concurrent `JobMap`/`TransformationMap` add/remove churn threads) over a 25 s load window spanning a purge cycle:

| Metric | Before (`upstream/master`) | After (`PDI-20962`) | Delta |
| --- | ---: | ---: | ---: |
| HTTP 200 requests | 13,456 | **14,860** | **+10.4%** |
| HTTP throughput | 537.87 ops/s | **594.07 ops/s** | **+10.4%** |
| HTTP 500 errors (`TransformationMap` NPE) | **406** | **0** | **-100%** |
| HTTP latency avg / p50 / p95 / p99 (ms) | 14.80 / 10.39 / 42.12 / 52.54 | **13.44 / 9.54 / 36.93 / 45.78** | **-8% to -13%** |
| Map churn ops | 7,714 (308.35 ops/s) | **7,782 (311.11 ops/s)** | **+0.9%** |
| End heap usage | 529 MB | **308 MB** | **-221 MB (-41.8%)** |
| Remaining unpurged jobs / trans | 0 / 0 | 0 / 0 | Clean |

### 3.4 Multi-Carte live stress test (3 independent Carte JVMs)

3 standalone Carte JVM processes (`-Xms256m -Xmx512m`, `objectTimeoutMinutes = 1`) targeted concurrently by 24 client threads submitting 450 real HTTP job executions (150 per node: `registerJob` -> `startJob` -> `jobStatus` + concurrent `/kettle/status/?xml=Y` and `/kettle/removeJob` = 1,590 HTTP requests in 829 ms):

| Check | Result |
| --- | --- |
| Jobs registered & started | 450 / 450 (542.82 jobs/sec) |
| Status polls & concurrent removals | 600 / 600 status OK, 90 / 90 removals OK |
| HTTP 500 / other errors | 0 / 0 |
| End-to-end job HTTP cycle avg / p50 / p95 / p99 | 43.19 / 30.27 / 191.30 / 204.22 ms |
| `GET /kettle/purgeLogStore` -> `405` / `POST` -> `200` | 3/3 nodes |
| Post-load `JobMap` entries per node | `[120, 120, 120]` |
| After 1-min timeout + `CartePurgeTimer` sweep | `[0, 0, 0]` |
| `CartePurgeTimer` & `KettleLogStoreCleaner` alive (`jcmd Thread.print`) | `[true, true, true]` on all 3 nodes |
| Uncaught exceptions / NPEs in `carte-node-*.log` | 0 |

## 4. Scope and limits

- **Out of scope:** Offloading active or completed Kettle logs from heap to disk (discussed as a broader architectural idea in ticket comments, not evidenced in the `ESR-7956` heap dumps) and Pentaho Server JCR session pooling (`BISERVER-15769` / `PDI-20652`).
- **Operational tuning:** `CarteSingleton` defaults to `objectTimeout = 1440` minutes (24 hours) when unconfigured. High-concurrency Carte deployments should still configure `object_timeout_minutes`, `max_log_lines`, and `max_log_timeout_minutes` appropriately in `carte-config.xml`.
- **Backports:** `11.0` and `10.2` are also affected. Note that `10.2` supports JDK 11/17 (the test suite avoids Java 15+ `StringBuffer.isEmpty()`) and does not include `BACKLOG-48081` repository-reference cleanup unless backported separately.
