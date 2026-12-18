#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")"
compose=(docker compose -p pdi21035poc -f compose.yaml)

"${compose[@]}" up -d --build
for port in 19000 19001; do
  curl -fsS --retry 60 --retry-delay 1 --retry-connrefused --retry-all-errors \
    "http://127.0.0.1:$port/minio/health/ready" >/dev/null
done

for service in minio-a minio-b; do
  mc=("${compose[@]}" exec -T "$service" /usr/local/bin/mc)
  "${mc[@]}" alias set admin http://127.0.0.1:9000 pocadmin pocadmin-secret >/dev/null
  "${mc[@]}" mb --ignore-existing admin/bucket-a admin/bucket-b >/dev/null
  "${mc[@]}" admin user add admin poc-user-a poc-secret-a >/dev/null
  "${mc[@]}" admin user add admin poc-user-b poc-secret-b >/dev/null
  "${mc[@]}" admin policy create admin poc-policy-a /policy-a.json >/dev/null
  "${mc[@]}" admin policy create admin poc-policy-b /policy-b.json >/dev/null
  "${mc[@]}" admin policy attach admin poc-policy-a --user poc-user-a >/dev/null
  "${mc[@]}" admin policy attach admin poc-policy-b --user poc-user-b >/dev/null
  "${mc[@]}" alias set user-a http://127.0.0.1:9000 poc-user-a poc-secret-a >/dev/null
  "${mc[@]}" alias set user-b http://127.0.0.1:9000 poc-user-b poc-secret-b >/dev/null
  endpoint=${service#minio-}
  printf 'source-A-on-%s\n' "$endpoint" | "${mc[@]}" pipe admin/bucket-a/input.txt >/dev/null
  printf 'source-B-on-%s\n' "$endpoint" | "${mc[@]}" pipe admin/bucket-b/input.txt >/dev/null
  [[ "$("${mc[@]}" cat user-a/bucket-a/input.txt)" == "source-A-on-$endpoint" ]]
  [[ "$("${mc[@]}" cat user-b/bucket-b/input.txt)" == "source-B-on-$endpoint" ]]
  for request in user-a/bucket-b/input.txt user-b/bucket-a/input.txt; do
    output=$("${mc[@]}" --debug cat "$request" 2>&1) && {
      printf 'ERROR: cross-bucket request unexpectedly succeeded: %s\n' "$request" >&2; exit 1;
    }
    if [[ "$output" != *'HTTP/1.1 403'* || "$output" != *'AccessDenied'* ]]; then
      printf 'ERROR: cross-bucket request did not return HTTP 403 AccessDenied: %s\n' "$request" >&2
      exit 1
    fi
  done
done
printf '%s\n' 'Both MinIO endpoints are ready; own-bucket access and cross-bucket denial verified.'