# S3 VFS Runtime Integration Tests

This standalone Maven project exercises real PDI transformations and jobs on Pan/Kitchen, standalone
Carte and Pentaho Server. It uses SeaweedFS, genuine MinIO or an existing AWS S3 bucket, and a disposable
GreenMail SMTP/POP3 server. SeaweedFS is an S3-compatible service, not the MinIO product or AWS.

The Java tests cover local and S3 XBase input, generic and dedicated S3 file output, binary copies and
moves, URI ordering, overwrite and missing-source behavior, missing buckets, concurrent large transfers,
ZIP create/append, paged listing, text input and mail attachments. They exercise both direct `s3://` and
named `pvfs://` roots, and independently verify object contents using AWS CLI v2. Large transfers do not
establish that multipart upload occurred. HCP, S3A routing, authorization-denial cases, TLS and the full
story acceptance matrix remain separate work; see the QA plan.

## Prerequisites

- Java 21, Maven, Docker with Compose, AWS CLI v2, Ruby with REXML, `unzip` and curl.
- Matching published client and Server distributions with working PDI entitlements and license-service
  access. The ELM configuration is not itself an entitlement.
- A digest-pinned Pentaho Server image and a pinned platform fixture checkout containing PostgreSQL
  initialization scripts and the Server `context.xml`.
- For MinIO, a Linux executable built from the pinned upstream release for the container architecture.
- For AWS, a designated existing bucket, region and credentials with the required bucket and object
  permissions. Use a disposable account or a restricted prefix, never production data.

The driver stages the Server image's ELM configuration in a private temporary home for the client and
Carte. Set `PDI_IT_LICENSE_FILE` to a readable approved configuration to override it. The configuration
is removed with the temporary runtime directory and is not included in report artifacts. Pentaho Server
uses the entitlement and license configuration available to its runtime.

The MinIO workflow builds upstream tag `RELEASE.2025-04-22T22-12-26Z`, commit
`0d7408fc9969caf07de6a8c3a84f9fbb10a6739e`, with Go 1.24.2. That release is licensed under the GNU
AGPLv3; review its license separately from PDI licensing. The resulting executable runs as the storage
service inside the pinned Compose base image. No MinIO binary is committed to this repository.

## Harness Choices

The tests use Java and Maven Failsafe. The runner keeps its own bounded local and remote execution:
the available shared Pentaho utility expects a client container, logs command strings and does not
provide an execution timeout, while OpenLineage's remote adapter also waits for lineage events. A
matching 11.1 snapshot resolved and passed an isolated container exit-code probe, but a suitable stable
11.1 release was not established. Revisit reuse when a stable utility meets these requirements.

Ruby's REXML and JSON libraries handle the small bootstrap configuration and report summary before or
independently of Maven. This adds a runner prerequisite, checked by CI, but avoids another compiled
helper and its dependency/classpath bootstrap. Java could replace it if reducing runtime prerequisites
outweighs that setup cost. Ruby is not required by the PDI S3 VFS driver.

## Build Selection

`resolve-build.sh` selects the latest published 11.1 client and Server pair by default. To select an
exact published build, set `PDI_IT_REQUESTED_BUILD`, for example `11.1.0.0-496`. The resolver checks
catalog checksums and writes archive SHA-256 provenance. Set `PDI_IT_ARCHIVE_DIR` to a private cache
directory. It fails if the selected matching pair is unavailable.

The CI driver verifies that baseline engine, core and S3 VFS plugin artifacts match between the
distributions. `PDI_IT_BUILD_MODE=published` tests the selected archives as published; `checkout`
overlays the checkout-built engine, core and S3 VFS plugin on both distributions. The latter requires
those artifacts to have been built first.

For externally managed distributions, verify their engine JARs before running the suite:

```sh
sh integration/s3-vfs-it/verify-build.sh /path/to/client/kettle-engine-BUILD.jar \
  /path/to/server/kettle-engine-BUILD.jar BUILD
```

