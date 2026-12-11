(ns vault.web_ui.interface
  "Every view var other bricks may use, through one door. Each forwards to the
   `views` namespace that owns it."
  (:require [vault.web_ui.views.actions :as views-actions]
            [vault.web_ui.views.collecting :as views-collecting]
            [vault.web_ui.views.detail-parts :as views-detail-parts]
            [vault.web_ui.views.feedback :as views-feedback]
            [vault.web_ui.views.forms :as views-forms]
            [vault.web_ui.views.navigation :as views-navigation]
            [vault.web_ui.views.tables :as views-tables]))

(defn eur
  "Money, with an explicit em dash for 'no published price', so a missing
   Cardmarket price never reads as free."
  [value]
  (views-collecting/eur value))

(defn mana
  "One mana cost as compact pips: `'{2}{U}{U}'` becomes two spans. A Hiccup
   fragment, so the pips it draws are escaped by the renderer, never parsed."
  [cost]
  (views-collecting/mana cost))

(defn rarity-chip
  "A rarity as a small coloured chip: one letter, coloured by the theme's
   rarity colours, with the word as its tooltip."
  [rarity]
  (views-collecting/rarity-chip rarity))

(defn progress-bar
  "A set's completion: the owned over the total printings, as a bar and its
   percentage. nil when there is no total to measure against."
  [owned total]
  (views-collecting/progress-bar owned total))

(defn alert
  "DaisyUI's `alert` for a standing fact, a finding or a failure. `:level`
   `:info`, `:warning` or `:error` sets its colour."
  [opts head & body]
  (apply views-feedback/alert opts head body))

(defn breadcrumbs
  "The path to a page below a nav destination."
  [items]
  (views-navigation/breadcrumbs items))

(defn button
  "A button or a link, drawn as DaisyUI's `btn`."
  [opts & content]
  (apply views-actions/button opts content))

(defn card
  "A screen's section, a table's box or a record form."
  [opts & content]
  (apply views-detail-parts/card opts content))

(defn cell
  "A `td` of a `table-row`."
  [opts & content]
  (apply views-tables/cell opts content))

(defn empty-state
  "A list or a page with nothing to show, in place of its table."
  [opts & content]
  (apply views-feedback/empty-state opts content))

(defn form-actions
  "A form's submit row: its submit button and a cancel link."
  ([label] (views-forms/form-actions label))
  ([opts label] (views-forms/form-actions opts label)))

(defn page-header
  "A screen's heading and its one action."
  [opts]
  (views-tables/page-header opts))

(defn select-field
  "A select field: `:options` as `[value label]` pairs or bare values."
  [opts]
  (views-forms/select-field opts))

(defn table
  "Every table: `columns` and `rows`."
  [opts]
  (views-tables/table opts))

(defn table-row
  "A `tr` of `cells` for a `table`."
  [opts & cells]
  (apply views-tables/table-row opts cells))

(defn text-field
  "A one-line form field."
  [opts]
  (views-forms/text-field opts))

(defn textarea-field
  "A multi-line form field."
  [opts]
  (views-forms/textarea-field opts))

(defn toast
  "A toast message, as an out-of-band swap into the page's `#toast-slot`.
   `level` is `:success` or `:error`."
  [level message]
  (views-feedback/toast level message))