---
name: android-design-spec
description: Produce a Stage 2 requirements and technical/UX spec.md from an approved intent.md. Use whenever moving an Android intent into Design, applying android-oss-standards and android-privacy-security.
---
# Android Design Spec (Stage 2: Design)

Compress requirements and technical/UX design into a single session, applying engineering and privacy/security policies up front rather than discovering violations at PR review.

## Procedure

1. Read the target `android/intent/YYYY-MM-DD-<slug>/intent.md`, `android/CLAUDE.md`, `android-oss-standards`, and `android-privacy-security`.
2. Inspect only the relevant Android packages under `android/app/src/main/java/ai/manina/agent/` and `prompts/android/` needed to ground the design.
3. Create `android/intent/YYYY-MM-DD-<slug>/spec.md` from `android/intent/_template/spec.md`:
   - Map every requirement back to `intent.md`.
   - Specify Compose UI states (normal, loading, empty, unrecoverable error), package/file touchpoints, and `oss` flavor compatibility (`minSdk 23`).
   - Verify privacy/security invariants (`SecureStore`, `Redactor`, `PayGuard`, per-run `MediaProjection` consent, black-screen stop, zero forbidden permissions).
   - Explicitly list **Flagged Concerns & Policy Conflicts** where policies collide or risks need owner sign-off.
   - Define measurable **Acceptance Criteria** for Stage 3 (`plan.md`) and Stage 4 (`verify.sh` / tests).
4. Resolve flagged concerns with the owner before marking `spec.md` `approved` and moving to Stage 3 Plan Mode.
