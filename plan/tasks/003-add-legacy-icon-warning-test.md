# Task 003: Add legacy migrate! missing-icon warning test

## Depends on
none

## Project
vault-clj

## File
components/db/test/vault/db/legacy_test.clj

## Namespace
vault.db.legacy-test

## Change
Add the top-level form `deftest a-source-without-icon-svg-uri-warns`, inserted
after the existing `deftest an-incompatible-source-is-refused` (line 168).
Tool: `clojure_edit`, form_identifier `an-incompatible-source-is-refused`, operation insert_after.
Content to insert (exactly this form):

```clojure
(deftest a-source-without-icon-svg-uri-warns
  (testing "a legacy sets table with no icon_svg_uri column still migrates, with a printed warning"
    (let [path (.getAbsolutePath (java.io.File/createTempFile "vault-legacy" ".db"))
          _    (.delete (java.io.File. path))
          src  (jdbc/get-connection (str "jdbc:sqlite:" path))]
      (try
        ;; The old schema spelling minus icon_svg_uri: still compatible,
        ;; required-columns for :sets is only #{"code" "name"}.
        (doseq [ddl legacy-ddl
                :let [ddl (str/replace ddl "set_type TEXT, icon_svg_uri TEXT)"
                                       "set_type TEXT)")]]
          (jdbc/execute! src [ddl]))
        (jdbc/execute! src ["INSERT INTO sets (code, name) VALUES ('lea', 'Alpha')"])
        (let [target (.getAbsolutePath (java.io.File/createTempFile "vault-target" ".db"))
              _      (.delete (java.io.File. target))
              out    (with-out-str (legacy/migrate! path (str "jdbc:sqlite:" target)))]
          (is (re-find #"(?i)icon" out)
              "the migration prints a warning about the missing icon column"))
        (finally
          (.close src)
          (doseq [p [path (str path "-wal") (str path "-shm")]]
            (.delete (java.io.File. p))))))))
```

One note on the `str/replace`: `legacy-ddl`'s sets entry ends `... set_type TEXT, icon_svg_uri TEXT)` (legacy_test.clj:32-34) — the replace swaps that exact tail for `set_type TEXT)`, leaving valid SQL with no duplicate column. Only the sets entry contains the substring, so the other five DDL strings pass through unchanged.

## Exact signature
(deftest a-source-without-icon-svg-uri-warns

## Behaviour
- Builds a legacy DB from the file's existing `legacy-ddl` with `icon_svg_uri` stripped from the sets table.
- `verify!` inside `migrate!` must pass (required `:sets` columns are `#{"code" "name"}`).
- Runs `legacy/migrate!` capturing stdout, asserts the output matches `#"(?i)icon"`.
- Red until task 004 lands (no warning exists yet); green after.

## Example
Input:  legacy sqlite file, sets table `(code, name, released_at, card_count, set_type)`, one row ('lea','Alpha'); target: fresh temp db file
Output: migrate! prints a line matching `#"(?i)icon"` (the warning text task 004 defines: "warning: the legacy sets table has no icon_svg_uri column; migrated sets will show no icons")

## Context you need
- `legacy-ddl` — private vector of six CREATE TABLE strings at the top of this test file (line ~22); the sets entry is `["CREATE TABLE sets (\n    code TEXT PRIMARY KEY, name TEXT NOT NULL, released_at TEXT,\n    card_count INTEGER, set_type TEXT, icon_svg_uri TEXT)"...]`.
- `str/replace [s match replacement]` — clojure.string/str, required in this ns.
- `(legacy/migrate! [legacy-path target-jdbc-url])` — components/db/src/vault/db/legacy.clj:140; returns a check!-style report; prints per-table `println` counts (the warning follows that pattern).
- Temp-file cleanup precedent used throughout this repo: `(doseq [p [path (str path "-wal") (str path "-shm")]] (.delete (java.io.File. p)))`.
- Requires already present in the ns: `next.jdbc`, `clojure.string :as str`, `vault.db.legacy :as legacy`, `clojure.test :refer [deftest is testing]`.

## Tools
Call `tool_search` for "clojure" first. Edit with `clojure_edit`. Check with `clojure_eval`. Never use the shell to edit, check or run Clojure.

## Do not
- Do not change any other form in this file.
- Do not edit any other file.
- Do not add libraries.

## Verify
1. `clojure_eval`: (require 'vault.db.legacy-test :reload)
2. (skipped — this task is a deftest)
3. `clojure_eval`: (clojure.test/run-tests 'vault.db.legacy-test) — Expect NOW (before task 004): this new test FAILS ("the migration prints a warning about the missing icon column"), the existing tests green; after task 004: 0 failures, 0 errors.
4. Shell: clj-kondo --lint components/db/test/vault/db/legacy_test.clj — Expect: no errors

## Done when
The new deftest exists, is red against current migrate!, and turns green after task 004.