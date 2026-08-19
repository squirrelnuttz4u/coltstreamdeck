#!/usr/bin/env bash
#
# Compile and run the Android app's protocol core on a plain JVM.
#
# The model and wire-format classes deliberately have no Android dependencies,
# so the riskiest part of the client - the polymorphic action codec that has to
# agree byte-for-byte with the Node host - can be verified anywhere, including
# CI images with no Android SDK and no access to Google's Maven repo.
#
# Everything is fetched from Maven Central into tools/.kotlin-cache/ on first
# run. Requires: java 17+, curl.
#
# Usage: tools/verify-kotlin-core.sh
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
CACHE="${COLTDECK_KOTLIN_CACHE:-$ROOT/tools/.kotlin-cache}"
OUT="$CACHE/out"
MAVEN="https://repo1.maven.org/maven2"
KOTLIN_VERSION="2.0.20"
SERIALIZATION_VERSION="1.7.1"
COROUTINES_VERSION="1.8.1"
TROVE_VERSION="1.0.20200330"
ANNOTATIONS_VERSION="24.1.0"

mkdir -p "$CACHE" "$OUT"

fetch() {
  local url="$1" dest="$2"
  if [ ! -f "$dest" ]; then
    echo "  fetching $(basename "$dest")"
    curl -sSfL --max-time 300 -o "$dest.part" "$url"
    mv "$dest.part" "$dest"
  fi
}

echo "==> dependencies"
fetch "$MAVEN/org/jetbrains/kotlin/kotlin-compiler-embeddable/$KOTLIN_VERSION/kotlin-compiler-embeddable-$KOTLIN_VERSION.jar" "$CACHE/kotlin-compiler.jar"
fetch "$MAVEN/org/jetbrains/kotlin/kotlin-stdlib/$KOTLIN_VERSION/kotlin-stdlib-$KOTLIN_VERSION.jar" "$CACHE/kotlin-stdlib.jar"
fetch "$MAVEN/org/jetbrains/kotlin/kotlin-serialization-compiler-plugin-embeddable/$KOTLIN_VERSION/kotlin-serialization-compiler-plugin-embeddable-$KOTLIN_VERSION.jar" "$CACHE/kotlin-serialization-plugin.jar"
fetch "$MAVEN/org/jetbrains/kotlinx/kotlinx-coroutines-core-jvm/$COROUTINES_VERSION/kotlinx-coroutines-core-jvm-$COROUTINES_VERSION.jar" "$CACHE/coroutines.jar"
fetch "$MAVEN/org/jetbrains/intellij/deps/trove4j/$TROVE_VERSION/trove4j-$TROVE_VERSION.jar" "$CACHE/trove4j.jar"
fetch "$MAVEN/org/jetbrains/annotations/$ANNOTATIONS_VERSION/annotations-$ANNOTATIONS_VERSION.jar" "$CACHE/annotations.jar"
fetch "$MAVEN/org/jetbrains/kotlinx/kotlinx-serialization-core-jvm/$SERIALIZATION_VERSION/kotlinx-serialization-core-jvm-$SERIALIZATION_VERSION.jar" "$CACHE/serialization-core.jar"
fetch "$MAVEN/org/jetbrains/kotlinx/kotlinx-serialization-json-jvm/$SERIALIZATION_VERSION/kotlinx-serialization-json-jvm-$SERIALIZATION_VERSION.jar" "$CACHE/serialization-json.jar"

SRC="$ROOT/android/app/src/main/java/com/coltstreamdeck/deck"
CP="$CACHE/kotlin-stdlib.jar:$CACHE/serialization-core.jar:$CACHE/serialization-json.jar"

echo "==> compiling protocol core"
rm -rf "$OUT"; mkdir -p "$OUT"
# The embeddable compiler does not bundle the stdlib or coroutines it is
# itself written against (stdlib, coroutines, trove4j, annotations), so those
# go on the launcher classpath too.
java -Xmx1g -cp "$CACHE/kotlin-compiler.jar:$CACHE/kotlin-stdlib.jar:$CACHE/coroutines.jar:$CACHE/trove4j.jar:$CACHE/annotations.jar" \
  org.jetbrains.kotlin.cli.jvm.K2JVMCompiler \
  -no-stdlib -nowarn \
  -classpath "$CP" \
  -Xplugin="$CACHE/kotlin-serialization-plugin.jar" \
  -d "$OUT" \
  "$SRC/core/model/Action.kt" \
  "$SRC/core/model/Deck.kt" \
  "$SRC/core/proto/Protocol.kt" \
  "$SRC/defaults/DefaultProfiles.kt" \
  "$ROOT/android/app/src/test/java/com/coltstreamdeck/deck/ProtocolContractTest.kt"

echo "==> running contract tests"
java -cp "$OUT:$CP" com.coltstreamdeck.deck.ProtocolContractTestKt \
  "$ROOT/host/profiles/claude-code.json"
