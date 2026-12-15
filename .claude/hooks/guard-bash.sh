#!/usr/bin/env bash
# Stage 3 & Stage 5 Bash guardrail:
# - Blocks `git add -A` / `git add --all` (AGENTS.md)
# - Gates `git push` / `gh pr create` behind PUSH_APPROVAL (AGENTS.md)
# - Gates release/production deploys behind RELEASE_APPROVAL (Playbook Stage 5)
set -euo pipefail

if ! cmd=$(jq -er '.tool_input.command // ""'); then
  echo "Hook error: could not read command from tool input (is jq installed?)." >&2
  exit 2
fi

[ -z "$cmd" ] && exit 0

# Normalize newlines/tabs into spaces for matching
flat="$(printf '%s' "$cmd" | tr '\n\t' '  ')"

# 1. Never stage everything blindly with git add -A / --all
if [[ "$flat" =~ (^|[[:space:]\;\&\|])git[[:space:]]+add[[:space:]]+([^;&|]*[[:space:]])?(-A|--all)([[:space:]\;\&\|]|$) ]]; then
  echo "Blocked by guard-bash: 'git add -A' / '--all' is forbidden by AGENTS.md. Stage explicit file paths instead." >&2
  exit 2
fi

# 2. Maintainer approval gate for push and PR creation (AGENTS.md)
if [[ "$flat" =~ (^|[[:space:]\;\&\|])git[[:space:]]+push([[:space:]\;\&\|]|$) ]] \
   || [[ "$flat" =~ (^|[[:space:]\;\&\|])gh[[:space:]]+pr[[:space:]]+create([[:space:]\;\&\|]|$) ]]; then
  if [ -z "${PUSH_APPROVAL:-}" ]; then
    echo "Blocked by guard-bash: pushing or opening a PR requires maintainer approval (set PUSH_APPROVAL after user confirmation, per AGENTS.md)." >&2
    exit 2
  fi
fi

# 3. Release / production deploy gate (Playbook Stage 5)
shopt -s nocasematch
if [[ "$flat" == *"bundlePlayRelease"* ]] \
   || [[ "$flat" == *"assembleOssRelease"* ]] \
   || [[ "$flat" == *"assemblePlayRelease"* ]] \
   || [[ "$flat" =~ (^|[[:space:]\;\&\|])fastlane([[:space:]\;\&\|]|$) ]] \
   || [[ "$flat" == *"deploy"* && "$flat" == *"production"* ]]; then
  if [ -z "${RELEASE_APPROVAL:-}" ]; then
    echo "Blocked by guard-bash: release builds and production deploys require explicit release authorization (set RELEASE_APPROVAL after user sign-off)." >&2
    exit 2
  fi
fi

exit 0
