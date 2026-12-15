# Review instructions

Applies to PRs and agent reviews touching `android/`, `prompts/android/`, `.claude/`, `REVIEW.md`, or Android CI/eval/maintain files.

## Passes

Run three passes and tag each finding with its pass:

- **Bugs**: logic errors, broken edge cases, `minSdk 23` compatibility gaps, swallowed unrecoverable API errors (5xx, quota, content filter), Compose state regressions.
- **Security**: Keystore/PII leaks (`SecureStore.kt`, `Redactor.kt`), hardcoded secrets, forbidden permissions (`AccessibilityService`, `QUERY_ALL_PACKAGES`, `SYSTEM_ALERT_WINDOW`, `REQUEST_INSTALL_PACKAGES`), bypassed `PayGuard` or black-screen stops, store-only iOS file leaks.
- **Compliance**: diff matches the active `android/intent/<slug>/spec.md`, `plan.md` (with `Sync Log` updated on any departure), `android/CLAUDE.md`, and MIT attribution rules in `AGENTS.md`.

## What Important means here

Reserve **Important** for findings that would break runtime behavior on Android 6–15, leak keys/PII/store-only files, violate privacy or permission rules, swallow unrecoverable AI errors, or diverge from an approved `spec.md`/`plan.md` without explanation. Style, wording, and minor refactors are **Nit**.

## Cap the nits

Report at most five nits per review; summarize the rest as a count.

## Feedback loop

- When a review flags a mistake for the second time, add the rule to `android/CLAUDE.md` in the same PR.
- Flag if a code change makes `android/CLAUDE.md` outdated.

## Do not report

- Generated files under `android/app/build/` or `android/build/`.
- Formatting or lint issues already enforced by Gradle/CI.
- Unrelated upstream files outside `android/` unless modified in the PR.
