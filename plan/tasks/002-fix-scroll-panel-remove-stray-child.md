# Task 002: Remove stray remove-nil? child from scroll-panel

## Depends on
001

## Project
vault-clj

## File
components/web-ui/src/vault/web_ui/views/tables.clj

## Namespace
vault.web_ui.views.tables

## Change
Replace the top-level form `scroll-panel`, deleting the bare `(remove nil?)`
child so the `[:div …]`'s children are just `content` (the explanatory comment
stays).
Tool: `clojure_edit`, form_identifier `scroll-panel`, operation replace.
Content to replace with (exactly this form):

```clojure
(defn scroll-panel
  "A table's scroll box: `overflow-x-auto rounded-box border border-base-300`,
   so a wide table scrolls inside its rounded frame; `:max-height` caps the
   box's height (a Tailwind arbitrary value, e.g. `calc(100vh-250px)`);
   `:class` adds any extra class, such as a project `vault-*` hook."
  [{:keys [max-height class]} & content]
  [:div {:class (str/join " " (remove nil?
                                      [(str "overflow-x-auto"
                                            (when max-height
                                              (str " max-h-[" max-height "]"))
                                            " rounded-box border border-base-300")
                                       class]))}
   ;; The content goes straight in as the panel's children. No fragment
   ;; wrapper: hiccup2 has no fragment tag, so (into [:<>] content) here
   ;; drew a literal `<<>>` element around it.
   content])
```

## Exact signature
(defn scroll-panel

## Behaviour
- The `[:div …]` element vector now has exactly two entries after the tag: the attr map and the `content` seq form — no bare `(remove nil?)`, which hiccup2 evaluated to a fn object and rendered as `clojure.core$filter$fn__…` before the table.
- Callers unchanged: `(views/scroll-panel {} [:table …])`, `views/table`'s internal `(scroll-panel {} table-el)` (line 63), and `card.clj:48` all keep their current call shape.
- Nil children are no longer filtered inside the panel; hiccup2 renders nil children as "" anyway, so visible output is identical once the stray form is gone.

## Example
Input:  (views/scroll-panel {} [:table])   ; via hiccup2.core/html {:mode :html}
Output: "<div class=\"overflow-x-auto rounded-box border border-base-300\"><table></table></div>"

## Context you need
- `(str/join [sep coll])` — clojure.string/str, required as `str` at the top of this file.
- `(remove nil? [x])` — clojure.core, still used inside the attr-map's class join (that one is correct; only the bare child is deleted).
- Caller shape: `interface.clj:145` `(defn scroll-panel [opts & content] (apply views-tables/scroll-panel opts content))`; `tables.clj:63` calls `(scroll-panel {} table-el)`; `views/card.clj:48` calls `(views/scroll-panel {} [:table …])`.

## Tools
Call `tool_search` for "clojure" first. Edit with `clojure_edit`. Check with `clojure_eval`. Never use the shell to edit, check or run Clojure.

## Do not
- Do not change any other form in this file.
- Do not edit any other file.
- Do not add libraries.

## Verify
1. `clojure_eval`: (require 'vault.web_ui.views.tables :reload)
2. `clojure_eval`: (require '[hiccup2.core :as h] '[vault.web_ui.interface :as views]) (str (h/html {:mode :html} (views/scroll-panel {} [:table]))) — Expect: "<div class=\"overflow-x-auto rounded-box border border-base-300\"><table></table></div>"
3. `clojure_eval`: (require 'vault.web-ui.interface-test :reload) (clojure.test/run-tests 'vault.web-ui.interface-test) — Expect: 0 failures, 0 errors (the task 001 test turns green here)
4. Shell: clj-kondo --lint components/web-ui/src/vault/web_ui/views/tables.clj — Expect: no errors

## Done when
The rendered panel contains no `filter$fn`/`#object`, the table tag directly follows the opening div, and the web-ui interface test namespace is fully green.