# Android Continuous Evals

Continuous evals regression-test the files that steer AI agents (`CLAUDE.md`, `android/CLAUDE.md`, `REVIEW.md`, `.claude/skills/`, `.claude/hooks/`).

## Layout

- `cases/*.json` — Prompt + deterministic checks derived from real tasks and post-incident regressions.
- `check.sh` — Validates eval schema and enforces deterministic repository invariants (`--self-test`), or grades a non-interactive `claude -p ... --output-format json` run (`check.sh <case.json> <result.json>`).

## Adding an Eval

1. Every production/CI incident fixed via Stage 6 (`android/maintain/`) should add a permanent regression case under `cases/`.
2. Run `android/evals/check.sh --self-test` locally before committing.
