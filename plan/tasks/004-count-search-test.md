# Task 004: failing tests for count-search-cards

## Depends on
003

## Project
vault-clj

## File
The same queries test ns as task 002 (executor: confirm the ns path by reading it — the ns containing the deftest added in task 002).

## Namespace
That test ns (confirm by reading the file).

## Change
Add one new deftest for count-search-cards.
Tool: clojure_edit, operation insert_after the deftest added in task 002

## Exact signature
(deftest count-search-cards-test ...) — adapt name if colliding.

## Behaviour
- Count with same filters as search returns the TOTAL matching rows, not the page size (fixture with more matching cards than page-size).
- Filters absent/empty → counts all name matches.
- Each filter narrows the count identically to the row query (set, type prefix, colors AND, rarity).

## Example
Input:  3 cards match term+filters, page-size 2, count called with same filters
Output: 3

## Context you need
- The fixtures/helpers used in task 002's deftest.
- q/search-cards filtered arity from task 003: (search-cards ds term filters page-size page).

## Tools
Call `tool_search` for "clojure" first. Edit with `clojure_edit`. Check with `clojure_eval`. Never use the shell to edit, check or run Clojure.

## Do not
- Do not change any other form in this file.
- Do not edit any other file.
- Do not add libraries.

## Verify
1. `clojure_eval`: (require '<test-ns> :reload) (clojure.test/run-tests '<test-ns>) — Expect: new deftest FAILS red (count-search-cards does not exist yet); pre-existing tests pass
2. Shell: clj-kondo --lint <test file> — Expect: no errors

## Done when
Red for the right reason only.