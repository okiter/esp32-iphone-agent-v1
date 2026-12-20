# Spec: Support Local / LAN LLM Endpoints

- Intent: [intent.md](./intent.md)
- Status: draft
- Created: 2026-12-19
- Scope: android/oss

## 1. Design Goals

1. Allow `oss` flavor users to configure and call local/LAN OpenAI-compatible LLM endpoints over `http://` (e.g., `http://192.168.31.26:8000/v1`, `http://localhost:8000/v1`, `http://10.0.0.5:11434/v1`, `http://myserver.local:8000/v1`).
2. Keep `play` flavor unchanged (`cleartextTrafficPermitted="false"` in `main/res/xml/network_security_config.xml`).
3. Enforce application-level cleartext guard: even though `oss` flavor's `network_security_config.xml` must set `cleartextTrafficPermitted="true"` (because Android's XML config does not support CIDR ranges like `192.168.0.0/16`), `LlmClient` / URL validation will only permit `http://` for local/private hosts (`localhost`, `127.0.0.1`, `::1`, `*.local`, RFC1918 `10.0.0.0/8`, `172.16.0.0/12`, `192.168.0.0/16`, and CGNAT/Tailscale `100.64.0.0/10`), rejecting `http://` for public internet hosts with a clear error message.

## 2. Technical & UX Details

### 2.1 Network Security Config (`oss` flavor only)
- Add `android/app/src/oss/res/xml/network_security_config.xml` with `<base-config cleartextTrafficPermitted="true">` and the same `<trust-anchors>` (system + ISRG X1/X2 + GTS R1-R4) as `main/res/xml/network_security_config.xml`.
- `main/res/xml/network_security_config.xml` remains `cleartextTrafficPermitted="false"` so `play` flavor is unaffected.

### 2.2 Application-Level Cleartext Guard
- Add a small helper (e.g. `LocalEndpointGuard` or `isCleartextAllowed(url: String)` in `ai.manina.agent.model`) that checks:
  - `https://` -> always allowed.
  - `http://` -> allowed only when host is:
    - `localhost`, `127.0.0.1`, `::1`, or ends with `.local`
    - IPv4 in `10.0.0.0/8`, `172.16.0.0/12`, `192.168.0.0/16`, or `100.64.0.0/10` (Tailscale/CGNAT)
  - Any other `http://` host -> rejected before opening a connection, surfacing a clear error telling the user to use `https://` for public endpoints.

### 2.3 UI & Configuration
- `Provider.Others` already supports custom `baseUrl` and optional `apiKey` (`Providers.kt:128`).
- In `SettingsModel.kt`, `FieldRow` for `Provider.Others` `baseUrl` currently uses placeholder `"https://…/v1"`; we can keep it or update it to `"https://…/v1 or http://192.168.x.x:8000/v1"` if helpful, without breaking existing strings.

## 3. Verification Plan
- Unit tests in `android/app/src/test/java/ai/manina/agent/model/` verifying `isCleartextAllowed` for:
  - `http://192.168.31.26:8000/v1` (allowed)
  - `http://10.0.0.1:8000/v1`, `http://172.16.0.1:8000/v1`, `http://100.64.0.1:8000/v1` (allowed)
  - `http://localhost:8000/v1`, `http://127.0.0.1:8000/v1`, `http://macbook.local:8000/v1` (allowed)
  - `http://api.openai.com/v1`, `http://8.8.8.8:8000/v1` (rejected)
  - `https://api.openai.com/v1` (allowed)
- Run `android/tools/verify.sh` (and verify `play` flavor still compiles if needed).
