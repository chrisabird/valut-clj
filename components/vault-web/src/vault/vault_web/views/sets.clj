(ns vault.vault-web.views.sets
  "The browse-sets screen: every set in the database, with a name/code filter
   and the owned-only checkbox."
  (:require [clojure.string :as str]
            [vault.page-shell.interface :as page-shell]
            [vault.web_ui.interface :as views]))

(defn- set-row
  "One set's row. The progress bar draws only when there is something to
   complete - a set with no printings here, or none owned, has no story."
  [{:keys [set-code set-name icon-svg-uri released-at set-type set-total
           distinct-owned]}]
  [:tr {:class (when (pos? (or distinct-owned 0)) "font-medium")}
   [:td {:class "w-8"}
    (when icon-svg-uri [:img {:src icon-svg-uri :alt "" :class "w-4 h-4"}])]
   [:td {} (views/link {:href (str "/app/set/" set-code) :hover? true} set-name)]
   [:td {:class "text-center font-mono text-xs"} (str/upper-case set-code)]
   [:td {:class "text-center font-mono text-xs"}
    (let [d (str (or released-at ""))] (subs d 0 (min 10 (count d))))]
   [:td {:class "text-center text-xs text-base-content/70"}
    (str/replace (or set-type "") "_" " ")]
   [:td {:class "text-right tabular-nums"} (when (pos? (or distinct-owned 0)) distinct-owned)]
   [:td {:class "text-right tabular-nums"} (or set-total "—")]
   [:td {}
    (when (and (pos? (or set-total 0)) (pos? (or distinct-owned 0)))
      (views/progress-bar distinct-owned set-total))]])

(defn sets-page
  "The browse screen: `search` and `owned-only` kept in the form, every set in
   the database newest first."
  [{:keys [user sets search owned-only]}]
  (page-shell/page
   {:title "All Sets" :user user :active-path "/app/sets"}
   (views/page-header {:title "All Sets"
                       :subtitle "Every set in the database, newest first."})
   [:div {:class "space-y-4"}
    [:form {:method "get" :action "/app/sets" :class "flex items-center gap-3"}
     (views/input {:type "search" :name "q" :value (or search "")
                   :placeholder "Filter by set name or code…"
                   :size :sm :class "w-64"})
     (views/checkbox-field {:name "owned" :value "1" :checked owned-only
                            :label "Only sets I own cards from"})
     (views/button {:type "submit" :size :sm :variant :primary} "Filter")]
    (if (seq sets)
      ;; The table component's header takes a label and an alignment, and this
      ;; screen's headers carry classes and titles of their own - so the
      ;; scroll box is the component, and the table inside it is this screen's.
      (views/scroll-panel {}
       [:table {:class "table table-sm whitespace-nowrap"}
        [:thead
         [:tr
          [:th {} ""]
          [:th {} "Set"]
          [:th {:class "text-center"} "Code"]
          [:th {:class "text-center"} "Released"]
          [:th {:class "text-center"} "Type"]
          [:th {:class "text-right"} "Owned"]
          [:th {:class "text-right" :title "Printings of this set in the database"} "Cards"]
          [:th {} "Progress"]]]
        [:tbody (map set-row sets)]])
      [:p {:class "text-sm text-base-content/70"} "No sets match."])]))