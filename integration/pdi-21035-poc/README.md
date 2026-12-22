# PDI-21035 / PDI-20723: PVFS connection isolation POC

For the SP-7901 11.0 backport, start with [the 11.0 validation guide](../SP-7901-VALIDATION.md). Build numbers and results below describe the historical 11.1 master validation, not SP-7901 results.

This disposable proof of concept compares published PDI builds using real Pan transformations and local MinIO S3-compatible servers. It exercises concurrent PVFS connections with different credentials, looking for cross-connection failures like the HTTP 403 reported in PDI-21035 and PDI-20723. It is not a permanent regression suite.

Before the fix, concurrent PVFS resolution could overwrite a connection selection in shared transformation variables. A step could then resolve an S3 path using another connection's options. The fixed build is expected to keep those options isolated. This POC detects observable failures and incorrect contents; it does not inspect the credentials actually sent on the wire.

## Prerequisites

- macOS or Linux with Bash, Docker and Docker Compose, `curl` (with `--retry-all-errors`), `shasum`, and a JDK supported by the PDI builds. Java 21 was used for the comparisons below.
- Docker running, with free local ports 19000 and 19001 and sufficient disk space for the images and builds.
- Extracted, licensed PDI client distributions for the builds being compared, each containing `data-integration/pan.sh` and its normal plugins. The ZIP does not include PDI or a license.
- Internet access on the first setup to download the Go base image, MinIO sources and Go modules. The initial source build can take several minutes.
- A temporary directory path without spaces; the PDI launcher receives its temporary metastore path through a JVM option.

All credentials in this POC are disposable and published in these files. The servers bind to loopback and use unencrypted HTTP. Do not use production credentials or expose these ports. The POC does not require AWS credentials.

## Run

Unzip the archive, open a terminal in the extracted `pdi-21035-poc` directory, and start the fixture:

```bash
bash setup.sh
```

Wait for `Both MinIO endpoints are ready; own-bucket access and cross-bucket denial verified.` Setup creates two disposable servers, buckets, users, policies and input objects. Re-running setup can recreate containers and reset their data. The fixed Compose project name and ports are also used by the phase 2 POC; do not run the two fixtures concurrently. Complete cleanup before switching between them.

Set Java as appropriate for your environment. For example, on macOS:

```bash
export JAVA_HOME=$(/usr/libexec/java_home -v 21)
```

Run the same cases against the pre-fix and fixed distributions. Replace the paths with your own extracted builds:

```bash
bash run.sh /path/to/11.1.0.0-500/data-integration same 10
bash run.sh /path/to/11.1.0.0-500/data-integration different 10
bash run.sh /path/to/11.1.0.0-501/data-integration same 10
bash run.sh /path/to/11.1.0.0-501/data-integration different 10
```

Run each command even if an earlier pre-fix command fails. The last argument is the number of rounds and defaults to 10. Each round starts separate Pan processes for the read and write transformations, so larger counts take time.

## Cases and checks

| Case | Runner and PDI files | Goal |
| --- | --- | --- |
| Serial controls | `run.sh`, `single-write.ktr`, `single-read.ktr` | Check each connection independently before testing concurrent access. |
| Same-connection parallel controls | `run.sh`, `parallel-write.ktr`, `parallel-read.ktr` | Check parallel branches using only connection A or only connection B. |
| Two-connection parallel writes | `run.sh`, `parallel-write.ktr` | Write to separately authorized buckets concurrently and verify both objects. |
| Two-connection parallel reads | `run.sh`, `parallel-read.ktr` | Read distinct input objects concurrently and verify both results. |

- `same`: two differently credentialed PVFS connections use the first MinIO endpoint. `different`: connection A uses the first endpoint and B the second. Both endpoints contain both bucket names, but input content identifies its endpoint and bucket.
- Before running Pan, the runner checks that each user can access its own bucket and receives HTTP 403 `AccessDenied` for the other bucket. Setup performs the same authorization checks on both endpoints.
- Serial controls run one write or read at a time for A, then B, in separate Pan processes. Single-connection parallel controls then run two branches using only A or only B. All controls must pass before the two-connection rounds start.
- Each round runs two write branches concurrently, then verifies each object and its exact content using the appropriate independently authenticated MinIO client. It also runs two read branches concurrently and verifies the local result contents, including the endpoint marker.
- Each Pan invocation uses an isolated temporary metastore with POC connection definitions. The runner disables common AWS environment/profile credential sources and metadata lookup; it does not change the normal user metastore. Your existing PDI license and other launcher configuration still apply.

## Interpret results

Each run prints its result directory under `results/`. `summary.txt` identifies the core JAR, its SHA-256, mode, rounds and case results. Each Pan invocation has a separate log. The JAR hash identifies that file only, not the complete distribution. Review logs before sharing them: they may contain local paths or environment-specific information.

- Exit `0`: controls and all requested rounds passed.
- Exit `1`: at least one parallel operation failed. Check the named log and the output/content verification message.
- Exit `2`: invalid arguments or a control failed; treat the comparison as inconclusive. An unexpected setup, Docker or other shell error can also stop the script before a complete summary is written.

The expected comparison is that a pre-fix build may fail a parallel case with an S3 `Status Code: 403` while its controls pass, whereas the fixed build should pass. Check that the error and PVFS path match the reported symptom; a 403 alone does not establish which credentials were sent. Network, license, setup and other errors need separate investigation. A passing pre-fix run is inconclusive because the race is intermittent; repeat with more rounds. Likewise, a fixed-build failure requires investigation, and passing a finite sample does not prove that every race is eliminated.

The automated phase 1 runner tests local S3-compatible MinIO only, using fresh Pan processes rather than Spoon, Carte, server execution, or a long-lived JVM with cached connections. The parallel-write transformation was also run manually in Spoon; see the combined validation report. Serial controls use separate JVMs, not a single serial multi-connection transformation. Parallel reads might pass on the pre-fix build; that does not reproduce or disprove every PDI-20723 scenario.

## Cleanup

From the POC directory, remove its containers, network and disposable data:

```bash
docker compose -p pdi21035poc -f compose.yaml down --volumes
```

Generated reports remain in `results/`; delete them when no longer needed. The locally built `pdi-21035-minio:local` image also remains until removed separately.

## MinIO source and license

No MinIO binary is included in this archive. The Dockerfile builds the server from MinIO release `RELEASE.2025-04-22T22-12-26Z` (commit `0d7408fc9969caf07de6a8c3a84f9fbb10a6739e`) and the client from `RELEASE.2025-04-16T18-13-26Z` (commit `b00526b153a31b36767991a4f5ce2cced435ee8e`). Review the upstream [MinIO license](https://github.com/minio/minio/blob/master/LICENSE) and [MinIO client license](https://github.com/minio/mc/blob/master/LICENSE) before using or distributing the resulting images.