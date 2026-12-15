#!/usr/bin/env bash
# Build, install (preserving data), and launch the Android app on a USB or Wireless ADB device.
# Usage:
#   android/tools/deploy.sh [options]
#
# Options:
#   -s, --serial <id>        Target ADB device serial (defaults to $ANDROID_SERIAL)
#   -c, --connect <ip:port>  Connect to a Wireless ADB device before installing
#       --pair <ip:port>     Pair an Android 11+ Wireless ADB device
#   -f, --flavor <oss|play>  Build flavor (default: oss)
#   -t, --type <debug|release> Build type (default: debug)
#       --no-build           Skip Gradle build and install existing APK
#       --no-launch          Install without launching the app
#       --offline            Pass --offline to Gradle
#   -h, --help               Show this help and exit
set -euo pipefail

SCRIPT_DIR="$(cd "$(dirname "$0")" && pwd)"
ANDROID_DIR="$(cd "$SCRIPT_DIR/.." && pwd)"

SERIAL="${ANDROID_SERIAL:-}"
CONNECT_ADDR=""
PAIR_ADDR=""
FLAVOR="oss"
BUILD_TYPE="debug"
NO_BUILD=0
NO_LAUNCH=0
OFFLINE=0

usage() {
  awk 'NR>1 && /^#/{sub(/^# ?/,""); print; next} NR>1{exit}' "$0"
}

require_arg() {
  if [ "$#" -lt 2 ] || [ -z "${2:-}" ]; then
    echo "ERROR: Missing value for $1" >&2
    exit 2
  fi
}

while [ "$#" -gt 0 ]; do
  case "$1" in
    -s|--serial)
      require_arg "$1" "${2:-}"
      SERIAL="$2"
      shift 2
      ;;
    -c|--connect)
      require_arg "$1" "${2:-}"
      CONNECT_ADDR="$2"
      shift 2
      ;;
    --pair)
      require_arg "$1" "${2:-}"
      PAIR_ADDR="$2"
      shift 2
      ;;
    -f|--flavor)
      require_arg "$1" "${2:-}"
      FLAVOR="$2"
      shift 2
      ;;
    -t|--type)
      require_arg "$1" "${2:-}"
      BUILD_TYPE="$2"
      shift 2
      ;;
    --no-build)
      NO_BUILD=1
      shift
      ;;
    --no-launch)
      NO_LAUNCH=1
      shift
      ;;
    --offline)
      OFFLINE=1
      shift
      ;;
    -h|--help)
      usage
      exit 0
      ;;
    *)
      echo "Unknown option: $1" >&2
      usage >&2
      exit 2
      ;;
  esac
done

case "$FLAVOR" in
  oss|play) ;;
  *)
    echo "ERROR: Invalid flavor '$FLAVOR' (expected oss or play)." >&2
    exit 2
    ;;
esac

case "$BUILD_TYPE" in
  debug|release) ;;
  *)
    echo "ERROR: Invalid build type '$BUILD_TYPE' (expected debug or release)." >&2
    exit 2
    ;;
esac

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

cap() {
  local s="$1"
  local first rest
  first="$(printf '%s' "${s%"${s#?}"}" | tr '[:lower:]' '[:upper:]')"
  rest="${s#?}"
  printf '%s%s' "$first" "$rest"
}

if [ -z "${ANDROID_HOME:-}" ] && [ -d "$HOME/Library/Android/sdk" ]; then
  export ANDROID_HOME="$HOME/Library/Android/sdk"
fi

ADB="$(command -v adb || true)"
if [ -z "$ADB" ] && [ -n "${ANDROID_HOME:-}" ] && [ -x "$ANDROID_HOME/platform-tools/adb" ]; then
  ADB="$ANDROID_HOME/platform-tools/adb"
fi
if [ -z "$ADB" ]; then
  echo "ERROR: adb not found in PATH or \$ANDROID_HOME/platform-tools/adb." >&2
  exit 1
fi

if [ -n "$PAIR_ADDR" ]; then
  echo "==> Pairing Wireless ADB device at $PAIR_ADDR"
  "$ADB" pair "$PAIR_ADDR"
  if [ -z "$CONNECT_ADDR" ]; then
    echo "Paired. Next, run: $0 --connect <ip:connect-port>"
    exit 0
  fi
fi

if [ -n "$CONNECT_ADDR" ]; then
  echo "==> Connecting to Wireless ADB device at $CONNECT_ADDR"
  "$ADB" connect "$CONNECT_ADDR"
fi

READY_DEVICES=()
UNAUTHORIZED_DEVICES=()
while IFS= read -r line; do
  [ -z "$line" ] && continue
  case "$line" in
    "List of devices attached"*) continue ;;
  esac
  dev_serial="$(printf '%s\n' "$line" | awk '{print $1}')"
  dev_state="$(printf '%s\n' "$line" | awk '{print $2}')"
  case "$dev_state" in
    device) READY_DEVICES+=("$dev_serial") ;;
    unauthorized) UNAUTHORIZED_DEVICES+=("$dev_serial") ;;
  esac
done < <("$ADB" devices)

if [ "${#UNAUTHORIZED_DEVICES[@]}" -gt 0 ]; then
  echo "NOTE: Unauthorized ADB device(s): ${UNAUTHORIZED_DEVICES[*]}" >&2
  echo "      Accept the RSA debugging prompt on your phone." >&2
