(ns vault.db.legacy-test
  "The one-off legacy migration (A7). The old vault.db is already SQLite with
   the same six tables, so this is verification + copy, not conversion: a
   legacy file built here in the *old* column order (holdings puts notes and
   updated_at before the two condition columns, exactly as db.py shipped them
   and exactly as the real 46 MB vault.db has them) must land intact in a
   migrated target, and a file that is not compatible must be refused, not
   half-copied."
  (:require [clojure.test :refer [deftest is testing]]
            [clojure.string :as str]
            [next.jdbc :as jdbc]
            [next.jdbc.result-set :as rs]
            [vault.db.legacy :as legacy]
            [vault.db.migrator :as migrator]))

(def ^:private row-opts
  "Reads in these tests come back with plain keys, not next.jdbc's
   table-namespaced :holdings/collection spelling."
  {:builder-fn rs/as-unqualified-maps})

(def ^:private legacy-ddl
  "The six tables in the old db.py SCHEMA spelling. Identical column names to
   the migratus schema, but holdings orders notes/updated_at BEFORE the two
   condition columns -- the order a real pre-condition database has, since the
   condition columns were added later by ALTER TABLE."
  ["CREATE TABLE cards (
       id TEXT PRIMARY KEY, name TEXT NOT NULL, set_code TEXT NOT NULL,
       collector_number TEXT NOT NULL, image_url TEXT, image_url_small TEXT,
       mana_cost TEXT, type_line TEXT, colors TEXT, rarity TEXT,
       finishes TEXT, price_eur REAL, price_eur_foil REAL,
       released_at TEXT, cardmarket_id INTEGER)"
   "CREATE TABLE sets (
       code TEXT PRIMARY KEY, name TEXT NOT NULL, released_at TEXT,
       card_count INTEGER, set_type TEXT, icon_svg_uri TEXT)"
   "CREATE TABLE holdings (
       card_id TEXT PRIMARY KEY REFERENCES cards(id),
       collection INTEGER NOT NULL DEFAULT 0,
       collection_foil INTEGER NOT NULL DEFAULT 0,
       playable INTEGER NOT NULL DEFAULT 0,
       playable_foil INTEGER NOT NULL DEFAULT 0,
       notes TEXT,
       updated_at TEXT NOT NULL DEFAULT (datetime('now')),
       condition TEXT, condition_foil TEXT,
       CHECK (collection >= 0 AND collection_foil >= 0
              AND playable >= 0 AND playable_foil >= 0))"
   "CREATE TABLE meta (key TEXT PRIMARY KEY, value TEXT)"
   "CREATE TABLE decks (
       id INTEGER PRIMARY KEY, name TEXT NOT NULL, notes TEXT,
       created_at TEXT NOT NULL DEFAULT (datetime('now')),
       updated_at TEXT NOT NULL DEFAULT (datetime('now')))"
   "CREATE TABLE deck_cards (
       deck_id INTEGER NOT NULL REFERENCES decks(id) ON DELETE CASCADE,
       card_id TEXT NOT NULL REFERENCES cards(id),
       section TEXT NOT NULL DEFAULT 'main',
       quantity INTEGER NOT NULL DEFAULT 1,
       PRIMARY KEY (deck_id, card_id, section))"])

(defn- rm-db!
  [path]
  (doseq [p [path (str path "-wal") (str path "-shm")]]
    (.delete (java.io.File. p))))

(defn- with-temp-db
  "Runs `f` with a base path; every derived file is cleaned up afterwards."
  [f]
  (let [base (.getAbsolutePath (java.io.File/createTempFile "vault-legacy" ".db"))]
    (try
      (f base)
      (finally
        (doseq [suffix ["" "-legacy" "-target" "-bad"]]
          (rm-db! (str base suffix)))))))

