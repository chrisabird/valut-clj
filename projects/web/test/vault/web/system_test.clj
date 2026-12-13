(ns vault.web.system-test
  "The system's start behaviour: `new-system` brings the schema with it, so a
   first-run database needs no separate migrate step before Jetty can serve
   the sign-up card. The migrator step is idempotent - a database that
   already carries every object starts exactly the same way."
  (:require [clojure.test :refer [deftest is testing]]
            [com.stuartsierra.component :as component]
            [next.jdbc :as jdbc]
            [next.jdbc.result-set :as rs]
            [vault.db.migrator :as migrator]
            [vault.module.interface :as module]
            [vault.notes-web.module :as notes-web]
            [vault.vault-web.module :as vault-web]
            [vault.web.system :as system]))

(defn- table-names
  "The plain-string table names of a database, through an unqualified read -
   next.jdbc would otherwise namespace sqlite_master's name column."
  [conn]
  (set (keep (fn [row] (:name row))
             (jdbc/execute! conn ["SELECT name FROM sqlite_master WHERE type = 'table'"]
                            {:builder-fn rs/as-unqualified-maps}))))

(deftest starting-the-system-applies-the-schema
  (testing "a fresh, empty database file gets the whole schema at start"
    ;; The router reads the installed modules' routes at request time, so a
    ;; handler test installs them the way new-system does.
    (module/install! [vault-web/module notes-web/module])
    (let [path (.getAbsolutePath (java.io.File/createTempFile "vault-system" ".db"))
          ;; Delete the file so the pool opens it empty - the first-run case
          ;; is precisely "no schema yet".
          _    (.delete (java.io.File. path))
          config {:db      {:jdbc-url (str "jdbc:sqlite:" path) :pool-size 2}
                  :session {:secret "dev-cookie-secret-change-in-production"}
                  :port    0}
          sys (component/start (system/new-system config))
          conn (jdbc/get-connection (get-in config [:db :jdbc-url]))]
      (try
        (is (contains? (table-names conn) "users")
            "the users table is there without a separate migrate step")
        (is (contains? (table-names conn) "schema_migrations")
            "Migratus recorded its bookkeeping")
        (finally
          (.close conn)
          (component/stop sys)
          (doseq [p [path (str path "-wal") (str path "-shm")]]
            (.delete (java.io.File. p))))))))

(deftest the-start-migration-is-idempotent
  (testing "running the migrator over an already-migrated file is a no-op"
    (let [path (.getAbsolutePath (java.io.File/createTempFile "vault-idem" ".db"))
          conn (jdbc/get-connection (str "jdbc:sqlite:" path))]
      (try
        (jdbc/execute! conn ["PRAGMA foreign_keys = ON"])
        (migrator/migrate! conn)
        (let [after-first (table-names conn)]
          (migrator/migrate! conn)
          (migrator/migrate! conn)
          (is (= after-first (table-names conn))
              "two more runs leave the schema exactly as the first did"))
        (finally
          (.close conn)
          (doseq [p [path (str path "-wal") (str path "-shm")]]
            (.delete (java.io.File. p))))))))
