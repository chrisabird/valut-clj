(ns vault.db.users-test
  "The users table's three queries against a fresh migrated schema: what a
   create stores, what a find returns (and never returns - no hash), and
   the any-users? question the sign-up card reads."
  (:require [clojure.test :refer [deftest is testing]]
            [next.jdbc :as jdbc]
            [next.jdbc.result-set :as rs]
            [vault.db.migrator :as migrator]
            [vault.db.users :as users]))

(defn- with-db
  "Runs `f` against a connection to a fresh, migrated SQLite file that is
   deleted afterwards. Every test gets its own file."
  [f]
  (let [path (.getAbsolutePath (java.io.File/createTempFile "vault-users" ".db"))]
    (try
      (let [conn (jdbc/get-connection (str "jdbc:sqlite:" path))]
        (try
          (jdbc/execute! conn ["PRAGMA foreign_keys = ON"])
          (migrator/migrate! conn)
          (f conn)
          (finally (.close conn))))
      (finally
        (doseq [p [path (str path "-wal") (str path "-shm")]]
          (.delete (java.io.File. p)))))))

(deftest a-fresh-database-has-no-users
  (with-db
    (fn [conn]
      (is (false? (users/any-users? conn))
          "an empty table answers false"))))

(deftest a-created-user-is-found-by-its-email
  (with-db
    (fn [conn]
      (let [user (users/create-user! conn {:email         "Ada@Vault.test"
                                           :name          "Ada"
                                           :password-hash "the-hash"})]
        (testing "the create returns the user, without the hash"
          (is (some? (:id user)))
          (is (= "ada@vault.test" (:email user)) "the email is stored lower-cased")
          (is (= "Ada" (:name user)))
          (is (nil? (:password-hash user)) "the hash never rides out of the create"))
        (testing "the find returns the same user"
          (let [found (users/find-user-by-email conn "ada@vault.test")]
            (is (= (:id user) (:id found)))
            (is (= "Ada" (:name found)))
            (is (nil? (:password-hash found))
                "the find selects only the identity columns")))
        (testing "any-users? now answers true"
          (is (true? (users/any-users? conn))))))))

(deftest a-lookup-is-case-insensitive
  (with-db
    (fn [conn]
      (users/create-user! conn {:email "Grace@Vault.test" :name "Grace"
                                :password-hash "h"})
      (is (= "Grace" (:name (users/find-user-by-email conn "GRACE@vault.test")))
          "the UNIQUE NOCASE column makes any case find the one user")
      (is (= "Grace" (:name (users/find-user-by-email conn "  grace@vault.test ")))
          "and the lookup trims what it was given"))))

(deftest an-unknown-email-finds-no-one
  (with-db
    (fn [conn]
      (is (nil? (users/find-user-by-email conn "nobody@vault.test")))
      (is (nil? (users/find-user-by-email conn nil)))
      (is (nil? (users/find-user-by-email conn ""))))))

(deftest a-second-account-for-the-same-email-is-refused
  (with-db
    (fn [conn]
      (users/create-user! conn {:email "ada@vault.test" :name "Ada"
                                :password-hash "h1"})
      (is (thrown? Throwable
                   (users/create-user! conn {:email "ADA@vault.test" :name "Ada again"
                                             :password-hash "h2"}))
          "the UNIQUE index is the backstop: the same address, any case, is refused"))))

(deftest the-created-user-survives-as-a-row
  (with-db
    (fn [conn]
      (users/create-user! conn {:email "ada@vault.test" :name "Ada"
                                :password-hash "pbkdf2-ish"})
      (let [row (jdbc/execute-one!
                 conn ["SELECT email, name, password_hash, created_at FROM users"]
                 {:builder-fn rs/as-unqualified-kebab-maps})]
        (is (= "ada@vault.test" (:email row)))
        (is (= "Ada" (:name row)))
        (is (= "pbkdf2-ish" (:password-hash row))
            "the hash is stored as given")
        (is (some? (:created-at row))
            "the table stamps the account's creation")))))
