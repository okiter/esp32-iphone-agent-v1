# Android AI-Native SDLC Artifact Home

This directory is the version-controlled source of truth for secondary development of `android/` (`oss` flavor, `ai.manina.agent`), following [The AI-Native SDLC Playbook](https://claude.com/resources/articles/the-ai-native-sdlc-playbook).

## The Six-Stage Closed Loop

Every change moves through committed artifacts rather than informal handoffs:

1. **Plan (`intent.md`)**: Capture problem, desired outcome, affected systems, constraints, and open questions in the originator's own words.
2. **Design (`spec.md`)**: Compress requirements and technical/UX design into one session constrained by `.claude/skills/` (`android-oss-standards`, `android-privacy-security`), flagging policy conflicts explicitly.
3. **Build (`plan.md` -> code + tests)**: Produce an inspectable implementation plan naming changed files, order of work, risks, and proof before editing code. Sync `plan.md` in the same commit if implementation diverges.
4. **Test (`android/tools/verify.sh` + `android/evals/`)**: Every session verifies its own work locally via single-command verification (`assembleOssDebug` + `testOssDebugUnitTest` + public check) and protects agent steering files with continuous evals.
5. **Deploy (`REVIEW.md` + hooks + CI)**: Automated 3-pass PR review (`Bugs`, `Security`, `Compliance` against `spec.md` & `plan.md`), deterministic `PreToolUse` approval gates, and human sign-off before push/release.
6. **Maintain (`android/maintain/`)**: Deterministic control-band monitoring (`bands.yaml` + `detect_breach.py`) turns regressions into a new `intent.md` and permanent eval case.

## Directory & Status Conventions

- One folder per change: `android/intent/YYYY-MM-DD-<slug>/`
  - `intent.md` — Stage 1 artifact
  - `spec.md` — Stage 2 artifact
  - `plan.md` — Stage 3 artifact
- Status lifecycle: `draft` -> `approved` -> `in-design` -> `in-build` -> `shipped` (or `rejected`).
- **Source of truth**: This repository is the authoritative record. All artifacts and review findings live in git history.

## Playbook Metrics

- **Stage 1 (Plan)**: Time from first conversation to `intent.md` commit; survival rate into Stage 2; post-`spec.md` edits to `intent.md`.
- **Stage 2 (Design)**: Elapsed time from `intent.md` to `spec.md`; spec rework commits after `plan.md`.
- **Stage 3 (Build)**: First-pass merge rate; rework cycles; diff fidelity against `plan.md`.
- **Stage 4 (Test)**: First-pass CI success rate; eval pass rate over time.
- **Stage 5 (Deploy)**: Time to first review; pre-merge defects vs escaped incidents.
- **Stage 6 (Maintain)**: Time from control-band breach to `intent.md` triage; repeat incident rate.
