# SP-7901: 11.0 PVFS validation

This branch backports the disposable PDI-21035 and PDI-20723 validation POCs to the 11.0 code line. The production backport is SP-7901. The POCs exercise published PDI clients and real S3-compatible services; they are not a permanent regression suite.

The fixed release candidate is 11.0.0.5-348, identified by SP-7901 as 11.0.0.5 SP RC 7. Compare it with an earlier 11.0 build known not to contain the fix. Verify build provenance independently; an earlier build number alone does not establish the presence or absence of a particular fix.

## Recorded 11.0 comparison

On 2026-12-21/22, the following cases were run using Java 21 and licensed clients 11.0.0.5-347 and 11.0.0.5-348. Both client ZIPs matched the published SHA-1 checksums. The `EmptyVariableSpace` class introduced by the SP-7901 backport was absent from the 347 core JAR and present in the 348 core JAR; that marker is not a complete distribution provenance check.

| Artifact | SHA-256 |
| --- | --- |
| 347 client ZIP | `3e012dcc5d78f8097e904c3da7941b00a80532662fb36339a17ba332e6fb2f48` |
| 348 client ZIP | `6c09698af86cc72340f96243c2013539355afa1995ecf923114bf58b563afe42` |
| 347 core JAR | `3ae5f9c5e2fc63acb64eaac5361d07ef67448bb9ab47dc6ae46ff38fb609ddf2` |
| 348 core JAR | `9e727fa583340c1bb3b93384904655d5377aa77741680d6ae60884d5caf38524` |

| Case | 347 | 348 |
| --- | --- | --- |
| Parallel writes, same MinIO endpoint | 3/3 failed with HTTP 403 | 3/3 passed |
| Parallel writes, different MinIO endpoints | 3/3 failed with HTTP 403 | 3/3 passed |
| Parallel simple reads, each endpoint mode | 3/3 passed | 3/3 passed |
| Five-copy row counts, two MinIO endpoints | 3/3 mixed runs failed to open files | 3/3 passed with exact counts |
| Five-copy row counts, AWS S3 plus MinIO | 3/3 mixed runs failed to open files | 3/3 passed with exact counts |
| Same-step PVFS followed by raw S3 | 3/3 failed with HTTP 403 | 3/3 passed |
| Kitchen explicit and default raw-S3 connection cases | 3/3 each passed | 3/3 each passed |
| Repeated simple reads in local Carte | 3/3 passed | 3/3 passed |
| Pentaho Server repository execution, simple mixed reads | 3/3 passed | 3/3 passed |
| Spoon simple mixed reads, different endpoints | 3/3 passed | 3/3 passed |
| Spoon parallel writes, same endpoint | 3/3 failed with HTTP 403 | 3/3 passed |
| Spoon five-copy mixed row counts, different endpoints | 3/3 failed to open files | 3/3 passed with exact counts |

The single-connection controls passed for all cases, and the deliberate wrong-connection controls were denied as expected. The AWS test used existing read-only test objects and a temporary connection using the SDK default credential chain. No AWS objects were created or deleted during this comparison. The Carte driver reports an expected client build; independently confirm the running server's identity when repeating it.

The Server comparison used separate local instances of the published 347 and 348 distributions with two MinIO connections, and passed both same-connection controls on each build. The archive SHA-256 values were `e55e76921d9e94e343a9a45fac8117ae9b0ec42f0dfeb9c944880b1e20e7f868` (347) and `47f639dd28af982dadb4a6d78cb35373f13d8f3db105860f1ea9ebf6ffbb895b` (348); their SHA-1 values matched the published catalog. Each running Server's startup build identifier and mounted core JAR hash were recorded independently. The pre-fix Server also passed these simple reads, so this case did not reproduce the race.

The Spoon runs were performed manually with Java 21 and isolated MinIO connections. Both single-write controls and both same-connection row-count controls passed on each build; successful read contents, write objects and row counts were checked independently. One initial 347 B write-control attempt used an incorrect endpoint port and failed to connect; the corrected control passed. This setup error is separate from the mixed-run failures.

Azure was not rerun for this 11.0 comparison; the original customer environment and AWS/MinIO/Azure combination were not tested. Failures do not independently prove which credentials were sent, and finite passing runs cannot prove that the race is absent.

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