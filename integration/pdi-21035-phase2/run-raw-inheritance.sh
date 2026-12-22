#!/usr/bin/env bash
set -euo pipefail
umask 077
cd "$(dirname "$0")"
poc_dir=$PWD
if [[ $# -lt 1 || $# -gt 2 || ! -f "$1/pan.sh" || ! "${2:-3}" =~ ^[1-9][0-9]*$ ]]; then
  printf 'Usage: bash run-raw-inheritance.sh /path/to/data-integration [rounds]\n' >&2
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
report="$poc_dir/results/$build-raw-inheritance-$run_id"
mkdir -p "$report"
work=$(mktemp -d "${TMPDIR:-/tmp}/pdi-raw-inheritance.XXXXXXXX")
trap 'rm -rf -- "$work"' EXIT
connection_dir="$work/metastore/metastore/pentaho/Amazon S3 Connection"
mkdir -p "$connection_dir"
cp "$poc_dir/fixture/metastore/"*.xml "$poc_dir/fixture/metastore/.type.xml" "$connection_dir/"
export PENTAHO_DI_JAVA_OPTIONS="${PENTAHO_DI_JAVA_OPTIONS:-} -DPENTAHO_METASTORE_FOLDER=$work/metastore"
unset AWS_ACCESS_KEY_ID AWS_SECRET_ACCESS_KEY AWS_SESSION_TOKEN AWS_PROFILE AWS_DEFAULT_PROFILE AWS_ENDPOINT_URL AWS_ENDPOINT_URL_S3
unset connection
export AWS_EC2_METADATA_DISABLED=true AWS_CONFIG_FILE=/dev/null AWS_SHARED_CREDENTIALS_FILE=/dev/null
printf 'build=%s\nrounds=%s\nrun_id=%s\n' "$build" "$rounds" "$run_id" | tee "$report/summary.txt"
shasum -a 256 "${core_jars[0]}" >> "$report/summary.txt"

run_case() {
  local label=$1 first=$2 second=$3 legacy=$4 expected_first=$5 expected_second=$6
  rm -f -- "$work/output.txt"
  printf '%s\n%s\n' "$expected_first" "$expected_second" | LC_ALL=C sort > "$work/expected"
  local java_options=$PENTAHO_DI_JAVA_OPTIONS
  if [[ -n "$legacy" ]]; then java_options="$java_options -Dconnection=$legacy"; fi
  if PENTAHO_DI_JAVA_OPTIONS="$java_options" bash "$pdi_dir/pan.sh" "-file=$poc_dir/raw-inheritance.ktr" \
    "-param:PDI_POC_FIRST=$first" "-param:PDI_POC_SECOND=$second" \
    "-param:PDI_POC_RESULT=$work/output" '-param:PDI_POC_ENDPOINT_B=http://127.0.0.1:19000' \
    -level=Basic >"$report/$label.log" 2>&1 \
    && [[ -f "$work/output.txt" ]] \
    && diff -u "$work/expected" <(LC_ALL=C sort "$work/output.txt") >"$report/$label.diff"; then
    cp "$work/output.txt" "$report/$label-output.txt"
    printf 'PASS %s\n' "$label" | tee -a "$report/summary.txt"
  else
    [[ ! -f "$work/output.txt" ]] || cp "$work/output.txt" "$report/$label-output.txt"
    if [[ "$label" != negative-control ]]; then
      printf 'FAIL %s: inspect %s\n' "$label" "$report/$label.log" | tee -a "$report/summary.txt"
    fi
    return 1
  fi
}
raw=s3://bucket-a/input.txt
pvfs=pvfs://poc-b/bucket-b/input.txt
if ! run_case control-raw "$raw" "$raw" '' "$raw" "$raw" \
  || ! run_case control-pvfs "$pvfs" "$pvfs" '' "$pvfs" "$pvfs"; then
  printf 'INCONCLUSIVE: a single-connection control failed\n' | tee -a "$report/summary.txt"
  exit 2
fi
if run_case negative-control "$pvfs" "$raw" poc-b "$pvfs" "$raw" \
  || ! grep -q 'Status Code: 403' "$report/negative-control.log" \
  || ! grep -Fq 's3://bucket-a/input.txt' "$report/negative-control.log"; then
  printf 'INCONCLUSIVE: wrong-connection control did not fail with HTTP 403\n' | tee -a "$report/summary.txt"
  exit 2
fi
printf '%s\n' 'PASS negative-control: wrong connection denied' | tee -a "$report/summary.txt"
failures=0
for (( round=1; round<=rounds; round++ )); do
  run_case "pvfs-then-raw-$round" "$pvfs" "$raw" '' "$pvfs" "$raw" || failures=$((failures + 1))
done
printf 'Completed %s rounds; %s failed. Reports: %s\n' "$rounds" "$failures" "$report" | tee -a "$report/summary.txt"
[[ "$failures" -eq 0 ]]