# Task 003: filtered+paginated search-cards query

## Depends on
002

## Project
vault-clj

## File
components/db/src/vault/db/queries.clj

## Namespace
vault.db.queries

## Change
REPLACE the top-level form search-cards with a filtered, paginated version keeping the 1- and 2-arg arities working for existing callers.
Tool: clojure_edit, form_identifier search-cards, operation replace

## Exact signature
(defn search-cards [ds term filters page-size page]) — plus keep arities ([ds term] and ([ds term limit]) delegating with no filters, search-limit, page 1) so existing callers (search-handler today) keep working until task 006 wires it.

## Behaviour
- filters is a map {:set <code-or-nil> :type <text-or-nil> :colors <vector-of-letters-or-empty> :rarity <string-or-nil>}; nil/empty entries contribute no clause.
- Name clause unchanged: LIKE %term% NOCASE with the existing ranking ORDER BY (exact → prefix → substring, then name, released_at DESC).
- Set clause: AND c.set_code = ?
- Type clause: AND COALESCE(c.type_line, '') LIKE ? COLLATE NOCASE with param (str type "%") — prefix match, same pattern as not-basic-sql.
- Colors clause (AND semantics): for each selected letter, AND c.colors LIKE '%' || ? || '%' — one bound param per letter; empty vector contributes nothing.
- Rarity clause: AND c.rarity = ?
- LIMIT ? OFFSET ? with offset (* (dec page) page-size); page is 1-based.

## Example
Input:  (q/search-cards db "light" {:set "lea" :colors ["R"] :rarity "common"} 50 1)
Output: only lea printings named like %light% whose colors contains R and rarity is common.

## Context you need
- Private card-select-sql (card rows incl. set_code, type_line, colors, rarity, holdings counts) and private select-rows ds sql params — read them in the file.
- Existing search-cards source (keep its WHERE name clause and ORDER BY verbatim):

```clojure
(defn search-cards
  "Name search. Exact matches first, then prefix, then substring."
  ([ds term] (search-cards ds term search-limit))
  ([ds term limit]
   (select-rows ds
               (str card-select-sql
                    " WHERE c.name LIKE ? COLLATE NOCASE
                      ORDER BY CASE WHEN c.name = ? COLLATE NOCASE THEN 0
                                    WHEN c.name LIKE ? COLLATE NOCASE THEN 1
                                    ELSE 2 END,
                           c.name, c.released_at DESC
                      LIMIT ?")
               [(str "%" term "%") term (str "%" term "%") limit])))
```

- search-limit = 200. Prefix-match precedent: not-basic-sql uses COALESCE(c.type_line, '') NOT LIKE 'Basic%'.

## Tools
Call `tool_search` for "clojure" first. Edit with `clojure_edit`. Check with `clojure_eval`. Never use the shell to edit, check or run Clojure.

## Do not
- Do not change any other form in this file (including card-select-sql, select-rows, or any other form).
- Do not edit any other file.
- Do not add libraries.

## Verify
1. `clojure_eval`: (require 'vault.db.queries :reload)
2. `clojure_eval`: (require '<test-ns from task 002> :reload) (clojure.test/run-tests '<test-ns>) — Expect: 0 failures, 0 errors (task 002's deftest now green)
3. Shell: clj-kondo --lint components/db/src/vault/db/queries.clj — Expect: no errors

## Done when
Task 002's tests pass and the old arities still work.