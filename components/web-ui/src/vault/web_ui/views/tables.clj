(ns vault.web_ui.views.tables
  "Tables: a table in a scroll box, its rows and cells, and a page header."
  (:require [clojure.string :as str]))

(defn- cell-classes [{:keys [mono? muted? align]}]
  (str/join " " (remove nil?
                        [(when mono? "font-mono text-xs")
                         (when muted? "text-base-content/70")
                         (case align :end "text-right" :center "text-center" nil)])))

(defn cell
  "A `td`. `:mono?` sets a code in mono, `:muted?` dims it, `:align` `:end` or
   `:center` aligns it."
  [opts & content]
  (into [:td {:class (cell-classes opts)}]
        (remove nil?)
        content))

(defn scroll-panel
  "A table's scroll box: `overflow-x-auto rounded-box border border-base-300`,
   so a wide table scrolls inside its rounded frame. `:max-height` caps the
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
   (remove nil?)
   content])

(defn table
  "A table: `columns` `[{:label :align}]` under `rows`, each a `table-row`.
   `:label` names the table to a screen reader; `:id` identifies it;
   `:size` `:sm` makes it compact; `:nowrap?` keeps every cell on one line.
   `:scroll?` wraps the table in a scroll box, or wrap it yourself with
   `scroll-panel`. A table with no rows draws an empty `tbody`; the screen
   draws an `empty-state` above it."
  [{:keys [columns rows label id size nowrap? scroll? class]}]
  (let [table-el
        [:table
         (cond-> {:class (str/join " "
                                   (remove nil?
                                           ["table"
                                            (when (= :sm size) "table-sm")
                                            (when nowrap? "whitespace-nowrap")
                                            class]))}
           label (assoc :aria-label label)
           id    (assoc :id id))
         [:thead
          [:tr
           (for [column columns]
             [:th {:class (when (= :end (:align column)) "text-right")}
              (:label column)])]]
         [:tbody
          (for [row rows] row)]]]
    (if scroll?
      (scroll-panel {} table-el)
      table-el)))

(defn table-row
  "A `tr` of `cells` for a `table`. `attrs` go on the `tr`."
  [{:keys [attrs]} & cells]
  (into [:tr attrs]
        (remove nil?)
        cells))

(defn page-header
  "A screen's heading and its one action: `:title`, an optional `:subtitle`,
   and `:action-label` with `:action-url` at the right."
  [{:keys [title subtitle action-label action-url]}]
  [:div {:class "flex items-start justify-between gap-4 mb-6"}
   [:div
    [:h1 {:class "font-heading text-2xl font-bold tracking-tight"} title]
    (when subtitle
     [:p {:class "text-sm text-base-content/70 mt-1"} subtitle])]
   (when (and action-label action-url)
    [:a {:href action-url :class "btn btn-primary shrink-0"} action-label])])
