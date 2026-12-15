---
name: android-oss-standards
description: Engineering standards for the Android oss flavor (ai.manina.agent). Use when designing, implementing, or reviewing changes to android/, prompts/android/, or android/tools/.
---
# Android OSS Engineering Standards

Apply these standards to every `android/` change:

1. **Flavor & Compatibility (`oss` primary, `play` intact)**
   - `oss` supports `minSdk 23` (Android 6.0+) through `targetSdk 36`; never use API > 23 symbols without `@RequiresApi` / `Build.VERSION.SDK_INT` guards.
   - Keep `vectorDrawables.useSupportLibrary = true` assumptions intact (no PNG-only assumptions for vector icons on API < 24).
   - Keep `oss` (`src/oss/`) and `play` (`src/play/`) flavor boundaries clean (`BuildConfig.ACCOUNTS = true` for `oss`).
2. **UI & Architecture**
   - Use Jetpack Compose Material 3 (`ui/`) and existing state/repository patterns (`data/`, `run/`, `board/`, `api/`).
   - Edit prompts only in `prompts/android/*.md`, never in `android/app/build/generated/promptAssets/`.
3. **Failure Handling (`CLAUDE.md`)**
   - Never swallow unrecoverable AI/API errors (5xx, quota exhausted, content-filter refusal, network auth failure) or retry them in a blind loop. Surface cause and next step in the user's language.
4. **Tests & Verification**
   - Write or update unit tests under `android/app/src/test/` (and `androidTest` when UI/SimBoard behavior changes).
   - Run `android/tools/verify.sh` before reporting work done.
5. **Attribution & Public Repo (`AGENTS.md`)**
   - Preserve `Copyright (c) 2026 Henry Yuan` and MIT attribution; never stage `keystore.properties`, `*.jks`, `.env`, or iOS store-only files.
