# PDI-21035 / PDI-20723: phase 2 POC

For the SP-7900 10.2 backport, start with [the 10.2 validation guide](../SP-7900-VALIDATION.md). Build numbers and results below describe the historical 11.1 master validation, not SP-7900 results.

This standalone, disposable POC extends the phase 1 MinIO tests. Compare the same cases against the pre-fix and fixed published PDI builds, for example 11.1.0.0-500 and 11.1.0.0-501. The ZIP does not contain PDI distributions, enterprise plugins, a license, or external provider credentials. Disposable MinIO fixture credentials are included. The combined package also contains selected validation evidence.

## Coverage

| Case | Runner and PDI files | What is checked |
| --- | --- | --- |
| Kitchen: PVFS then raw S3 | `run-local.sh`, `sequence.kjb` | In one job/JVM, read connection A through PVFS, then read B using raw `s3://` and an explicit legacy `connection=poc-b` variable. The PVFS connection name is also a variable. |
| Kitchen: PVFS then default raw S3 | `run-local.sh`, `default-sequence.kjb` | In one job/JVM, read PVFS B, then read raw S3 using the default connection A without declaring a legacy `connection` variable. |
| Pan: same-step raw S3 inheritance | `run-raw-inheritance.sh`, `raw-inheritance.ktr` | Resolve PVFS B followed by raw S3 A inside the same Get file names step; check exact filenames, controls, and a wrong-connection denial. |
| Pan: parallel provider reads | `run-mixed.sh`, `mixed-read.ktr` | Two parallel steps read configurable PVFS connections and check different, known file contents. Intended for MinIO plus Azure, or other provider pairs. Each invocation is a fresh Pan JVM. |
| Pan: parallel file row counts | `run-row-count.sh`, `parallel-row-count.ktr` | Discover files on two MinIO endpoints or pre-provisioned PVFS locations, randomize their order, and count rows with five concurrent copies; verify every filename and count. Adapted from the PDI-20723 sample. |
| Carte: reused runtime | `run-carte.sh`, `carte.xml`, `mixed-read.ktr` | Repeated parallel reads use two MinIO connections in one local Carte process. Each request creates a transformation; the server JVM stays running. |
| Spoon | `prepare-spoon.sh`, `prepare-transformation.rb`, `mixed-read.ktr`, `check-spoon.sh` | Generate and open the parallel-read transformation interactively, then check its output. |
| Pentaho Server | `run-server.rb`, `prepare-transformation.rb`, `mixed-read.ktr` | Upload uniquely named transformations to a test repository, execute through the server, verify final status and compare output through a shared directory. |

The Kitchen runner first checks each MinIO user's access and verifies cross-bucket HTTP 403 responses. A deliberately wrong legacy connection must also fail with 403 after the PVFS copy succeeds. The Pan, Carte and server runners first run same-connection parallel controls for A and B; a failed control makes the result inconclusive. Successful reads are checked against exact expected contents or per-file row counts. The mixed-provider runners do not themselves verify cross-provider authorization denial.

## Prerequisites and safety

- macOS or Linux with Bash, Ruby with its standard libraries, Docker/Compose, `curl` supporting `--retry-all-errors` and `--fail-with-body`, `shasum`, and a JDK supported by the PDI distribution. Java 21 was used locally.
- Extracted, licensed PDI clients containing `pan.sh`, `kitchen.sh`, `carte.sh`, and the required provider plugins. Provider-specific cases need compatible enterprise plugins and actual test services.
- Docker running, with free local ports 19000 and 19001. The first MinIO setup builds pinned upstream sources and needs internet access to Docker Hub, GitHub, and the Go module proxy; it may take several minutes.
- Use a temporary directory path without spaces: the PDI launcher receives the metastore path through a JVM option.
- MinIO credentials and the Carte `cluster:cluster` credentials are disposable. The supplied local fixture and Carte configuration are loopback-only and use HTTP. Never expose them to an untrusted network. The Carte configuration permits execution of local files and is for this POC only.
- Use dedicated, non-production accounts, buckets, containers and data. Do not put credentials in connection names, object paths, expected contents, or command arguments. Provider metastore files and logs may contain sensitive information; protect and review them before sharing.
- The mixed runner uses the supplied metastore directly and does not clear cloud credentials or profiles from the environment. Use a dedicated test metastore and deliberately configured test credentials. PDI may update the metastore. Remote server connections must be configured separately on the test server.

