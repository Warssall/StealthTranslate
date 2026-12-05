#!/usr/bin/env bash
# Fetches and patches the native translation sources (NOT vendored in git).
#
#   mozilla/translations @ 8eada038 (inference = Bergamot/Marian fork) + submodules
#   PCRE2            @ v10.49
#   llama.cpp        @ v1.1.1 (submodule of this repository, initialized here)
#
# Applies the patches under engine/bergamot/src/main/cpp/patches (Apache-2.0,
# adapted from Ngoroth/offline-translator-android) and copies the Moses
# nonbreaking prefix files into the bergamot module assets.
#
# Requires: git, network access to github.com. Idempotent.
set -euo pipefail

ROOT="$(cd "$(dirname "$0")/.." && pwd)"
THIRD="$ROOT/third_party"
MOZILLA_COMMIT="8eada038fd45bbf6fa58a412b22f80c79887fabc"
PCRE2_TAG="pcre2-10.49"
PATCH_DIR="$ROOT/engine/bergamot/src/main/cpp/patches"
ASSETS="$ROOT/engine/bergamot/src/main/assets/bergamot/prefixes"

mkdir -p "$THIRD"

# --- mozilla/translations (pinned commit + pinned submodules) ---------------
if [ ! -d "$THIRD/mozilla-translations/.git" ]; then
  echo ">> cloning mozilla/translations"
  git clone --filter=blob:none --no-checkout \
    https://github.com/mozilla/translations.git "$THIRD/mozilla-translations"
fi
cd "$THIRD/mozilla-translations"
git fetch --filter=blob:none origin "$MOZILLA_COMMIT" 2>/dev/null || true
git checkout --detach "$MOZILLA_COMMIT"

# Submodules pinned by the superproject (paths from tools manifest).
SUBMODULES=(
  "inference/3rd_party/ssplit-cpp"
  "inference/marian-fork/src/3rd_party/intgemm"
  "inference/marian-fork/src/3rd_party/onnxjs"
  "inference/marian-fork/src/3rd_party/ruy"
  "inference/marian-fork/src/3rd_party/sentencepiece"
  "inference/marian-fork/src/3rd_party/simd_utils"
)
for sub in "${SUBMODULES[@]}"; do
  parent="$(dirname "$sub")"
  git -C "$THIRD/mozilla-translations/$parent" submodule update --init --checkout -- "$sub" 2>/dev/null || \
    git -C "$THIRD/mozilla-translations" submodule update --init --checkout -- "$sub"
done
# Nested: ruy -> cpuinfo, onnxjs -> eigen
git -C "$THIRD/mozilla-translations/inference/marian-fork/src/3rd_party/ruy" \
  submodule update --init --checkout -- third_party/cpuinfo 2>/dev/null || true
git -C "$THIRD/mozilla-translations/inference/marian-fork/src/3rd_party/onnxjs" \
  submodule update --init --checkout -- deps/eigen 2>/dev/null || true

# --- apply patches (idempotent: skip if already applied) --------------------
cd "$THIRD/mozilla-translations"
for patch in "$PATCH_DIR"/*.patch; do
  name="$(basename "$patch")"
  if git apply --check "$patch" >/dev/null 2>&1; then
    echo ">> applying $name"
    git apply --recount "$patch"
  elif git apply --reverse --check "$patch" >/dev/null 2>&1; then
    echo ">> already applied: $name"
  else
    echo "!! patch does not apply cleanly: $name" >&2
    exit 1
  fi
done

# --- PCRE2 ------------------------------------------------------------------
if [ ! -d "$THIRD/pcre2/.git" ]; then
  echo ">> cloning pcre2"
  git clone --filter=blob:none --branch "$PCRE2_TAG" --depth 1 \
    https://github.com/PCRE2Project/pcre2.git "$THIRD/pcre2"
fi

# --- llama.cpp submodule ----------------------------------------------------
if [ -f "$ROOT/.gitmodules" ]; then
  echo ">> initializing llama.cpp submodule"
  git -C "$ROOT" submodule update --init --recursive third_party/llama.cpp || {
    echo "!! llama.cpp submodule missing (is .gitmodules committed?)" >&2
    exit 1
  }
fi

# --- Moses nonbreaking prefixes -> bergamot assets ---------------------------
PREFIX_SRC="$THIRD/mozilla-translations/inference/3rd_party/ssplit-cpp/nonbreaking_prefixes"
mkdir -p "$ASSETS"
if [ -d "$PREFIX_SRC" ]; then
  for f in "$PREFIX_SRC"/nonbreaking_prefix.*; do
    [ -f "$f" ] || continue
    code="$(basename "$f" | sed 's/^nonbreaking_prefix\.//')"
    cp "$f" "$ASSETS/$code.txt"
  done
  echo ">> copied prefix files: $(ls "$ASSETS" | wc -l)"
else
  echo "!! prefix source not found at $PREFIX_SRC" >&2
  exit 1
fi

echo "Native sources ready."
echo "  mozilla: $THIRD/mozilla-translations @ $MOZILLA_COMMIT"
echo "  pcre2:   $THIRD/pcre2 @ $PCRE2_TAG"
echo "  llama:   $ROOT/third_party/llama.cpp"
