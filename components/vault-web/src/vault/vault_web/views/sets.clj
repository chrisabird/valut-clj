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
           distinct-owned] :as s}]
  [:tr {:class (when (pos? (or distinct-owned 0)) "font-medium")}
   [:td {:class "w-8"}
    (when icon-svg-uri [:img {:src icon-svg-uri :alt "" :class "w-4 h-4"}])]
   [:td {} [:a {:href (str "/app/set/" set-code) :class "link link-hover"} set-name]]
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
     [:input {:type "search" :name "q" :value (or search "")
              :placeholder "Filter by set name or code…"
              :class "input input-sm input-bordered w-64"}]
     [:label {:class "label cursor-pointer gap-2"}
      [:input {:type "checkbox" :name "owned" :value "1"
               :class "checkbox checkbox-sm"
               :checked (boolean owned-only)}]
      [:span {:class "label-text text-sm"} "Only sets I own cards from"]]
     [:button {:type "submit" :class "btn btn-sm btn-primary"} "Filter"]]
    (if (seq sets)
      [:div {:class "overflow-x-auto rounded-box border border-base-300"}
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
        [:tbody (map set-row sets)]]]
      [:p {:class "text-sm text-base-content/70"} "No sets match."])]))