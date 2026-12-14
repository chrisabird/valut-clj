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

(defn alert
  "DaisyUI's `alert` for a standing fact, a finding or a failure. `:level`
   `:info`, `:warning` or `:error` sets its colour; `:size` `:sm` and
   `:shadow?` complete the standing-alert look."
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

(defn card-actions
  "DaisyUI's `card-actions`, a card's row of actions."
  [opts & content]
  (apply views-detail-parts/card-actions opts content))

(defn card-body
  "DaisyUI's `card-body`, the padded interior of a card."
  [opts & content]
  (apply views-detail-parts/card-body opts content))

(defn card-title
  "DaisyUI's `card-title`, for a card's own heading."
  [opts & content]
  (apply views-detail-parts/card-title opts content))

(defn cell
  "A `td` of a `table-row`."
  [opts & content]
  (apply views-tables/cell opts content))

(defn checkbox-field
  "A labelled checkbox: the box first, the word beside it."
  [opts]
  (views-forms/checkbox-field opts))

(defn dropdown-menu
  "DaisyUI's dropdown as a `<details>`/`<summary>` pair, opening with no
   JavaScript. `:avatar` draws the summary as a circular avatar carrying
   the given initial instead of text; `:label` is its accessible name."
  [opts & content]
  (apply views-navigation/dropdown-menu opts content))

(defn drawer
  "DaisyUI's drawer: `:side` is the rail, `:content` the page beside it."
  [opts]
  (views-navigation/drawer opts))

(defn empty-state
  "A list or a page with nothing to show, in place of its table."
  [opts & content]
  (apply views-feedback/empty-state opts content))

(defn eur
  "Money, with an explicit em dash for 'no published price', so a missing
   Cardmarket price never reads as free."
  [value]
  (views-collecting/eur value))

(defn form-actions
  "A form's submit row: its submit button and a cancel link."
  ([label] (views-forms/form-actions label))
  ([opts label] (views-forms/form-actions opts label)))

(defn input
  "A bare input, for the inline filter controls a toolbar carries."
  [opts]
  (views-forms/input opts))

(defn join
  "A row of joined filter choices, as DaisyUI's `join`."
  [items]
  (views-actions/join items))

(defn link
  "An inline link, drawn as DaisyUI's `link`."
  [opts & content]
  (apply views-actions/link opts content))

(defn mana
  "One mana cost as compact pips: `'{2}{U}{U}'` becomes two spans. A Hiccup
   fragment, so the pips it draws are escaped by the renderer, never parsed."
  [cost]
  (views-collecting/mana cost))

(defn menu
  "DaisyUI's `menu`: a list of items, each an `li` with a link."
  [opts]
  (views-navigation/menu opts))

(defn navbar
  "The top bar: `:start`, `:center` and `:end` in its three zones."
  [opts]
  (views-navigation/navbar opts))

(defn nav-row
  "One drawer nav row: `{:label :href :active?}`."
  [opts]
  (views-navigation/nav-row opts))

(defn page-header
  "A screen's heading and its one action."
  [opts]
  (views-tables/page-header opts))

(defn panel
  "A card with the repeated uppercase heading and its body content."
  [opts & content]
  (apply views-detail-parts/panel opts content))

(defn progress-bar
  "A set's completion: the owned over the total printings, as a bar and its
   percentage. nil when there is no total to measure against."
  [owned total]
  (views-collecting/progress-bar owned total))

(defn rarity-chip
  "A rarity as a small coloured chip: one letter, coloured by the theme's
   rarity colours, with the word as its tooltip."
  [rarity]
  (views-collecting/rarity-chip rarity))

(defn scroll-panel
  "A table's scroll box: `overflow-x-auto rounded-box border border-base-300`."
  [opts & content]
  (apply views-tables/scroll-panel opts content))

(defn select-field
  "A select field: `:options` as `[value label]` pairs or bare values."
  [opts]
  (views-forms/select-field opts))

(defn sidebar
  "The drawer's rail: a `drawer-side` panel with its brand and nav."
  [opts]
  (views-navigation/sidebar opts))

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

(defn tick-pair
  "The no-JS save contract's control pair: a tickbox and its hidden `0`, as a
   vector pair. The classes and the order are a correctness rule."
  [opts]
  (views-forms/tick-pair opts))

(defn toast
  "A toast message, as an out-of-band swap into the page's `#toast-slot`.
   `level` is `:success` or `:error`."
  [level message]
  (views-feedback/toast level message))
