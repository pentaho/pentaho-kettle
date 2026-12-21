#!/usr/bin/env bash
set -euo pipefail

: "${PDI_IT_SERVER_IMAGE:?Set the digest-pinned server image}"
: "${PDI_IT_BUILD:?Set the exact client and server build}"
: "${PDI_IT_CLIENT_ARCHIVE:?Set the verified client archive}"
: "${PDI_IT_SERVER_ARCHIVE:?Set the verified server archive}"
: "${PDI_IT_REFERENCE_DIR:?Set the pinned platform fixture checkout}"
: "${RUNNER_TEMP:?Set the isolated runner temporary directory}"
: "${JAVA_HOME:?Set Java 21}"
provider=${PDI_IT_S3_PROVIDER:-seaweedfs}
case "$provider" in
  seaweedfs) ;;
  minio)
    : "${PDI_IT_MINIO_BINARY:?Set the pinned Linux MinIO executable}"
    [[ -f "$PDI_IT_MINIO_BINARY" && -r "$PDI_IT_MINIO_BINARY" ]] || {
      printf '%s\n' 'PDI_IT_MINIO_BINARY must be a readable Linux executable.' >&2; exit 1;
    }
    ;;
  aws)
    : "${AWS_ACCESS_KEY_ID:?Set the AWS access key ID}"
    : "${AWS_SECRET_ACCESS_KEY:?Set the AWS secret access key}"
    : "${AWS_DEFAULT_REGION:?Set the AWS bucket region}"
    : "${PDI_IT_S3_BUCKET:?Set an existing AWS test bucket}"
    : "${PDI_IT_S3_PREFIX:?Set a dedicated AWS test prefix}"
    [[ "$PDI_IT_S3_BUCKET" =~ ^[a-z0-9][a-z0-9.-]{1,61}[a-z0-9]$ ]] || {
      printf '%s\n' 'PDI_IT_S3_BUCKET must be a valid bucket name.' >&2; exit 1;
    }
    [[ "$PDI_IT_S3_PREFIX" =~ ^[A-Za-z0-9_-]+(/[A-Za-z0-9_-]+)*$ ]] || {
      printf '%s\n' 'PDI_IT_S3_PREFIX must contain safe, nonempty path segments.' >&2; exit 1;
    }
    unset AWS_ENDPOINT_URL AWS_ENDPOINT_URL_S3
    export AWS_IGNORE_CONFIGURED_ENDPOINT_URLS=true
    ;;
  *) printf 'Unsupported PDI_IT_S3_PROVIDER: %s\n' "$provider" >&2; exit 1 ;;
esac

if [[ ! "$PDI_IT_SERVER_IMAGE" =~ @sha256:[0-9a-f]{64}$ ]]; then
  printf '%s\n' 'The server image must be pinned by SHA-256 digest.' >&2
  exit 1
fi
if [[ ! "$PDI_IT_BUILD" =~ ^[0-9]+(\.[0-9]+)+-[0-9]+$ ]]; then
  printf '%s\n' 'PDI_IT_BUILD must be an exact version including its build number.' >&2
  exit 1
fi

repo=$(cd "$(dirname "$0")/../.." && pwd)
fixture="$repo/integration/s3-vfs-it"
work=$(mktemp -d "${RUNNER_TEMP%/}/pdi-s3-it.XXXXXXXX")
project="pdi-s3-it-${GITHUB_RUN_ID:-local}-${GITHUB_RUN_ATTEMPT:-1}"
license_container=''
carte_pid=''
compose_started=false
compose_files=(-f "$fixture/compose.ci.yaml")
if [[ "$provider" == minio ]]; then compose_files+=(-f "$fixture/compose.minio.yaml"); fi
cleanup() {
  if [[ -n "$carte_pid" ]]; then
    kill -- "-$carte_pid" 2>/dev/null || true
    wait "$carte_pid" 2>/dev/null || true
  fi
  if [[ "$compose_started" == true ]]; then
    docker compose -p "$project" "${compose_files[@]}" down --volumes --remove-orphans || true
  fi
  if [[ -n "$license_container" ]]; then docker rm -f "$license_container" >/dev/null 2>&1 || true; fi
  rm -rf -- "$work" || rm -rf -- "$work" || {
    if [[ -d "$work" && ! -L "$work" && "$work" == "${RUNNER_TEMP%/}"/pdi-s3-it.* ]]; then
      docker run --rm --platform linux/amd64 --user 0:0 --network none \
        -v "$work:/pdi-it-cleanup" --entrypoint /bin/sh "$PDI_IT_SERVER_IMAGE" \
        -c 'find /pdi-it-cleanup -mindepth 1 -maxdepth 1 -exec rm -rf -- {} +' && rmdir "$work"
    else
      return 1
    fi
  }
}
trap cleanup EXIT