fi

if [ -n "$SERIAL" ]; then
  found=0
  for d in ${READY_DEVICES[@]+"${READY_DEVICES[@]}"}; do
    if [ "$d" = "$SERIAL" ]; then
      found=1
      break
    fi
  done
  if [ "$found" -ne 1 ]; then
    echo "ERROR: Target device '$SERIAL' is not ready." >&2
    "$ADB" devices -l >&2 || true
    exit 1
  fi
else
  ready_count="${#READY_DEVICES[@]}"
  if [ "$ready_count" -eq 0 ]; then
    echo "ERROR: No ready ADB device found." >&2
    echo "  - USB: connect phone, enable USB debugging, and accept the RSA prompt." >&2
    echo "  - Wireless (Android 11+): enable Wireless debugging, then run:" >&2
    echo "      $0 --pair <ip:pair-port>" >&2
    echo "      $0 --connect <ip:connect-port>" >&2
    exit 1
  elif [ "$ready_count" -eq 1 ]; then
    SERIAL="${READY_DEVICES[0]}"
  else
    matched=""
    if [ -n "$CONNECT_ADDR" ]; then
      for d in "${READY_DEVICES[@]}"; do
        if [ "$d" = "$CONNECT_ADDR" ] || [ "$d" = "${CONNECT_ADDR}:5555" ]; then
          matched="$d"
          break
        fi
      done
    fi
    if [ -n "$matched" ]; then
      SERIAL="$matched"
    else
      echo "ERROR: Multiple ADB devices are connected. Pass -s <serial> or set ANDROID_SERIAL:" >&2
      "$ADB" devices -l >&2
      exit 1
    fi
  fi
fi

FLAVOR_CAP="$(cap "$FLAVOR")"
TYPE_CAP="$(cap "$BUILD_TYPE")"
VARIANT="${FLAVOR_CAP}${TYPE_CAP}"

if [ "$NO_BUILD" -eq 0 ]; then
  pick_jdk
  GRADLE_FLAGS=()
  [ "$OFFLINE" -eq 1 ] && GRADLE_FLAGS+=("--offline")
  echo "==> JAVA_HOME=$JAVA_HOME"
  echo "==> Building assemble${VARIANT}"
  (
    cd "$ANDROID_DIR"
    ./gradlew --no-daemon ${GRADLE_FLAGS[@]+"${GRADLE_FLAGS[@]}"} "assemble${VARIANT}"
  )
fi

APK_DIR="$ANDROID_DIR/app/build/outputs/apk/${FLAVOR}/${BUILD_TYPE}"
APK_PATH="$APK_DIR/app-${FLAVOR}-${BUILD_TYPE}.apk"
if [ ! -f "$APK_PATH" ]; then
  UNSIGNED_APK="$APK_DIR/app-${FLAVOR}-release-unsigned.apk"
  if [ "$BUILD_TYPE" = "release" ] && [ -f "$UNSIGNED_APK" ]; then
    echo "ERROR: Found unsigned release APK ($UNSIGNED_APK), but release install requires signing." >&2
    echo "       Configure ~/.android-manina/keystore.properties or MANINA_ANDROID_KEYSTORE_PROPERTIES." >&2
    exit 1
  fi
  echo "ERROR: APK not found at $APK_PATH" >&2
  exit 1
fi

INSTALL_ARGS=("-r")
if [ "$BUILD_TYPE" = "debug" ]; then
  INSTALL_ARGS+=("-d")
fi

echo "==> Installing $APK_PATH onto $SERIAL"
set +e
INSTALL_OUTPUT="$("$ADB" -s "$SERIAL" install "${INSTALL_ARGS[@]}" "$APK_PATH" 2>&1)"
INSTALL_STATUS=$?
set -e
printf '%s\n' "$INSTALL_OUTPUT"

if [ "$INSTALL_STATUS" -ne 0 ]; then
  if printf '%s\n' "$INSTALL_OUTPUT" | grep -q "INSTALL_FAILED_UPDATE_INCOMPATIBLE"; then
    APP_ID="ai.manina.agent"
    [ "$BUILD_TYPE" = "debug" ] && APP_ID="ai.manina.agent.debug"
    echo "HINT: Installed app has a different signing certificate. Uninstall it first:" >&2
    echo "      \"$ADB\" -s \"$SERIAL\" uninstall \"$APP_ID\"" >&2
  fi
  if printf '%s\n' "$INSTALL_OUTPUT" | grep -q "INSTALL_FAILED_USER_RESTRICTED"; then
    echo "HINT: On Xiaomi/OPPO/vivo phones, enable 'Install via USB' (USB 安装) in Developer Options." >&2
  fi
  exit "$INSTALL_STATUS"
fi

APP_ID="ai.manina.agent"
[ "$BUILD_TYPE" = "debug" ] && APP_ID="ai.manina.agent.debug"

if [ "$NO_LAUNCH" -eq 0 ]; then
  echo "==> Launching ${APP_ID}/ai.manina.agent.MainActivity on $SERIAL"
  "$ADB" -s "$SERIAL" shell am start -n "${APP_ID}/ai.manina.agent.MainActivity"
fi

echo "DEPLOY SUCCEEDED: device=$SERIAL variant=${FLAVOR}${TYPE_CAP} package=$APP_ID"
