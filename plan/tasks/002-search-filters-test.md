# Task 002: failing tests for filtered+paginated search query

## Depends on
001

## Project
vault-clj

## File
The existing queries test ns (executor: find it — grep for existing tests calling q/search-cards or cards-in-set under components/db/test; confirm the ns name and its fixture helper by reading the file).

## Namespace
That test ns (confirm by reading the file).

## Change
Add one new deftest (plus fixtures via its existing helpers) covering search-cards filters.
Tool: clojure_edit, operation insert_after an existing deftest

## Exact signature
(deftest search-cards-filters-test ...) — executor adapts the name if it collides.

## Behaviour
Test all of these against the ns's existing in-memory/temp DB fixture:
- Unfiltered term returns all matches (existing ranking preserved: exact first).
- Set filter: only that set's printings.
- Type filter is a case-insensitive PREFIX match on type_line ("creature" matches "Creature — Legendary ..." but NOT "Subtype creature").
- Colors AND semantics: colors ["G" "U"] matches a card with colors "GU" and one with "WUBRG", does NOT match "G" or "" (colorless).
- Rarity filter: exact match; rarity nil/absent means any.
- Combined filters AND together.
- Pagination: limit/offset returns the requested slice; a count function with the same filters returns the total matching rows.

## Example
Input:  fixture with cards [Lightning Bolt (lea, "Instant", R, common), Counterspell (lea, "Instant", U, rare), Light Up (lea, "Instant", W, common), Lightning Strike (a second set code, "Instant", R, uncommon)]; search term "light" with set filter of the first set (lea).
Output: only the two first-set cards named Lightning*.

## Context you need
- q/search-cards ds term (existing 1- and 2-arg arities).
- The fixture helper used by neighbouring query tests (e.g. existing deftests inserting cards into the in-memory/temp DB).
- cards table columns: id, name, set_code, collector_number, type_line, colors, rarity (+ any NOT NULL columns the fixture already sets).
- Confirm exact test-ns path and fixture helpers by reading the test file before writing tests.

## Tools
Call `tool_search` for "clojure" first. Edit with `clojure_edit`. Check with `clojure_eval`. Never use the shell to edit, check or run Clojure.

## Do not
- Do not change any other form in this file.
- Do not edit any other file.
- Do not add libraries.

## Verify
1. `clojure_eval`: (require '<test-ns> :reload) — Expect: loads
2. `clojure_eval`: (clojure.test/run-tests '<test-ns>) — Expect: the new deftest FAILS (red) with errors only about the missing filter arities/behaviour; pre-existing tests still pass
3. Shell: clj-kondo --lint <test file> — Expect: no errors

## Done when
The new deftest is red for the right reasons and all pre-existing tests still pass.