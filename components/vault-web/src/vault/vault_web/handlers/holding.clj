(ns vault.vault-web.handlers.holding
  "The two holding saves: the form path every screen posts to, and the JSON
   path the tick lists save through without reloading.

   Both follow the original's rules exactly. A field the request does not
   mention keeps the value already stored - treating \"absent\" as \"zero\"
   means any partial request silently wipes the counts it did not mention. A
   request that mentions neither grade means nothing by them at all and must
   leave a grade the card page recorded exactly where it is.

   The write failure that actually happens is a read-only database: the
   container runs unprivileged and the bind-mounted file can be owned by
   someone else, so reads succeed and only writes fail. Left unhandled it is
   a 500 the tick list can only show as a count that springs back to zero,
   which reads as a broken checkbox rather than a broken deployment - so the
   save catches the refusal and answers it as a message."
  (:require [cheshire.core :as json]
            [clojure.string :as str]
            [ring.util.response :as resp]
            [vault.db.queries :as q]
            [vault.db.vault :as vault]
            [vault.web-request.interface :as web-request]
            [vault.web_ui.interface :as views]))

(defn- unwritable-database-message
  "What a refused write says, for a flash or a 503 body. `e` is the driver's
   error; its message is what tells the person what is wrong."
  [e]
  (str "Not saved — the database is not writable (" (.getMessage e) ")."))

(defn- write
  "Runs a database write, returning `[result error-message]`: the refusal as
   a human message rather than an exception, the way `_write` did."
  [f & args]
  (try
    [(apply f args) nil]
    (catch java.sql.SQLException e
      [nil (unwritable-database-message e)])))

(defn- parse-count
  "One count field: the value the form or JSON carried, or nil. A number
   clamps at zero; anything unparseable is nil, which reads as 'keep what is
   stored'."
  [v]
  (cond
    (nil? v)  nil
    (number? v) (max 0 (int v))
    :else (let [s (str/trim (str v))]
            (when (re-matches #"[+-]?[0-9]+" s)
              (max 0 (Integer/parseInt s))))))

(defn counts-from
  "The four counts a request mentions, over the card's stored ones: a field
   the request does not mention - or mentions unparseably - keeps the value
   already stored. `params` is the form or JSON body; `card` the stored row."
  [params card]
  (into {}
        (for [column vault/count-columns]
          ;; JSON params are keywordized, form params are string-keyed
          ;; Try both spellings: keyword first, then string
          [column (let [v (parse-count (or (get params column)
                                           (web-request/first-value params (name column))))]
                    (if (nil? v) (get card column) v))])))

(defn conditions-from
  "The collection grades a request mentions, or the keep-conditions sentinel.
   A request that mentions neither grade means nothing by them at all; one
   that mentions either is answering for both, so the other is read from what
   is already stored."
  [params card]
  (let [columns (vals vault/condition-columns)]
    (if (not-any? #(some? (web-request/first-value params (name %))) columns)
      q/keep-conditions
      (into {} (for [[_ condition] vault/condition-columns]
                 [condition (let [v (web-request/first-value params (name condition))]
                              (if (some? v) (str v) (get card condition)))])))))

(defn- card-params
  "The params of a holding save: the form body when the request carried one,
   the JSON body otherwise. The tick lists post JSON; every screen posts a
   form."
  [request]
  (or (:json-params request) (:form-params request)))

(defn- safe-next
  "Where a save returns to: the `next` field when it carries one. A next the
   request made up is not followed, so a crafted form cannot aim a save's
   redirect off the site."
  [params]
  (let [n (web-request/first-value params "next")]
    (when (and (string? n) (not (str/blank? n)) (.startsWith ^String n "/"))
      n)))

(defn form-handler
  "Save a printing's counts, then return to where the edit came from. This is
   the no-JavaScript path; the tick lists use `api-handler` instead."
  [db]
  (fn [request]
    (let [card-id (get-in request [:path-params :id])
          card    (q/card-by-id db card-id)]
      (if (nil? card)
        ;; An unknown printing: home, as the original does.
        (resp/redirect "/dashboard")
        (let [params (card-params request)
              ;; Only the card detail page submits a notes field; the tick
              ;; lists do not, and must not wipe an existing note.
              notes  (when (contains? params "notes")
                       (web-request/first-value params "notes"))
              [_ error] (write q/set-holding! db card-id
                               (counts-from params card)
                               (or notes q/keep-notes)
                               (conditions-from params card))]
          (web-request/saved-redirect
           (or (safe-next params) "/dashboard")
           (if error :refused :saved)))))))

(defn- json-response
  "A JSON response, at `status`."
  ([body] (json-response 200 body))
  ([status body]
   {:status  status
    :headers {"Content-Type" "application/json; charset=utf-8"}
    :body    (json/generate-string body)}))

(defn api-handler
  "Save one holding and return the row's new state as JSON. Separate from
   `form-handler` because the tick list saves without reloading: a fetch
   caller wants the recomputed row back, not a redirect and a flash message.

   The conditions are echoed because the server can clear one the caller did
   not mention: giving up the last copy of a finish gives up its grade too."
  [db]
  (fn [request]
    (let [data    (or (:json-params request) {})
          card-id (str (get data :card_id ""))
          card    (q/card-by-id db card-id)]
      (if (nil? card)
        (json-response 404 {:error "unknown card"})
        (let [[_ error] (write q/set-holding! db card-id
                               (counts-from data card)
                               q/keep-notes
                               (conditions-from data card))]
          (if error
            ;; 503, not 500: the request was fine, the storage is not.
            (json-response 503 {:error error})
            (let [card  (q/card-by-id db card-id)
                  ;; Card rows use kebab-case keys; vault/count-columns uses snake_case
                  ;; Convert snake_case to kebab-case for lookup: :collection_foil -> :collection-foil
                  kebab (fn [kw] (keyword (.replace (name kw) "_" "-")))
                  owned (reduce + 0 (map #(get card (kebab %)) vault/count-columns))]
              (json-response {:card-id    card-id
                              :owned-total owned
                              :value-text (when (pos? owned) (views/eur (:value card)))
                              :counts     (into {} (for [c vault/count-columns] [c (get card (kebab c))]))
                              :conditions (into {} (for [[_ cond] vault/condition-columns]
                                                     [cond (get card (kebab cond))]))}))))))))