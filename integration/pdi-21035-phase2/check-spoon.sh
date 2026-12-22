#!/usr/bin/env bash
set -euo pipefail
if [[ $# -ne 3 || ! -d "$1" || -z "$2" || -z "$3" ]]; then
  printf 'Usage: bash check-spoon.sh SPOON_RUN_DIRECTORY EXPECTED_A EXPECTED_B\n' >&2
  exit 2
fi
if [[ -f "$1/output-a.txt" && -f "$1/output-b.txt" ]] \
  && [[ "$(<"$1/output-a.txt")" == "$2" && "$(<"$1/output-b.txt")" == "$3" ]]; then
  printf '%s\n' 'Output contents match. Check the Spoon execution log for each run.'
else
  printf '%s\n' 'Missing or incorrect Spoon output contents.' >&2
  exit 1
fi