umask 077
mkdir -p "$work/home/.pentaho"
if [[ -n "${PDI_IT_LICENSE_FILE:-}" ]]; then
  [[ -f "$PDI_IT_LICENSE_FILE" && -r "$PDI_IT_LICENSE_FILE" && -s "$PDI_IT_LICENSE_FILE" ]] || {
    printf '%s\n' 'PDI_IT_LICENSE_FILE must be a readable, nonempty ELM configuration.' >&2; exit 1;
  }
  cp "$PDI_IT_LICENSE_FILE" "$work/home/.pentaho/.elmLicInfo.plt"
else
  license_container=$(docker create --platform linux/amd64 "$PDI_IT_SERVER_IMAGE")
  if ! docker cp "$license_container:/root/.pentaho/.elmLicInfo.plt" "$work/home/.pentaho/.elmLicInfo.plt" 2>/dev/null; then
    printf '%s\n' 'No image ELM configuration found; supply PDI_IT_LICENSE_FILE.' >&2; exit 1
  fi
  docker rm "$license_container" >/dev/null
  license_container=''
fi
[[ -s "$work/home/.pentaho/.elmLicInfo.plt" ]] || { printf '%s\n' 'ELM configuration is empty.' >&2; exit 1; }
chmod 600 "$work/home/.pentaho/.elmLicInfo.plt"
unzip -q "$PDI_IT_CLIENT_ARCHIVE" 'data-integration/*' -d "$work"
unzip -q "$PDI_IT_SERVER_ARCHIVE" 'pentaho-server/*' -d "$work"
mv "$work/data-integration" "$work/client"
export PDI_IT_SERVER_DIR="$work/pentaho-server"
server_lib="$PDI_IT_SERVER_DIR/tomcat/webapps/pentaho/WEB-INF/lib"
server_plugin="$PDI_IT_SERVER_DIR/pentaho-solutions/system/kettle/plugins/pentaho-s3-vfs-plugin"
sh "$fixture/verify-build.sh" "$work/client/lib/kettle-engine-$PDI_IT_BUILD.jar" \
  "$server_lib/kettle-engine-$PDI_IT_BUILD.jar" "$PDI_IT_BUILD"
cmp "$work/client/lib/kettle-core-$PDI_IT_BUILD.jar" "$server_lib/kettle-core-$PDI_IT_BUILD.jar"
cmp "$work/client/plugins/pentaho-s3-vfs-plugin/pentaho-s3-vfs-$PDI_IT_BUILD.jar" \
  "$server_plugin/pentaho-s3-vfs-$PDI_IT_BUILD.jar"

case "${PDI_IT_BUILD_MODE:-checkout}" in
  published)
    export PDI_IT_ENGINE_JAR="$server_lib/kettle-engine-$PDI_IT_BUILD.jar"
    export PDI_IT_CORE_JAR="$server_lib/kettle-core-$PDI_IT_BUILD.jar"
    export PDI_IT_PLUGIN_DIR="$server_plugin"
    ;;
  checkout)
    : "${PDI_IT_PLUGIN_ARCHIVE:?Set the 10.2 plugin archive built from the big-data-plugin checkout}"
    export PDI_IT_ENGINE_JAR="$repo/engine/target/kettle-engine-10.2.0.0-SNAPSHOT.jar"
    export PDI_IT_CORE_JAR="$repo/core/target/kettle-core-10.2.0.0-SNAPSHOT.jar"
    plugin_zip="$PDI_IT_PLUGIN_ARCHIVE"
    for artifact in "$PDI_IT_ENGINE_JAR" "$PDI_IT_CORE_JAR" "$plugin_zip"; do
      [[ -f "$artifact" ]] || { printf 'Missing checked-out build artifact: %s\n' "$artifact" >&2; exit 1; }
    done
    unzip -q "$plugin_zip" -d "$work/plugin"
    export PDI_IT_PLUGIN_DIR="$work/plugin/pentaho-s3-vfs-plugin"
    [[ -f "$PDI_IT_PLUGIN_DIR/pentaho-s3-vfs-10.2.0.0-SNAPSHOT.jar" ]] || exit 1
    rm -rf "$work/client/plugins/pentaho-s3-vfs-plugin"
    cp -R "$PDI_IT_PLUGIN_DIR" "$work/client/plugins/pentaho-s3-vfs-plugin"
    cp "$PDI_IT_ENGINE_JAR" "$work/client/lib/kettle-engine-$PDI_IT_BUILD.jar"
    cp "$PDI_IT_CORE_JAR" "$work/client/lib/kettle-core-$PDI_IT_BUILD.jar"
    cmp "$PDI_IT_ENGINE_JAR" "$work/client/lib/kettle-engine-$PDI_IT_BUILD.jar"
    cmp "$PDI_IT_PLUGIN_DIR/pentaho-s3-vfs-10.2.0.0-SNAPSHOT.jar" \
      "$work/client/plugins/pentaho-s3-vfs-plugin/pentaho-s3-vfs-10.2.0.0-SNAPSHOT.jar"
    ;;
  *) printf '%s\n' 'PDI_IT_BUILD_MODE must be published or checkout.' >&2; exit 1 ;;
