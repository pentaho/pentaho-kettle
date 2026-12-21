#!/usr/bin/env bash
set -euo pipefail

build=${PDI_IT_REQUESTED_BUILD:-}
series=${PDI_IT_SERIES:-10.2}
output_dir=${PDI_IT_ARCHIVE_DIR:?Set the archive output directory}
[[ "$series" =~ ^[0-9]+\.[0-9]+(\.[0-9]+\.[0-9]+)?$ ]] || { echo 'Invalid build series.' >&2; exit 1; }
[[ -z "$build" || "$build" =~ ^[0-9]+\.[0-9]+\.[0-9]+\.[0-9]+-[0-9]+$ ]] || {
  echo 'Build must match A.B.C.D-N.' >&2; exit 1;
}
if [[ -n "$build" ]]; then series=${build%-*}; fi
mkdir -p "$output_dir"
output_dir=$(cd "$output_dir" && pwd -P)
part=''
provenance=$(mktemp "$output_dir/pdi-build-provenance.XXXXXXXX")
trap 'rm -f -- "${part:-}" "$provenance"' EXIT
catalog=$(curl -q -fsSL --proto '=https' --proto-redir '=https' \
  https://build.eng.pentaho.com/fileMapping.json)
build=$(jq -er --arg requested "$build" --arg series "$series" '
  [.folders[]?.groups[]?.files | objects | keys[]
   | select(test("^pdi-ee-client-[0-9]+\\.[0-9]+\\.[0-9]+\\.[0-9]+-[0-9]+\\.zip$"))
   | ltrimstr("pdi-ee-client-") | rtrimstr(".zip")
   | select($requested == "" or . == $requested)
   | select((split("-")[0] == $series) or (split("-")[0] | startswith($series + ".")))]
  | unique | sort_by([(split("-")[0] | split(".") | map(tonumber)), (split("-")[1] | tonumber)])
  | if length == 0 then error("No matching client build") else last end
' <<< "$catalog")

for product in pdi-ee-client pentaho-server-ee; do
  if [[ "$product" == pdi-ee-client ]]; then
    canonical="https://repo-cache.eng.pentaho.com/artifactory/pnt-mvn/com/pentaho/di/$product/$build/$product-$build.zip"
  else
    canonical="https://repo-cache.eng.pentaho.com/artifactory/pnt-mvn/pentaho/$product/$build/$product-$build.zip"
  fi
  entry=$(jq -ce --arg name "$product-$build.zip" '
    [.folders[]?.groups[]?.files | objects | to_entries[] | select(.key == $name) | .value
     | {url, checksum}] | unique
    | if length == 1 then .[0] else error("Missing or ambiguous archive") end
  ' <<< "$catalog")
  url=$(jq -er '.url | strings' <<< "$entry")
  checksum=$(jq -er '.checksum | strings' <<< "$entry")
  [[ "$url" == "$canonical" ]] || { echo "Untrusted archive URL for $product." >&2; exit 1; }
  if [[ "$checksum" =~ ^SHA1=([[:xdigit:]]{40})$ ]]; then
    algorithm=1
  elif [[ "$checksum" =~ ^SHA256=([[:xdigit:]]{64})$ ]]; then
    algorithm=256
  else
    echo "Invalid published checksum for $product." >&2; exit 1
  fi
  expected=$(printf '%s' "${BASH_REMATCH[1]}" | tr '[:upper:]' '[:lower:]')
  archive="$output_dir/$product-$build.zip"
  if [[ ! -f "$archive" ]] || [[ "$(shasum -a "$algorithm" "$archive" | awk '{print $1}')" != "$expected" ]]; then
    part=$(mktemp "$archive.part.XXXXXXXX")
    response=$(curl -q -fsS --proto '=https' -o "$part" -w '%{http_code}\n%{redirect_url}' "$url")
    code=${response%%$'\n'*}
    redirect=${response#*$'\n'}
    if [[ "$code" == 302 ]]; then
      [[ "$redirect" =~ ^https://d23wq0ijrm3vi6\.cloudfront\.net/filestore/ && "$redirect" != *$'\n'* && "$redirect" != *$'\r'* ]] || {
        echo 'Untrusted archive redirect.' >&2; exit 1;
      }
      code=$(curl -q -fsS --proto '=https' -o "$part" -w '%{http_code}' "$redirect")
    fi
    [[ "$code" == 200 ]] || { echo "Archive download failed for $product." >&2; exit 1; }
    [[ "$(shasum -a "$algorithm" "$part" | awk '{print $1}')" == "$expected" ]] || {
      echo "Archive checksum mismatch for $product." >&2; exit 1;
    }
    mv -f -- "$part" "$archive"
    part=''
  fi
  printf '%s  %s\n' "$(shasum -a 256 "$archive" | awk '{print $1}')" "$product-$build.zip" >> "$provenance"
done
mv -f -- "$provenance" "$output_dir/$build.sha256"
printf 'build=%s\nclient=%s\nserver=%s\n' "$build" "$output_dir/pdi-ee-client-$build.zip" \
  "$output_dir/pentaho-server-ee-$build.zip"
if [[ -n "${GITHUB_OUTPUT:-}" ]]; then
  printf 'build=%s\nclient=%s\nserver=%s\n' "$build" "$output_dir/pdi-ee-client-$build.zip" \
    "$output_dir/pentaho-server-ee-$build.zip" >> "$GITHUB_OUTPUT"
fi