# Task 001: Add scroll-panel no-fn-object regression test

## Depends on
none

## Project
vault-clj

## File
projects/web/test/vault/web_ui/interface_test.clj

## Namespace
vault.web-ui.interface-test

## Change
Add the top-level form `deftest scroll-panel-renders-no-fn-object`, inserted after
`a-scroll-panel-is-the-duplicated-wrapper` (which ends at the line closing its
`vault-tablewrap` assertion).
Tool: `clojure_edit`, form_identifier `a-scroll-panel-is-the-duplicated-wrapper`, operation insert_after.
Content to insert (exactly this form):

```clojure
(deftest scroll-panel-renders-no-fn-object
  (let [v (html (views/scroll-panel {} [:table]))]
    (is (not (re-find #"filter\$fn" v))
        "no leaked filter fn object in the panel")
    (is (not (re-find #"#object" v))
        "no object representation in the panel")
    (is (re-find #"border-base-300\"><table" v)
        "the table tag follows the opening div tag directly")))
```

## Exact signature
(deftest scroll-panel-renders-no-fn-object

## Behaviour
- Renders `views/scroll-panel` with one table child through the file's `html` helper.
- Fails while the bug is present: current output is `...border-base-300">clojure.core$filter$fn__<n>@<hash><table ...` — the `filter$fn` regex matches and the `border-base-300"><table` regex does not.
- Passes once task 002 lands: output is `...border-base-300"><table></table></div>`.

## Example
Input:  (views/scroll-panel {} [:table]) rendered via (html ...)
Output: "<div class=\"overflow-x-auto rounded-box border border-base-300\"><table></table></div>"
(fixed state; the test's three `is` assertions hold on this string)

## Context you need
- `(defn- html [v] (str (h/html {:mode :html} v)))` — private helper defined at the top of this test file (line ~13), used by every existing test here.
- `(views/scroll-panel [opts & content])` — `vault.web_ui.interface`, defined at components/web-ui/src/vault/web_ui/interface.clj:145; applies to `views-tables/scroll-panel`.
- Existing anchor test: `(deftest a-scroll-panel-is-the-duplicated-wrapper ...)` at line 248 of this file.
- Requires already present in the ns: `[hiccup2.core :as h]`, `[vault.web_ui.interface :as views]`, `[clojure.test :refer [deftest is testing]]`.

## Tools
Call `tool_search` for "clojure" first. Edit with `clojure_edit`. Check with `clojure_eval`. Never use the shell to edit, check or run Clojure.

## Do not
- Do not change any other form in this file.
- Do not edit any other file.
- Do not add libraries.

## Verify
1. `clojure_eval`: (require 'vault.web-ui.interface-test :reload)
2. (skipped — this task is a deftest)
3. `clojure_eval`: (clojure.test/run-tests 'vault.web-ui.interface-test) — Expect NOW (before task 002): the new test FAILS with "no leaked filter fn object in the panel" (red); after task 002 the whole namespace is 0 failures, 0 errors.
4. Shell: clj-kondo --lint projects/web/test/vault/web_ui/interface_test.clj — Expect: no errors

## Done when
The new deftest exists, is red against the buggy scroll-panel, and turns green after task 002.