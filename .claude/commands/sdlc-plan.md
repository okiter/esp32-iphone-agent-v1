Enter plan mode to create a Stage 3 implementation plan (`plan.md`) from an approved `intent.md` and `spec.md` in `android/intent/`:

1. Read `android/CLAUDE.md`, `intent.md`, and `spec.md` without modifying source files yet.
2. Produce `plan.md` next to `spec.md` using `android/intent/_template/plan.md`, naming:
   - exact files that will change (code + unit/UI tests),
   - the order of work (for bug fixes, write and confirm the failing test first),
   - risks, potential breakages, and rejected alternatives,
   - concrete proof commands (`android/tools/verify.sh` and targeted checks).
3. Iterate on the plan until an engineer unfamiliar with this session could execute it from `plan.md` alone, then wait for approval before writing code.
