# Plan: Support Local / LAN LLM Endpoints

- Spec: [spec.md](./spec.md)
- Status: in-build
- Created: 2026-12-19

## Changed Files

1. `android/app/src/oss/res/xml/network_security_config.xml` (new)
   - Set `<base-config cleartextTrafficPermitted="true">` for `oss` flavor while preserving the existing custom trust anchors (`system`, `isrg_root_x1/x2`, `gts_root_r1..r4`).
2. `android/app/src/main/java/ai/manina/agent/model/LlmClient.kt`
   - Add `isCleartextAllowed(url: String): Boolean` in `LlmClient.companion` and enforce it in `open(url: String)`.
   - Only `https://` or `http://` targeting `localhost`, `127.0.0.1`, `::1`, `*.local`, RFC1918 (`10.0.0.0/8`, `172.16.0.0/12`, `192.168.0.0/16`), or CGNAT/Tailscale (`100.64.0.0/10`) are permitted.
3. `android/app/src/test/java/ai/manina/agent/model/LlmClientCleartextTest.kt` (new)
   - Unit tests covering allowed LAN/local `http://` URLs, allowed `https://` URLs, and rejected public `http://` URLs.

## Verification

- Run `android/tools/verify.sh` (`assembleOssDebug`, `testOssDebugUnitTest`, `scripts/check-public.sh`).

## Sync Log

- (none yet)
