# Manina AI Android (`oss` flavor)

Secondary-development memory for `android/` under the AI-Native SDLC Playbook (`android/intent/README.md`).

## Commands

- Verify (default inner loop): `android/tools/verify.sh` (auto-selects JDK >= 17, runs `assembleOssDebug`, `testOssDebugUnitTest`, `scripts/check-public.sh`; prints `VERIFY SUCCEEDED: ...`)
- Verify offline: `android/tools/verify.sh --offline`
- Verify with lint: `android/tools/verify.sh --lint` (requires online-cached `androidTest` deps once)
- Full SDLC check: `android/tools/verify.sh --all` (adds hooks test, `android/maintain` unit tests, evals self-test)
- Build / unit tests directly (JDK 17–24 required): `cd android && ./gradlew assembleOssDebug testOssDebugUnitTest`
- Build, install & launch on device (USB/Wireless ADB): `android/tools/deploy.sh` (supports `--connect <ip:port>`, `--pair <ip:port>`, `-s <serial>`, `--no-build`)
- Emulator SimBoard suite: `ANDROID_SERIAL=emulator-5580 android/tools/simtest.sh oss`

## Conventions

- Kotlin `2.2.0`, Jetpack Compose BOM `2025.06.01`, Material 3, `compileSdk = 36`, `targetSdk = 36`.
- Primary target is `oss` flavor (`minSdk = 23`, `BuildConfig.ACCOUNTS = true`, user-supplied model keys); do not break `play` (`minSdk = 24`) compilation.
- Set `vectorDrawables.useSupportLibrary = true`: Compose must read vector XML directly for Android 6 compatibility.
- System prompts live in `prompts/android/*.md`; Gradle copies them via `copyPrompts` into `app/build/generated/promptAssets`.
- Keep Henry Yuan's MIT copyright (`Copyright (c) 2026 Henry Yuan`) and attribution per root `AGENTS.md` / `CLAUDE.md`.

## Architecture

Base package `ai.manina.agent` (`android/app/src/main/java/ai/manina/agent/`):
- `act/`, `run/` — `/act` action parsing, `PayGuard`, `RunLoop`, `Phone` (board & guided mode)
- `board/` — BLE GATT (`BoardLink`, `BoardPicker`, `Pairing`), HID commands, `Pointer`, OTA firmware
- `capture/`, `ocr/` — `MediaProjection` JPEG capture, blank/change detection, bundled ML Kit Chinese/Latin OCR
- `api/`, `model/`, `net/` — OpenAI-compatible & Manina API clients, `LlmBrain`, `SecureStore` (Keystore)
- `data/`, `files/`, `record/` — local run history, `Redactor`, `IntentStore`, `IntentLearner`, local agent files
- `service/`, `entry/`, `share/`, `trial/`, `ui/` — foreground `TaskService`, widgets/tiles, Compose UI, flavor `Attestors`

## Things AI gets wrong

- **JDK 8 default**: Mac shell `JAVA_HOME` may point to Java 8; Gradle 8.14 requires JDK 17–24. Always invoke `android/tools/verify.sh`.
- **Generated prompt assets**: Never edit `android/app/build/generated/promptAssets/`; always edit `prompts/android/*.md`.
- **Forbidden permissions**: Never add `AccessibilityService`, `QUERY_ALL_PACKAGES`, `SYSTEM_ALERT_WINDOW`, or `REQUEST_INSTALL_PACKAGES`.
- **Unrecoverable API errors**: Surface 5xx, quota exhaustion, or content-filter refusals clearly to the user; never retry in a loop or swallow them.
- **Public repo & secrets**: Never run `git add -A`; never commit `keystore.properties`, `*.jks`, `.env`, or iOS store-only files; never `git push` without maintainer approval.

## Verifying your work

- Run `android/tools/verify.sh` (or `--offline` when offline) before reporting any task complete, and paste its literal output (`VERIFY SUCCEEDED: ...`).
- Never skip, relax, or delete a failing test to make a run pass; fix the implementation instead.
- If a change diverges from `android/intent/<slug>/plan.md`, update `plan.md` (`## Sync Log`) in the same commit.
