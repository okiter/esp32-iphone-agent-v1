# Intent: Support Local / LAN LLM Endpoints

- Author: randy
- Status: approved
- Created: 2026-12-19
- Scope: android/oss

## Problem

Users running local LLM servers on their LAN (e.g., `http://192.168.31.26:8000/v1`) currently cannot connect directly from the Android app over LAN HTTP. Because `network_security_config.xml` sets `<base-config cleartextTrafficPermitted="false">`, Android blocks cleartext HTTP traffic to private/LAN IP addresses. Users are forced to route traffic through Tailscale or external tunnels, which adds latency and slows down inference.

## Proposed outcome

1. The `oss` flavor allows configuring and calling local/LAN OpenAI-compatible LLM endpoints over `http://` (e.g., `http://192.168.31.26:8000/`, `http://localhost:8000/`, `10.x.x.x`, `172.16-31.x.x`, `192.168.x.x`, `.local` mDNS) without requiring HTTPS or Tailscale.
2. Public internet endpoints remain protected by `cleartextTrafficPermitted="false"` by default (or cleartext is scoped strictly to local/private networks / user-configured local endpoints, to be decided in `spec.md`).
3. Users can easily configure a custom local model endpoint in the app (including optional/empty API key if the local server does not require authentication, and custom base URL + model name).

## Affected users and systems

- `android/app/src/main/res/xml/network_security_config.xml` (and/or `oss` flavor network config)
- `android/app/src/main/java/ai/manina/agent/model/` (`Providers.kt`, `LlmClient.kt`, model config)
- `android/app/src/main/java/ai/manina/agent/ui/` (model / provider configuration UI)
- `android/app/src/test/` (unit tests for URL validation / client behavior)

## Constraints

- Target `oss` flavor (`minSdk 23`, `targetSdk 36`).
- Follow `AGENTS.md` / `android/CLAUDE.md` (MIT attribution, no forbidden permissions, no secret/store leaks).
- Do not break `play` (`minSdk 24`) compilation.
- Keep public/cloud API traffic secure (HTTPS only for public hosts).

## Open questions

- Should cleartext HTTP be permitted for all RFC1918/localhost/mDNS addresses in `oss` flavor, or should `oss` allow user-configured `http://` local URLs more broadly (e.g. custom Tailscale/WireGuard IPs like `100.64.0.0/10`)?
- Does the local model server (e.g., vLLM / Ollama / LM Studio / llama.cpp) require an API key, or should empty API key be allowed in the UI?