esac

export PDI_IT_POSTGRES_INIT_DIR="$PDI_IT_REFERENCE_DIR/integration-test/pentaho-platform/docker/postgres"
export PDI_IT_CONTEXT_XML="$PDI_IT_REFERENCE_DIR/integration-test/pentaho-platform/src/test/resources/conf/context.xml"
export PDI_IT_SHARED_DIR="$work/shared"
mkdir -p "$PDI_IT_SHARED_DIR" "$work/metastore/metastore/pentaho/Amazon S3 Connection"
chmod 777 "$PDI_IT_SHARED_DIR"
cp -R "$repo/integration/src/it/resources" "$PDI_IT_SHARED_DIR/resources"
cp "$fixture/fixtures/connection-type.xml" "$work/metastore/metastore/pentaho/Amazon S3 Connection/.type.xml"
cp "$fixture/fixtures/connection.xml" "$work/metastore/metastore/pentaho/Amazon S3 Connection/pdi-it.xml"
server_connection="$fixture/fixtures/server-connection.json"
if [[ "$provider" == aws ]]; then
  export PDI_IT_CLIENT_CONNECTION="$work/metastore/metastore/pentaho/Amazon S3 Connection/pdi-it.xml"
  server_connection="$work/server-connection.json"
  ruby -r rexml/document -r json -e '
    xml = REXML::Document.new(File.read(ENV.fetch("PDI_IT_CLIENT_CONNECTION")))
        values = {"accessKey" => "", "secretKey" => "",
          "region" => ENV.fetch("AWS_DEFAULT_REGION"), "endpoint" => "", "connectionType" => "0",
          "pathStyleAccess" => "false"}
    REXML::XPath.each(xml, "/element/children/child") do |child|
      value = values[child.elements["id"].text]
      child.elements["value"].text = value unless value.nil?
    end
    File.open(ENV.fetch("PDI_IT_CLIENT_CONNECTION"), "w") { |file| xml.write(file) }
    connection = JSON.parse(File.read(ARGV[0]))
    values.each { |key, value| connection[key] = value; connection.fetch("properties")[key] = value }
    connection["connectionType"] = 0
    File.write(ARGV[1], JSON.generate(connection))
  ' "$fixture/fixtures/server-connection.json" "$server_connection"
else
  export AWS_ACCESS_KEY_ID=test AWS_SECRET_ACCESS_KEY=test AWS_DEFAULT_REGION=us-east-1
  if [[ "$provider" == minio ]]; then
    export AWS_SECRET_ACCESS_KEY=test1234
    export PDI_IT_CLIENT_CONNECTION="$work/metastore/metastore/pentaho/Amazon S3 Connection/pdi-it.xml"
    server_connection="$work/server-connection.json"
    ruby -r rexml/document -r json -e '
      xml = REXML::Document.new(File.read(ENV.fetch("PDI_IT_CLIENT_CONNECTION")))
      REXML::XPath.each(xml, "/element/children/child") do |child|
        child.elements["value"].text = "" if ["accessKey", "secretKey"].include?(child.elements["id"].text)
      end
      File.open(ENV.fetch("PDI_IT_CLIENT_CONNECTION"), "w") { |file| xml.write(file) }
      connection = JSON.parse(File.read(ARGV[0]))
      ["accessKey", "secretKey"].each { |key| connection[key] = connection.fetch("properties")[key] = "" }
      File.write(ARGV[1], JSON.generate(connection))
    ' "$fixture/fixtures/server-connection.json" "$server_connection"
  fi
  export AWS_ENDPOINT_URL=http://127.0.0.1:9000
  unset AWS_ENDPOINT_URL_S3
  export AWS_IGNORE_CONFIGURED_ENDPOINT_URLS=false
  export PDI_IT_S3_BUCKET=pdi-s3-it PDI_IT_S3_PREFIX=pdi-it
