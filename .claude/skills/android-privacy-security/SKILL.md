---
name: android-privacy-security
description: Privacy, safety, and security policy for Android oss development and review. Use when touching permissions, capture, API keys, SecureStore, PayGuard, Redactor, logs/traces, or external endpoints.
---
# Android Privacy & Security Policy

Enforce all five guardrails during design, implementation, and PR review:

1. **Forbidden Permissions**
   - Never add `AccessibilityService`, `QUERY_ALL_PACKAGES`, `SYSTEM_ALERT_WINDOW`, `REQUEST_INSTALL_PACKAGES`, background boot/schedule runners, or advertising IDs.
2. **Screen Capture & Protected Content**
   - Screen capture (`MediaProjection`) runs only after explicit per-task user consent and only while a task is active via foreground `TaskService` (with visible Stop control).
   - Protected/black screens (`capture/`) must halt automation and return control to the user; never bypass `FLAG_SECURE`.
3. **Credentials & Sensitive Data**
   - Store API keys and credentials exclusively via Android Keystore (`api/SecureStore.kt`).
   - Never hardcode API keys, tokens, or private endpoints; never log keys, tokens, or raw PII; keep `data/Redactor.kt` active for exported traces/replays.
4. **Irreversible & Payment Actions**
   - Respect `act/PayGuard.kt` and ask-before-acting prompts for payments, sending, deleting, or irreversible approvals; never input lock-screen passcodes.
5. **Safety & Reporting**
   - Preserve in-app AI output reporting and user pause/stop/takeover controls.
