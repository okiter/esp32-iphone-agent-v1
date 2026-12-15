#!/usr/bin/env bash
# Build-time Edit/Write guardrail: blocks store-only iOS sources, secrets/keystores,
# generated build outputs, and (during bug fixes with SDLC_FIX_LOCK_TESTS=1) test edits.
set -euo pipefail

if ! path=$(jq -er '.tool_input.file_path // .tool_input.path // ""'); then
  echo "Hook error: could not read file path from tool input (is jq installed?)." >&2
  exit 2
fi

[ -z "$path" ] && exit 0

# Normalize backslashes if any
norm="${path//\\//}"

# 1. Store-only iOS files must stay out of this public repository (AGENTS.md)
if [[ "$norm" =~ (^|/)ios/IPhoneAgent/Private/ ]] \
   || [[ "$norm" =~ (^|/)HandsyStore[^/]*\.swift$ ]] \
   || [[ "$norm" =~ (^|/)Store\.xcstrings$ ]]; then
  echo "Blocked by guard-edit: store-only files ($norm) must never be edited or committed in this public repository (see AGENTS.md)." >&2
  exit 2
fi

# 2. Signing keys, keystores, and .env secrets
base="$(basename "$norm")"
if [[ "$base" == ".env" || "$base" == .env.* || "$base" == "keystore.properties" ]] \
   || [[ "$norm" =~ \.(jks|keystore)$ ]]; then
  echo "Blocked by guard-edit: secret/signing file ($norm) is protected and must not be written by agents." >&2
  exit 2
fi

# 3. Generated build outputs (e.g. promptAssets generated from prompts/android/)
if [[ "$norm" =~ (^|/)android/app/build/ ]] || [[ "$norm" =~ (^|/)android/build/ ]]; then
  echo "Blocked by guard-edit: $norm is a generated build output. Edit source files (e.g., prompts/android/*.md) instead." >&2
  exit 2
fi

# 4. Stage 4 bug-fix test lock: prevent modifying tests while fixing implementation
if [ "${SDLC_FIX_LOCK_TESTS:-0}" = "1" ]; then
  if [[ "$norm" =~ (^|/)android/app/src/(test|androidTest)/ ]]; then
    echo "Blocked by guard-edit (SDLC_FIX_LOCK_TESTS=1): test files cannot be weakened or edited during a bug-fix pass. Fix the implementation instead." >&2
    exit 2
  fi
fi

exit 0