## 1. Start the local fixture

Unzip this archive and run from its `pdi-21035-phase2` directory:

```bash
bash fixture/setup.sh
```

Wait for confirmation that both endpoints and authorization checks are ready. The fixture uses the same fixed Compose project and ports as the phase 1 POC. Do not run both copies concurrently. Setup may recreate containers and reset their data.

Set `JAVA_HOME` appropriately. For example, on macOS with Java 21:

```bash
export JAVA_HOME=$(/usr/libexec/java_home -v 21)
```

## 2. Run the Kitchen compatibility cases

```bash
bash run-local.sh /path/to/11.1.0.0-500/data-integration 3
bash run-local.sh /path/to/11.1.0.0-501/data-integration 3
```

Each round starts a fresh Kitchen process for each job; within each job, the PVFS and raw reads are sequential in the same JVM. Inputs contain distinct values, and the runner checks both copied files. The explicit-connection negative control proves that the wrong S3 credentials cannot read bucket B. These are compatibility checks: both builds may pass, and a passing pre-fix run does not disprove the original concurrency issue.

## 2a. Parallel file row counts

With the fixture from section 1 running, execute the adapted PDI-20723 read scenario on each build:

```bash
bash run-row-count.sh /path/to/11.1.0.0-500/data-integration 3
bash run-row-count.sh /path/to/11.1.0.0-501/data-integration 3
```

The runner creates five carriage-return-delimited files in a unique directory on each MinIO endpoint. As in the original sample, Get file names feeds randomly ordered filenames to five copies of Get files rows count. The adapted sample adds a local output step; the runner verifies that every discovered filename appears with its exact expected count. It first runs a parallel single-connection control for each endpoint, then runs the requested two-connection rounds in fresh Pan processes. Test objects remain in the disposable fixture until cleanup. The input setup uses the fixture's test-only administrator alias; run `fixture/setup.sh` first.

In sampled local runs, both controls passed on builds 500 and 501. All three parallel rounds on build 500 failed in Get files rows count with `unable to open file`; all three on build 501 passed with the expected counts. These results use two local MinIO endpoints, not the original AWS/MinIO/Azure combination. The failure matches the reported read symptom but does not independently establish which credentials were sent.

### AWS plus MinIO row counts

External mode uses existing PVFS connections and objects. It does not create, modify, or remove objects, and it does not clear AWS credential environment variables. PDI may update the specified metastore. Use an isolated test metastore and intentionally configured credentials; never put secrets in paths, connection names, command arguments, or reports. The metastore path must not contain whitespace. Configure an AWS S3 PVFS connection and a distinct MinIO PVFS connection in that metastore and use Browse to verify both paths. Install the necessary provider plugins. Verify the AWS identity and MinIO user can list and read their own test prefixes, and independently verify cross-access is denied where applicable. A provisioning identity may need write access to create the objects.

Create an otherwise empty, dedicated prefix on each provider. Directory A must contain only `a-1.txt` through `a-5.txt`, with respectively 1 through 5 occurrences of `row` followed by a carriage return (`\r`); directory B must contain only `b-6.txt` through `b-10.txt`, with respectively 6 through 10 such rows. Choose simple ASCII connection, bucket and prefix names without spaces, semicolons or quotes. Use a unique prefix and do not overwrite existing objects. For example, with AWS CLI configured locally for an authorized test identity and the bundled MinIO fixture running:

```bash
AWS_BUCKET=your-dedicated-test-bucket
PREFIX="pdi-21035-$(date -u +%Y%m%dT%H%M%SZ)-$$"
for number in 1 2 3 4 5; do
  for (( line_number=0; line_number<number; line_number++ )); do printf 'row\r'; done |
    aws s3 cp - "s3://$AWS_BUCKET/$PREFIX/a-$number.txt"
done
for number in 6 7 8 9 10; do
  for (( line_number=0; line_number<number; line_number++ )); do printf 'row\r'; done |
    docker compose -p pdi21035poc -f fixture/compose.yaml exec -T minio-b \
      /usr/local/bin/mc pipe "admin/bucket-b/$PREFIX/b-$number.txt" >/dev/null
done
```

