# Task 001: add search filter vocabularies and page size to vocabulary

## Depends on
none

## Project
vault-clj

## File
components/vault-web/src/vault/vault_web/vocabulary.clj

## Namespace
vault.vault-web.vocabulary

## Change
Add new top-level defs for the search page (do not modify existing defs).
Tool: clojure_edit, operation insert_after the last existing def (or append at end of ns — executor picks the safest insertion after reading the file)

## Exact signature
(def search-page-size 50)

## Behaviour
- Add: (def search-page-size 50) — page size for /app/search results only; the set page keeps vocab/page-size 250.
- Add: (def search-rarities ["common" "uncommon" "rare" "mythic"]) — the rarity dropdown vocabulary, lowercase, matching cards.rarity values.
- Add: (def color-letters ["W" "U" "B" "R" "G"]) — the color chip vocabulary, in color-identity order.

## Example
Input:  (require 'vault.vault-web.vocabulary :reload) vocabulary/search-page-size
Output: 50

## Context you need
Existing defs in the file: page-size (250), useful-fractions, set-filters — read the file; do not touch them.

## Tools
Call `tool_search` for "clojure" first. Edit with `clojure_edit`. Check with `clojure_eval`. Never use the shell to edit, check or run Clojure.

## Do not
- Do not change any other form in this file.
- Do not edit any other file.
- Do not add libraries.

## Verify
1. `clojure_eval`: (require 'vault.vault-web.vocabulary :reload)
2. `clojure_eval`: [vault.vault-web.vocabulary/search-page-size vault.vault-web.vocabulary/search-rarities vault.vault-web.vocabulary/color-letters] — Expect: [50 ["common" "uncommon" "rare" "mythic"] ["W" "U" "B" "R" "G"]]
3. Shell: clj-kondo --lint components/vault-web/src/vault/vault_web/vocabulary.clj — Expect: no errors

## Done when
The three new defs load and lint clean, existing defs unchanged.