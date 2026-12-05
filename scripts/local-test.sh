#!/usr/bin/env bash
# Compiles and runs the pure-Kotlin test suite with a standalone kotlinc.
# Used in environments without Gradle/Maven access; CI runs the full Gradle suite.
set -euo pipefail

ROOT="$(cd "$(dirname "$0")/.." && pwd)"
KOTLINC="${KOTLINC:-$ROOT/../tools/package/bin/kotlinc}"
JAVA_HOME="${JAVA_HOME:-$ROOT/../tools/venv/lib/python3.11/site-packages/jdk4py/java-runtime}"
export JAVA_HOME
export PATH="$JAVA_HOME/bin:$PATH"

if [[ ! -x "$KOTLINC" ]]; then
  echo "kotlinc not found at $KOTLINC (set KOTLINC)" >&2
  exit 2
fi

OUT="${OUT:-/tmp/stealthtranslate-tests}"
rm -rf "$OUT"
mkdir -p "$OUT"

echo "Compiling pure modules + tests..."
"$KOTLINC" \
  "$ROOT/core/model/src/main/kotlin" \
  "$ROOT/core/json/src/main/kotlin" \
  "$ROOT/core/langdetect/src/main/kotlin" \
  "$ROOT/core/domain/src/main/kotlin" \
  "$ROOT/core/text/src/main/kotlin" \
  "$ROOT/tools/local-tests" \
  -d "$OUT" 2>&1 | grep -v '^warning:' || true

echo "Running tests..."
STDLIB="$(dirname "$KOTLINC")/../lib/kotlin-stdlib.jar"
java -cp "$OUT:$STDLIB" AllTestsKt
