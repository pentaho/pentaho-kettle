# PDI-21035 / PDI-20723: combined POC

This package contains two complementary, disposable proofs of concept for PVFS connection isolation. Compare the same cases on the pre-fix and fixed published builds, for example 11.1.0.0-500 and 11.1.0.0-501. The package does not include PDI distributions, enterprise plugins, a license, or external provider credentials. Disposable MinIO fixture credentials are included. Selected validation evidence is under `evidence/`; see [VALIDATION.md](VALIDATION.md) for the results and limitations.

| Folder | Goal and coverage |
| --- | --- |
| [pdi-21035-poc](pdi-21035-poc/README.md) | Phase 1: use Pan and two real local MinIO endpoints to check parallel reads and writes with separate credentials. Includes serial and same-connection parallel controls, and same- and different-endpoint modes. |
| [pdi-21035-phase2](pdi-21035-phase2/README.md) | Phase 2: check PVFS/raw S3 compatibility and same-step inheritance, the PDI-20723 five-copy row-count scenario including pre-provisioned provider pairs, parallel reads with configurable providers, a reused local Carte JVM, a manual Spoon workflow, and repository execution on a Pentaho Server. |

Phase 2 complements phase 1; it does not replace phase 1's parallel-write tests. Each folder's README lists its cases, PDI files, prerequisites, execution commands, interpretation and cleanup.

## Suggested order

1. Follow the phase 1 README to set up its fixture and run both endpoint modes on each build. Preserve the reports you need, then follow its cleanup instructions.
2. Follow the phase 2 README to start its fixture and run the applicable Kitchen, Pan, Carte, Spoon and server cases. Configure external providers and the test server separately where required. Complete phase 2 cleanup afterward.

Both fixtures use the same fixed Docker Compose project (`pdi21035poc`) and local ports (19000 and 19001). Do not start them concurrently: setup can recreate containers and reset their data, and either cleanup can remove the shared project. Finish and clean up one fixture before starting the other. The bundled credentials are for isolated test use only; do not expose the HTTP fixture to an untrusted network.

## Evidence and limits

The phase 1 MinIO parallel-write case reproduced HTTP 403 failures in sampled build 500 runs while controls passed; sampled build 501 runs passed. Its Text File Input parallel reads passed on both builds. The phase 2 row-count case, adapted from the PDI-20723 sample, reproduced `unable to open file` on build 500 after passing its controls; build 501 passed the sampled rounds. This was observed with AWS + MinIO and with two local MinIO endpoints. The same-step raw S3 inheritance case also reproduced a 403 on build 500 and passed on build 501 with MinIO. A finite passing run does not prove a race is absent.

The phase 2 Pentaho Server runner was exercised on local disposable server builds 500 and 501 with MinIO. Manual Spoon tests covered simple parallel reads, phase 1 parallel writes and the five-copy row-count scenario on both builds. Azure was unavailable and was not a sign-off blocker; GCS, HCP and SMB were also not verified. See the individual READMEs for controls, failure interpretation, security precautions and provider-specific requirements.