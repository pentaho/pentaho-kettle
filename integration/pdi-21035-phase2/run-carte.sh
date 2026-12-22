#!/usr/bin/env bash
set -euo pipefail
umask 077
cd "$(dirname "$0")"
poc_dir=$PWD
if [[ $# -lt 1 || $# -gt 2 || ! -d "$1/lib" || ! "${2:-3}" =~ ^[1-9][0-9]*$ ]]; then
  printf 'Usage: bash run-carte.sh /path/to/data-integration [rounds]\n' >&2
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
report="$poc_dir/results/$build-carte-$run_id"
mkdir -p "$report"
work=$(mktemp -d "${TMPDIR:-/tmp}/pdi-phase2-carte.XXXXXXXX")
trap 'rm -rf -- "$work"' EXIT
printf 'expected_build=%s\nrounds=%s\nrun_id=%s\n' "$build" "$rounds" "$run_id" | tee "$report/summary.txt"
shasum -a 256 "${core_jars[0]}" >> "$report/summary.txt"
run_read() {
  local label=$1 conn_a=$2 path_a=$3 expected_a=$4 conn_b=$5 path_b=$6 expected_b=$7
  rm -f -- "$work/a.txt" "$work/b.txt"
  if curl -sS --fail-with-body --max-time 120 --user cluster:cluster --get 'http://127.0.0.1:18882/kettle/executeTrans/' \
    --data-urlencode "trans=$poc_dir/mixed-read.ktr" \
    --data-urlencode "PDI_POC_CONNECTION_A=$conn_a" --data-urlencode "PDI_POC_CONNECTION_B=$conn_b" \
    --data-urlencode "PDI_POC_OBJECT_A=$path_a" --data-urlencode "PDI_POC_OBJECT_B=$path_b" \
    --data-urlencode "PDI_POC_RESULT_A=$work/a" --data-urlencode "PDI_POC_RESULT_B=$work/b" \
    --data-urlencode 'PDI_POC_ENDPOINT_B=http://127.0.0.1:19000' >"$report/$label.log" 2>&1 \
    && [[ -f "$work/a.txt" && -f "$work/b.txt" ]] \
    && [[ "$(<"$work/a.txt")" == "$expected_a" && "$(<"$work/b.txt")" == "$expected_b" ]]; then
    printf 'PASS %s\n' "$label" | tee -a "$report/summary.txt"
  else
    printf 'FAIL %s: inspect %s\n' "$label" "$report/$label.log" | tee -a "$report/summary.txt"
    return 1
  fi
}
if ! run_read control-a poc-a bucket-a/input.txt source-A-on-a poc-a bucket-a/input.txt source-A-on-a \
  || ! run_read control-b poc-b bucket-b/input.txt source-B-on-a poc-b bucket-b/input.txt source-B-on-a; then
  printf 'INCONCLUSIVE: Carte or a single-connection control failed\n' | tee -a "$report/summary.txt"
  exit 2
fi
failures=0
for (( round=1; round<=rounds; round++ )); do
  run_read "carte-read-$round" poc-a bucket-a/input.txt source-A-on-a poc-b bucket-b/input.txt source-B-on-a || failures=$((failures + 1))
done
printf 'Completed %s rounds; %s failed. Reports: %s\n' "$rounds" "$failures" "$report" | tee -a "$report/summary.txt"
[[ "$failures" -eq 0 ]]