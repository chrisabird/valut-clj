(ns vault.vault-web.vocabulary
  "The vocabularies the routes validate a query string against, ported from
   the original's module-level constants (queries.py): the set page's filter
   choices and axes, the useful cutoffs, and the colour and rarity words the
   sell screen offers.

   Every choice a URL can carry is checked against one of these before it
   reaches a query: an unrecognised filter is dropped, not passed through, so
   a stale or crafted URL widens a screen rather than breaking it. The
   vocabularies live here rather than in the db brick because they describe
   the *pages*, not the data: the queries accept any choice they are given
   and the routes decide what may be given to them."
  (:require [vault.db.queries :as q]))

(def set-filters
  "The three choices each set-page axis offers."
  (set q/set-filters))

(def filter-axes
  "The two independent questions a set listing filters on."
  q/filter-axes)

(def useful-fractions
  "The cutoffs the set page offers, as {key fraction}."
  q/useful-fractions)

(def useful-default
  "The cutoff a request without one gets."
  q/useful-default)

(def color-filters
  "The colour filter's vocabulary, as [code label] pairs. `C` is colourless:
   the screen's name for the empty WUBRG string, not a colour the database
   knows about."
  q/color-filters)

(def color-codes
  "The set of valid colour codes, for dropping an unrecognised one."
  (set (map first q/color-filters)))

(def rarity-order
  "The rarities the sell screen offers and the set page lists in."
  q/rarity-order)

(def page-size
  "One page of a set's printings."
  250)

(def sell-limit
  "The cap on the sell listing, so a collection that grows cannot grow the
   page past what a browser wants to draw. `queries/sell-limit` is the query
   layer's own default; this is the screen's copy of the same rule, and the
   two must agree or the capped flag lies."
  q/sell-limit)

(def search-page-size 50)

(def search-rarities
  ["common" "uncommon" "rare" "mythic"])

(def color-letters
  ["W" "U" "B" "R" "G"])