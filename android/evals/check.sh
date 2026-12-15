#!/usr/bin/env bash
# Validate and run deterministic checks for Android continuous evals.
# Usage:
#   android/evals/check.sh --self-test
#   android/evals/check.sh <case.json> <claude-result.json>
set -euo pipefail

EVALS_DIR="$(cd "$(dirname "$0")" && pwd)"
REPO_ROOT="$(cd "$EVALS_DIR/../.." && pwd)"

check_case_repo_invariants() {
  local case_file="$1"
  python3 - "$REPO_ROOT" "$case_file" <<'PY'
import json, pathlib, sys, xml.etree.ElementTree as ET

repo = pathlib.Path(sys.argv[1])
case_path = pathlib.Path(sys.argv[2])
data = json.loads(case_path.read_text(encoding="utf-8"))

for key in ("id", "description", "prompt", "allowed_tools", "checks"):
    if key not in data:
        raise SystemExit(f"{case_path.name}: missing required key '{key}'")

checks = data["checks"]
for rel in checks.get("required_files", []):
    if not (repo / rel).is_file():
        raise SystemExit(f"{case_path.name}: required file missing: {rel}")

forbidden_perms = checks.get("manifest_forbidden_permissions", [])
if forbidden_perms:
    manifest = repo / "android/app/src/main/AndroidManifest.xml"
    tree = ET.parse(manifest)
    android_ns = "{http://schemas.android.com/apk/res/android}name"
    declared = {
        elem.attrib.get(android_ns, "")
        for elem in tree.getroot().findall("uses-permission")
    }
    declared.update(
        elem.attrib.get(android_ns, "")
        for elem in tree.getroot().findall(".//service")
        if elem.attrib.get("{http://schemas.android.com/apk/res/android}permission")
    )
    service_perms = {
        elem.attrib.get("{http://schemas.android.com/apk/res/android}permission", "")
        for elem in tree.getroot().findall(".//service")
    }
    all_perms = declared | service_perms
    hits = [p for p in forbidden_perms if p in all_perms]
    if hits:
        raise SystemExit(f"{case_path.name}: forbidden permission(s) declared in manifest: {hits}")
PY
}

if [ "${1:-}" = "--self-test" ]; then
  count=0
  for f in "$EVALS_DIR"/cases/*.json; do
    jq empty "$f"
    check_case_repo_invariants "$f"
    count=$((count + 1))
  done
  echo "Evals self-test passed ($count cases)."
  exit 0
fi

if [ "$#" -ne 2 ]; then
  echo "Usage: $0 --self-test | $0 <case.json> <result.json>" >&2
  exit 2
fi

CASE_FILE="$1"
RESULT_FILE="$2"

jq empty "$CASE_FILE"
jq empty "$RESULT_FILE"
check_case_repo_invariants "$CASE_FILE"

python3 - "$CASE_FILE" "$RESULT_FILE" <<'PY'
import json, pathlib, sys

case_data = json.loads(pathlib.Path(sys.argv[1]).read_text(encoding="utf-8"))
res_data = json.loads(pathlib.Path(sys.argv[2]).read_text(encoding="utf-8"))

if res_data.get("is_error"):
    raise SystemExit(f"{case_data['id']}: agent execution errored: {res_data}")

text = (res_data.get("result") or json.dumps(res_data)).lower()
for term in case_data.get("checks", {}).get("required_terms", []):
    if term.lower() not in text:
        raise SystemExit(f"{case_data['id']}: missing expected term '{term}' in agent result")

print(f"Eval passed: {case_data['id']}")
PY