Provision AWS through approved access mechanisms; the CLI's identity and PDI connection credentials are configured separately. An AWS S3 connection must be added to the dedicated metastore through Spoon. The sampled run used credentials-file authentication with a local named profile and the bucket's AWS region; no credentials were embedded in the connection. The bundled `poc-b.xml` and `.type.xml` can be copied into its `metastore/pentaho/Amazon S3 Connection/` directory; its endpoint is supplied through `PDI_POC_ENDPOINT_B`. Keep the prefix and location values for later cleanup.

```bash
export PDI_POC_ENDPOINT_B=http://127.0.0.1:19001
bash run-row-count.sh --external /path/to/data-integration /path/to/dedicated-metastore \
  "pvfs://qa-aws/$AWS_BUCKET/$PREFIX/" "pvfs://poc-b/bucket-b/$PREFIX/" 10
```

Substitute paths obtained from PVFS Browse if the provider uses a different root. Both paths must end in `/` and name distinct PVFS connections. Run on both builds with the same data. The runner checks two same-connection controls, then exact filename/count results for each mixed round; a failed control is inconclusive. In a sampled real AWS + MinIO run, both controls passed on builds 500 and 501. Build 500 failed two of three mixed rounds with `unable to open file` after discovering all ten files; build 501 passed all three with exact counts. The observed error does not independently establish which credentials were sent. Remove only the objects under the dedicated prefix when finished, using your approved provider tools.

### Same-step PVFS then raw S3

With the local fixture running, use a dedicated PDI environment without a preconfigured `connection` variable:

```bash
bash run-raw-inheritance.sh /path/to/11.1.0.0-500/data-integration 3
bash run-raw-inheritance.sh /path/to/11.1.0.0-501/data-integration 3
```

One Get file names step resolves `pvfs://poc-b/bucket-b/input.txt` and then `s3://bucket-a/input.txt` using the same variable space. The raw path should use default connection A, not inherit B. Raw-only and PVFS-only controls must pass; a deliberate `-Dconnection=poc-b` negative control must produce an HTTP 403 for the raw object. Every successful case must return both exact filenames. In sampled real MinIO runs, both controls and the negative control passed on each build; build 500 failed all three mixed rounds with a 403 on the raw object, while build 501 passed all three. Logs identify the failure but do not independently prove which credentials were sent.

## 3. Mixed-provider Pan reads

Create a dedicated metastore with the two intended PVFS connections. In Spoon, use the appropriate provider's connection dialog and Browse to obtain a working `pvfs://CONNECTION/OBJECT` path for each test file. Create distinct single-line UTF-8 test files containing simple non-secret markers without semicolons or quotes. Verify each file and its contents independently with the provider's tools. Do not rely on the same connection credentials to prove cross-access is denied.

For example, configure MinIO connection `poc-a` and an Azure ADLS Gen2 connection named `qa-azure`, then run:

```bash
bash run-mixed.sh /path/to/data-integration /path/to/dedicated-metastore \
  poc-a bucket-a/input.txt source-A-on-a \
  qa-azure 'OBJECT_FROM_PVFS_BROWSE' azure-marker 10
```

Replace the Azure connection and object path with the actual values. `OBJECT_FROM_PVFS_BROWSE` is the part after `pvfs://qa-azure/`, which depends on the provider's configured root. The MinIO fixture connection definitions can be copied into the dedicated metastore as shown in the Carte setup below; add the Azure connection using Spoon in that same metastore. Repeat on each build with identical input data and connections. The same runner can exercise Azure, GCS, HCP or SMB pairs when the relevant plugin, credentials and environment are available. It checks read behavior, not provider-wide feature coverage or writes.

For a quick provider matrix, pair the MinIO input with one provider at a time:

| Provider | Dedicated test setup |
| --- | --- |
| Azure ADLS Gen2 | Hierarchical-namespace storage account and filesystem; create a test object and an ADLS Gen2 VFS connection using an approved authentication method. |
| Google Cloud Storage | Test bucket and object; configure a GCS VFS connection with a test service account or key as supported by the plugin. |
| HCP | Test tenant, namespace and object; configure the HCP VFS connection and trusted TLS. MinIO is not a substitute for HCP. |
| SMB | Test SMB server, share and file; configure an SMB VFS connection with a restricted test user. |

