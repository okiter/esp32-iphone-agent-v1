Run a Stage 5 three-pass code review using `REVIEW.md`:

1. Read `REVIEW.md`, `android/CLAUDE.md`, `AGENTS.md`, and the active `android/intent/<slug>/spec.md` and `plan.md` (if present).
2. Inspect `git diff` and changed files across three passes:
   - **Bugs**: logic errors, edge cases, `minSdk 23` compatibility, swallowed API errors, regressions.
   - **Security**: Keystore/PII leaks, forbidden permissions, bypassed PayGuard or black-screen guards, secrets in diff.
   - **Compliance**: adherence to `spec.md`, `plan.md` (including `Sync Log` if implementation diverged), `android/CLAUDE.md`, and `AGENTS.md`.
3. Tag every finding with its pass and severity (`Important` vs `Nit`, capping Nits at 5 with total count).
4. Flag any mistake occurring a second time that should be added to `android/CLAUDE.md`, or any stale entry in `android/CLAUDE.md`.
