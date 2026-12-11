(ns vault.web_ui.views.detail-parts
  "Cards: a screen's section, a table's box or a record form.")

(defn card
  "A screen's section, a table's box or a record form. `title` and `subtitle`
   make a heading. `action` is `{label href}`, drawn at the heading's right.
   `error` is an error alert above the content. `flush?` holds a table or a
   strip with no padding. `narrow?` is a form not yet in cards."
  [{:keys [title subtitle action error flush? narrow? attrs]} & content]
  [:section
   (assoc attrs :class (cond-> "card bg-base-100 shadow min-w-0"
                         flush?  (str " overflow-clip")
                         narrow? (str " max-w-2xl")
                         (:class attrs) (str " " (:class attrs))))
   (when (or title action)
     [:div {:class "flex items-start justify-between gap-4 px-6 pt-5"}
      [:div
       (when title
        [:h2 {:class "font-heading text-lg font-bold tracking-tight"} title])
       (when subtitle
        [:p {:class "text-sm text-base-content/70 mt-0.5"} subtitle])]
      (when-let [{:keys [label href]} (if (map? action) action nil)]
        [:a {:href href :class "btn btn-primary btn-sm shrink-0"} label])])
   (when error
     [:div {:class "px-6 pt-4"}
      [:div {:class "alert alert-error"} error]])
   (if flush?
     (into [:div] content)
     [:div {:class "px-6 py-5"}
      (into [:<>] content)])])