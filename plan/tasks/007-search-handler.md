# Task 007: filtered+paginated search-handler

## Depends on
006

## Project
vault-clj

## File
components/vault-web/src/vault/vault_web/handlers/screens.clj

## Namespace
vault.vault-web.handlers.screens

## Change
REPLACE the top-level form search-handler.
Tool: clojure_edit, form_identifier search-handler, operation replace

## Exact signature
(defn search-handler [db]) — same shape: returns (fn [request] ...).

## Behaviour
- params = (web-request/params-of request); term = trimmed "q" (unchanged).
- Parse filters: set = trimmed "set" (nil if empty, NOT vocab-validated); type = trimmed "type" (nil if empty); colors = split "colors" param on comma, upper-case, keep only vault.vault-web.vocabulary/color-letters, dedupe; rarity = first-value "rarity", validated against vocabulary/search-rarities else nil.
- total = (q/count-search-cards db term filters) when term is present, else 0.
- pages = (max 1 (ceil total / vocab/search-page-size)); page = clamped parse-int "page" default 1.
- cards = (q/search-cards db term filters vocab/search-page-size page) when term present, else nil.
- Pass to search-views/search-page a map including :filters, :page, :pages, :total alongside existing :user :term :cards keys.
- Follow the module rule: an unrecognised choice widens the screen rather than breaking it — never throw on bad params.

## Example
Input:  GET /app/search?q=light&colors=g,u&rarity=bogus&page=99 with 3 total matches
Output: search-page called with filters {:colors ["G" "U"] :rarity nil ...}, page 1, pages 1, 3 cards.

## Context you need
- Current search-handler source (copy its shape):

```clojure
(defn search-handler
  [db]
  (fn [request]
    (let [params (web-request/params-of request)
          term   (web-request/trimmed params "q")]
      (web-request/html
       (search-views/search-page
        {:user  (user-of request)
         :term  term
         :cards (when (seq term) (q/search-cards db term))}))))
```

- web-request param helpers: trimmed, first-value, values-of, parse-int (components/web-request/src/vault/web_request/params.clj).
- q/count-search-cards + filtered q/search-cards (tasks 003/005); vocab forms from task 001.
- set-handler pagination precedent lines 118-172: pages = (max 1 (int (Math/ceil (/ (double total) vocab/page-size)))), page = (min (max 1 (web-request/parse-int (web-request/first-value params "page") 1)) pages) — but use offset (* (dec page) size), NOT the set page's +1 offset quirk.

## Tools
Call `tool_search` for "clojure" first. Edit with `clojure_edit`. Check with `clojure_eval`. Never use the shell to edit, check or run Clojure.

## Do not
- Do not change any other form in this file.
- Do not edit any other file.
- Do not add libraries.

## Verify
1. `clojure_eval`: (require 'vault.vault-web.handlers.screens :reload)
2. `clojure_eval`: (require '<test-ns from 006> :reload) (clojure.test/run-tests '<test-ns>) — Expect: 0 failures, 0 errors
3. Shell: clj-kondo --lint components/vault-web/src/vault/vault_web/handlers/screens.clj — Expect: no errors

## Done when
Task 006's tests pass and the handler never throws on junk params.