#!/usr/bin/env bash
set -euo pipefail

ROOT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
BUILD_DIR="$ROOT_DIR/target"
MAIN_CLASSES="$BUILD_DIR/classes"
TEST_CLASSES="$BUILD_DIR/test-classes"
JAR_PATH="$BUILD_DIR/smart-energy-brain.jar"

cmd="${1:-all}"

compile_main() {
    echo "[build] Compiling main sources..."
    rm -rf "$MAIN_CLASSES"
    mkdir -p "$MAIN_CLASSES"
    find "$ROOT_DIR/src/main/java" -name "*.java" > "$BUILD_DIR/main-sources.txt"
    javac --release 25 -Xlint:all -encoding UTF-8 -d "$MAIN_CLASSES" @"$BUILD_DIR/main-sources.txt"
    if [ -d "$ROOT_DIR/src/main/resources" ]; then
        cp -R "$ROOT_DIR/src/main/resources/." "$MAIN_CLASSES/"
    fi
    echo "[build] Main compilation complete."
}

compile_tests() {
    echo "[build] Compiling test sources..."
    rm -rf "$TEST_CLASSES"
    mkdir -p "$TEST_CLASSES"
    find "$ROOT_DIR/src/test/java" -name "*.java" > "$BUILD_DIR/test-sources.txt"
    javac --release 25 -Xlint:all -encoding UTF-8 -cp "$MAIN_CLASSES" -d "$TEST_CLASSES" @"$BUILD_DIR/test-sources.txt"
    echo "[build] Test compilation complete."
}

run_tests() {
    echo "[test] Running automated test suite..."
    java -cp "$MAIN_CLASSES:$TEST_CLASSES" com.smartenergybrain.TestRunner
}

package_jar() {
    echo "[package] Building runnable JAR -> $JAR_PATH"
    jar --create --file "$JAR_PATH" --main-class com.smartenergybrain.App -C "$MAIN_CLASSES" .
    echo "[package] Done."
}

case "$cmd" in
    compile)
        mkdir -p "$BUILD_DIR"
        compile_main
        ;;
    test)
        mkdir -p "$BUILD_DIR"
        compile_main
        compile_tests
        run_tests
        ;;
    package)
        mkdir -p "$BUILD_DIR"
        compile_main
        package_jar
        ;;
    run)
        mkdir -p "$BUILD_DIR"
        compile_main
        shift || true
        exec java -cp "$MAIN_CLASSES" com.smartenergybrain.App "$@"
        ;;
    all)
        mkdir -p "$BUILD_DIR"
        compile_main
        compile_tests
        run_tests
        package_jar
        ;;
    *)
        echo "Usage: $0 {compile|test|package|run|all}"
        exit 1
        ;;
esac
