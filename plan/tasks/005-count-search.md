# Task 005: count-search-cards query

## Depends on
004

## Project
vault-clj

## File
components/db/src/vault/db/queries.clj

## Namespace
vault.db.queries

## Change
ADD the top-level form count-search-cards immediately after search-cards.
Tool: clojure_edit, operation insert_after search-cards

## Exact signature
(defn count-search-cards [ds term filters])

## Behaviour
- COUNT(*) over the SAME name clause and filter clauses as search-cards (factor the WHERE-building into the new form or a private helper adjacent to it — do NOT modify card-select-sql or other existing forms; if you add a private helper it is part of this task's insert).
- No ORDER BY, no LIMIT.
- Returns a plain integer (read the COUNT column, same row-opts style as count-cards-in-set: alias AS count and read by name).

## Example
Input:  (q/count-search-cards db "light" {:set "lea"})
Output: integer count of lea cards whose name LIKE %light%.

## Context you need
- count-cards-in-set (COUNT precedent, "SELECT COUNT(*) AS count FROM cards c ...").
- The filter-clause building from task 003's search-cards replacement.

## Tools
Call `tool_search` for "clojure" first. Edit with `clojure_edit`. Check with `clojure_eval`. Never use the shell to edit, check or run Clojure.

## Do not
- Do not change any other form in this file.
- Do not edit any other file.
- Do not add libraries.

## Verify
1. `clojure_eval`: (require 'vault.db.queries :reload)
2. `clojure_eval`: (require '<test-ns> :reload) (clojure.test/run-tests '<test-ns>) — Expect: 0 failures, 0 errors (task 004 green)
3. Shell: clj-kondo --lint components/db/src/vault/db/queries.clj — Expect: no errors

## Done when
Task 004's tests pass.