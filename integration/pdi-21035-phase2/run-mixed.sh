#!/usr/bin/env bash
set -euo pipefail
umask 077
cd "$(dirname "$0")"
poc_dir=$PWD
if [[ $# -lt 8 || $# -gt 9 || ! -f "$1/pan.sh" || ! -d "$2" || ! "${9:-3}" =~ ^[1-9][0-9]*$ ]]; then
  printf 'Usage: bash run-mixed.sh PDI_DIR METASTORE CONN_A OBJECT_A EXPECTED_A CONN_B OBJECT_B EXPECTED_B [rounds]\n' >&2
  exit 2
fi
pdi_dir=$(cd "$1" && pwd -P)
metastore=$(cd "$2" && pwd -P)
connection_a=$3 object_a=$4 expected_a=$5 connection_b=$6 object_b=$7 expected_b=$8
rounds=${9:-3}
if [[ -z "$connection_a" || -z "$connection_b" || -z "$object_a" || -z "$object_b" || -z "$expected_a" || -z "$expected_b" ]]; then
  printf '%s\n' 'Connection names, object paths, and expected contents must be nonempty.' >&2
  exit 2
fi
core_jars=("$pdi_dir"/lib/kettle-core-*.jar)
if [[ ${#core_jars[@]} -ne 1 || ! -f "${core_jars[0]}" ]]; then
  printf '%s\n' 'Expected exactly one versioned kettle-core JAR.' >&2
  exit 2
fi
build=$(basename "${core_jars[0]}" .jar)
run_id="$(date -u +%Y%m%dT%H%M%SZ)-$$"
report="$poc_dir/results/$build-mixed-$run_id"
mkdir -p "$report"
work=$(mktemp -d "${TMPDIR:-/tmp}/pdi-phase2-mixed.XXXXXXXX")
trap 'rm -rf -- "$work"' EXIT
export PENTAHO_DI_JAVA_OPTIONS="${PENTAHO_DI_JAVA_OPTIONS:-} -DPENTAHO_METASTORE_FOLDER=$metastore"
printf 'build=%s\nrounds=%s\nrun_id=%s\n' "$build" "$rounds" "$run_id" | tee "$report/summary.txt"
shasum -a 256 "${core_jars[0]}" >> "$report/summary.txt"
run_read() {
  local label=$1 conn_a=$2 path_a=$3 expect_a=$4 conn_b=$5 path_b=$6 expect_b=$7
  rm -f -- "$work/a.txt" "$work/b.txt"
  if bash "$pdi_dir/pan.sh" "-file=$poc_dir/mixed-read.ktr" \
    "-param:PDI_POC_CONNECTION_A=$conn_a" "-param:PDI_POC_CONNECTION_B=$conn_b" \
    "-param:PDI_POC_OBJECT_A=$path_a" "-param:PDI_POC_OBJECT_B=$path_b" \
    "-param:PDI_POC_RESULT_A=$work/a" "-param:PDI_POC_RESULT_B=$work/b" \
    "-param:PDI_POC_ENDPOINT_B=${PDI_POC_ENDPOINT_B:-http://127.0.0.1:19000}" \
    -level=Basic >"$report/$label.log" 2>&1 \
    && [[ -f "$work/a.txt" && -f "$work/b.txt" ]] \
    && [[ "$(<"$work/a.txt")" == "$expect_a" && "$(<"$work/b.txt")" == "$expect_b" ]]; then
    printf 'PASS %s\n' "$label" | tee -a "$report/summary.txt"
  else
    printf 'FAIL %s: inspect %s\n' "$label" "$report/$label.log" | tee -a "$report/summary.txt"
    return 1
  fi
}
if ! run_read control-a "$connection_a" "$object_a" "$expected_a" "$connection_a" "$object_a" "$expected_a" \
  || ! run_read control-b "$connection_b" "$object_b" "$expected_b" "$connection_b" "$object_b" "$expected_b"; then
  printf 'INCONCLUSIVE: a single-connection control failed\n' | tee -a "$report/summary.txt"
  exit 2
fi
failures=0
for (( round=1; round<=rounds; round++ )); do
  run_read "mixed-read-$round" "$connection_a" "$object_a" "$expected_a" "$connection_b" "$object_b" "$expected_b" || failures=$((failures + 1))
done
printf 'Completed %s rounds; %s failed. Reports: %s\n' "$rounds" "$failures" "$report" | tee -a "$report/summary.txt"
[[ "$failures" -eq 0 ]]