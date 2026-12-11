(ns vault.db.notes-test
  "The notes queries against SQLite: a temporary file database, migrated, so
   the tests can never touch the dev one. The id is application-minted TEXT,
   timestamps come from SQLite's `datetime('now')`, and the writes go
   through HoneySQL's ANSI format (valid SQLite) as the rest of the data
   layer does."
  (:require [clojure.test :refer [deftest is testing]]
            [next.jdbc :as jdbc]
            [vault.db.migrator :as migrator]
            [vault.errors.interface :as errors]
            [vault.notes-web.db.notes :as notes-db]))

(defn- with-db
  "Runs `f` against a connection to a fresh, migrated SQLite file that is
   deleted afterwards. Every test gets its own file: the suite can never
   touch the dev database."
  [f]
  (let [path (.getAbsolutePath (java.io.File/createTempFile "vault-test" ".db"))]
    (try
      (let [conn (jdbc/get-connection (str "jdbc:sqlite:" path))]
        (try
          (migrator/migrate! conn)
          (f conn)
          (finally (.close conn))))
      (finally
        (doseq [p [path (str path "-wal") (str path "-shm")]]
          (.delete (java.io.File. p)))))))

(deftest create-finds-and-updates
  (with-db
    (fn [conn]
      (let [note (notes-db/create-note! conn "First note" "the body")]
        (testing "create returns the whole row"
          (is (string? (:note/id note)) "the id is minted text, not nil")
          (is (= "First note" (:note/title note)))
          (is (= "the body" (:note/body note)))
          (is (= "draft" (:note/status note)) "the schema default")
          (is (re-find #"\d{4}-\d{2}-\d{2}" (:note/created_at note))
              "SQLite's datetime('now')"))

        (testing "find returns the same note by its text id"
          (is (= note (notes-db/find-note conn (:note/id note))))
          (is (nil? (notes-db/find-note conn "no-such-id"))))

        (testing "update rewrites and returns the note"
          (let [updated (notes-db/update-note! conn (:note/id note)
                                               "Second title" "new body")]
            (is (= "Second title" (:note/title updated)))
            (is (= "new body" (:note/body updated)))
            (is (= (:note/id note) (:note/id updated))
                "the id is unchanged")))

        (testing "update of an unknown id is nil"
          (is (nil? (notes-db/update-note! conn "no-such-id" "x" nil))))

        (testing "list is newest first"
          (notes-db/create-note! conn "Second note" nil)
          ;; The first note was renamed to "Second title" above. Both notes can
          ;; share a created_at at second resolution, so the order between them
          ;; is not fixed; assert the set and that the list is sorted by
          ;; created_at descending, which is the property list-notes promises.
          (let [listed (notes-db/list-notes conn)
                titles (map :note/title listed)]
            (is (= #{"Second title" "Second note"} (set titles)))
            (is (apply #(>= (compare %1 %2) 0) (map :note/created_at listed))
                "created_at is non-increasing down the list")))

        (testing "delete removes exactly one row"
          (is (true? (notes-db/delete-note! conn (:note/id note))))
          (is (false? (notes-db/delete-note! conn (:note/id note)))))

        (testing "a blank title is refused before any write"
          (is (thrown? clojure.lang.ExceptionInfo
                       (notes-db/create-note! conn "   " nil)))
          (is (= 1 (count (notes-db/list-notes conn)))))))))