Use the full numeric version and build in place of `BUILD`. The driver additionally compares core and
plugin artifacts.

## Automated Run

Set these values before invoking `bash integration/s3-vfs-it/ci-run.sh`:

| Variable | Purpose |
|---|---|
| `JAVA_HOME`, `RUNNER_TEMP` | Java 21 home and a writable private temporary directory. |
| `PDI_IT_SERVER_IMAGE` | Accessible Server image reference pinned by `@sha256:` digest. |
| `PDI_IT_BUILD` | Exact matching distribution version and build, such as `11.1.0.0-496`. |
| `PDI_IT_CLIENT_ARCHIVE`, `PDI_IT_SERVER_ARCHIVE` | Verified archives for that exact build. |
| `PDI_IT_REFERENCE_DIR` | Pinned platform fixture checkout. The local runs used commit `4f26419f2ea23a015bf3c27084ac068ec98ab31e`. |
| `PDI_IT_BUILD_MODE` | `published` or `checkout`. |
| `PDI_IT_S3_PROVIDER` | `seaweedfs` (default), `minio` or `aws`. |
| `PDI_IT_MINIO_BINARY` | Required for `minio`; path to the compatible Linux executable. |
| `PDI_IT_S3_BUCKET`, `PDI_IT_S3_PREFIX`, `AWS_DEFAULT_REGION` | Required for AWS; existing bucket, unique run prefix and region. Prefix segments allow letters, digits, `_` and `-`. |
| `AWS_ACCESS_KEY_ID`, `AWS_SECRET_ACCESS_KEY`, `AWS_SESSION_TOKEN` | AWS environment credentials; the session token is optional. Supply secrets securely, not in command history. |
| `PDI_IT_MAVEN_SETTINGS` | Optional Maven settings file for dependency access. |

The AWS connection leaves access and secret fields blank and uses the SDK's environment credential
chain. The driver isolates the AWS CLI from user profile files. It never creates or deletes the AWS
bucket. Each scenario creates unique keys beneath the run prefix and removes its own recorded keys;
inspect that exact prefix after a failure or interruption. Remote Server tests upload uniquely named
repository objects, execute them and delete those exact entries; deletion may place them in trash.
Timed-out remote executions can require manual cleanup.

SeaweedFS, MinIO, the database and mail service use disposable fixture credentials. The local driver
binds fixed loopback ports and uses a fixed local Compose project name, so do not run two copies on the
same host concurrently. Carte's fixture permits file execution and uses test credentials; do not expose
it outside an isolated network. GreenMail uses plaintext POP3 and an exclusively owned mailbox. A failed
mail test may leave a message that must be removed before rerunning. The generated job references the
`PDI_TEST_MAIL_PASSWORD` JVM property rather than embedding its value.

## GitHub Actions

The workflow runs on pull requests, pushes, nightly schedule and manual dispatch. Nightly and manual
runs default to published distributions; pull requests and pushes use checkout mode. Manual dispatch
accepts an optional exact build and a mode selection. All three providers run separately, with Failsafe
reports and build provenance uploaded and a Slack summary sent. Failed tests are retried once by
default; `-Ds3.it.rerun-failing-tests-count=0` disables the retry for direct Maven runs.

Configure these organization or repository settings for a trusted run:

