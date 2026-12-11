(ns vault.vault-web.views.migrate-legacy
  "The one-time legacy-migration screen: a path field, two actions (Check and
   Migrate), and the report the legacy code returns, read-only.

   The target is always the app's own configured database - the form never
   names one, because the screen's whole point is that an operator who has
   lost the command line cannot point the migration anywhere but home. The
   destructive Migrate action carries a confirmation checkbox; the handler
   refuses the POST without it, and the refusal lands as an inline error
   on the page."
  (:require [clojure.string :as str]
            [vault.page-shell.interface :as page-shell]
            [vault.web_ui.interface :as views]))

(defn- count-row
  "One source table's row count, keyed by its keyword name."
  [table n]
  ^{:key table}
  [:tr [:th {} (name table)]
   [:td {:class "tabular-nums"} (str n)]])

(defn- report-card
  "The read-only report: the compatibility verdict, what is missing per table,
   and every present table's row count, plus the rows a migrate report says
   it copied. `report` is the map `vault.db.legacy/check!` (or `migrate!`)
   returns."
  [{:keys [compatible? missing counts] :as report}]
  [:div {:class "card bg-base-100 shadow p-5 max-w-2xl"}
   [:h3 {:class "font-heading text-sm font-bold uppercase tracking-wide text-base-content/70 mb-3"}
    "Report"]
   (if compatible?
     [:p {:class "text-sm font-medium text-success"}
      "The legacy database is compatible with the vault schema."]
     [:div {:class "space-y-2"}
      [:p {:class "text-sm font-medium text-error"}
       "The legacy database is NOT compatible:"]
      (for [[table columns] missing]
        ^{:key table}
        [:p {:class "text-sm"}
         [:span {:class "font-mono text-xs"} (name table)]
         " is missing "
         (str/join ", " (map name columns))])])
   (when (seq counts)
     [:table {:class "table table-sm mt-3"}
      [:tbody
       (for [[table n] counts]
         (count-row table n))]])
   (when-let [copied (not-empty (:copied report))]
     [:p {:class "text-sm mt-3 text-base-content/70"}
      "Rows copied: "
      (str/join ", " (for [[table n] copied]
                       (str (name table) " " n)))])])

(defn migrate-legacy-page
  "The screen. `path` is the submitted field (kept on the page so a refusal
   does not lose it), `report` the check or migrate result (or nil), and
   `error` an inline refusal message (or nil)."
  [{:keys [user path report error]}]
  (page-shell/page
   {:title       "Migrate from legacy"
    :user        user
    :active-path "/app/migrate-legacy"}
   (views/page-header
    {:title    "Migrate from a legacy vault"
     :subtitle "One-time import of an older vault database into this app's database."})
   [:div {:class "space-y-6 max-w-2xl"}
    (when error
      [:div {:class "alert alert-error shadow-sm text-sm"}
       [:div error]])
    [:div {:class "alert alert-warning shadow-sm text-sm"}
     [:div
      [:p {:class "font-semibold"} "This is a one-time operation."]
      [:p "Migrate copies every row from the legacy database into the "
       "app's own database and overwrites what is already there. Run "
       "Check first; it writes nothing."]]]
    [:div {:class "card bg-base-100 shadow p-5"}
     [:h3 {:class "font-heading text-sm font-bold uppercase tracking-wide text-base-content/70 mb-3"}
      "Legacy database"]
     [:form {:method "post" :action "/app/migrate-legacy" :class "space-y-4"}
      [:div {:class "form-control w-full"}
       [:label {:class "label"}
        [:span {:class "label-text"} "Path to the legacy vault.db file"]]
       [:input {:type         "text"
                :name         "legacy"
                :value        (or path "")
                :placeholder  "/path/to/vault.db"
                :class        "input input-bordered w-full font-mono text-xs"}]]
      [:label {:class "label cursor-pointer justify-start gap-3"}
       [:input {:type "checkbox" :name "confirm" :value "yes"
                :class "checkbox checkbox-sm"}]
       [:span {:class "label-text"}
        "I understand this overwrites the target database"]]
      [:div {:class "flex gap-3"}
       [:button {:type "submit" :name "action" :value "check"
                 :class "btn btn-ghost btn-sm"}
        "Check"]
       [:button {:type "submit" :name "action" :value "migrate"
                 :class "btn btn-primary btn-sm"}
        "Migrate"]]]]
    (when report
      (report-card report))]))