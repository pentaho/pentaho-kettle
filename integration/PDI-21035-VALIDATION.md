# QA validation: PDI-21035 and PDI-20723

PDI-21035 addresses PVFS connection-context isolation and covers the related PDI-20723 parallel file-resolution scenario. These disposable POCs used real MinIO services and, for the mixed-provider row-count case, real AWS S3 plus MinIO. Tests compared published pre-fix client build 11.1.0.0-500 with fixed build 11.1.0.0-501. Java 21 was used for the automated client runs.

## Observed results

| Scenario | Build 500 | Build 501 |
| --- | --- | --- |
| Pan: parallel writes to differently authorized MinIO connections, different endpoints | Controls passed; 3/3 writes failed with 403 | Controls and 3/3 writes passed |
| Pan: parallel writes, same endpoint | Controls passed; 1/1 write failed with 403 | Controls and 3/3 writes passed |
| Pan: simple parallel reads | Passed in the selected same- and different-endpoint samples | Passed in the selected same- and different-endpoint samples |
| Pan: five-copy file row counts, two MinIO endpoints | Both controls passed; 3/3 mixed rounds failed with `unable to open file` | Both controls and 3/3 mixed rounds passed with exact counts |
| Pan: five-copy file row counts, AWS S3 plus MinIO | Both controls passed; 2/3 mixed rounds failed with `unable to open file`, 1 passed | Both controls and 3/3 mixed rounds passed with exact counts |
| Pan: same-step PVFS followed by raw S3 | Single-path and wrong-connection controls passed; 3/3 mixed rounds failed with 403 | Controls and 3/3 mixed rounds passed |
| Kitchen: sequential PVFS then explicit raw-S3 connection and default raw-S3 connection | Both cases and the wrong-connection negative control passed, one round | Both cases and the wrong-connection negative control passed, one round |
| Carte: repeated simple parallel reads in a reused JVM | Controls and 3/3 rounds passed | Controls and 3/3 rounds passed |
| Spoon: simple parallel reads | 3/3 passed | 3/3 passed |
| Spoon: parallel writes | Single-write A and B controls passed; 3/3 parallel attempts failed with 403 | 3 valid runs passed and output contents were checked |
| Spoon: five-copy file row counts, two MinIO endpoints | A/A and B/B controls passed; 3/3 mixed runs failed | A/A and B/B controls and 3 valid mixed runs passed with exact counts |

The Pentaho Server runner was also exercised against disposable local server builds 500 and 501 with MinIO. Selected server reports are included; their `server_build=verify independently` field does not itself establish server provenance. The Carte reports likewise do not independently establish the identity of the server process. A separate Pan mixed-read test on 501 passed its two same-connection controls and one mixed round.

## Evidence

- `evidence/automated/phase1/`: selected Pan MinIO read/write reports for same and different endpoints, including per-case logs.
- `evidence/automated/phase2/`: selected Kitchen, five-copy row-count, raw-S3, mixed-read, Carte and server reports, including available per-case logs and outputs. Run directory names and summaries preserve the original run IDs. Server response and status files may not be present for every invocation.
- `evidence/manual/`: the user's original per-build PDI and Spoon logs and screenshots, grouped by build and scenario. No screenshot was captured for the 501 simple-read scenario; the PDI log records those runs. Successful output contents were checked separately.
- Automated reports are a selection of completed comparisons, not a complete archive of every setup attempt or exploratory run. Paths in the reports refer to the original test machine; follow the files in the corresponding evidence folder instead.

## Interpretation and limitations

- On 501, a parallel-write attempt at 14:31:19 failed because the configured endpoint URI was malformed. The 15:50:32 row-count attempt failed initialization because the PVFS input parameter had a leading space. Neither is counted as a valid product-test failure. The first successful row-count retry also had a leading space in its output path; the resulting file was located and verified to contain all ten correct filename/count pairs.
- The 501 Kitchen 403 at 16:20:33 is the intentional wrong-connection negative control. Subsequent explicit-connection and default-connection checks passed.
- A 403 or file-open failure is consistent with the reported symptom, but these tests do not independently establish which credentials were transmitted. The race is intermittent; finite passing samples cannot prove it is absent.
- Azure was unavailable and was not a sign-off blocker. The original AWS/MinIO/Azure combination and the customer's exact environment were not tested. GCS, HCP and SMB were not tested.
- The attached logs and screenshots include local usernames, paths, test object names and request IDs; the AWS reports also identify a test bucket and prefix. Review their suitability for the intended audience. Automated credential-pattern scans do not prove that sensitive data is absent.
- The original developer Spoon/SeaweedFS write project was inspected but not executed; the MinIO parallel-write POC exercises the relevant concurrent write pattern, not an identical environment.