# Task 006: failing tests for search-handler filter parsing and pagination

## Depends on
005

## Project
vault-clj

## File
The vault-web handler or view test ns that covers screens (executor: grep components/vault-web/test for existing handler tests — e.g. anything exercising set-handler params or views_test.clj helpers; confirm ns + fixture approach by reading).

## Namespace
That test ns (confirm by reading the file).

## Change
Add new deftest(s) (one for param parsing/validation, one for handler output shape if a handler-level fixture exists; otherwise fold into one deftest).
Tool: clojure_edit, operation insert_after an existing deftest

## Exact signature
(deftest search-handler-filters-test ...) — adapt if colliding.

## Behaviour
Test the NEW search-handler contract (task 007 will implement it):
- Reads params q, set, type, colors (comma-split), rarity, page.
- Rarity validated against vocabulary/search-rarities; invalid → nil (any).
- Colors: split on comma, keep only W U B R G, dedupe, drop empties; "g,u" → ["G" "U"]; "" → [].
- Type trimmed; empty → nil.
- Page: parse-int default 1, clamped to [1 pages] where pages comes from the count query and vocab/search-page-size.
- When q is empty/nil: no query runs, cards nil (existing behaviour preserved).
- Link params for the pager carry q, set, type, colors, rarity.

## Example
Input:  request with query-params {"q" "light" "colors" "g,u" "rarity" "bogus" "page" "99"} and 3 total matches
Output: filters {:colors ["G" "U"] :rarity nil}, page clamped to 1.

## Context you need
- web-request/params-of, web-request/trimmed, web-request/first-value, web-request/parse-int (components/web-request/src/vault/web_request/params.clj).
- vocabulary/search-rarities, search-page-size (task 001).
- The handler-test fixture style found by reading existing tests.

## Tools
Call `tool_search` for "clojure" first. Edit with `clojure_edit`. Check with `clojure_eval`. Never use the shell to edit, check or run Clojure.

## Do not
- Do not change any other form in this file.
- Do not edit any other file.
- Do not add libraries.

## Verify
1. `clojure_eval`: (require '<test-ns> :reload) (clojure.test/run-tests '<test-ns>) — Expect: new deftest(s) red; pre-existing tests pass
2. Shell: clj-kondo --lint <test file> — Expect: no errors

## Done when
Red for the right reasons only.