# SP-7900: 10.2 PVFS validation

This branch backports the disposable PDI-21035 and PDI-20723 validation POCs to the 10.2 code line. The production backport is SP-7900. The POCs exercise published PDI clients and real S3-compatible services; they are not a permanent regression suite.

The fixed release candidate is 10.2.0.12-472, identified by SP-7900 as 10.2.0.12 SP RC 7. Compare it with an earlier 10.2 build known not to contain the fix. Verify build provenance independently; an earlier build number alone does not establish the presence or absence of a particular fix.

Follow the prerequisites, fixture safety instructions and interpretation guidance in the [parallel-write POC](pdi-21035-poc/README.md) and [phase 2 POC](pdi-21035-phase2/README.md). Their 11.1 build numbers and recorded outcomes are historical master results, not results for this backport. The fixtures use the same Compose project and ports: do not run setup on either while an existing fixture must be preserved.

With a prepared fixture and Java appropriate for the clients, run each command with the actual client directory for each comparison build:

```bash
bash integration/pdi-21035-poc/run.sh /path/to/data-integration same 3
bash integration/pdi-21035-poc/run.sh /path/to/data-integration different 3
bash integration/pdi-21035-phase2/run-local.sh /path/to/data-integration 3
bash integration/pdi-21035-phase2/run-raw-inheritance.sh /path/to/data-integration 3
bash integration/pdi-21035-phase2/run-row-count.sh /path/to/data-integration 3
```

Run the other provider, Carte, Spoon and server scenarios described in the phase 2 guide when their prerequisites are available. Review generated logs before sharing, and keep real credentials and metastore files out of commits and evidence archives. Passing a finite number of runs cannot prove that a race is absent.

## Recorded 10.2 comparison

On 2026-12-22, the published 10.2.0.12-471 and 10.2.0.12-472 clients were tested on macOS with Java 21. The 471 client does not contain `EmptyVariableSpace.class`; 472 does. This marker supports, but does not independently prove, build provenance. The download SHA-1 values matched the published catalog.

| Artifact | 471 SHA-256 | 472 SHA-256 |
| --- | --- | --- |
| Client ZIP | `2f48973c3a230d160f9248b1b3512fc0f3e7cfad1df7751e7d391b02c3cc5c35` | `42b0a27a2ae07f190074f162472b183aec8c11934dab72ccbec03b6d3b4e4d69` |
| Core JAR | `5c15ca6e935aa2b58aef0f34db5d715d4465fafe9d29800b64fee6a19f0e4d80` | `bea16d7f4e26233e48f376ae4a716c9055fe9ec3c3f0220895a0375fd6e97970` |

| Scenario, three rounds per build | 471 | 472 |
| --- | --- | --- |
| Parallel writes, same MinIO endpoint | 3/3 failed, access denied | 3/3 passed |
| Parallel writes, different MinIO endpoints | 3/3 failed, access denied | 3/3 passed |
| Parallel mixed reads, same and different endpoints | 3/3 passed per mode | 3/3 passed per mode |
| Five-copy row counts, two MinIO endpoints | 3/3 failed | 3/3 passed |
| PVFS then raw S3 in the same step | 3/3 failed, access denied | 3/3 passed |
| Kitchen sequential PVFS then explicit raw S3 | 3/3 passed | 3/3 passed |
| Kitchen sequential PVFS then default raw S3 | 3/3 passed | 3/3 passed |
| Five-copy row counts, AWS S3 plus MinIO | 3/3 failed | 3/3 passed |
| Carte reused-JVM simple mixed reads | 3/3 passed | 3/3 passed |
| Pentaho Server repository execution, simple mixed reads | 3/3 passed | 3/3 passed |
| Spoon simple mixed reads, different endpoints | 3/3 passed | 3/3 passed |
| Spoon parallel writes, same endpoint | 3/3 failed with HTTP 403 | 3/3 passed |
| Spoon five-copy mixed row counts, different endpoints | 3/3 failed to open files | 3/3 passed with exact counts |

Serial and single-connection controls, row-count controls, and raw-only/PVFS-only controls passed on both builds; the wrong-connection negative controls were denied as expected. The AWS test used existing inputs and only read AWS objects. Carte was started directly from each client directory; the driver reports the expected client build and does not independently verify the server build.

The Server comparison used separate local instances of the published 471 and 472 distributions with two MinIO connections, and passed both same-connection controls on each build. The Server archive SHA-256 values were `09cef452737d5e0ea2f53e631c9b880ffb4b4a4b2e40cbec6cbef846845538b4` (471) and `a62e3d75c32969efb9996ced124515bc50d779f71d93d48468146a2df753c1fe` (472); their SHA-1 values matched the published catalog. Each running Server's startup build identifier and mounted core JAR hash were recorded independently. The pre-fix Server also passed these simple reads, so this case did not reproduce the race.

The Spoon runs were performed manually on 2026-12-22/23 with Java 21 and isolated MinIO connections. Both single-write controls and both same-connection row-count controls passed on each build; successful read contents, write objects and row counts were checked independently. In the first 472 parallel-write round, the A object name contained two entered line breaks before `.txt`; that actual object's contents were verified. The initial 472 B/B row-count output was not found at its expected path, so the control was rerun with a fresh result path and its exact counts verified.

Azure and the original customer environment were not tested in this comparison. The observations support the fix for the exercised scenarios, but neither a finite number of passing runs nor an access-denied error proves that the underlying race is eliminated or identifies which credentials were transmitted.