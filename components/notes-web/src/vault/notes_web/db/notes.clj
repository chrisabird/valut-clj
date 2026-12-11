(ns vault.notes-web.db.notes
  "The notes reads and writes, in HoneySQL over next.jdbc against SQLite.
   Every query goes through `sql/format`, so the SQL is data and every value
   is a bound parameter. Formatting uses HoneySQL's default (ANSI) dialect:
   its double-quoted identifiers and `RETURNING` clause are valid SQLite,
   and the dialect registry has no `:sqlite` entry to ask for.

   next.jdbc namespaces result columns by their table, so a row comes back with
   :notes/id, :notes/title and so on. `note-row` is the one place that turns
   that into the note/... map the views and handlers read."
  (:require [clojure.string :as str]
            [honey.sql :as sql]
            [next.jdbc :as jdbc]
            [vault.errors.interface :as errors])
  (:import [java.util UUID]))

(def ^:private note-keys
  "The row keys next.jdbc produces for a note, namespaced by the `notes` table."
  [:notes/id :notes/title :notes/body :notes/status :notes/created_at :notes/updated_at])

(defn- note-row
  "One row as a note map, with `note/` namespaced keys. `nil` when there is no
   row."
  [row]
  (when row
    (-> (select-keys row note-keys)
        (update-keys #(keyword "note" (name %))))))

(def ^:private note-columns
  [:id :title :body :status :created_at :updated_at])

(defn list-notes
  "Every note, newest first."
  [ds]
  (map note-row
       (jdbc/execute! ds
                      (sql/format {:select   note-columns
                                   :from     :notes
                                   :order-by [[:created_at :desc]]}))))

(defn find-note
  "One note by id, or nil. The id is TEXT in SQLite and compared as such."
  [ds id]
  (note-row
   (jdbc/execute-one! ds
                      (sql/format {:select   note-columns
                                   :from     :notes
                                   :where    [:= :id (str id)]}))))

(defn- check-title! [title]
  (when (or (nil? title) (str/blank? title))
    (errors/throw-validation-error {:type   :notes/invalid
                                    :reason :title-blank}
                                   "A note needs a title.")))

(defn create-note!
  "Inserts a note with `title` and an optional `body`, and returns it.
   SQLite has no gen_random_uuid(), so the id is minted here and bound."
  [ds title body]
  (check-title! title)
  (let [id (str (UUID/randomUUID))]
    (jdbc/execute-one! ds
                       (sql/format {:insert-into :notes
                                    :columns     [:id :title :body]
                                    :values      [[id (str title) body]]}))
    (find-note ds id)))

(defn update-note!
  "Sets a note's `title` and `body`, and returns it, or nil when there is no
   such note."
  [ds id title body]
  (check-title! title)
  (let [updated (jdbc/execute-one! ds
                                   (sql/format {:update :notes
                                                :set    {:title      (str title)
                                                         :body       body
                                                         :updated_at [:raw "datetime('now')"]}
                                                :where  [:= :id (str id)]}))]
    (when (pos? (:next.jdbc/update-count updated))
      (find-note ds id))))

(defn delete-note!
  "Deletes a note by id. Returns true when a row went."
  [ds id]
  (pos? (:next.jdbc/update-count
         (jdbc/execute-one! ds
                            (sql/format {:delete-from :notes
                                         :where       [:= :id (str id)]})))))