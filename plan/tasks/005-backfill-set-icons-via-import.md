# Task 005: Backfill set icons through the running app's Update screen

## Depends on
001, 002

## Project
vault-clj

## File
none (data action — no file is edited; vault-clj is a single process for UI
and API, so the backfill runs through the running app, not a CLI or a
standalone REPL)

## Namespace
n/a — exercises the existing app path end to end:
`POST /app/update` → `vault.vault-web.handlers.misc/start-update-handler`
(misc.clj:114) → `vault.vault-web.updater/start` (updater.clj:85) →
`scryfall/refresh!` (import.clj:444) → `import-sets!` (import.clj:417), all on
the app's own Hikari datasource.

## Change
No code. Drive the running app's Update screen to run a **Full update**, which
is the app's only path that imports sets (`refresh!` calls `import-sets!`
unless `:prices-only?`/`:skip-sets?`; the two button kinds are "full" and
"prices" — there is no sets-only kind). Steps:

1. Make sure the app is running (`mise run dev:web` — web on 8080). Note
   which DB file it opens: config default is `jdbc:sqlite:data/vault.db`
   (components/config/resources/config.edn), resolved against the process
   working directory (`projects/web/` when started via mise), overridable by
   `DB_URL`. Confirm before verifying.
2. In a browser open `http://127.0.0.1:8080`. While the users table is empty
   the sign-in page renders the sign-up card (first-run bootstrap) — create
   the account, or sign in with the existing one. `/app/*` is behind the
   session guard.
3. Go to `/app/update` and click **Full update** (posts `kind=full`). The
   handler starts a daemon-thread job on the app's datasource; the page
   polls every 3s (`{:kind :refresh :seconds 3}`) and the log ends with a
   "N sets" line from `import-sets!`.
4. Wait for the job to finish (`:ok true` on the page / log lines).

## Exact signature
(defn start-update-handler
  [db]
  (fn [request] … (updater/start db (web-request/first-value (:form-params request) "kind")) …))

## Behaviour
- The upsert at import.clj:432-441 writes every Scryfall set with its
  `icon_svg_uri` from https://api.scryfall.com/sets, on conflict updating via
  `:excluded.icon_svg_uri` — idempotent, one row per code.
- A full update also refreshes cards and prices (the bulk file is part of the
  same `refresh!` run); that is the app's behaviour, accepted here — the
  card upserts are idempotent too.
- After the job, `views/sets.clj`'s `(when icon-svg-uri [:img …])` guard
  emits real `<img src="https://icons.scryfall.com/…">` tags on the all-sets
  screen — no view code changes.
- A refusal (unknown kind / one already running) comes back as a flash on
  `/app/update?saved=refused` — no partial write.

## Example
Input:  POST /app/update with kind=full, on a DB whose sets table is empty
Output: job log ends "… 1148 sets …" (a positive count of sets written); DB now holds one row per set code with non-null icon_svg_uri; all-sets screen renders set icons

## Context you need
- Routes (module.clj:59-61): `["/app/update" {:get (misc/update-handler db) :post (misc/start-update-handler db)}]`.
- `start-update-handler` posts `kind` ("full" | "prices", updater.clj `kinds`) and redirects to `/app/update`; the page shows job status + log and polls.
- `refresh!` (import.clj:444): sets are imported when NOT `:prices-only?` and NOT `:skip-sets?`; `start` passes `:prices-only? (= kind "prices")` — so kind=full imports sets.
- Sign-in/up: `vault.web.handlers.access` — first-run sign-up card while the users table is empty; `/app/*` guarded by the session middleware (router.clj).
- DB file: config.edn `:db :jdbc-url` default `jdbc:sqlite:data/vault.db` (process-CWD-relative; `projects/web/data/vault.db` when started via mise), env `DB_URL` overrides. Both candidate files currently have 0 sets.

## Tools
Call `tool_search` for "clojure" first. No edits are made in this task; use
the browser (or curl with the session cookie + CSRF token) to drive the
running app. Never use the shell to edit, check or run Clojure.

## Do not
- Do not change any file.
- Do not start a standalone REPL or CLI import process — the single running app is the only writer.
- Do not add libraries.

## Verify
1. On the Update page after the job: log contains a "N sets" line and the job finished ok — Expect: a positive N.
2. Shell (read-only DB query against the file the RUNNING app opened, not a Clojure check): `sqlite3 <app-db-path> "SELECT COUNT(*), COUNT(icon_svg_uri) FROM sets;"` — Expect: both numbers equal and > 0 (e.g. `1148|1148`).
3. Browser: `/app/sets` renders set icon images (`<img src="https://icons.scryfall.com/…">`) in the first table column — Expect: icons visible.

## Done when
The app's own DB has a row count equal to its non-null `icon_svg_uri` count, both > 0, and the all-sets screen shows set icons after a full update started from the Update screen.