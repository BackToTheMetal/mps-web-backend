#!/usr/bin/env bash
set -euo pipefail

usage() {
    cat <<'EOF'
Usage: bash dev.sh <command>

  dolt                     Start the local Dolt SQL server in the foreground
  server                   Build, migrate, provision Demo, and start the backend
  test [feature-substring] Run all checks or selected Cucumber features
  help                     Show this help

MPS_HOME points to MPS 2026.1.2, build 261.27258.1085.
On macOS it defaults to /Applications/MPS.app/Contents.
MPS_DEV_DOLT_PORT (3307), MPS_DEV_HTTP_PORT (8080), and MPS_DEV_DOLT_DATA_DIR
override the local ports and Dolt data directory.
EOF
}

fail() {
    printf 'dev.sh: %s\n' "$1" >&2
    exit 1
}

require_tool() {
    command -v "$1" >/dev/null 2>&1 || fail "Install $1 and add it to PATH."
}

port_number() {
    local name=$1 value=$2
    if [[ ! $value =~ ^[0-9]{1,5}$ ]] || ((10#$value < 1 || 10#$value > 65535)); then
        fail "$name must be a port number between 1 and 65535."
    fi
    printf '%d\n' "$((10#$value))"
}

configure_mps() {
    local product
    if [[ -z ${MPS_HOME:-} && $(uname -s) == Darwin ]]; then
        MPS_HOME=/Applications/MPS.app/Contents
    fi
    [[ -n ${MPS_HOME:-} ]] || fail 'Set MPS_HOME to the JetBrains MPS 2026.1.2 installation.'
    if [[ -d "$MPS_HOME/Contents/lib" && ! -d "$MPS_HOME/lib" ]]; then
        MPS_HOME="$MPS_HOME/Contents"
    fi
    [[ -r "$MPS_HOME/lib/mps-core.jar" ]] || fail "MPS libraries could not be found at $MPS_HOME."
    MPS_HOME=$(CDPATH= cd -- "$MPS_HOME" && pwd -P)

    product="$MPS_HOME/product-info.json"
    if [[ ! -r $product ]]; then
        product="$MPS_HOME/Resources/product-info.json"
    fi
    if [[ ! -r $product ]] || ! grep -Eq '"version"[[:space:]]*:[[:space:]]*"2026\.1\.2"' "$product" \
            || ! grep -Eq '"buildNumber"[[:space:]]*:[[:space:]]*"261\.27258\.1085"' "$product"; then
        fail 'Set MPS_HOME to JetBrains MPS 2026.1.2, build 261.27258.1085.'
    fi

    if [[ -x "$MPS_HOME/jbr/Contents/Home/bin/java" ]]; then
        JAVA_HOME="$MPS_HOME/jbr/Contents/Home"
    elif [[ -x "$MPS_HOME/jbr/bin/java" ]]; then
        JAVA_HOME="$MPS_HOME/jbr"
    else
        fail "The bundled JetBrains Runtime could not be found at $MPS_HOME/jbr."
    fi
    export MPS_HOME JAVA_HOME
    export PATH="$JAVA_HOME/bin:$PATH"
}

start_dolt() {
    local data_dir=${MPS_DEV_DOLT_DATA_DIR:-} port
    require_tool dolt
    port=$(port_number MPS_DEV_DOLT_PORT "${MPS_DEV_DOLT_PORT:-3307}")
    if [[ -z $data_dir ]]; then
        if [[ $(uname -s) == Darwin ]]; then
            data_dir="$HOME/Library/Application Support/mps-web-backend/dolt"
        else
            data_dir="${XDG_DATA_HOME:-$HOME/.local/share}/mps-web-backend/dolt"
        fi
    fi
    mkdir -p "$data_dir"
    exec dolt --data-dir "$data_dir" sql-server --host 127.0.0.1 --port "$port"
}

prepare_backend_command() {
    local run_dir
    mkdir -p "$PWD/target/runtime"
    run_dir=$(mktemp -d "$PWD/target/runtime/run.XXXXXX")
    mkdir -p "$run_dir/log"
    backend_command=(
        "$JAVA_HOME/bin/java" --enable-native-access=ALL-UNNAMED -ea -Djava.awt.headless=true
        "-Didea.home.path=$MPS_HOME" "-Didea.system.path=$run_dir/system"
        "-Didea.config.path=$run_dir/config" "-Didea.plugins.path=$run_dir/plugins"
        "-Didea.log.path=$run_dir/log" "-Djava.io.tmpdir=$run_dir"
        -cp "$PWD/target/mps-web-backend-1.0.0-SNAPSHOT.jar:$PWD/target/lib/*:$MPS_HOME/lib/*:$MPS_HOME/lib/mpsant/*"
        org.mps.server.MpsServerApplication
    )
}

start_backend() {
    local dolt_port http_port database_url
    local -a backend_command
    require_tool mvn
    require_tool dolt
    dolt_port=$(port_number MPS_DEV_DOLT_PORT "${MPS_DEV_DOLT_PORT:-3307}")
    http_port=$(port_number MPS_DEV_HTTP_PORT "${MPS_DEV_HTTP_PORT:-8080}")
    configure_mps

    if ! dolt --host 127.0.0.1 --port "$dolt_port" --no-tls sql -q 'CREATE DATABASE IF NOT EXISTS mps_web_backend;'; then
        fail "Could not initialize the local database on port $dolt_port. Check that bash dev.sh dolt is running."
    fi
    mvn package -DskipTests
    database_url="jdbc:mysql://127.0.0.1:$dolt_port/mps_web_backend?sessionVariables=dolt_transaction_commit=0"
    export MPS_DATABASE_URL="$database_url" MPS_DATABASE_USER=root
    unset MPS_DATABASE_PASSWORD
    mvn -f database/pom.xml liquibase:update

    export MPS_SERVER_DATABASE_URL="$database_url" MPS_SERVER_DATABASE_USER=root
    export MPS_SERVER_DOLT_DATABASE=mps_web_backend
    unset MPS_SERVER_DATABASE_PASSWORD
    prepare_backend_command
    "${backend_command[@]}" --provision --repository=Demo --model=example.main

    prepare_backend_command
    exec "${backend_command[@]}" --server.address=127.0.0.1 "--server.port=$http_port"
}

build_mindmap_fixtures() {
    local release fixture project log ant_classpath
    ant_classpath="$MPS_HOME/lib/ant/lib/*:$MPS_HOME/lib/*:$MPS_HOME/lib/mpsant/*"
    for release in v1 v2; do
        fixture="$PWD/src/test/resources/plugin/mindmap/$release"
        project="$fixture/target/mps"
        log="$fixture/target/make-log"
        mkdir -p "$project" "$log"
        cp -R "$fixture/mps/." "$project/"
        "$JAVA_HOME/bin/java" -cp "$ant_classpath" org.apache.tools.ant.Main \
            -f "$fixture/scripts/mindmap.xml" "-Dmps.home=$MPS_HOME" \
            "-Dmindmap.project=$project" "-Dmake.log=$log"
        mvn -f "$fixture/pom.xml" package -DskipTests
    done
}

run_tests() {
    local feature=${1:-} dolt_port
    require_tool mvn
    configure_mps
    if [[ -z ${MPS_TEST_DOLT_URL:-} ]]; then
        dolt_port=$(port_number MPS_DEV_DOLT_PORT "${MPS_DEV_DOLT_PORT:-3307}")
        export MPS_TEST_DOLT_URL="jdbc:mysql://127.0.0.1:$dolt_port/"
    fi
    mvn install -DskipTests
    build_mindmap_fixtures

    if [[ -z $feature ]]; then
        exec mvn verify
    fi
    exec "$JAVA_HOME/bin/java" --enable-native-access=ALL-UNNAMED \
        -cp 'target/test-classes:target/mps-web-backend-1.0.0-SNAPSHOT.jar:target/test-lib/*' \
        org.mps.server.cucumber.CucumberCliRunner \
        --plugin-dir "${MPS_TEST_PLUGIN_DIRECTORY:-src/test/resources/plugin/mindmap}" \
        --features-dir "${MPS_TEST_FEATURES_DIRECTORY:-src/test/resources/features}" \
        --feature "$feature" --report-dir target/cucumber-filtered
}

if [[ $# -eq 0 ]]; then
    usage
    exit 0
fi

action=$1
shift
CDPATH= cd -- "$(dirname "${BASH_SOURCE[0]}")"
case "$action" in
    dolt)
        [[ $# -eq 0 ]] || fail 'Usage: bash dev.sh dolt'
        start_dolt
        ;;
    server)
        [[ $# -eq 0 ]] || fail 'Usage: bash dev.sh server'
        start_backend
        ;;
    test)
        [[ $# -le 1 ]] || fail 'Usage: bash dev.sh test [feature-substring]'
        run_tests "$@"
        ;;
    help|-h|--help)
        usage
        ;;
    *)
        usage >&2
        fail "Unknown command: $action"
        ;;
esac
