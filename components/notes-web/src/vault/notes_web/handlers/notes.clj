(ns vault.notes-web.handlers.notes
  "The notes handlers. Each takes the `db` datasource from the system and
   answers with a page, a redirect, or a toast.

   A refused write re-renders the form with the error and the values kept, so
   the person does not type it twice. `vault.errors` throws an
   `ExceptionInfo` whose `:message` says what was wrong; `error-message` is
   the one place that reads it back."
  (:require [ring.util.response :as resp]
            [vault.notes-web.db.notes :as notes-db]
            [vault.notes-web.views.notes :as views]
            [vault.page-shell.interface :as page-shell]
            [vault.web-request.interface :as web-request]))

(def ^:private list-path "/app/notes")

(defn- form-params->values [params]
  {:title (web-request/trimmed params "title")
   :body  (web-request/trimmed params "body")})

(defn- error-message
  "What `e` says about the refused write, for the form's error alert. A
   thrown value that is not an `ExceptionInfo` has nothing to read."
  [e]
  {:title (or (:message (ex-data e)) "Vault did not accept that note.")})

(defn list-handler [db]
  (fn [request]
    (web-request/html
     (views/list-page {:user  (web-request/session-user request)
                       :notes (notes-db/list-notes db)
                       :toast (web-request/saved-toast request "Note")}))))

(defn not-found-page-handler [request]
  (web-request/html
   (page-shell/not-found-page
    {:user        (web-request/session-user request)
     :active-path (:uri request)
     :title       "Vault cannot find this note"
     :back        {:crumb "Notes" :label "Back to notes" :href list-path}})))

(defn new-handler [_db]
  (fn [request]
    (web-request/html
     (views/new-page {:user (web-request/session-user request)}))))

(defn- refused-new-page
  "The create form re-rendered with `error` and the `values` kept, so the
   person does not type it twice."
  [request error values]
  (web-request/html
   (views/new-page {:user   (web-request/session-user request)
                    :error  error
                    :values values})))

(defn create-handler [db]
  (fn [request]
    (let [values (form-params->values (:form-params request))]
      (try
        ;; The insert's own value is not used: a refused write is the only
        ;; thing worth branching on, and a good one is a redirect.
        (notes-db/create-note! db (:title values) (:body values))
        (web-request/saved-redirect list-path :created)
        (catch clojure.lang.ExceptionInfo e
          (refused-new-page request (error-message e) values))))))

(defn edit-handler [db]
  (fn [request]
    (let [id   (get-in request [:path-params :id])
          note (notes-db/find-note db id)]
      (if note
        (web-request/html
         (views/edit-page {:user  (web-request/session-user request)
                           :note  note
                           :toast (web-request/saved-toast request "Note")}))
        (not-found-page-handler request)))))

(defn update-handler [db]
  (fn [request]
    (let [id     (get-in request [:path-params :id])
          values (form-params->values (:form-params request))]
      (try
        (if (notes-db/update-note! db id (:title values) (:body values))
          (web-request/saved-redirect list-path :saved)
          (resp/redirect list-path))
        (catch clojure.lang.ExceptionInfo e
          (web-request/html
           (views/edit-page {:user   (web-request/session-user request)
                             :note   (notes-db/find-note db id)
                             :error  (error-message e)
                             :values values})))))))

(defn delete-handler [db]
  (fn [request]
    (let [id (get-in request [:path-params :id])]
      (notes-db/delete-note! db id)
      (web-request/saved-redirect list-path :deleted))))