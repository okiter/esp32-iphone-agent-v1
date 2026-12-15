Read the target `intent.md` in `android/intent/` and produce a requirements and design spec for integrating it into the existing Android (`oss` flavor) codebase.

1. Load `.claude/skills/android-design-spec/SKILL.md`, `.claude/skills/android-oss-standards/SKILL.md`, and `.claude/skills/android-privacy-security/SKILL.md` alongside `android/CLAUDE.md`.
2. Apply all standards so the design conforms to `minSdk 23` compatibility, Compose conventions, privacy/security policies, and `AGENTS.md` rules.
3. Document the spec fully as `spec.md` next to `intent.md` using `android/intent/_template/spec.md`, ready to hand to engineering.
4. Describe clearly any `Flagged Concerns & Policy Conflicts`, especially where policies or constraints are in tension.
