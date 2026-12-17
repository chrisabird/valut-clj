# Spec: Fix all-sets screen fn-object leak and missing set icons

## Goal
Render the all-sets screen with a clean `scroll-panel` wrapper (no leaked `filter` fn object) and make set icons actually appear, by backfilling `icon_svg_uri` data and warning on legacy migrations that lack it.

## Why
The all-sets screen (and every screen using `scroll-panel`) prints `clojure.core$filter$fn__5977@…` above its table because a bare `(remove nil?)` form leaked into the panel's hiccup children; and set icons never show because the `sets` tables in the active DBs have zero rows (or rows copied from a legacy DB with no `icon_svg_uri` column), so the `(when icon-svg-uri …)` guard in `views/sets.clj` renders nothing, silently.

## Inputs
- Bug 1: a hiccup vector rendered through `views/scroll-panel`, e.g. `(views/scroll-panel {} [:table …])` — reproduced in the REPL as `(str (h/html {:mode :html} [:div {:class "x"} (remove nil?) [:table]]))` → `"<div class=\"x\">clojure.core$filter$fn__5977@…<table></table></div>"`.
- Bug 2: a SQLite DB whose `sets` table has no `icon_svg_uri` value — e.g. `SELECT COUNT(*) FROM sets` → `0` in both `data/vault.db` and `projects/web/data/vault.db`; a legacy DB without the `icon_svg_uri` column feeding `legacy/migrate!`.

## Outputs
- Bug 1: panel HTML of the form `"<div class=\"overflow-x-auto rounded-box border border-base-300\"><table …></table></div>"` — the table tag directly after the opening div, no fn-object text.
- Bug 2: `SELECT COUNT(*) FROM sets WHERE icon_svg_uri IS NOT NULL` > 0 in the active DB after the sets import runs; and `legacy/migrate!` printing a warning line when the source `sets` table lacks `icon_svg_uri`.

## Behaviour
- `scroll-panel` in `components/web-ui/src/vault/web_ui/views/tables.clj` drops the stray bare `(remove nil?)` child; the `[:div …]`'s children are just `content`.
- A regression test in `projects/web/test/vault/web_ui/interface_test.clj` asserts the rendered scroll-panel HTML contains neither `filter$fn` nor `#object`, and that `<table` follows the panel's opening `<div …>` tag directly.
- Run the sets import (`vault.scryfall.components.import/import-sets!`, reachable via the Update screen) against the active DB to populate `icon_svg_uri` from Scryfall's `/sets` API.
- `migrate!` in `components/db/src/vault/db/legacy.clj` prints a warning when the source `sets` table has no `icon_svg_uri` column, so NULL icons in a migrated DB are diagnosable.
- `components/vault-web/src/vault/vault_web/views/sets.clj` is NOT changed; neither is the `all-sets` query or the route.

## Edge cases
- Empty `sets` (import never run / no rows): screen still shows "No sets match." — unchanged behaviour.
- Row with `icon_svg_uri` NULL: no `<img>` element is emitted (`views/sets.clj:15` guard) — unchanged, intentional.
- Legacy source that has `icon_svg_uri`: no warning is printed; migration proceeds as before.
- `scroll-panel` called with zero or multiple content forms (as `table` at `tables.clj:63` does): both now render correctly as children.

## Errors
- Sets import hits the network (https://api.scryfall.com/sets): a transport failure surfaces as the existing `http-get` exception path from the Update screen — no new error handling added.
- `legacy/migrate!` on an incompatible source: `verify!` still throws `:not-compatible` as before; the new icon warning only applies to compatible sources missing the column.
- Malformed hiccup elsewhere: unaffected — only this one form changes.

## Out of scope
- Changing `views/sets.clj`, the `all-sets` query, routes, or the icon `<img>` markup.
- Adding an offline fallback or icon proxy for Scryfall URIs.
- Backfilling `cards.image_url` or any other table's images.
- Restructuring the `scroll-panel` API (opts, fragment handling beyond this fix).

## Files touched
- `components/web-ui/src/vault/web_ui/views/tables.clj` (existing)
- `projects/web/test/vault/web_ui/interface_test.clj` (existing)
- `components/db/src/vault/db/legacy.clj` (existing)

## How we verify
- `clj-kondo --lint components/web-ui/src/vault/web_ui/views/tables.clj components/db/src/vault/db/legacy.clj projects/web/test/vault/web_ui/interface_test.clj` — pass means no findings/warnings.
- Run the web-ui test namespace: `cd projects/web && clojure -M:test` filtered to the `vault.web-ui.interface-test` namespace (kaocha) — pass means all assertions green, including the new no-`filter$fn`/no-`#object` scroll-panel regression test.
- REPL check after the fix: `(str (h/html {:mode :html} (views/scroll-panel {} [:table])))` contains `<div class="overflow-x-auto…"><table` with no `filter$fn` between them.
- After the sets import: `SELECT COUNT(*) FROM sets WHERE icon_svg_uri IS NOT NULL` in the active DB returns a number > 0, and the all-sets screen renders `<img src="https://icons.scryfall.com/…"`.

## Assumptions
- ASSUMED: the "active DB" to backfill is the one the running app opens (`data/vault.db` or `projects/web/data/vault.db`, whichever the deployment config points at); both are currently empty of sets.
- ASSUMED: network access to api.scryfall.com is available when the import runs (the Update screen is the intended trigger).
- ASSUMED: the user's reported `filter$fn__5977` string is the same class of leak reproduced here as `clojure.core$filter$fn__<n>@<hash>` — the exact number/hash varies per JVM session.
- ASSUMED: the legacy-migrate warning is a printed line (consistent with `migrate!`'s existing `println` row counts), not a log-framework event.
- ASSUMED: no code changes needed in `import.clj`; its `icon_svg_uri` insert/update path is already correct.