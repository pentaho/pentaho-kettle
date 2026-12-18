#!/usr/bin/env bash
set -euo pipefail
umask 077
cd "$(dirname "$0")"
poc_dir=$PWD
mode=local
if [[ ${1:-} == --external ]]; then
  mode=external
  shift
  if [[ $# -lt 4 || $# -gt 5 || ! -f "$1/pan.sh" || ! -d "$2" || ! "${5:-3}" =~ ^[1-9][0-9]*$ \
    || "$3" != pvfs://*/*/ || "$4" != pvfs://*/*/ || "$3" == "$4" ]]; then
    printf 'Usage: bash run-row-count.sh --external /path/to/data-integration /path/to/metastore pvfs://connection-a/directory/ pvfs://connection-b/directory/ [rounds]\n' >&2
    exit 2
  fi
  pdi_dir=$(cd "$1" && pwd -P)
  external_metastore=$(cd "$2" && pwd -P)
  directory_a=$3
  directory_b=$4
  rounds=${5:-3}
  connection_a=${directory_a#pvfs://}
  connection_a=${connection_a%%/*}
  connection_b=${directory_b#pvfs://}
  connection_b=${connection_b%%/*}
  if [[ -z "$connection_a" || -z "$connection_b" || "$connection_a" == "$connection_b" \
    || "$external_metastore" == *[[:space:]]* ]]; then
    printf '%s\n' 'Use two distinct PVFS connections and a metastore path without whitespace.' >&2
    exit 2
  fi
else
  if [[ $# -lt 1 || $# -gt 2 || ! -f "$1/pan.sh" || ! "${2:-3}" =~ ^[1-9][0-9]*$ ]]; then
    printf 'Usage: bash run-row-count.sh /path/to/data-integration [rounds]\n' >&2
    exit 2
  fi
  pdi_dir=$(cd "$1" && pwd -P)
  rounds=${2:-3}
fi
compose=(docker compose -p pdi21035poc -f "$poc_dir/fixture/compose.yaml")
core_jars=("$pdi_dir"/lib/kettle-core-*.jar)
if [[ ${#core_jars[@]} -ne 1 || ! -f "${core_jars[0]}" ]]; then
  printf '%s\n' 'Expected exactly one versioned kettle-core JAR.' >&2
  exit 2
fi
build=$(basename "${core_jars[0]}" .jar)
run_id="$(date -u +%Y%m%dT%H%M%SZ)-$$"
report="$poc_dir/results/$build-row-count-$run_id"
mkdir -p "$report"
work=$(mktemp -d "${TMPDIR:-/tmp}/pdi-row-count.XXXXXXXX")
trap 'rm -rf -- "$work"' EXIT
if [[ "$mode" == local ]]; then
  connection_dir="$work/metastore/metastore/pentaho/Amazon S3 Connection"
  mkdir -p "$connection_dir"
  cp "$poc_dir/fixture/metastore/"*.xml "$poc_dir/fixture/metastore/.type.xml" "$connection_dir/"
  export PENTAHO_DI_JAVA_OPTIONS="${PENTAHO_DI_JAVA_OPTIONS:-} -DPENTAHO_METASTORE_FOLDER=$work/metastore"
  unset AWS_ACCESS_KEY_ID AWS_SECRET_ACCESS_KEY AWS_SESSION_TOKEN AWS_PROFILE AWS_DEFAULT_PROFILE AWS_ENDPOINT_URL AWS_ENDPOINT_URL_S3
  export AWS_EC2_METADATA_DISABLED=true AWS_CONFIG_FILE=/dev/null AWS_SHARED_CREDENTIALS_FILE=/dev/null
  endpoint_b=http://127.0.0.1:19001
else
  export PENTAHO_DI_JAVA_OPTIONS="${PENTAHO_DI_JAVA_OPTIONS:-} -DPENTAHO_METASTORE_FOLDER=$external_metastore"
  endpoint_b=${PDI_POC_ENDPOINT_B:-}
fi
printf 'build=%s\nmode=%s\nrounds=%s\nrun_id=%s\n' "$build" "$mode" "$rounds" "$run_id" | tee "$report/summary.txt"
shasum -a 256 "${core_jars[0]}" >> "$report/summary.txt"

if [[ "$mode" == local ]]; then
for number in 1 2 3 4 5; do
  for (( line_number=0; line_number<number; line_number++ )); do printf 'row\r'; done \
    | "${compose[@]}" exec -T minio-a /usr/local/bin/mc pipe "admin/bucket-a/$run_id/a-$number.txt" >/dev/null
done
for number in 6 7 8 9 10; do
  for (( line_number=0; line_number<number; line_number++ )); do printf 'row\r'; done \
    | "${compose[@]}" exec -T minio-b /usr/local/bin/mc pipe "admin/bucket-b/$run_id/b-$number.txt" >/dev/null
done

directory_a="pvfs://poc-a/bucket-a/$run_id/"
directory_b="pvfs://poc-b/bucket-b/$run_id/"
fi
run_case() {
  local label=$1 first=$2 second=$3 expected_case=$4
  local number
  : > "$work/expected"
  if [[ "$expected_case" == a || "$expected_case" == mixed ]]; then
    for number in 1 2 3 4 5; do
      printf '%sa-%s.txt;%s\n' "$directory_a" "$number" "$number" >> "$work/expected"
      if [[ "$expected_case" == a ]]; then printf '%sa-%s.txt;%s\n' "$directory_a" "$number" "$number" >> "$work/expected"; fi
    done
  fi
  if [[ "$expected_case" == b || "$expected_case" == mixed ]]; then
    for number in 6 7 8 9 10; do
      printf '%sb-%s.txt;%s\n' "$directory_b" "$number" "$number" >> "$work/expected"
      if [[ "$expected_case" == b ]]; then printf '%sb-%s.txt;%s\n' "$directory_b" "$number" "$number" >> "$work/expected"; fi
    done
  fi
  rm -f -- "$work/output.txt"
  : > "$report/$label.diff"
  if bash "$pdi_dir/pan.sh" "-file=$poc_dir/parallel-row-count.ktr" \
    "-param:PDI_POC_DIRECTORY_A=$first" "-param:PDI_POC_DIRECTORY_B=$second" \
    "-param:PDI_POC_ENDPOINT_B=$endpoint_b" "-param:PDI_POC_RESULT=$work/output" \
    -level=Basic >"$report/$label.log" 2>&1 \
    && [[ -f "$work/output.txt" ]] \
    && diff -u <(LC_ALL=C sort "$work/expected") <(LC_ALL=C sort "$work/output.txt") >"$report/$label.diff"; then
    cp "$work/output.txt" "$report/$label-output.txt"
    printf 'PASS %s\n' "$label" | tee -a "$report/summary.txt"
  else
    if [[ -f "$work/output.txt" ]]; then cp "$work/output.txt" "$report/$label-output.txt"; fi
    printf 'FAIL %s: inspect %s and %s\n' "$label" "$report/$label.log" "$report/$label.diff" | tee -a "$report/summary.txt"
    return 1
  fi
}
if ! run_case control-a "$directory_a" "$directory_a" a \
  || ! run_case control-b "$directory_b" "$directory_b" b; then
  printf 'INCONCLUSIVE: a single-connection control failed\n' | tee -a "$report/summary.txt"
  exit 2
fi
failures=0
for (( round=1; round<=rounds; round++ )); do
  run_case "parallel-$round" "$directory_a" "$directory_b" mixed || failures=$((failures + 1))
done
printf 'Completed %s rounds; %s failed. Reports: %s\n' "$rounds" "$failures" "$report" | tee -a "$report/summary.txt"
[[ "$failures" -eq 0 ]]