| Setting | Purpose |
|---|---|
| `PDI_IT_SERVER_IMAGE` | Digest-pinned Server image. |
| `PDI_IT_RUNNER` | Optional runner label; defaults to `ubuntu-latest`. Use a larger runner if disk or memory is insufficient. |
| `PDI_IT_SECURITY_READY` | Set to `true` only after the environment protection and AWS credential access are configured. |
| `PDI_IT_LICENSE_FILE` | Optional approved ELM configuration path on the runner. |
| `PDI_IT_FIXTURE_REPOSITORY`, `PDI_IT_FIXTURE_SHA` | Fixture repository and full pinned commit SHA. |
| `PDI_IT_FIXTURE_REPO_TOKEN` | Optional read-only fixture repository secret; otherwise `HV_ACTIONS_GIT_TOKEN` is used. |
| `ARTIFACTORY_HOST`, `PENTAHO_CICD_ONE_USER`, `PENTAHO_CICD_ONE_KEY` | Registry host and secrets for registry and Maven access. |
| `PDI_IT_AWS_BUCKET`, `PDI_IT_AWS_REGION` | Existing test bucket and region. |
| `PDIA_QA_AUTOMATION_S3_ACCESS_KEY`, `PDIA_QA_AUTOMATION_S3_ACCESS_SECRET` | Organization access-key variable and secret. |
| `SLACK_TOKEN`, `PDI_IT_SLACK_CHANNEL` | Slack token secret and optional channel. |

Configure required reviewers and branch restrictions on the `integration-tests` environment before
exposing credentials. Set `PDI_IT_SECURITY_READY=true` only after that setup; the readiness check prevents
accidental execution but is not a security boundary and does not replace environment protection.
Fork pull requests cannot access private credentials. Treat code from any branch
allowed to use this environment as trusted, since it executes with those credentials. Standard hosted
runners have limited disk and memory; validate capacity with the actual runner and checkout build.
The workflow has not yet been verified end to end on GitHub.

## Direct Maven Run

For externally managed runtimes, configure their S3 connections and the AWS CLI to use the same backend.
Set `PDI_IT_MODES` to a comma-separated selection from `PAN,CARTE,SERVER`, `PDI_IT_RESOURCES` to the
absolute `integration/src/it/resources` path, `PDI_IT_S3_BUCKET`, `PDI_IT_S3_PREFIX` and
`PDI_IT_S3_ROOTS` to the bucket and both URI roots. Set `PDI_IT_PAN` and `PDI_IT_KITCHEN` for local
execution. For remote modes, set `PDI_IT_CARTE_URL` or `PDI_IT_SERVER_URL`, their corresponding
`USER` and `PASSWORD` variables, `PDI_IT_SHARED_DIR`, and the corresponding runtime-visible
`PDI_IT_CARTE_SHARED_DIR`/`PDI_IT_SERVER_SHARED_DIR` and `PDI_IT_CARTE_RESOURCES`/
`PDI_IT_SERVER_RESOURCES` paths. The shared directory must be writable and accessible to every runtime.

Mail cases additionally require `PDI_TEST_MAIL_HOST`, `PDI_TEST_MAIL_SMTP_PORT`,
`PDI_TEST_MAIL_POP3_PORT`, `PDI_TEST_MAIL_USER`, `PDI_TEST_MAIL_PASSWORD`, `PDI_TEST_MAIL_RECIPIENT`,
and the applicable `PDI_IT_CARTE_MAIL_HOST` and `PDI_IT_SERVER_MAIL_HOST`. Supply the disposable
password as the `PDI_TEST_MAIL_PASSWORD` JVM property in each PDI runtime as well. Use TLS for remote
authentication outside an isolated local network.

Run the suite with `mvn -f integration/s3-vfs-it/pom.xml verify`. To run only local XBase and its
negative case, select `-Dit.test=XBaseExecutionIT` and configure only the selected runtime settings.
Failsafe XML reports are written under `integration/s3-vfs-it/target/failsafe-reports/`.

For a manually managed disposable Server, `compose.yaml` accepts `PDI_IT_SERVER_IMAGE`,
`PDI_IT_POSTGRES_INIT_DIR`, `PDI_IT_CONTEXT_XML` and an existing shared directory. Start it with
`docker compose -p pdi-s3-it -f integration/s3-vfs-it/compose.yaml up -d` and stop it with the same
settings and `down --volumes`. It does not configure S3, install licenses, start Carte or wait for
application readiness. Never use a shared database. The separate `carte.xml` fixture binds Carte to
loopback and is intended only for isolated tests.