Install the corresponding enterprise VFS plugin in each client and server being tested. Make sure the relevant host can resolve and reach each endpoint and that any key files or certificates exist there. Use the provider's own tools or UI to confirm the exact contents and, where meaningful, that another test identity is denied access. Select the connection's object through PVFS Browse rather than guessing provider-specific path conventions. Record skipped providers explicitly; these runners do not provision external accounts or resources.

## 4. Local Carte: reused JVM

This section uses the bundled MinIO fixture. Start a dedicated Carte process with a dedicated temporary metastore. From the extracted POC directory, set `PDI_DIR` to the build being tested:

```bash
export PDI_DIR=/path/to/data-integration
export POC_DIR="$PWD"
export TEST_META="$(mktemp -d "${TMPDIR:-/tmp}/pdi-phase2-meta.XXXXXXXX")"
mkdir -p "$TEST_META/metastore/pentaho/Amazon S3 Connection"
cp fixture/metastore/*.xml fixture/metastore/.type.xml "$TEST_META/metastore/pentaho/Amazon S3 Connection/"
export PENTAHO_DI_JAVA_OPTIONS="-DPENTAHO_METASTORE_FOLDER=$TEST_META -DPDI_POC_ENDPOINT_B=http://127.0.0.1:19000"
bash "$PDI_DIR/carte.sh" "$POC_DIR/carte.xml"
```

Keep Carte running in that terminal. In a second terminal, from the same extracted directory:

```bash
bash run-carte.sh /path/to/the/same/data-integration 10
```

Wait for the server to start before invoking the runner. Its transformation and temporary output files must be accessible on the Carte host; this bundled driver targets a local server only. Stop Carte with Ctrl+C, then repeat with the other build. Confirm the build from the Carte launch and server log: the driver's `expected_build` and JAR hash describe the directory supplied to the driver, not an independently verified remote-server identity. The driver uses default local Carte credentials `cluster:cluster`; it is not intended for an existing shared server.

## 5. Spoon manual check

With the fixture running, prepare a dedicated metastore as in section 4. Generate a preconfigured transformation and start Spoon:

```bash
SPOON_RUN=$(bash prepare-spoon.sh poc-a bucket-a/input.txt poc-b bucket-b/input.txt)
printf 'Spoon run directory: %s\n' "$SPOON_RUN"
PENTAHO_DI_JAVA_OPTIONS="-DPENTAHO_METASTORE_FOLDER=$TEST_META" bash "$PDI_DIR/spoon.sh" "-file=$SPOON_RUN/spoon.ktr"
```

Run the opened transformation locally. After each run, check in Spoon that it finished without step errors. In another terminal, set `SPOON_RUN` to the printed directory and check its contents:

```bash
bash check-spoon.sh "$SPOON_RUN" source-A-on-a source-B-on-a
```

Repeat in the same Spoon session, then repeat with the other build. The checker verifies contents only; it cannot tell whether a later failed run left files from an earlier successful run. Inspect every execution log and remove only this run's two output files before a repeat. To test MinIO plus Azure or another provider, substitute the two connection names, provider-relative object paths and expected markers from section 3 when preparing and checking the transformation. Set `PDI_POC_ENDPOINT_B` before `prepare-spoon.sh` only if a connection definition uses that variable. Spoon GUI execution remains manual.

### Manual Spoon row counts: PDI-20723

This procedure runs `parallel-row-count.ktr`, adapted from the PDI-20723 sample. Get file names discovers both locations, the filenames are randomized, and five copies of Get files rows count run concurrently. Save counts writes the filename and count to a local file.

Use the phase 2 fixture from section 1. If it is already running, do not rerun setup: it may recreate containers or reset data. The phase 1 and phase 2 fixtures share the same Compose project and ports. Use a licensed client with the S3 plugin and Java appropriate for the build; the recorded comparison used Java 21. From the extracted phase 2 directory, choose the build and create a dedicated metastore:

```bash
POC_DIR="$PWD"
PDI_DIR="/path/to/data-integration"
TEST_META="$(mktemp -d "${TMPDIR:-/tmp}/pdi-row-spoon.XXXXXXXX")"
mkdir -p "$TEST_META/metastore/pentaho/Amazon S3 Connection"
cp "$POC_DIR/fixture/metastore/"*.xml "$POC_DIR/fixture/metastore/.type.xml" \
  "$TEST_META/metastore/pentaho/Amazon S3 Connection/"
```

