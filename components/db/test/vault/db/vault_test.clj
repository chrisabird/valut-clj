(ns vault.db.vault-test
  "The vault domain against SQLite: a temporary file database, migrated, so
   the tests can never touch the dev one. Foreign keys are on for the same
   reason they are for the app - the deck_cards cascade is only real when
   the REFERENCES clauses are enforced."
  (:require [clojure.set :as cs]
            [clojure.test :refer [deftest is testing]]
            [next.jdbc :as jdbc]
            [vault.db.migrator :as migrator]
            [vault.db.vault :as vault]))

(defn- with-db
  "Runs `f` against a connection to a fresh, migrated SQLite file that is
   deleted afterwards. Every test gets its own file."
  [f]
  (let [path (.getAbsolutePath (java.io.File/createTempFile "vault-test" ".db"))]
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

(defn- insert-card!
  "One card row, enough to hang holdings and deck_cards off."
  [conn id]
  (jdbc/execute! conn
                 ["INSERT INTO cards (id, name, set_code, collector_number) VALUES (?, ?, ?, ?)"
                  id (str "Card " id) "TST" "1"]))

(deftest schema-on-migrate
  (with-db
    (fn [conn]
      (let [objects (set (map :sqlite_master/name
                              (jdbc/execute! conn ["SELECT name FROM sqlite_master"])))]
        (testing "the six tables exist"
          (doseq [t ["cards" "sets" "holdings" "meta" "decks" "deck_cards"]]
            (is (contains? objects t) (str t " is created by the migration"))))
        (testing "the deck_cards index is in the schema"
          (is (contains? objects "idx_deck_cards_card")))
        (testing "the four card indexes are NOT - they wait for the importer"
          (is (not (contains? objects "idx_cards_set")))
          (is (not (contains? objects "idx_cards_name")))
          (is (not (contains? objects "idx_cards_set_num")))
          (is (not (contains? objects "idx_holdings_card"))))))))

(deftest holdings-counts-are-nonnegative
  (with-db
    (fn [conn]
      (insert-card! conn "c1")
      (testing "a negative count is rejected"
        (is (thrown? java.sql.SQLException
                     (jdbc/execute! conn
                                    ["INSERT INTO holdings (card_id, collection) VALUES ('c1', -1)"]))))
      (testing "zero and positive are fine"
        (jdbc/execute! conn
                       ["INSERT INTO holdings (card_id, collection, collection_foil, playable, playable_foil) VALUES ('c1', 0, 2, 1, 0)"]))
      (testing "the CHECK covers all four columns, not just the first"
        (is (thrown? java.sql.SQLException
                     (jdbc/execute! conn
                                    ["UPDATE holdings SET playable_foil = -5 WHERE card_id = 'c1'"])))))))

(deftest deck-card-rules
  (with-db
    (fn [conn]
      (insert-card! conn "c1")
      (jdbc/execute! conn ["INSERT INTO decks (id, name) VALUES (1, 'Mono White')"])
      (testing "quantity must be positive"
        (is (thrown? java.sql.SQLException
                     (jdbc/execute! conn
                                    ["INSERT INTO deck_cards (deck_id, card_id, quantity) VALUES (1, 'c1', 0)"]))))
      (testing "section is main or side, nothing else"
        (is (thrown? java.sql.SQLException
                     (jdbc/execute! conn
                                    ["INSERT INTO deck_cards (deck_id, card_id, section) VALUES (1, 'c1', 'maybe')"]))))
      (testing "the same printing sits in both sections as two rows"
        (jdbc/execute! conn
                       ["INSERT INTO deck_cards (deck_id, card_id, section, quantity) VALUES (1, 'c1', 'main', 4), (1, 'c1', 'side', 1)"])
        (is (= 2 (:n (jdbc/execute-one! conn
                                 ["SELECT COUNT(*) AS n FROM deck_cards"])))
            "main and side are separate rows for one printing"))
      (testing "deleting the deck cascades to its cards"
        (jdbc/execute! conn ["DELETE FROM decks WHERE id = 1"])
        (is (= 0 (:n (jdbc/execute-one! conn
                                 ["SELECT COUNT(*) AS n FROM deck_cards"])))
            "the cascade only fires with foreign keys on")))))

(deftest normalise-colors-follows-wubrg
  (testing "Scryfall's order does not matter - WUBRG does"
    (is (= "WUBRG" (vault/normalise-colors ["U" "R" "G" "B" "W"])))
    (is (= "UB" (vault/normalise-colors ["B" "U"]))))
  (testing "nil and [] are colourless: the empty string, never nil"
    (is (= "" (vault/normalise-colors nil)))
    (is (= "" (vault/normalise-colors [])))))

(deftest meta-round-trip
  (with-db
    (fn [conn]
      (testing "an absent key is the default"
        (is (nil? (vault/get-meta conn "cards_imported_at")))
        (is (= "never" (vault/get-meta conn "cards_imported_at" "never"))))
      (testing "set then get round-trips"
        (vault/set-meta! conn "cards_imported_at" "2026-12-06T00:00:00Z")
        (is (= "2026-12-06T00:00:00Z"
               (vault/get-meta conn "cards_imported_at"))))
      (testing "setting again replaces, never duplicates"
        (vault/set-meta! conn "cards_imported_at" "2026-12-07T00:00:00Z")
        (is (= "2026-12-07T00:00:00Z"
               (vault/get-meta conn "cards_imported_at")))
        (is (= 1 (:n (jdbc/execute-one! conn
                                 ["SELECT COUNT(*) AS n FROM meta"])))
            "one row per key")))))

(deftest reopen-never-reruns-the-schema
  (let [path (.getAbsolutePath (java.io.File/createTempFile "vault-ro" ".db"))
        open (fn [f]
               (let [conn (jdbc/get-connection (str "jdbc:sqlite:" path))]
                 (try
                   (f conn)
                   (finally (.close conn)))))]
    (try
      ;; The first open applies the schema. Reopening a database that already
      ;; has every object must not write -- that is what keeps a read-only
      ;; copy browsable and stops two devices fighting on sync. The original
      ;; proves this with chmod 0444 on the file; mode bits do not stop a
      ;; root-run JVM from writing, so the invariant is asserted directly:
      ;; the schema survives the reopen and re-migrating is a no-op.
      (open migrator/migrate!)
      (open (fn [conn]
              (is (= 0 (:n (jdbc/execute-one! conn
                                              ["SELECT COUNT(*) AS n FROM cards"])))
                  "the reopened file is readable and empty")
              (is (some? (:sqlite_master/name
                          (jdbc/execute-one! conn
                                             ["SELECT name FROM sqlite_master WHERE name = 'cards'"])))
                  "the schema survived the reopen")
              (is (nil? (migrator/migrate! conn))
                  "re-migrating the already-migrated file is a no-op")))
      (finally
        (doseq [p [path (str path "-wal") (str path "-shm")]]
          (.delete (java.io.File. p)))))))

(deftest create-indexes-builds-the-deferred-four
  (with-db
    (fn [conn]
      (let [index-names (fn []
                          (set (map :sqlite_master/name
                                    (jdbc/execute! conn
                                                   ["SELECT name FROM sqlite_master WHERE type = 'index'"]))))]
        (testing "the four card indexes appear"
          (vault/create-indexes! conn)
          (let [indexes (index-names)]
            (doseq [i ["idx_cards_set" "idx_cards_name" "idx_cards_set_num"
                       "idx_holdings_card"]]
              (is (contains? indexes i) (str i " exists after create-indexes!")))))
        (testing "running it again is a no-op, not an error"
          ;; SQLite also auto-creates sqlite_autoindex_* for the primary keys,
          ;; so assert the named indexes are all still there rather than an
          ;; exact set.
          (vault/create-indexes! conn)
          (is (cs/subset?
               #{"idx_cards_set" "idx_cards_name" "idx_cards_set_num"
                 "idx_holdings_card" "idx_deck_cards_card"}
               (index-names))))))))

(deftest the-vocabulary-matches-db-py
  (testing "the four counts, in db.py's order"
    ;; snake_case: these are the literal schema column names, and set_holding!
    ;; splices them straight into its INSERT column list.
    (is (= [:collection :collection_foil :playable :playable_foil]
           vault/count-columns)))
  (testing "each collection count has its condition column"
    (is (= {:collection      :condition
            :collection_foil :condition_foil}
           vault/condition-columns))))