(defn- make-legacy!
  "A legacy database file with the old schema, plus a handful of rows."
  [path]
  (let [conn (jdbc/get-connection (str "jdbc:sqlite:" path))]
    (try
      (doseq [ddl legacy-ddl] (jdbc/execute! conn [ddl]))
      (jdbc/execute! conn ["INSERT INTO cards (id, name, set_code, collector_number, price_eur)
                            VALUES ('uuid-1', 'Lightning Bolt', 'LEA', '162', 4.5),
                                   ('uuid-2', 'Counterspell', 'LEA', '81', 2.0),
                                   ('uuid-3', 'Black Lotus', 'LEA', '232', NULL)"])
      (jdbc/execute! conn ["INSERT INTO sets (code, name, released_at, card_count)
                            VALUES ('LEA', 'Alpha', '1993-08-05', 295),
                                   ('BETA', 'Beta', '1993-10-01', 302)"])
      ;; Old column order exercised here: grades and notes go in by name, so
      ;; the physical column order of the target never matters.
      (jdbc/execute! conn ["INSERT INTO holdings (card_id, collection, collection_foil,
                                                   playable, playable_foil, condition, notes)
                            VALUES ('uuid-1', 4, 0, 2, 0, 'NM', 'dented corner'),
                                   ('uuid-2', 0, 1, 1, 1, NULL, NULL)"])
      (jdbc/execute! conn ["INSERT INTO decks (id, name) VALUES (1, 'Mono White')"])
      (jdbc/execute! conn ["INSERT INTO deck_cards (deck_id, card_id, section, quantity)
                            VALUES (1, 'uuid-1', 'main', 4), (1, 'uuid-2', 'side', 1)"])
      (jdbc/execute! conn ["INSERT INTO meta (key, value)
                            VALUES ('cards_imported_at', '2025-01-01 00:00:00'),
                                   ('bulk_data_updated_at', '2024-12-30 00:00:00')"])
      (finally (.close conn)))))

(defn- migrate-target!
  "A fresh, migrated (empty) target database file."
  [path]
  (let [conn (jdbc/get-connection (str "jdbc:sqlite:" path))]
    (jdbc/execute! conn ["PRAGMA foreign_keys = ON"])
    (migrator/migrate! conn)
    (.close conn)))

(deftest copies-every-table-intact
  (with-temp-db
    (fn [base]
      (let [legacy (str base "-legacy.db")
            target (str base "-target.db")]
        (make-legacy! legacy)
        (migrate-target! target)
        (let [report (legacy/migrate! legacy (str "jdbc:sqlite:" target))]
          (testing "every table reports the source's row count"
            (is (= {:cards 3 :sets 2 :holdings 2 :decks 1 :deck_cards 2 :meta 2}
                   (:copied report))))
          (let [conn (jdbc/get-connection (str "jdbc:sqlite:" target))]
            (try
              (jdbc/execute! conn ["PRAGMA foreign_keys = ON"])
              (testing "holdings survive - card ids are Scryfall UUIDs"
                (let [row (jdbc/execute-one! conn
                                             ["SELECT holdings.card_id AS card_id, holdings.collection AS collection,
                                       holdings.condition AS condition, holdings.notes AS notes,
                                       holdings.condition_foil AS condition_foil
                               FROM holdings WHERE card_id = 'uuid-1'"]
                                             row-opts)]
                  (is (= 4 (:collection row)))
                  (is (= "NM" (:condition row)))
                  (is (= "dented corner" (:notes row)))
                  (is (nil? (:condition_foil row)))))
              (testing "decks and deck_cards copy, FKs intact"
                (is (= 1 (:n (jdbc/execute-one! conn ["SELECT COUNT(*) AS n FROM decks"]))))
                (is (= 2 (:n (jdbc/execute-one! conn ["SELECT COUNT(*) AS n FROM deck_cards"]))))
                ;; The cascade is only real with foreign keys enforced.
                (jdbc/execute! conn ["DELETE FROM decks WHERE id = 1"])
                (is (= 0 (:n (jdbc/execute-one! conn ["SELECT COUNT(*) AS n FROM deck_cards"])))))
              (testing "meta round-trips"
                (is (= "2025-01-01 00:00:00"
                       (:value (jdbc/execute-one! conn
                                                  ["SELECT meta.value AS value FROM meta WHERE key = 'cards_imported_at'"]
                                                  row-opts)))))
              (testing "a NULL price stayed NULL, not zero"
                (is (nil? (:price_eur
                           (jdbc/execute-one! conn
                                              ["SELECT cards.price_eur AS price_eur FROM cards WHERE id = 'uuid-3'"]
                                              row-opts)))))
              (finally (.close conn)))))))))

(deftest re-running-is-a-no-op
  (with-temp-db
    (fn [base]
      (let [legacy (str base "-legacy.db")
            target (str base "-target.db")]
        (make-legacy! legacy)
        (migrate-target! target)
        (legacy/migrate! legacy (str "jdbc:sqlite:" target))
        (let [again (legacy/migrate! legacy (str "jdbc:sqlite:" target))]
          (testing "INSERT OR REPLACE copies the same rows, never duplicates"
            (is (= {:cards 3 :sets 2 :holdings 2 :decks 1 :deck_cards 2 :meta 2}
                   (:copied again)))))
        (let [conn (jdbc/get-connection (str "jdbc:sqlite:" target))]
          (try
            (is (= 3 (:n (jdbc/execute-one! conn ["SELECT COUNT(*) AS n FROM cards"]))))
            (finally (.close conn))))))))

(deftest an-incompatible-source-is-refused
  (with-temp-db
    (fn [base]
      (let [bad (str base "-bad.db")
            target (str base "-target.db")]
        ;; A legacy file missing the decks table entirely.
        (let [conn (jdbc/get-connection (str "jdbc:sqlite:" bad))]
          (try
            (doseq [ddl legacy-ddl
                    :when (not (str/starts-with? (str/trim ddl) "CREATE TABLE decks"))]
              (jdbc/execute! conn [ddl]))
            (finally (.close conn))))
        (migrate-target! target)
        (testing "check! names the missing tables"
          (let [report (legacy/check! (str "jdbc:sqlite:" bad))]
            (is (false? (:compatible? report)))
            (is (contains? (:missing report) :decks))))
        (testing "verify! throws when the source is not compatible"
          (is (thrown? clojure.lang.ExceptionInfo
                       (legacy/verify! (str "jdbc:sqlite:" bad)))))
        (testing "migrate! refuses before copying anything"
          (is (thrown? clojure.lang.ExceptionInfo
                       (legacy/migrate! bad (str "jdbc:sqlite:" target))))
          (let [conn (jdbc/get-connection (str "jdbc:sqlite:" target))]
            (try
              (is (= 0 (:n (jdbc/execute-one! conn ["SELECT COUNT(*) AS n FROM cards"])))
                  "nothing was copied into the target")
              (finally (.close conn)))))))))

(deftest a-source-without-icon-svg-uri-warns
  (testing "a legacy sets table with no icon_svg_uri column still migrates, with a printed warning"
    (let [path (.getAbsolutePath (java.io.File/createTempFile "vault-legacy" ".db"))
          _ (.delete (java.io.File. path))
          src (jdbc/get-connection (str "jdbc:sqlite:" path))]
      (try
        ;; The old schema spelling minus icon_svg_uri: still compatible,
        ;; required-columns for :sets is only #{"code" "name"}.
        (doseq [ddl legacy-ddl
                :let [ddl (str/replace ddl "set_type TEXT, icon_svg_uri TEXT)"
                                       "set_type TEXT)")]]
          (jdbc/execute! src [ddl]))
        (jdbc/execute! src ["INSERT INTO sets (code, name) VALUES ('lea', 'Alpha')"])
        (let [target (.getAbsolutePath (java.io.File/createTempFile "vault-target" ".db"))
              _ (.delete (java.io.File. target))
              out (with-out-str (legacy/migrate! path (str "jdbc:sqlite:" target)))]
          (is (re-find #"(?i)icon" out)
              "the migration prints a warning about the missing icon column"))
        (finally
          (.close src)
          (doseq [p [path (str path "-wal") (str path "-shm")]]
            (.delete (java.io.File. p))))))))

(deftest check-mode-reports-without-writing
  (with-temp-db
    (fn [base]
      (let [legacy (str base "-legacy.db")]
        (make-legacy! legacy)
        (let [report (legacy/check! (str "jdbc:sqlite:" legacy))]
          (is (:compatible? report))
          (is (= {:cards 3 :sets 2 :holdings 2 :decks 1 :deck_cards 2 :meta 2}
                 (:counts report))))))))
