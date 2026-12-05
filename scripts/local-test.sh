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

STDLIB="$(dirname "$KOTLINC")/../lib/kotlin-stdlib.jar"
COROUT="$(dirname "$KOTLINC")/../lib/kotlinx-coroutines-core-jvm.jar"
CP="$STDLIB"
[ -f "$COROUT" ] && CP="$CP:$COROUT"

echo "Compiling pure modules + tests..."
set +e
"$KOTLINC" \
  -cp "$CP" \
  "$ROOT/core/model/src/main/kotlin" \
  "$ROOT/core/json/src/main/kotlin" \
  "$ROOT/core/langdetect/src/main/kotlin" \
  "$ROOT/core/domain/src/main/kotlin" \
  "$ROOT/core/text/src/main/kotlin" \
  "$ROOT/core/security/src/main/kotlin" \
  "$ROOT/core/data/src/main/kotlin" \
  "$ROOT/engine/router/src/main/kotlin" \
  "$ROOT/engine/remote/src/main/kotlin" \
  "$ROOT/modelmanager/src/main/kotlin" \
  "$ROOT/documents/src/main/kotlin" \
  "$ROOT/ocr/src/main/kotlin/com/stealthtranslate/ocr/Tessdata.kt" \
  "$ROOT/speech/src/main/kotlin/com/stealthtranslate/speech/TurnDetector.kt" \
  "$ROOT/tools/local-tests" \
  -d "$OUT" 2>&1 | grep -v '^warning:'
rc=${PIPESTATUS[0]}
set -e
if [ "$rc" -ne 0 ]; then
  echo "COMPILE FAILED (kotlinc exit $rc)" >&2
  exit 1
fi

echo "Running tests..."
java -cp "$OUT:$CP" AllTestsKt
