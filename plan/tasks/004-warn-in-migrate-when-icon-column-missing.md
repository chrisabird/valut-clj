# Task 004: Warn in migrate! and copy around a missing source icon column

## Depends on
003

## Project
vault-clj

## File
components/db/src/vault/db/legacy.clj

## Namespace
vault.db.legacy

## Change
Replace the top-level form `migrate!` (legacy.clj:140). Two behavioural
additions, both inside this one form:

1. The per-table column intersection is currently broken: `columns-of` runs
   `PRAGMA table_info(<bare>)` on whatever connection it is given, and SQLite
   PRAGMA ignores schema qualification — so `columns-of target "legacy.sets"`
   reads MAIN's (target's) columns, not the source's. "Intersection" then
   equals every target column, and `SELECT … FROM legacy.<table>` references
   columns the source lacks → `SQLiteException: no such column: icon_svg_uri`
   (verified live in the REPL: with legacy attached, `PRAGMA table_info(sets)`
   on the target connection returns main's six columns including
   icon_svg_uri, while the source file has five). Fix: read source columns
   from a direct connection to the source file, so `cols` is the true
   intersection and the copy skips any column the source lacks — the sets
   copy then omits icon_svg_uri and the target's column stays NULL.
2. Print the warning the task 003 test expects, when the source sets table
   has no icon_svg_uri.

Tool: `clojure_edit`, form_identifier `migrate!`, operation replace.
Content to replace with (exactly this form):

```clojure
(defn migrate!
  "Copy `legacy-path` into `target-jdbc-url`, which must exist and be
   migrated (this migrates it first -- idempotent -- so a fresh target file
   works too). Columns are matched by name, never position: the old database
   stores holdings' notes before its condition columns and the order the
   target's migration emits is irrelevant. Returns the same report as check!,
   plus :copied -- the rows moved, per table."
  [legacy-path target-jdbc-url]
  (verify! legacy-path)
  (let [target (jdbc/get-connection target-jdbc-url)
        ;; The source on its own connection. PRAGMA table_info ignores schema
        ;; qualification, so asking the ATTACHed target connection for
        ;; legacy.<table> silently reads MAIN's columns; only the source's
        ;; own connection reports the source's real columns.
        source (jdbc/get-connection (source-url legacy-path))]
    (try
      ;; Foreign keys on for the same bargain the app makes: the copy is
      ;; ordered, and the cascade rules stay real for whatever lands.
      (jdbc/execute! target ["PRAGMA foreign_keys = ON"])
      ;; The target must carry the schema; migrating it is a no-op when it
      ;; already has every object.
      (migrator/migrate! target)
      ;; A sets table without icon_svg_uri still migrates -- code and name
      ;; are all that is required -- but its sets would then show no icons
      ;; on every screen, so say so rather than leaving it silent.
      (when-not (contains? (columns-of source "sets") "icon_svg_uri")
        (println "warning: the legacy sets table has no icon_svg_uri column; migrated sets will show no icons"))
      ;; The source joins the target's connection as a second schema, so the
      ;; copy is a set of INSERT..SELECT statements inside one transaction --
      ;; rows never cross the JVM as Java objects.
      (jdbc/execute! target ["ATTACH ? AS legacy" (file-of legacy-path)])
      (let [copied (volatile! {})]
        (jdbc/with-transaction [t target {:isolation-level :serializable}]
          (doseq [table copy-order]
            (let [table-name (name table)
                  ;; True intersection, now on both sides' real columns: a
                  ;; column only the target has (icon_svg_uri on an old sets
                  ;; table, condition columns on old holdings) is simply not
                  ;; copied, and stays NULL/DEFAULT in the target.
                  source-cols (columns-of source table-name)
                  target-cols (columns-of target table-name)
                  cols (vec (filter target-cols source-cols))
                  col-sql (str/join ", " cols)
                  source-count (:n (jdbc/execute-one! t
                                     [(str "SELECT COUNT(*) AS n FROM legacy." table-name)]))]
              (jdbc/execute! t [(str "INSERT OR REPLACE INTO main." table-name
                                     " (" col-sql ")"
                                     " SELECT " col-sql " FROM legacy." table-name)])
              (vswap! copied assoc table source-count)
              ;; The report counts what the source held, so a re-run reports
              ;; the same numbers and converges.
              (println (format "%-12s %d rows" table-name source-count)))))
        (merge (check! legacy-path) {:copied @copied}))
      (finally
        (.close source)
        (.close target)))))
```