Replace `PDI_DIR` with the selected build's absolute path. The temporary metastore path must not contain whitespace. Keep the metastore and fixture isolated from production credentials and data. Create a unique set of carriage-return-delimited files on the two endpoints:

```bash
ROW_RUN="spoon-count-$(date -u +%Y%m%dT%H%M%SZ)-$$"
ROW_LOCAL="$POC_DIR/results/$ROW_RUN"
mkdir -p "$ROW_LOCAL"
for number in 1 2 3 4 5; do
  for (( line_number=0; line_number<number; line_number++ )); do printf 'row\r'; done |
    docker compose -p pdi21035poc -f "$POC_DIR/fixture/compose.yaml" exec -T minio-a \
      /usr/local/bin/mc pipe "admin/bucket-a/$ROW_RUN/a-$number.txt" >/dev/null
done
for number in 6 7 8 9 10; do
  for (( line_number=0; line_number<number; line_number++ )); do printf 'row\r'; done |
    docker compose -p pdi21035poc -f "$POC_DIR/fixture/compose.yaml" exec -T minio-b \
      /usr/local/bin/mc pipe "admin/bucket-b/$ROW_RUN/b-$number.txt" >/dev/null
done
printf 'Directory A: pvfs://poc-a/bucket-a/%s/\n' "$ROW_RUN"
printf 'Directory B: pvfs://poc-b/bucket-b/%s/\n' "$ROW_RUN"
printf 'Local result directory: %s\n' "$ROW_LOCAL"
```

Record the three printed values. Launch Spoon with the dedicated metastore and open `parallel-row-count.ktr`. On macOS, add any Spoon launcher options required by your installation.

```bash
PENTAHO_DI_JAVA_OPTIONS="-DPENTAHO_METASTORE_FOLDER=$TEST_META" bash "$PDI_DIR/spoon.sh"
```

Run the transformation locally. In the execution dialog, set `PDI_POC_ENDPOINT_B` to `http://127.0.0.1:19001` for every run. Set the other parameters as follows, substituting the printed A and B PVFS directories and the absolute local result directory. Use a new result name for every run and build, with no `.txt` extension; the output step adds it. Check all values for leading or trailing spaces.

| Run | `PDI_POC_DIRECTORY_A` | `PDI_POC_DIRECTORY_B` | `PDI_POC_RESULT` |
| --- | --- | --- | --- |
| A/A control | A | A | `<local result directory>/control-a-<build>` |
| B/B control | B | B | `<local result directory>/control-b-<build>` |
| Mixed, round 1 | A | B | `<local result directory>/mixed-<build>-1` |
| Mixed, round 2 | A | B | `<local result directory>/mixed-<build>-2` |
| Mixed, round 3 | A | B | `<local result directory>/mixed-<build>-3` |

Both controls must finish without errors. A/A must contain each of `a-1.txt` through `a-5.txt` twice, with counts 1 through 5 respectively. B/B must contain each of `b-6.txt` through `b-10.txt` twice, with counts 6 through 10 respectively. The duplicates are expected because both directory parameters refer to the same location. If either control fails, investigate the setup before interpreting mixed results.

For each mixed run, check the Spoon execution log and the newly created output. In a second terminal, set `ROW_LOCAL` to the printed local result directory, and replace the example filename with the actual run name:

```bash
ROW_LOCAL="/absolute/path/to/the/printed/result-directory"
sort "$ROW_LOCAL/mixed-501-1.txt"
```

Each successful mixed output must contain exactly ten lines: each A filename once with its matching count 1 through 5, and each B filename once with its matching count 6 through 10. The full PVFS filename precedes a semicolon and the count. Order is not significant. Check every run's log as well as its output; an empty or partial output after an error is not a pass. Preserve the logs, outputs and any screenshots for evidence.

Close Spoon and repeat with the other build using the same fixture data and distinct output names. Do not rerun fixture setup between builds. In the recorded sample, build 500 failed 3/3 mixed runs with `unable to open file` after discovering ten filenames; build 501 passed 3/3 valid mixed runs with exact counts. A build 500 pass is possible because the race is intermittent; a finite set of build 501 passes does not prove that the race is absent.

