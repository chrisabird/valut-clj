(ns vault.web_ui.views.feedback
  "Alerts, toasts and empty states."
  (:require [clojure.string :as str]))

(defn alert
  "DaisyUI's `alert` for a standing fact, a finding or a failure: `head` over
   `body`. `:level` `:info`, `:warning` or `:error` sets its colour. `:size`
   `:sm` sets `text-sm`; `:shadow?` and `:border?` add `shadow-sm` and the
   `base-300` border, which is what the coloured standing alerts carry. A
   `:level` with no colour class of its own (`:error`, `:warning`) draws as
   its colour with a shadow and text size rather than as a neutral box.
   Nil with no `head`."
  [{:keys [level size shadow? attrs]} head & body]
  (when (some? head)
    (let [colour  ({:info "alert-info" :warning "alert-warning" :error "alert-error"} level)
          classes (->> ["alert"
                        (if colour
                          colour
                          (str "bg-base-100 shadow border border-base-300"
                               (when shadow? " shadow-sm")))
                        (when colour
                          (str/join " " (remove nil?
                                                [(when shadow? "shadow-sm")
                                                 (when (= :sm size) "text-sm")])))
                        (:class attrs)]
                       (remove nil?)
                       (str/join " "))]
      [:div (cond-> (merge (dissoc attrs :class) {:class classes})
              (= :error level) (assoc :role "alert"))
       [:span {:class "text-sm min-w-0 break-words"}
        [:p {:class "font-medium"} head]
        (for [paragraph body]
          [:p {:class "text-base-content/70"} paragraph])]])))

(defn toast
  "A toast message: an out-of-band swap into the page's `#toast-slot`, so a
   fragment can raise one without the shell rendering it. `level` is
   `:success` or `:error`."
  [level message]
  [:div {:id        "toast-slot"
         :hx-swap-oob "true"
         :class     "toast toast-end z-50"}
   [:div {:class (if (= :error level) "alert alert-error" "alert alert-success")}
    [:span message]]])

(defn empty-state
  "A list or a page with nothing to show, in place of its table: a title that
   names what is empty, an optional sentence, and at most one primary action
   (`:action-label` with `:action-url`)."
  [{:keys [title description action-label action-url]} & content]
  [:div {:class "text-center py-12"}
   [:p {:class "text-lg font-semibold text-base-content/70"} title]
   (when description
     [:p {:class "text-sm text-base-content/70 mt-1"} description])
   (when (and action-label action-url)
     [:div {:class "mt-4"}
      [:a {:href action-url :class "btn btn-primary"} action-label]])
   (when (seq content)
     ;; The content goes straight in as the div's children. No fragment
     ;; wrapper: hiccup2 has no fragment tag, so (into [:<>] content) here
     ;; drew a literal `<<>>` element around it.
     [:div {:class "mt-4"}
      content])])
