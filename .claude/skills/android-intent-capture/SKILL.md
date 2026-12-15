---
name: android-intent-capture
description: Capture a Stage 1 intent.md proto-spec for Android secondary development. Use when starting a new Android feature, bug fix, UX improvement, or triaging a production/CI anomaly into android/intent/.
---
# Android Intent Capture (Stage 1: Plan)

Turn a user idea, bug report, or anomaly into `android/intent/YYYY-MM-DD-<slug>/intent.md` using `android/intent/_template/intent.md`.

## Procedure

1. Let the originator describe the problem in plain words: what fails or is missing today, who is affected, and what better looks like.
2. Ask targeted clarifying questions only for gaps in scope, affected users/systems (`android/oss`, `prompts/android/`, `harness/`), constraints, or success criteria.
3. Draft `android/intent/YYYY-MM-DD-<slug>/intent.md` with:
   - `Status: draft` and `Scope: android/oss`.
   - Concrete problem evidence (trace, log, or user report).
   - Observable outcome without prematurely locking implementation details.
   - Explicit non-goals / constraints (e.g., `minSdk 23`, no forbidden permissions, MIT attribution).
   - Honest `Open questions` list.
4. Review the draft with the originator and fix any misunderstandings before setting `Status: approved` and entering Stage 2 (`android-design-spec`).
