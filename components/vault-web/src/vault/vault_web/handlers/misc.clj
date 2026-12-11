(ns vault.vault-web.handlers.misc
  "The two screens left: the sell listing and the update screen.

   The sell screen is its own question rather than another filter on the set
   pages - what in the play pile has quietly become worth more than the game
   it was kept for - and reads every filter through the vocabulary, dropping
   what it does not recognise. The update screen reads the job's in-memory
   state and the database's freshness timestamps."
  (:require [ring.util.response :as resp]
            [vault.db.interface :as db]
            [vault.db.queries :as q]
            [vault.vault-web.updater :as updater]
            [vault.vault-web.vocabulary :as vocab]
            [vault.vault-web.views.sell :as sell-views]
            [vault.vault-web.views.update :as update-views]
            [vault.web-request.interface :as web-request]))

(defn- user-of [request] (web-request/session-user request))

(defn sell-handler
  "Playable copies worth more than a threshold, narrowed by colour and
   rarity. The colour and rarity choices are validated against the two
   vocabularies rather than passed through, and the free-only filter changes
   what every price on the row means, not just which rows show."
  [db]
  (fn [request]
    (let [params    (web-request/params-of request)
          ;; Blank means "no threshold" rather than an error, so an emptied
          ;; box widens the screen instead of breaking it; garbage and
          ;; negatives clamp to zero rather than excluding everything.
          min-value (try
                      (max 0.0 (Double/parseDouble (str (or (web-request/first-value params "min") "0"))))
                      (catch Exception _ 0.0))
          colors    (filter vocab/color-codes (web-request/values-of params "color"))
          rarities  (filter (set vocab/rarity-order) (web-request/values-of params "rarity"))
          free-only (= "1" (web-request/first-value params "free"))
          cards     (q/sell-candidates db min-value colors rarities free-only vocab/sell-limit)
          totals    (q/sell-totals db colors rarities free-only)]
      (web-request/html
       (sell-views/sell-page
        {:user        (user-of request)
         :cards       cards
         :min-value   min-value
         :colors      colors
         :rarities    rarities
         :free-only   free-only
         :totals      totals
         ;; The pile the filters show, summed over the rows on screen - not
         ;; the totals above, which are the whole pile before the threshold.
         :shown-value (reduce (fn [sum c] (+ sum (or (:sell-value c) 0))) 0.0 cards)
         :capped      (= vocab/sell-limit (count cards))
         :next-url    (web-request/full-uri request)
         :toast       (web-request/saved-toast request)})))))

(defn update-handler
  "The update screen: the meta timestamps and the current or last job."
  [db]
  (fn [request]
    (web-request/html
     (update-views/update-page
      {:user  (user-of request)
       :job   (updater/status)
       :meta  {"cards_imported_at"    (db/get-meta db "cards_imported_at")
               "prices_updated_at"    (db/get-meta db "prices_updated_at")
               "bulk_data_updated_at" (db/get-meta db "bulk_data_updated_at")}
       :toast (web-request/saved-toast request)}))))

(defn start-update-handler
  "Start an update from the posted kind. A refusal - an unknown kind, or one
   already running - comes back as a flash on the update page."
  [_db]
  (fn [request]
    (let [error (updater/start (web-request/first-value (:form-params request) "kind"))]
      (resp/redirect (if error
                       (str "/app/update?saved=refused")
                       "/app/update")))))