## Exact signature
(defn migrate!

## Behaviour
- Source columns are read from a direct connection to `legacy-path` (`source-url` turns the path into a jdbc url), not from the ATTACHed target connection — making the per-table `cols` a true intersection.
- A source missing `icon_svg_uri` on sets (or `condition`/`notes` on holdings, etc.) copies only the shared columns; target-only columns stay NULL/DEFAULT instead of the INSERT..SELECT throwing.
- When the source sets table lacks `icon_svg_uri`, prints exactly one line: `warning: the legacy sets table has no icon_svg_uri column; migrated sets will show no icons`.
- Sources with the full schema behave exactly as before (intersection = all columns).
- Incompatible sources still fail in `verify!` before anything opens or prints.
- Return value (check! report + `:copied`) and per-table row-count prints are unchanged; both connections are closed in `finally`.

## Example
Input:  legacy db with sets(code,name,released_at,card_count,set_type), one row ('lea','Alpha'); fresh target file
Output: stdout contains "warning: the legacy sets table has no icon_svg_uri column; migrated sets will show no icons" and the per-table counts; target sets row ('lea','Alpha') present with icon_svg_uri NULL; no exception

## Context you need
- `(source-url [path-or-url])` — private fn in this file (legacy.clj:~53): bare file path becomes `jdbc:sqlite:<path>`; a jdbc url passes through. Used by the new `source` connection.
- `(columns-of [conn table])` — private fn (legacy.clj:~80): runs `PRAGMA table_info(<bare>)` on `conn`, returns a set of column-name strings or nil when the table is absent. NOTE: it cannot see an ATTACHed schema — that is the bug this task fixes by passing the source's own connection.
- `(verify! [path-or-url])` — legacy.clj:128; throws `:not-compatible` first.
- `(file-of [path-or-url])`, `copy-order` = `[:cards :sets :decks :holdings :deck_cards :meta]`, `(check! [path-or-url])` — existing in this file.
- `(migrator/migrate! [conn])` — vault.db.migrator, required at top of file.
- The task 003 test (`a-source-without-icon-svg-uri-warns`, legacy_test.clj) captures stdout with `with-out-str` and matches `#"(?i)icon"`.
- Live-verified facts (REPL, this session): `PRAGMA table_info(sets)` on a target connection with legacy attached returns main's columns; a direct connection to the source file returns the source's real columns; current `migrate!` throws `no such column` on a source missing any target column.

## Tools
Call `tool_search` for "clojure" first. Edit with `clojure_edit`. Check with `clojure_eval`. Never use the shell to edit, check or run Clojure.

## Do not
- Do not change any other form in this file (in particular leave `columns-of`, `check!`, `verify!` alone — check! already reads the source on its own connection and is correct).
- Do not edit any other file.
- Do not add libraries.

## Verify
1. `clojure_eval`: (require 'vault.db.legacy :reload)
2. `clojure_eval`: (clojure.test/run-tests 'vault.db.legacy-test) after (require 'vault.db.legacy-test :reload) — Expect: 0 failures, 0 errors — the task 003 test turns green, and the three existing tests (copies-every-table-intact, re-running-is-a-no-op, an-incompatible-source-is-refused, check-mode-reports-without-writing) stay green because full-schema sources intersect to all columns.
3. Shell: clj-kondo --lint components/db/src/vault/db/legacy.clj — Expect: no errors

## Done when
A legacy source missing icon_svg_uri migrates without throwing, prints the warning, and lands rows with NULL icons; the full legacy-test namespace is green.