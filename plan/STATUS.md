# STATUS: Fix all-sets screen fn-object leak and missing set icons

Spec: plan/SPEC.md — approved.

- [x] 001 — Add scroll-panel no-fn-object regression test (RED first) — plan/tasks/001-add-scroll-panel-regression-test.md
- [x] 002 — Remove stray remove-nil? child from scroll-panel (turns 001 green) — plan/tasks/002-fix-scroll-panel-remove-stray-child.md
- [x] 003 — Add legacy migrate! missing-icon warning test (RED first) — plan/tasks/003-add-legacy-icon-warning-test.md
- [x] 004 — Fix migrate! source-column detection (own connection + true intersection) and warn when source sets lacks icon_svg_uri (turns 003 green) — plan/tasks/004-warn-in-migrate-when-icon-column-missing.md
- [x] 005 — Backfill set icons via the running app's Update screen (Full update) against the active DB (data action) — plan/tasks/005-backfill-set-icons-via-import.md

Order rules honoured: test task precedes each implementation; data action last; each task depends only on lower numbers.