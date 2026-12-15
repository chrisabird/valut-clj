(ns vault.vault-web.views.update
  "The Scryfall update screen: the meta timestamps, the two update buttons,
   and the job's log.

   Polls by reloading while a job runs - the update is a background thread,
   and a refresh is all the progress view needs, with or without JavaScript.
   The refresh is this screen's `:head`, which is why the page shell carries
   one: the original spelled it in update.html's own head block."
  (:require [clojure.string :as str]
            [vault.page-shell.interface :as page-shell]
            [vault.web_ui.interface :as views]))

(defn update-page
  "The update screen: `job` (a snapshot of the current or last update, or
   nil), `meta` (the freshness timestamps), and `toast` from a refused start."
  [{:keys [user job meta toast]}]
  (page-shell/page
   {:title "Update"
    :user user
    :active-path "/app/update"
    :toast toast
    ;; The screen's own head element, when the job is running: a refresh
    ;; every 3 seconds. `:head` names the element, it does not build it -
    ;; the page shell writes it out literally, see `vault.page-shell.core`.
    :head (when (and job (:running job))
            [{:kind :refresh :seconds 3}])}
   (views/page-header {:title    "Update from Scryfall"
                       :subtitle "Keep the database's cards and prices current."})
   [:div {:class "space-y-6"}
    ;; When each kind of data was last refreshed.
    [:div {:class "grid md:grid-cols-2 gap-4"}
     (views/panel {:title "Last updated"}
      [:table {:class "table table-sm"}
       [:tbody
        (for [[label key] [["Cards and sets" "cards_imported_at"]
                           ["Prices"         "prices_updated_at"]
                           ["Scryfall bulk file" "bulk_data_updated_at"]]]
          ^{:key key}
          [:tr [:th {} label]
           [:td {:class "font-mono text-xs"} (or (get meta key) "—")]])]])
     (views/panel {:title "Run an update"}
      ;; Two buttons on one form, named `kind`: the no-JS submit sends the
      ;; button that was pressed, and a refused start comes back as a toast.
      [:form {:method "post" :action "/app/update" :class "flex items-center gap-3"}
       (views/button {:type "submit" :name "kind" :value "full"
                      :size :sm :variant :primary
                      :disabled (boolean (and job (:running job)))}
         "Full update")
       (views/button {:type "submit" :name "kind" :value "prices"
                      :size :sm :variant :outline
                      :disabled (boolean (and job (:running job)))}
         "Prices only")]
      [:p {:class "text-xs text-base-content/60 mt-3"}
       [:strong "Full update"] " adds new sets and printings and refreshes every "
       "card's details and prices. " [:strong "Prices only"] " refreshes Cardmarket "
       "prices on the cards already here. Neither touches your holdings or decks, "
       "and the app stays usable while either runs."])]

    ;; The job's state and log, when there has been one.
    (when job
      [:div
       [:h2 {:class "font-heading text-lg font-bold mb-2"}
        (:label job) " — "
        (cond (:running job) "running…"
              (:ok job)      [:span {:class "text-success"} "finished"]
              :else          [:span {:class "text-error"} "failed"])
        [:span {:class "text-xs font-normal text-base-content/60 ml-2"}
         "started " (:started-at job)
         (when-let [fin (:finished-at job)] (str ", finished " fin))]]
       ;; The log stays raw: it is a `<pre>`, not a component's business.
       [:pre {:class "font-mono text-xs bg-base-100 border border-base-300 rounded-box p-4 overflow-x-auto max-h-96 overflow-y-auto whitespace-pre-wrap"}
        (str/join "\n" (:log job))]])]))