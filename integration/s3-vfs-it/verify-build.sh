#!/bin/sh
set -eu

if [ "$#" -ne 3 ]; then
  printf '%s\n' 'Usage: verify-build.sh CLIENT_ENGINE SERVER_ENGINE EXPECTED_BUILD' >&2
  exit 2
fi

client=$1
server=$2
expected=$3
case "$expected" in
  ''|*[!0-9.-]*) printf '%s\n' 'Expected build must be an exact numeric Pentaho version.' >&2; exit 2 ;;
esac
name="kettle-engine-${expected}.jar"
if [ ! -f "$client" ] || [ ! -f "$server" ] || [ "$(basename "$client")" != "$name" ] \
  || [ "$(basename "$server")" != "$name" ]; then
  printf 'Both runtimes must contain exactly %s.\n' "$name" >&2
  exit 1
fi
if ! cmp -s "$client" "$server"; then
  printf 'Client and server engine artifacts differ for %s.\n' "$expected" >&2
  exit 1
fi
printf 'Verified matching client/server engine: %s\n' "$expected"
shasum -a 256 "$client"