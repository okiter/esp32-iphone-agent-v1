# Spec: <title>

- Intent: android/intent/YYYY-MM-DD-<slug>/intent.md
- Skills applied: android-design-spec, android-oss-standards, android-privacy-security
- Status: draft
- Reviewed by: <owner>

## Requirements

- Functional requirements mapped back to `intent.md`.
- Non-functional requirements (performance, offline behavior, Android 6–15 compatibility).

## UX & Technical Design

- User flow / Compose UI changes (screens, states, error & empty states).
- Architecture & package changes under `android/app/src/main/java/ai/manina/agent/` (or `src/oss/`).
- Data / settings / prompt changes.

## Security, Privacy & Compliance

- Credential & PII handling (`SecureStore.kt`, redaction, zero secrets in logs/traces).
- Permissions check (confirm zero forbidden Play/privacy permissions added).
- Error surfacing (unrecoverable AI/API failures surfaced clearly, never swallowed or loop-retried).
- MIT attribution & public-repo check (`AGENTS.md`).

## Flagged Concerns & Policy Conflicts

- Explicitly call out any ambiguity, risk, or tension between requirements and policies. Route each item to an owner before Build starts.

## Open Questions Carried Forward

- Questions resolved during design vs remaining open decisions.

## Acceptance Criteria

- Measurable, testable outcomes required before PR approval.
