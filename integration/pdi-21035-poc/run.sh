#!/usr/bin/env bash
set -euo pipefail
umask 077
cd "$(dirname "$0")"
poc_dir=$PWD
if [[ $# -lt 2 || $# -gt 3 || ! -f "$1/pan.sh" || ! "$2" =~ ^(same|different)$ || ! "${3:-10}" =~ ^[1-9][0-9]*$ ]]; then
  printf 'Usage: bash run.sh /path/to/data-integration same|different [rounds]\n' >&2
  exit 2
fi
pdi_dir=$(cd "$1" && pwd -P)
mode=$2
rounds=${3:-10}
compose=(docker compose -p pdi21035poc -f "$poc_dir/compose.yaml")
core_jars=("$pdi_dir"/lib/kettle-core-*.jar)
if [[ ${#core_jars[@]} -ne 1 || ! -f "${core_jars[0]}" ]]; then
  printf '%s\n' 'Expected exactly one versioned kettle-core JAR in the PDI lib directory.' >&2
  exit 2
fi
build=$(basename "${core_jars[0]}" .jar)
run_id="$(date -u +%Y%m%dT%H%M%SZ)-$$"
report="$poc_dir/results/$build-$mode-$run_id"
mkdir -p "$report"
work=$(mktemp -d "${TMPDIR:-/tmp}/pdi-21035-poc.XXXXXXXX")
trap 'rm -rf -- "$work"' EXIT
connection_dir="$work/metastore/metastore/pentaho/Amazon S3 Connection"
mkdir -p "$connection_dir"
cp "$poc_dir/metastore/"*.xml "$poc_dir/metastore/.type.xml" "$connection_dir/"
export PENTAHO_DI_JAVA_OPTIONS="${PENTAHO_DI_JAVA_OPTIONS:-} -DPENTAHO_METASTORE_FOLDER=$work/metastore"
export PDI_POC_ENDPOINT_B=http://127.0.0.1:19000
if [[ "$mode" == different ]]; then export PDI_POC_ENDPOINT_B=http://127.0.0.1:19001; fi
unset AWS_ACCESS_KEY_ID AWS_SECRET_ACCESS_KEY AWS_SESSION_TOKEN AWS_PROFILE AWS_DEFAULT_PROFILE AWS_ENDPOINT_URL AWS_ENDPOINT_URL_S3
export AWS_EC2_METADATA_DISABLED=true AWS_CONFIG_FILE=/dev/null AWS_SHARED_CREDENTIALS_FILE=/dev/null
printf 'build=%s\nmode=%s\nrounds=%s\nrun_id=%s\n' "$build" "$mode" "$rounds" "$run_id" | tee "$report/summary.txt"
shasum -a 256 "${core_jars[0]}" >> "$report/summary.txt"

service_b=minio-a
if [[ "$mode" == different ]]; then service_b=minio-b; fi
expected_b="source-B-on-${service_b#minio-}"
for service in minio-a "$service_b"; do
  if ! "${compose[@]}" exec -T "$service" /usr/local/bin/mc cat user-a/bucket-a/input.txt >/dev/null \
    || ! "${compose[@]}" exec -T "$service" /usr/local/bin/mc cat user-b/bucket-b/input.txt >/dev/null; then
    printf 'INCONCLUSIVE: own-bucket access failed on %s; rerun setup\n' "$service" | tee -a "$report/summary.txt"
    exit 2
  fi
  for request in user-a/bucket-b/input.txt user-b/bucket-a/input.txt; do
    output=$("${compose[@]}" exec -T "$service" /usr/local/bin/mc --debug cat "$request" 2>&1) && {
      printf 'INCONCLUSIVE: cross-bucket request unexpectedly succeeded: %s\n' "$request" | tee -a "$report/summary.txt"; exit 2;
    }
    if [[ "$output" != *'HTTP/1.1 403'* || "$output" != *'AccessDenied'* ]]; then
      printf 'INCONCLUSIVE: cross-bucket request did not return HTTP 403 AccessDenied: %s\n' "$request" | tee -a "$report/summary.txt"
      exit 2
    fi
  done
done

execute() {
  local label=$1 sample=$2
  local args=("-param:PDI_POC_ENDPOINT_B=$PDI_POC_ENDPOINT_B")
  if [[ "$sample" == *write.ktr ]]; then
    args+=("-param:PDI_POC_WRITE_A=$PDI_POC_WRITE_A")
    if [[ "$sample" == parallel-* ]]; then args+=("-param:PDI_POC_WRITE_B=$PDI_POC_WRITE_B"); fi
  else
    args+=("-param:PDI_POC_READ_A=$PDI_POC_READ_A" "-param:PDI_POC_RESULT_A=$PDI_POC_RESULT_A")
    if [[ "$sample" == parallel-* ]]; then
      args+=("-param:PDI_POC_READ_B=$PDI_POC_READ_B" "-param:PDI_POC_RESULT_B=$PDI_POC_RESULT_B")
    fi
  fi
  if ! bash "$pdi_dir/pan.sh" "-file=$poc_dir/$sample" "${args[@]}" -level=Basic >"$report/$label.log" 2>&1; then
    printf 'FAIL %s: Pan failed; see %s\n' "$label" "$report/$label.log" | tee -a "$report/summary.txt"
    return 1
  fi
}

serial_write() {
  local label=$1 connection=$2 bucket=$3 service=$4 user=$5 actual
  export PDI_POC_WRITE_A="pvfs://$connection/$bucket/$run_id/$label"
  execute "$label" single-write.ktr || return 1
  if ! actual=$("${compose[@]}" exec -T "$service" /usr/local/bin/mc cat "$user/$bucket/$run_id/$label.txt") \
    || [[ "$actual" != write-A ]]; then
    printf 'FAIL %s: missing or incorrect output\n' "$label" | tee -a "$report/summary.txt"
    return 1
  fi
  printf 'PASS %s\n' "$label" | tee -a "$report/summary.txt"
}

serial_read() {
  local label=$1 connection=$2 bucket=$3 expected=$4
  export PDI_POC_READ_A="pvfs://$connection/$bucket/input.txt" PDI_POC_RESULT_A="$work/$label"
  execute "$label" single-read.ktr || return 1
  if [[ ! -f "$PDI_POC_RESULT_A.txt" ]] || [[ "$(<"$PDI_POC_RESULT_A.txt")" != "$expected" ]]; then
    printf 'FAIL %s: missing or incorrect output\n' "$label" | tee -a "$report/summary.txt"
    return 1
  fi
  printf 'PASS %s\n' "$label" | tee -a "$report/summary.txt"
}

write_case() {
  local label=$1 connection_a=$2 bucket_a=$3 service_a=$4 user_a=$5
  local connection_b=$6 bucket_b=$7 service_b_case=$8 user_b=$9
  export PDI_POC_WRITE_A="pvfs://$connection_a/$bucket_a/$run_id/$label-a"
  export PDI_POC_WRITE_B="pvfs://$connection_b/$bucket_b/$run_id/$label-b"
  execute "$label" parallel-write.ktr || return 1
  local actual_a actual_b
  if ! actual_a=$("${compose[@]}" exec -T "$service_a" /usr/local/bin/mc cat "$user_a/$bucket_a/$run_id/$label-a.txt") \
    || ! actual_b=$("${compose[@]}" exec -T "$service_b_case" /usr/local/bin/mc cat "$user_b/$bucket_b/$run_id/$label-b.txt"); then
    printf 'FAIL %s: output object could not be read\n' "$label" | tee -a "$report/summary.txt"
    return 1
  fi
  [[ "$actual_a" == write-A && "$actual_b" == write-B ]] || {
    printf 'FAIL %s: incorrect output contents\n' "$label" | tee -a "$report/summary.txt"; return 1;
  }
  printf 'PASS %s\n' "$label" | tee -a "$report/summary.txt"
}

read_case() {
  local label=$1 connection_a=$2 bucket_a=$3 expected_a=$4 connection_b=$5 bucket_b=$6 expected_b=$7
  export PDI_POC_READ_A="pvfs://$connection_a/$bucket_a/input.txt"
  export PDI_POC_READ_B="pvfs://$connection_b/$bucket_b/input.txt"
  export PDI_POC_RESULT_A="$work/$label-a" PDI_POC_RESULT_B="$work/$label-b"
  execute "$label" parallel-read.ktr || return 1
  [[ -f "$PDI_POC_RESULT_A.txt" && -f "$PDI_POC_RESULT_B.txt" ]] || {
    printf 'FAIL %s: missing output files\n' "$label" | tee -a "$report/summary.txt"; return 1;
  }
  [[ "$(<"$PDI_POC_RESULT_A.txt")" == "$expected_a" && "$(<"$PDI_POC_RESULT_B.txt")" == "$expected_b" ]] || {
    printf 'FAIL %s: incorrect read contents\n' "$label" | tee -a "$report/summary.txt"; return 1;
  }
  printf 'PASS %s\n' "$label" | tee -a "$report/summary.txt"
}

if ! serial_write serial-write-a poc-a bucket-a minio-a user-a \
  || ! serial_write serial-write-b poc-b bucket-b "$service_b" user-b \
  || ! serial_read serial-read-a poc-a bucket-a source-A-on-a \
  || ! serial_read serial-read-b poc-b bucket-b "$expected_b" \
  || ! write_case control-write-a poc-a bucket-a minio-a user-a poc-a bucket-a minio-a user-a \
  || ! write_case control-write-b poc-b bucket-b "$service_b" user-b poc-b bucket-b "$service_b" user-b \
  || ! read_case control-read-a poc-a bucket-a source-A-on-a poc-a bucket-a source-A-on-a \
  || ! read_case control-read-b poc-b bucket-b "$expected_b" poc-b bucket-b "$expected_b"; then
  printf 'INCONCLUSIVE: a single-connection control failed; inspect %s\n' "$report" | tee -a "$report/summary.txt"
  exit 2
fi

failures=0
for (( round=1; round<=rounds; round++ )); do
  write_case "parallel-write-$round" poc-a bucket-a minio-a user-a poc-b bucket-b "$service_b" user-b || failures=$((failures + 1))
  read_case "parallel-read-$round" poc-a bucket-a source-A-on-a poc-b bucket-b "$expected_b" || failures=$((failures + 1))
done
printf 'Completed %s rounds; %s failed operations. Reports: %s\n' "$rounds" "$failures" "$report" | tee -a "$report/summary.txt"
[[ "$failures" -eq 0 ]]