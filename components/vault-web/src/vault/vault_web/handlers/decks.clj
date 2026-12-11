(ns vault.vault-web.handlers.decks
  "The deck handlers: the list and its create form, one deck and its
   mutations, and the card search folded into the deck page.

   A deck is a claim on playable copies, never a withdrawal from them, so
   every mutation here is a claim bookkeeping - the holdings are never
   touched. Each mutation returns to the deck page with the search still on
   screen, so adding a second card from the same results does not mean
   searching again; the `next` field carries that address, and a `next` the
   request made up is not followed."
  (:require [clojure.string :as str]
            [ring.util.response :as resp]
            [vault.db.queries :as q]
            [vault.vault-web.views.decks :as deck-views]
            [vault.web-request.interface :as web-request]))

(defn- user-of [request] (web-request/session-user request))

(defn- write
  "Runs a database write, returning `[result error-message]`. The refusal is
   the read-only-database case the holding saves answer with a message too."
  [f & args]
  (try
    [(apply f args) nil]
    (catch java.sql.SQLException e
      [nil (str "Not saved — the database is not writable (" (.getMessage e) ").")])))

(defn- safe-next
  "Where a mutation returns to: the `next` field when it carries one that
   stays on this site."
  [params]
  (let [n (web-request/first-value params "next")]
    (when (and (string? n) (not (str/blank? n)) (.startsWith ^String n "/"))
      n)))

(defn- back-to-deck
  "Return to the deck page with the search still on screen, or the deck
   page itself when the request carried no usable `next`."
  ([params deck-id] (back-to-deck params deck-id nil))
  ([params deck-id outcome]
   (let [path (or (safe-next params) (str "/app/deck/" deck-id))]
     (if outcome
       (web-request/saved-redirect path outcome)
       (resp/redirect path)))))

(defn decks-handler
  "Every deck with its headline numbers."
  [db]
  (fn [request]
    (web-request/html
     (deck-views/decks-page
      {:user  (user-of request)
       :decks (q/list-decks db)
       :toast (web-request/saved-toast request)}))))

(defn create-handler
  "Create a deck from the posted name. A blank name is refused with a flash;
   a created deck opens on its own page."
  [db]
  (fn [request]
    (let [params (:form-params request)
          name   (web-request/trimmed params "name")]
      (if-not (seq name)
        (resp/redirect (str "/app/decks?saved=refused"))
        (let [[id error] (write q/create-deck! db name
                                (web-request/trimmed params "notes"))]
          (if error
            (resp/redirect "/app/decks?saved=refused")
            (web-request/saved-redirect (str "/app/deck/" id) :created)))))))

(defn- sections-of
  "The deck's printings grouped into the two sections, as [key label cards]
   pairs, with the short list - the printings promised past what exists -
   read off the same rows by comparison."
  [cards]
  [[ "main" "Mainboard" (filterv #(= "main" (:section %)) cards)]
   ["side"  "Sideboard" (filterv #(= "side" (:section %)) cards)]])

(defn deck-handler
  "One deck, with the add-card search folded into the same page. Collection
   copies are off unless asked for: a deck is built from cards set aside to
   be played, and offering the binder by default is how a collection copy
   ends up sleeved by accident."
  [db]
  (fn [request]
    (let [deck-id (parse-long (get-in request [:path-params :id]))
          deck    (q/deck-by-id db deck-id)]
      (if (nil? deck)
        (resp/redirect "/app/decks")
        (let [params             (web-request/params-of request)
              term               (web-request/trimmed params "q")
              include-collection (= "1" (web-request/first-value params "collection"))
              cards              (q/deck-cards db deck-id)]
          (web-request/html
           (deck-views/deck-page
            {:user               (user-of request)
             :deck               deck
             :sections           (sections-of cards)
             :short              (filterv #(> (or (:in-decks %) 0) (or (:playable-pool %) 0)) cards)
             :term               term
             :include-collection include-collection
             :results            (when (seq term)
                                   (q/search-deck-candidates db term include-collection))
             :toast              (web-request/saved-toast request)})))))))

(defn update-handler
  "Rename a deck and/or replace its notes. A blank name is refused."
  [db]
  (fn [request]
    (let [deck-id (parse-long (get-in request [:path-params :id]))
          params  (:form-params request)
          name    (web-request/trimmed params "name")]
      (if-not (seq name)
        (resp/redirect (str "/app/deck/" deck-id "?saved=refused"))
        (let [[_ error] (write q/update-deck! db deck-id name
                               (web-request/trimmed params "notes"))]
          (resp/redirect (str "/app/deck/" deck-id
                              (if error "?saved=refused" "?saved=saved"))))))))

(defn delete-handler
  "Delete a deck. The cards are untouched - a deck only ever held a claim
   on playable copies, never the copies themselves."
  [db]
  (fn [request]
    (let [deck-id (parse-long (get-in request [:path-params :id]))
          deck    (q/deck-by-id db deck-id)
          [_ error] (write q/delete-deck! db deck-id)]
      (resp/redirect (str "/app/decks" (if error "?saved=refused" "?saved=deleted"))))))

(defn add-card-handler
  "Add copies of a printing to one of the deck's sections. Adding is what
   the search does, and adding the same card twice means a second copy."
  [db]
  (fn [request]
    (let [deck-id (parse-long (get-in request [:path-params :id]))
          params  (:form-params request)]
      (if (nil? (q/deck-by-id db deck-id))
        (resp/redirect "/app/decks")
        (let [section  (or (web-request/first-value params "section") "main")
              ;; The original's rule, verbatim: a quantity that does not
              ;; parse is 1, and the field's floor is 1 whatever is typed.
              quantity (max 1 (web-request/parse-int (web-request/first-value params "quantity") 1))
              [_ error] (write q/add-deck-card! db deck-id
                               (web-request/first-value params "card-id")
                               section quantity)]
          (back-to-deck params deck-id (when error :refused)))))))

(defn edit-card-handler
  "Set a count, move a printing to the other section, or remove it. The
   `action` field says which; a zero or unparseable quantity removes the
   row, as the query layer defines it."
  [db]
  (fn [request]
    (let [deck-id (parse-long (get-in request [:path-params :id]))
          card-id (get-in request [:path-params :id2])
          params  (:form-params request)]
      (if (nil? (q/deck-by-id db deck-id))
        (resp/redirect "/app/decks")
        (let [section (or (web-request/first-value params "section") "main")
              action  (or (web-request/first-value params "action") "set")
              [_ error] (if (= "move" action)
                          (write q/move-deck-card! db deck-id card-id section)
                          (write q/set-deck-card! db deck-id card-id section
                                 (if (= "remove" action)
                                   0
                                   (web-request/parse-int (web-request/first-value params "quantity") 0))))]
          (back-to-deck params deck-id (when error :refused)))))))