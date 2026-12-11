(ns vault.web_ui.views.navigation
  "Breadcrumbs: the path to a page below a nav destination.")

(defn breadcrumbs
  "The path to a page below a nav destination, starting at that destination:
   each of `items`, `{:label :href}`, the last with no `:href`. A page the nav
   links to has none."
  [items]
  (when (seq items)
    [:div {:class "breadcrumbs text-sm mb-4"}
     [:ul
      (for [[i item] (map vector (range) items)]
        [:li
         (if (:href item)
           [:a {:href (:href item)} (:label item)]
           [:span (:label item)])
         (when (< i (dec (count items)))
           [:span {:aria-hidden "true"} "/"])])]]))