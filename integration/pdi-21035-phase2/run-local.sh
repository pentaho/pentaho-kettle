#!/usr/bin/env bash
set -euo pipefail
umask 077
cd "$(dirname "$0")"
poc_dir=$PWD
if [[ $# -lt 1 || $# -gt 2 || ! -f "$1/kitchen.sh" || ! "${2:-3}" =~ ^[1-9][0-9]*$ ]]; then
  printf 'Usage: bash run-local.sh /path/to/data-integration [rounds]\n' >&2
  exit 2
fi
pdi_dir=$(cd "$1" && pwd -P)
rounds=${2:-3}
core_jars=("$pdi_dir"/lib/kettle-core-*.jar)
if [[ ${#core_jars[@]} -ne 1 || ! -f "${core_jars[0]}" ]]; then
  printf '%s\n' 'Expected exactly one versioned kettle-core JAR.' >&2
  exit 2
fi
build=$(basename "${core_jars[0]}" .jar)
run_id="$(date -u +%Y%m%dT%H%M%SZ)-$$"
report="$poc_dir/results/$build-$run_id"
mkdir -p "$report"
work=$(mktemp -d "${TMPDIR:-/tmp}/pdi-phase2.XXXXXXXX")
trap 'rm -rf -- "$work"' EXIT
connection_dir="$work/metastore/metastore/pentaho/Amazon S3 Connection"
mkdir -p "$connection_dir"
cp "$poc_dir/fixture/metastore/"*.xml "$poc_dir/fixture/metastore/.type.xml" "$connection_dir/"
export PENTAHO_DI_JAVA_OPTIONS="${PENTAHO_DI_JAVA_OPTIONS:-} -DPENTAHO_METASTORE_FOLDER=$work/metastore"
unset AWS_ACCESS_KEY_ID AWS_SECRET_ACCESS_KEY AWS_SESSION_TOKEN AWS_PROFILE AWS_DEFAULT_PROFILE AWS_ENDPOINT_URL AWS_ENDPOINT_URL_S3
export AWS_EC2_METADATA_DISABLED=true AWS_CONFIG_FILE=/dev/null AWS_SHARED_CREDENTIALS_FILE=/dev/null
printf 'build=%s\nrounds=%s\nrun_id=%s\n' "$build" "$rounds" "$run_id" | tee "$report/summary.txt"
shasum -a 256 "${core_jars[0]}" >> "$report/summary.txt"
compose=(docker compose -p pdi21035poc -f "$poc_dir/fixture/compose.yaml")
for spec in user-a/bucket-a/input.txt user-b/bucket-b/input.txt; do
  if ! "${compose[@]}" exec -T minio-a /usr/local/bin/mc cat "$spec" >/dev/null; then
    printf 'INCONCLUSIVE: fixture unavailable; run bash fixture/setup.sh\n' | tee -a "$report/summary.txt"
    exit 2
  fi
done
for spec in user-a/bucket-b/input.txt user-b/bucket-a/input.txt; do
  output=$("${compose[@]}" exec -T minio-a /usr/local/bin/mc --debug cat "$spec" 2>&1) && {
    printf 'INCONCLUSIVE: cross-bucket request unexpectedly succeeded\n' | tee -a "$report/summary.txt"; exit 2;
  }
  if [[ "$output" != *'HTTP/1.1 403'* || "$output" != *'AccessDenied'* ]]; then
    printf 'INCONCLUSIVE: expected cross-bucket HTTP 403 AccessDenied\n' | tee -a "$report/summary.txt"
    exit 2
  fi
done

run_job() {
  local label=$1 connection=$2
  rm -f -- "$work/pvfs.txt" "$work/raw.txt"
  bash "$pdi_dir/kitchen.sh" "-file=$poc_dir/sequence.kjb" \
    '-param:PDI_POC_CONNECTION_A=poc-a' '-param:PDI_POC_RAW_SOURCE=s3://bucket-b/input.txt' \
    "-param:PDI_POC_PVFS_RESULT=$work/pvfs.txt" "-param:PDI_POC_RAW_RESULT=$work/raw.txt" \
    '-param:PDI_POC_ENDPOINT_B=http://127.0.0.1:19000' "-param:connection=$connection" \
    -level=Basic >"$report/$label.log" 2>&1
}

run_default_job() {
  local label=$1
  rm -f -- "$work/pvfs.txt" "$work/raw.txt"
  bash "$pdi_dir/kitchen.sh" "-file=$poc_dir/default-sequence.kjb" \
    '-param:PDI_POC_CONNECTION_A=poc-b' '-param:PDI_POC_RAW_SOURCE=s3://bucket-a/input.txt' \
    "-param:PDI_POC_PVFS_RESULT=$work/pvfs.txt" "-param:PDI_POC_RAW_RESULT=$work/raw.txt" \
    '-param:PDI_POC_ENDPOINT_B=http://127.0.0.1:19000' -level=Basic >"$report/$label.log" 2>&1
}

if run_job negative-control poc-a; then
  printf 'INCONCLUSIVE: wrong-connection control unexpectedly succeeded\n' | tee -a "$report/summary.txt"
  exit 2
fi
if [[ ! -f "$work/pvfs.txt" || "$(<"$work/pvfs.txt")" != source-A-on-a || -f "$work/raw.txt" ]] \
  || ! grep -q 'Status Code: 403' "$report/negative-control.log"; then
  printf 'INCONCLUSIVE: wrong-connection control failed for an unexpected reason; see %s\n' "$report/negative-control.log" | tee -a "$report/summary.txt"
  exit 2
fi
printf '%s\n' 'PASS negative-control' | tee -a "$report/summary.txt"
failures=0
for (( round=1; round<=rounds; round++ )); do
  label="pvfs-then-raw-$round"
  if run_job "$label" poc-b && [[ -f "$work/pvfs.txt" && -f "$work/raw.txt" ]] \
    && [[ "$(<"$work/pvfs.txt")" == source-A-on-a && "$(<"$work/raw.txt")" == source-B-on-a ]]; then
    printf 'PASS %s\n' "$label" | tee -a "$report/summary.txt"
  else
    printf 'FAIL %s: inspect %s\n' "$label" "$report/$label.log" | tee -a "$report/summary.txt"
    failures=$((failures + 1))
  fi
  label="pvfs-then-default-raw-$round"
  if run_default_job "$label" && [[ -f "$work/pvfs.txt" && -f "$work/raw.txt" ]] \
    && [[ "$(<"$work/pvfs.txt")" == source-B-on-a && "$(<"$work/raw.txt")" == source-A-on-a ]]; then
    printf 'PASS %s\n' "$label" | tee -a "$report/summary.txt"
  else
    printf 'FAIL %s: inspect %s\n' "$label" "$report/$label.log" | tee -a "$report/summary.txt"
    failures=$((failures + 1))
  fi
done
printf 'Completed %s rounds; %s failed. Reports: %s\n' "$rounds" "$failures" "$report" | tee -a "$report/summary.txt"
[[ "$failures" -eq 0 ]]