fi
export PENTAHO_DI_JAVA_OPTIONS="-Xms256m -Xmx1024m -DPDI_TEST_MAIL_PASSWORD=password -Duser.home=$work/home -DPENTAHO_METASTORE_FOLDER=$work/metastore"
export AWS_EC2_METADATA_DISABLED=true AWS_PAGER=''
if [[ "$provider" != aws ]]; then export AWS_SESSION_TOKEN=''; fi
export AWS_CONFIG_FILE=/dev/null AWS_SHARED_CREDENTIALS_FILE=/dev/null
export PDI_TEST_MAIL_HOST=127.0.0.1 PDI_TEST_MAIL_SMTP_PORT=3025 PDI_TEST_MAIL_POP3_PORT=3110
export PDI_TEST_MAIL_USER=test PDI_TEST_MAIL_PASSWORD=password PDI_TEST_MAIL_RECIPIENT=test@test.local
export PDI_IT_CARTE_MAIL_HOST=127.0.0.1 PDI_IT_SERVER_MAIL_HOST=mail

compose_started=true
docker compose -p "$project" "${compose_files[@]}" up -d
if [[ "$provider" != aws ]]; then
  aws --no-cli-pager s3api create-bucket --bucket "$PDI_IT_S3_BUCKET"
else
  aws --no-cli-pager s3api head-bucket --bucket "$PDI_IT_S3_BUCKET"
fi
if command -v setsid >/dev/null 2>&1; then
  setsid "$work/client/carte.sh" "$fixture/carte.xml" >"$work/carte.log" 2>&1 &
else
  perl -MPOSIX -e 'POSIX::setsid() >= 0 or die "setsid failed: $!"; exec @ARGV or die "exec failed: $!"' \
    "$work/client/carte.sh" "$fixture/carte.xml" >"$work/carte.log" 2>&1 &
fi
carte_pid=$!
curl --silent --show-error --fail --retry 90 --retry-delay 5 --retry-connrefused --retry-all-errors \
  --max-time 10 -u cluster:cluster 'http://127.0.0.1:18881/kettle/status/?xml=Y' >/dev/null
curl --silent --show-error --fail --retry 90 --retry-delay 5 --retry-connrefused --retry-all-errors \
  --max-time 10 -u admin:password 'http://127.0.0.1:18882/pentaho/api/repo/files/:public/children' >/dev/null
curl --silent --show-error --fail --max-time 60 -u admin:password -X POST \
  -H 'Content-Type: application/json' -H 'Accept: application/json' \
  --data-binary "@$server_connection" \
  'http://127.0.0.1:18882/pentaho/plugin/scheduler-plugin/api/vfs-connection-manager/connections' >/dev/null

export PDI_IT_MODES=PAN,CARTE,SERVER
export PDI_IT_RESOURCES="$repo/integration/src/it/resources"
export PDI_IT_PAN="$work/client/pan.sh" PDI_IT_KITCHEN="$work/client/kitchen.sh"
export PDI_IT_CARTE_URL=http://127.0.0.1:18881/kettle/ PDI_IT_CARTE_USER=cluster PDI_IT_CARTE_PASSWORD=cluster
export PDI_IT_SERVER_URL=http://127.0.0.1:18882/pentaho/kettle/ PDI_IT_SERVER_USER=admin PDI_IT_SERVER_PASSWORD=password
export PDI_IT_CARTE_SHARED_DIR="$PDI_IT_SHARED_DIR" PDI_IT_SERVER_SHARED_DIR=/pdi-it
export PDI_IT_CARTE_RESOURCES="$PDI_IT_RESOURCES" PDI_IT_SERVER_RESOURCES=/pdi-it/resources
export PDI_IT_S3_ROOTS="s3://$PDI_IT_S3_BUCKET,pvfs://pdi-it/$PDI_IT_S3_BUCKET"
cd "$repo"
set --
if [[ -n "${PDI_IT_MAVEN_SETTINGS:-}" ]]; then set -- --settings "$PDI_IT_MAVEN_SETTINGS"; fi
mvn -B -ntp "$@" -Dmaven.test.failure.ignore=false -f "$fixture/pom.xml" verify