(ns vault.web_ui.views.tables
  "Tables: a table in a card, its rows and cells, and a page header."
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

(defn table
  "Every table, in a scroll box: `columns` `[{:label :align}]` under `rows`,
   each a `table-row`. `:label` names the table to a screen reader. A table
   with no rows draws an empty `tbody`; the screen draws an `empty-state`
   above it."
  [{:keys [columns rows label id]}]
  [:div {:class "overflow-x-auto"}
   [:table (cond-> {:class "table"}
             label (assoc :aria-label label)
             id    (assoc :id id))
    [:thead
     [:tr
      (for [column columns]
        [:th {:class (when (= :end (:align column)) "text-right")}
         (:label column)])]]
    [:tbody
     (for [row rows] row)]]])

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