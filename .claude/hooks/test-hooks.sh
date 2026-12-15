#!/usr/bin/env bash
# Deterministic test suite for .claude/hooks/guard-edit.sh and guard-bash.sh.
set -euo pipefail

HOOK_DIR="$(cd "$(dirname "$0")" && pwd)"
PASS=0
FAIL=0

assert_hook() {
  local expected="$1"
  local label="$2"
  local hook="$3"
  local payload="$4"
  shift 4

  local rc=0
  if env "$@" bash "$HOOK_DIR/$hook" <<<"$payload" >/dev/null 2>&1; then
    rc=0
  else
    rc=$?
  fi

  if [ "$rc" -eq "$expected" ]; then
    PASS=$((PASS + 1))
  else
    echo "FAIL [$label]: expected exit $expected, got $rc" >&2
    FAIL=$((FAIL + 1))
  fi
}

# guard-edit.sh cases
assert_hook 0 "allow normal kotlin source" "guard-edit.sh" \
  '{"tool_input":{"file_path":"android/app/src/main/java/ai/manina/agent/App.kt"}}'
assert_hook 0 "allow unit test when unlocked" "guard-edit.sh" \
  '{"tool_input":{"file_path":"android/app/src/test/java/ai/manina/agent/ApiTest.kt"}}'
assert_hook 2 "block unit test when SDLC_FIX_LOCK_TESTS=1" "guard-edit.sh" \
  '{"tool_input":{"file_path":"android/app/src/test/java/ai/manina/agent/ApiTest.kt"}}' \
  SDLC_FIX_LOCK_TESTS=1
assert_hook 2 "block store-only private folder" "guard-edit.sh" \
  '{"tool_input":{"file_path":"ios/IPhoneAgent/Private/Key.swift"}}'
assert_hook 2 "block HandsyStore file" "guard-edit.sh" \
  '{"tool_input":{"file_path":"ios/HandsyStoreHelper.swift"}}'
assert_hook 2 "block keystore.properties" "guard-edit.sh" \
  '{"tool_input":{"file_path":"android/keystore.properties"}}'
assert_hook 2 "block .env.local" "guard-edit.sh" \
  '{"tool_input":{"file_path":".env.local"}}'
assert_hook 2 "block generated build dir" "guard-edit.sh" \
  '{"tool_input":{"file_path":"android/app/build/generated/promptAssets/prompts/actor.md"}}'

# guard-bash.sh cases
assert_hook 0 "allow verify.sh" "guard-bash.sh" \
  '{"tool_input":{"command":"android/tools/verify.sh --offline"}}'
assert_hook 0 "allow explicit git add" "guard-bash.sh" \
  '{"tool_input":{"command":"git add android/CLAUDE.md REVIEW.md"}}'
assert_hook 2 "block git add -A" "guard-bash.sh" \
  '{"tool_input":{"command":"git add -A"}}'
assert_hook 2 "block git add --all" "guard-bash.sh" \
  '{"tool_input":{"command":"git add --all"}}'
assert_hook 2 "block git push without approval" "guard-bash.sh" \
  '{"tool_input":{"command":"git push origin dev"}}' \
  PUSH_APPROVAL=""
assert_hook 0 "allow git push with approval" "guard-bash.sh" \
  '{"tool_input":{"command":"git push origin dev"}}' \
  PUSH_APPROVAL=approved
assert_hook 2 "block gh pr create without approval" "guard-bash.sh" \
  '{"tool_input":{"command":"gh pr create --fill"}}' \
  PUSH_APPROVAL=""
assert_hook 2 "block assembleOssRelease without RELEASE_APPROVAL" "guard-bash.sh" \
  '{"tool_input":{"command":"./gradlew assembleOssRelease"}}' \
  RELEASE_APPROVAL=""
assert_hook 0 "allow assembleOssRelease with RELEASE_APPROVAL" "guard-bash.sh" \
  '{"tool_input":{"command":"./gradlew assembleOssRelease"}}' \
  RELEASE_APPROVAL=approved
assert_hook 2 "block production deploy without RELEASE_APPROVAL" "guard-bash.sh" \
  '{"tool_input":{"command":"./deploy.sh --env production"}}' \
  RELEASE_APPROVAL=""

echo "Hook tests: $PASS passed, $FAIL failed."
[ "$FAIL" -eq 0 ]
