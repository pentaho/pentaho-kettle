#!/usr/bin/env bash
set -euo pipefail
umask 077
cd "$(dirname "$0")"
poc_dir=$PWD
if [[ $# -ne 4 || -z "$1" || -z "$2" || -z "$3" || -z "$4" ]]; then
  printf 'Usage: bash prepare-spoon.sh CONN_A OBJECT_A CONN_B OBJECT_B\n' >&2
  exit 2
fi
mkdir -p "$poc_dir/results"
report=$(mktemp -d "$poc_dir/results/spoon-XXXXXXXX")
ruby "$poc_dir/prepare-transformation.rb" PDI_POC_Spoon "$1" "$2" "$report/output-a" \
  "$3" "$4" "$report/output-b" "${PDI_POC_ENDPOINT_B:-http://127.0.0.1:19000}" >"$report/spoon.ktr"
printf '%s\n' "$report"