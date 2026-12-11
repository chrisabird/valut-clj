(ns vault.vault-web.views.stats
  "The stats screen: the database report - size, counts, priced share, and
   the import timestamps - in the same page shell as every other screen.

   The numbers come from the report map `vault.db.stats/print-stats` returns,
   the same one the CLI prints. A database with no tables yet (migrated but
   never imported) is an empty state, not a table of zeros: the screen says
   nothing is here rather than implying the collection was emptied."
  (:require [clojure.string :as str]
            [vault.page-shell.interface :as page-shell]
            [vault.web_ui.interface :as views]))

(defn- with-commas
  "A whole number grouped with commas, as the CLI's `%,d` wrote it."
  [n]
  (str/replace (str n) #"(?<=\d)(?=(?:\d\d\d)+(?!\d))" ","))

(defn- mb
  "The size in megabytes, one decimal - the CLI's `%.1f` MB."
  [size-bytes]
  (format "%.1f" (/ (double (or size-bytes 0)) 1024.0 1024.0)))

(defn- path-row [report]
  (when (:path report)
    ^{:key "path"}
    [:tr [:th {} "Database"]
     [:td {:class "font-mono text-xs break-all"} (:path report)]]))

(defn- size-row [report]
  (when (:size-bytes report)
    ^{:key "size"}
    [:tr [:th {} "Size"]
     [:td {:class "tabular-nums"}
      (str (mb (:size-bytes report)) " MB")]]))

(defn- cards-row [cards priced]
  ^{:key "cards"}
  [:tr [:th {} "Cards"]
   [:td {:class "tabular-nums"}
    (with-commas cards)
    (when (pos? cards)
      [:span {:class "text-base-content/60 text-xs ml-2"}
       (with-commas priced)
       " with a price ("
       (format "%.1f" (/ (* 100.0 priced) cards))
       "%)"])]])
(defn- sets-row [report]
  ^{:key "sets"}
  [:tr [:th {} "Sets"]
   [:td {:class "tabular-nums"}
    (with-commas (:sets report))]])

(defn- holdings-row [report]
  ^{:key "holdings"}
  [:tr [:th {} "Holdings"]
   [:td {:class "tabular-nums"}
    (str (with-commas (:holding-rows report)) " rows, "
         (with-commas (:owned report)) " physical cards")]])

(defn- counts-table [report cards priced]
  [:table {:class "table table-sm"}
   [:tbody
    (path-row report)
    (size-row report)
    (cards-row cards priced)
    (sets-row report)
    (holdings-row report)]])

(defn- database-card
  "The report card: the counts table, or the empty state when nothing has
   been imported. Migrated but empty is a table of zeros that says nothing,
   so the card says nothing is here rather than implying the collection was
   emptied."
  [report]
  (let [cards  (or (:cards report) 0)
        priced (or (:priced report) 0)
        empty? (and (zero? cards) (zero? (or (:sets report) 0)))
        body   (if empty?
                 (views/empty-state
                  {:title        "Nothing imported yet"
                   :description  "The database exists but holds no cards or sets. Run an update to fill it."
                   :action-label "Go to Update"
                   :action-url   "/app/update"})
                 (counts-table report cards priced))]
    [:div {:class "card bg-base-100 shadow p-5 max-w-2xl"}
     [:h3 {:class "font-heading text-sm font-bold uppercase tracking-wide text-base-content/70 mb-3"}
      "Database"]
     body]))

(defn- stamp-row
  "One freshness row, or nothing when the stamp is absent."
  [label key value]
  (when value
    ^{:key key}
    [:tr [:th {} label]
     [:td {:class "font-mono text-xs"} value]]))

(defn- stamps-card
  "The freshness timestamps card, in the order the update screen lists them."
  [stamps]
  [:div {:class "card bg-base-100 shadow p-5 max-w-2xl"}
   [:h3 {:class "font-heading text-sm font-bold uppercase tracking-wide text-base-content/70 mb-3"}
    "Last updated"]
   [:table {:class "table table-sm"}
    [:tbody
     (stamp-row "Cards and sets" "cards_imported_at" (get stamps "cards_imported_at"))
     (stamp-row "Prices" "prices_updated_at" (get stamps "prices_updated_at"))
     (stamp-row "Scryfall bulk file" "bulk_data_updated_at" (get stamps "bulk_data_updated_at"))]]])

(defn stats-page
  "The stats screen. `report` is the report map (or nil when the database is
   not there), `stamps` the import timestamps keyed by their meta names."
  [{:keys [user report stamps]}]
  (let [header    (views/page-header
                   {:title    "Stats"
                    :subtitle "What is in the database, and how fresh it is."})
        main-card (if (nil? report)
                    (views/empty-state
                     {:title        "No database yet"
                      :description  "Run the import first - the stats screen measures the imported database."
                      :action-label "Go to Update"
                      :action-url   "/app/update"})
                    (database-card report))
        fresh-card (when (seq stamps) (stamps-card stamps))]
    (page-shell/page
     {:title "Stats" :user user :active-path "/app/stats"}
     header
     [:div {:class "space-y-6"}
      main-card
      fresh-card])))
