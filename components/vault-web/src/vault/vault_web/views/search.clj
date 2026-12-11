(ns vault.vault-web.views.search
  "The search screen: the term box and, when there is a term, the card table."
  (:require [vault.page-shell.interface :as page-shell]
            [vault.vault-web.views.cards :as cards]
            [vault.web_ui.interface :as views]))

(defn search-page
  "The search screen. `term` and `cards` come from the route; an empty term
   shows nothing to search yet."
  [{:keys [user term cards]}]
  (page-shell/page
   {:title "Search" :user user :active-path "/app/search"}
   (views/page-header {:title    "Search"
                       :subtitle "Find a printing by name."})
   [:div {:class "space-y-4"}
    [:form {:method "get" :action "/app/search" :class "flex items-center gap-3"}
     [:input {:type "search" :name "q" :value (or term "")
              :placeholder "Card name…" :autofocus true
              :class "input input-sm input-bordered w-64"}]
     [:button {:type "submit" :class "btn btn-sm btn-primary"} "Search"]
     (when (seq term)
       [:span {:class "text-sm text-base-content/60"}
        (count cards) " result" (when (not= 1 (count cards)) "s")
        (when (= 200 (count cards)) " (capped)")])]
    (if (seq term)
      (cards/card-table {:show-set? true} cards "")
      [:p {:class "text-sm text-base-content/70"}
       "Type a card name to find printings to add."])]))