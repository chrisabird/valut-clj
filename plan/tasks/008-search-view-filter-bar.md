# Task 008: filter bar, result count and pager in the search view

## Depends on
007

## Project
vault-clj

## File
components/vault-web/src/vault/vault_web/views/search.clj

## Namespace
vault.vault-web.views.search

## Change
REPLACE the top-level form search-page (add small private helpers in the same insert if needed for the filter bar / pager — they are part of this task).
Tool: clojure_edit, form_identifier search-page, operation replace

## Exact signature
(defn search-page [{:keys [user term cards filters page pages total]}]) — keep accepting the existing keys; new keys optional with safe defaults so other callers (if any) don't break.

## Behaviour
- Keep the GET form to /app/search with the q input; REMOVE the "(capped)" label logic entirely (current search-page shows "(capped)" when count hits 200).
- Add a filter bar: set dropdown (options from the sets the handler/view is given OR a plain text input if no set list is passed — executor: prefer passing set options through from handler if trivial, else text input; document the choice in the PR-style summary), type text input, rarity dropdown (any + vocabulary/search-rarities), color chips W U B R G as checkboxes/links preserving other params (multi-select).
- IMPORTANT hiccup2 trap: write element vectors LITERALLY in the hiccup — a vector bound to a local variable in a content position gets escaped to pr-str and leaks as page text. Named fragments must be spliced, not placed as content locals.
- Result-count line: total matches; pager Prev/Next with "page / pages" only when pages > 1, links carrying q/set/type/colors/rarity + the changed page (pattern: set_detail.clj lines 185-195 url builder + views/button).
- Empty state: when term present and cards empty, show a no-results line.

## Example
Input:  (search-page {:term "light" :cards [fake-card] :filters {:colors ["G" "U"]} :page 2 :pages 3 :total 101})
Output: hiccup containing the q input, color chips with G and U active, "101" count line, Prev and Next links with page carried.

## Context you need
- Current search-page source (lines 7-26): renders a GET form to /app/search with one (views/input {:type "search" :name "q" ...}) and shows "(capped)" when count hits 200 — read the file.
- set_detail.clj set-url (lines 14-21) and pager (185-195: Prev/Next buttons via views/button + url builder merging params).
- views/input and views/button helpers used today.
- views_test.clj fake-card-row helper style for assertions.

## Tools
Call `tool_search` for "clojure" first. Edit with `clojure_edit`. Check with `clojure_eval`. Never use the shell to edit, check or run Clojure.

## Do not
- Do not change any other form in this file.
- Do not edit any other file.
- Do not add libraries.

## Verify
1. `clojure_eval`: (require 'vault.vault-web.views.search :reload)
2. Add/extend the view markup tests (same ns task 006 used or views_test.clj): assert filter bar + pager + count render and NO pr-str leakage (no "meta{" or escaped vectors in output) — clojure.test/run-tests green
3. Shell: clj-kondo --lint components/vault-web/src/vault/vault_web/views/search.clj — Expect: no errors

## Done when
View renders filters + pager, capped label gone, markup tests green.