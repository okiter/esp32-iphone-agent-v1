#!/usr/bin/env bash
# Single-command local verification loop for Android oss secondary development.
# Usage:
#   android/tools/verify.sh [--offline] [--lint] [--all]
set -euo pipefail

SCRIPT_DIR="$(cd "$(dirname "$0")" && pwd)"
ANDROID_DIR="$(cd "$SCRIPT_DIR/.." && pwd)"
REPO_ROOT="$(cd "$ANDROID_DIR/.." && pwd)"

OFFLINE=0
RUN_LINT=0
RUN_ALL=0

for arg in "$@"; do
  case "$arg" in
    --offline) OFFLINE=1 ;;
    --lint) RUN_LINT=1 ;;
    --all) RUN_ALL=1; RUN_LINT=1 ;;
    -h|--help)
      sed -n '2,5p' "$0"
      exit 0
      ;;
    *)
      echo "Unknown option: $arg" >&2
      exit 2
      ;;
  esac
done

java_major() {
  local jhome="$1"
  local bin="$jhome/bin/java"
  [ -x "$bin" ] || return 1
  local ver
  ver="$("$bin" -version 2>&1 | awk -F'"' '/version/ {print $2; exit}')"
  case "$ver" in
    1.*) echo "${ver#1.}" | cut -d. -f1 ;;
    *) echo "$ver" | cut -d. -f1 ;;
  esac
}

pick_jdk() {
  if [ -n "${JAVA_HOME:-}" ]; then
    local cur
    cur="$(java_major "$JAVA_HOME" || echo 0)"
    if [ "$cur" -ge 17 ] 2>/dev/null; then
      return 0
    fi
  fi

  local candidates=(
    "/Applications/Android Studio.app/Contents/jbr/Contents/Home"
    "/opt/homebrew/opt/openjdk@21/libexec/openjdk.jdk/Contents/Home"
    "/opt/homebrew/opt/openjdk@17/libexec/openjdk.jdk/Contents/Home"
    "/opt/homebrew/opt/openjdk/libexec/openjdk.jdk/Contents/Home"
  )
  local d
  for d in /Library/Java/JavaVirtualMachines/*.jdk/Contents/Home "$HOME"/Library/Java/JavaVirtualMachines/*.jdk/Contents/Home; do
    [ -d "$d" ] && candidates+=("$d")
  done

  local best="" best_ver=0 v
  for d in "${candidates[@]}"; do
    [ -d "$d" ] || continue
    v="$(java_major "$d" || echo 0)"
    if [ "$v" -ge 17 ] 2>/dev/null && [ "$v" -gt "$best_ver" ]; then
      best="$d"
      best_ver="$v"
    fi
  done

  if [ -z "$best" ]; then
    echo "ERROR: No JDK >= 17 found. Install JDK 17 or 21, or set JAVA_HOME." >&2
    return 1
  fi
  export JAVA_HOME="$best"
}

pick_jdk

if [ -z "${ANDROID_HOME:-}" ] && [ -d "$HOME/Library/Android/sdk" ]; then
  export ANDROID_HOME="$HOME/Library/Android/sdk"
fi

GRADLE_FLAGS=()
[ "$OFFLINE" -eq 1 ] && GRADLE_FLAGS+=("--offline")

TASKS=("assembleOssDebug" "testOssDebugUnitTest")
[ "$RUN_LINT" -eq 1 ] && TASKS+=("lintOssDebug")

echo "==> JAVA_HOME=$JAVA_HOME"
echo "==> Running Gradle tasks: ${TASKS[*]} ${GRADLE_FLAGS[*]}"
(
  cd "$ANDROID_DIR"
  ./gradlew --no-daemon "${GRADLE_FLAGS[@]}" "${TASKS[@]}"
)

echo "==> Running public-repo check (scripts/check-public.sh)"
"$REPO_ROOT/scripts/check-public.sh"

echo "==> Scanning working tree for forbidden store-only or secret files"
dirty_forbidden="$(git -C "$REPO_ROOT" status --porcelain | awk '{print $NF}' | grep -E '(^|/)ios/IPhoneAgent/Private/|(^|/)HandsyStore[^/]*\.swift$|(^|/)Store\.xcstrings$|(^|/)keystore\.properties$|\.(jks|keystore)$|(^|/)\.env(\.|$)' || true)"
if [ -n "$dirty_forbidden" ]; then
  echo "ERROR: Forbidden store-only or secret files present in working tree:" >&2
  printf '%s\n' "$dirty_forbidden" >&2
  exit 1
fi

SUMMARY="tasks=${TASKS[*]}"

if [ "$RUN_ALL" -eq 1 ]; then
  echo "==> Running hook self-tests"
  "$REPO_ROOT/.claude/hooks/test-hooks.sh"
  echo "==> Running maintain anomaly detector tests"
  python3 -m unittest discover -s "$ANDROID_DIR/maintain" -p 'test_*.py' -v
  echo "==> Running evals self-test"
  "$ANDROID_DIR/evals/check.sh" --self-test
  SUMMARY="$SUMMARY + hooks + maintain + evals"
fi

echo "VERIFY SUCCEEDED: $SUMMARY"
