(ns vault.web_ui.views.feedback
  "Alerts, toasts and empty states."
  (:require [clojure.string :as str]))

(defn alert
  "DaisyUI's `alert` for a standing fact, a finding or a failure: `head` over
   `body`. `:level` `:info`, `:warning` or `:error` sets its colour. Nil with
   no `head`."
  [{:keys [level attrs]} head & body]
  (when (some? head)
    (let [colour ({:info "alert-info" :warning "alert-warning" :error "alert-error"} level)
          classes (->> ["alert" (or colour "bg-base-100 shadow border border-base-300")
                        (:class attrs)]
                       (remove nil?)
                       (str/join " "))]
      [:div (cond-> (assoc attrs :class classes)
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
     [:div {:class "mt-4"}
      (into [:<>] content)])])