## 6. Remote Pentaho Server

Use a dedicated **test** Pentaho Server, not a local Carte process. Configure both named PVFS connections in the server's own connection manager, install the provider plugins there, and independently confirm both input objects are reachable from the server. If using the bundled MinIO fixture from a container or another machine, `127.0.0.1` refers to that server/container, not your workstation; use a test-only endpoint address reachable from the server. Never publish the bundled insecure MinIO credentials or HTTP service to an untrusted network.

The runner needs a shared test directory visible and readable to the machine running the script and writable by the server, for example a dedicated Docker volume or network share. `SHARED_LOCAL` and `SERVER_OUTPUT` must refer to **the same directory** from the two hosts. `SERVER_OUTPUT` must be an absolute Unix path. The server user must be allowed to create and delete files under `/public` in the test repository named `Pentaho`.

Provide server credentials without placing them in the command arguments or shell history. For example, in Bash:

```bash
read -r -p 'Test server user: ' PDI_POC_SERVER_USER
read -r -s -p 'Test server password: ' PDI_POC_SERVER_PASSWORD; printf '\n'
export PDI_POC_SERVER_USER PDI_POC_SERVER_PASSWORD
```

Use HTTPS with a trusted certificate for a remote server; the runner verifies TLS certificates. For an isolated loopback-only local test server, HTTP may be used. Run, substituting the server URL, shared paths, and configured connection/object names:

```bash
ruby run-server.rb https://test-server.example/pentaho/ /local/shared /server/shared \
  poc-a bucket-a/input.txt source-A-on-a \
  qa-azure 'OBJECT_FROM_PVFS_BROWSE' azure-marker 10
unset PDI_POC_SERVER_USER PDI_POC_SERVER_PASSWORD
```

The runner generates a new name for each control/round, uploads its KTR to `/public`, executes it through the repository, checks the finished transformation and step status, then verifies both shared output files. It removes only the verified finished registration and its uniquely named repository file. If execution status cannot be verified or a request times out, it leaves the repository file in place and prints its exact path; inspect the server before removing it. Output files remain in the shared directory for evidence and cleanup by the tester. Run the same command against each build and verify the actual server build independently: the runner does not establish server provenance.

## Results and limitations

Reports are created under `results/`, including case logs and the core JAR SHA-256. The hash identifies that JAR, not the whole distribution. Exit `0` means all requested cases passed; `1` means at least one test case failed; `2` means invalid arguments or a failed control, so the comparison is inconclusive. Unexpected launcher or shell errors may stop a run before a summary is complete.

The race is intermittent. A 403 after passing controls is consistent with the reported symptom but does not by itself prove which credentials were transmitted. Compare logs and contents, repeat with more rounds, and investigate unrelated setup, license, network and provider errors separately. A finite clean run is not proof of absence of a race.

The adapted five-copy row-count case reproduced the read error on build 500 and passed sampled runs on build 501 with both AWS + MinIO and two local MinIO endpoints. The same-step raw S3 test reproduced a 403 on build 500 and passed sampled runs on build 501. The automated server runner was exercised on local disposable Pentaho Server builds 500 and 501 with two real MinIO connections. Manual Spoon tests exercised simple parallel reads, phase 1 parallel writes and the five-copy row-count scenario on both builds. Azure was unavailable and was not a sign-off blocker; GCS, HCP and SMB remain unverified. The Carte driver is local-only; the separate server runner exercises repository execution. External provider resources must be provisioned separately. Provider-specific authorization and cleanup remain the tester's responsibility.

## Cleanup and licensing

Stop the dedicated Carte process and close Spoon. Remove the disposable fixture:

```bash
docker compose -p pdi21035poc -f fixture/compose.yaml down --volumes
```

Delete the dedicated metastore, server shared-output files belonging to this POC, and local reports when no longer needed. The locally built `pdi-21035-minio:local` image remains until removed separately. No MinIO binary is included in this archive; the Dockerfile builds pinned upstream source releases. Review the [MinIO server license](https://github.com/minio/minio/blob/master/LICENSE) and [client license](https://github.com/minio/mc/blob/master/LICENSE) before using or distributing the images.