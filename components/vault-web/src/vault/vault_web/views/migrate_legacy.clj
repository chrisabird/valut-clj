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
  (views/panel {:title "Report" :width :wide}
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
                        (str (name table) " " n)))])))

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
    (views/alert {:level :error :shadow? true :size :sm} error)
    ;; The one-time warning, spelled out: the alert's head over its body, as
    ;; a standing alert rather than a bare paragraph.
    ;; The alert draws its body paragraphs itself, so the warning goes in as
    ;; one string - adjacent literals are separate arguments, and each would
    ;; become its own paragraph.
    (views/alert {:level :warning :shadow? true :size :sm}
     "This is a one-time operation."
     (str "Migrate copies every row from the legacy database into the "
          "app's own database and overwrites what is already there. Run "
          "Check first; it writes nothing."))
    (views/panel {:title "Legacy database"}
     [:form {:method "post" :action "/app/migrate-legacy" :class "space-y-4"}
      [:div {:class "w-full"}
       [:label {:class "label"}
        "Path to the legacy vault.db file"]
       ;; A plain input, not the library's `input`: its font-mono text-xs is
       ;; part of how the path reads, and the component would have to pass
       ;; those classes through as :class anyway.
       [:input {:type         "text"
                :name         "legacy"
                :value        (or path "")
                :placeholder  "/path/to/vault.db"
                :class        "input w-full font-mono text-xs"}]]
      ;; checkbox-field, with the submitted contract intact: the handler
      ;; reads `(= "yes" (first-param request "confirm"))`, so the box keeps
      ;; the name and the value it has always submitted.
      (views/checkbox-field {:name "confirm" :value "yes" :block? true
                             :label "I understand this overwrites the target database"})
      [:div {:class "flex gap-3"}
       (views/button {:type "submit" :name "action" :value "check"
                      :size :sm :variant :ghost}
        "Check")
       (views/button {:type "submit" :name "action" :value "migrate"
                      :size :sm :variant :primary}
        "Migrate")]])
    (when report
      (report-card report))]))