(ns vault.scryfall.components.import-test
  "The import pipeline against fixture cards, never the network: every
   function that would talk to Scryfall takes the responder as a parameter,
   and the bulk reader takes a local gzip file. The rules are the twelve the
   original's tests/test_scryfall.py pins down, plus the streaming reader and
   the two import modes around them."
  (:require [cheshire.core :as json]
          [clojure.set :as cs]
          [clojure.test :refer [deftest is testing]]
          [next.jdbc :as jdbc]
          [vault.db.migrator :as migrator]
          [vault.db.vault :as vault]
          [vault.scryfall.components.import :as import])
  (:import [java.io ByteArrayInputStream]
           [java.util.zip GZIPOutputStream]))

;; ── Fixtures ───────────────────────────────────────────────────────────────

(defn- card
  "A card map, mostly empty, the way the original's test helper builds one."
  [& {:as card}]
  card)

(defn- plain-card
  "A plain (non-starred) English paper printing, the kind the importer keeps."
  [& opts]
  (merge {:id "plain" :name "X" :set "lea" :collector_number "13"
          :lang "en" :games ["paper"] :finishes ["nonfoil"]
          :rarity "rare" :type_line "Creature" :released_at "1993-08-05"
          :cardmarket_id 42
          :image_uris {:normal "http://img/plain.jpg"
                       :small "http://img/plain-small.jpg"}
          :prices {}}
         (apply hash-map opts)))

(defn- gzipped
  "Card maps as one gzipped JSONL byte array, the shape of a bulk file."
  [cards]
  (let [out (java.io.ByteArrayOutputStream.)]
    (with-open [gz (GZIPOutputStream. out)]
      (doseq [c cards]
        (.write gz (.getBytes (str (json/generate-string c) "\n") "UTF-8"))))
    (.toByteArray out)))

(defn- fixture-source
  "A bulk source whose download opens `bytes` - the local stand-in for the
   gzipped JSONL file."
  [bytes]
  {:jsonl_download_uri "local:fixture.jsonl.gz"
   :updated_at "2026-12-06T00:00:00+00:00"
   :compressed_size (alength bytes)
   :type "default_cards"})


(defn- import-fixture!
  "Import fixture `bytes` into `conn`: the source map plus the stream seam
   that opens the bytes in memory, never the network."
  [conn bytes]
  (import/import-cards! conn (fixture-source bytes)
                        {:source-stream-fn (constantly (ByteArrayInputStream. bytes))}))

(defn- with-db
  "Runs `f` against a connection to a fresh, migrated SQLite file that is
   deleted afterwards."
  [f]
  (let [path (.getAbsolutePath (java.io.File/createTempFile "scryfall-test" ".db"))
        conn (jdbc/get-connection (str "jdbc:sqlite:" path))]
    (try
      (jdbc/execute! conn ["PRAGMA foreign_keys = ON"])
      (migrator/migrate! conn)
      (f conn)
      (finally
        (.close conn)
        (doseq [p [path (str path "-wal") (str path "-shm")]]
          (.delete (java.io.File. p)))))))

(defn- cards-by-id
  "The cards table as {id-string row}. Tests look rows up by string
   ((cards \"priced\")) and by keyword ((:dfc …)); the keyword lookups go
   through `(keyword id)` because a keyword never matches a string key."
  [conn]
  (into {} (map (juxt :cards/id identity))
        (jdbc/execute! conn ["SELECT * FROM cards"])))

(defn- index-names
  [conn]
  (set (map :sqlite_master/name
            (jdbc/execute! conn ["SELECT name FROM sqlite_master WHERE type = 'index'"]))))

(deftest english-paper-printings-only
  (testing "kept: English and paper"
    (is (import/wanted? (card :lang "en" :games ["paper"]))))
  (testing "non-English is dropped, even on paper"
    (is (not (import/wanted? (card :lang "ja" :games ["paper"]))))
    (is (not (import/wanted? (card :lang "en" :games [])))))
  (testing "digital printings are dropped, even in English"
    (is (not (import/wanted? (card :lang "en" :games ["arena"]))))
    (is (not (import/wanted? (card :lang "en")))))
  (testing "paper among others is enough"
    (is (import/wanted? (card :lang "en" :games ["paper" "arena"])))))

(deftest star-recognition-and-key-strip
  (testing "a starred collector number is a star"
    (is (import/star? (card :collector_number "13★"))))
  (testing "a plain one is not"
    (is (not (import/star? (card :collector_number "13"))))
    (is (not (import/star? (card)))))
  ;; The plain key itself is private; its observable contract is the fold
  ;; below: a star at 13* is merged into the plain printing at 13.
  )

(deftest prices-are-floats-and-null-stays-null
  (with-db
    (fn [conn]
      (let [bytes (gzipped [(plain-card :id "priced"
                                        :prices {:eur "0.50" :eur_foil "2.00"})
                            (plain-card :id "unpriced"
                                        :prices {:eur nil})
                            (plain-card :id "noprices" :prices nil)])]
        (import-fixture! conn bytes)
        (let [cards (cards-by-id conn)]
          (is (= 0.50 (:cards/price_eur (cards "priced"))))
          (is (= 2.00 (:cards/price_eur_foil (cards "priced"))))
          (testing "a null price stays null - never silently zero"
            (is (nil? (:cards/price_eur (cards "unpriced")))))
          (is (nil? (:cards/price_eur (cards "noprices"))))
          (is (nil? (:cards/price_eur_foil (cards "noprices")))))))))

(deftest dfc-images-resolve-from-the-first-face
  (with-db
    (fn [conn]
      (import-fixture! conn
        (gzipped [(plain-card :id "dfc" :image_uris nil
                                :card_faces [{:image_uris {:normal "http://img/front.jpg"
                                                           :small "http://img/front-small.jpg"}}
                                             {:image_uris {:normal "http://img/back.jpg"
                                                           :small "http://img/back-small.jpg"}}])]))
        (let [card (get (cards-by-id conn) "dfc")]
          (testing "the front face stands for the card"
            (is (= "http://img/front.jpg" (:cards/image_url card)))
            (is (= "http://img/front-small.jpg" (:cards/image_url_small card)))))
      (import-fixture! conn
        (gzipped [(plain-card :id "nouris" :image_uris nil :card_faces nil)]))
      (let [card (get (cards-by-id conn) "nouris")]
        (testing "no URIs anywhere means nil, not a broken URL"
          (is (nil? (:cards/image_url card)))
          (is (nil? (:cards/image_url_small card))))))))

(deftest split-face-mana-joins-with-space-slash-space
  (with-db
    (fn [conn]
      (import-fixture! conn
        (gzipped [(plain-card :id "split" :mana_cost nil
                                :card_faces [{:mana_cost "{W}"} {:mana_cost "{U}"}])
                    (plain-card :id "top" :mana_cost "{2}{U}")
                    (plain-card :id "gap" :mana_cost nil
                                :card_faces [{:mana_cost "{W}"} {} {:mana_cost "{B}"}])]))
      (let [cards (cards-by-id conn)]
        (is (= "{W} // {U}" (:cards/mana_cost (cards "split"))))
        (is (= "{2}{U}" (:cards/mana_cost (cards "top"))))
        (testing "a face without a cost is skipped, not blanked"
          (is (= "{W} // {B}" (:cards/mana_cost (cards "gap")))))))))

(deftest colours-union-across-faces-then-normalise
  (with-db
    (fn [conn]
      (import-fixture! conn
        (gzipped [(plain-card :id "dfc" :colors nil
                                :card_faces [{:colors ["U" "G"]} {:colors ["U" "W"]}])
                    (plain-card :id "plain" :colors ["G" "W" "U"])
                    (plain-card :id "colourless" :colors nil :card_faces [{} {}])]))
      (let [cards (cards-by-id conn)]
        (testing "the faces' colours are unioned, in WUBRG order"
          (is (= "WUG" (:cards/colors (cards "dfc")))))
        (testing "a top-level array is reordered canonically"
          (is (= "WUG" (:cards/colors (cards "plain")))))
        (testing "no colours is the empty string - colourless, never null"
          (is (= "" (:cards/colors (cards "colourless")))))))))

(deftest row-shape-matches-the-card-columns
  (testing "the row is a vector, one value per card column, id first"
    (let [row (import/card-row (plain-card :id "shape"))]
      (is (= 15 (count row)))
      (is (= "shape" (first row)))))
  (testing "every card column is a real column on the row the import writes"
    (with-db
      (fn [conn]
        (import-fixture! conn (gzipped [(plain-card :id "shape")]))
        ;; next.jdbc hands rows back keyed by flat namespaced keywords
        ;; (:cards/id), not nested [:cards :id] vectors.
        (let [row (first (jdbc/execute! conn ["SELECT * FROM cards WHERE id = 'shape'"]))]
          (doseq [c import/card-columns]
            (is (contains? row (keyword "cards" (name c))) (str "column " c " is written"))))))))

;; ── The starred-printing fold ──────────────────────────────────────────────

(defn- insert-plain!
  "One plain printing already in the cards table, the fold's counterpart."
  ([conn] (insert-plain! conn nil nil))
  ([conn finishes foil-price]
   (jdbc/execute! conn
                  [(str "INSERT INTO cards (id, name, set_code, collector_number, finishes, price_eur, price_eur_foil)"
                        " VALUES ('plain', 'X', 'lea', '13', ?, 1.0, ?)")
                   (or finishes "nonfoil") foil-price])))

(deftest star-donates-its-finish-and-price-to-the-plain-printing
  (with-db
    (fn [conn]
      (insert-plain! conn)
      (import-fixture! conn
        (gzipped [(plain-card :id "star" :collector_number "13★" :finishes ["foil"]
                                :prices {:eur "1.00" :eur_foil "7.50"})]))
      (let [cards (cards-by-id conn)
            plain (get cards "plain")]
        (is (= "nonfoil,foil" (:cards/finishes plain)))
        (is (= 7.50 (:cards/price_eur_foil plain)))
        (testing "the starred duplicate itself is discarded"
          (is (nil? (cards "star"))))))))

(deftest plain-price-wins-over-the-starred-one
  (with-db
    (fn [conn]
      (insert-plain! conn nil 3.0)
      (import-fixture! conn
        (gzipped [(plain-card :id "star" :collector_number "13★"
                                :prices {:eur_foil "7.50"})]))
      (is (= 3.0 (:cards/price_eur_foil (get (cards-by-id conn) "plain")))))))

(deftest etched-premiums-are-counted-as-foil
  (with-db
    (fn [conn]
      (insert-plain! conn)
      (import-fixture! conn
        (gzipped [(plain-card :id "star" :collector_number "13★" :finishes ["etched"]
                                :prices {:eur_foil "4.00"})]))
      (is (= "nonfoil,foil" (:cards/finishes (get (cards-by-id conn) "plain")))))))

(deftest orphan-star-is-kept-as-the-cards-only-printing
  (with-db
    (fn [conn]
      (import-fixture! conn
        (gzipped [(plain-card :id "orphan" :collector_number "13★"
                                :finishes ["foil"] :prices {:eur_foil "9.00"})]))
      (let [card (get (cards-by-id conn) "orphan")]
        (testing "no plain counterpart: the star is the only printing"
          (is (some? card))
          (is (= "13★" (:cards/collector_number card)))
          (is (= 9.00 (:cards/price_eur_foil card)))
          (is (= "foil" (:cards/finishes card))))))))

;; ── Sets ───────────────────────────────────────────────────────────────────

(deftest sets-upsert
  (with-db
    (fn [conn]
      (let [page-1 {:data [{:code "lea" :name "Alpha" :released_at "1993-08-05"
                            :card_count 281 :set_type "core"
                            :icon_svg_uri "http://i/lea.svg"}]
                    :has_more true
                    :next_page "https://api.scryfall.com/sets?page=2"}
            page-2 {:data [{:code "2ed" :name "Beta" :released_at "1993-10-04"
                            :card_count 301 :set_type "core"
                            :icon_svg_uri "http://i/2ed.svg"}]
                    :has_more false}
            pages   {"https://api.scryfall.com/sets" page-1
                     "https://api.scryfall.com/sets?page=2" page-2}
            http-get (fn [url & _]
                       {:status 200 :body (json/generate-string (get pages url))})]
        (testing "the first pass inserts every set, following pagination"
          (is (= 2 (import/import-sets! conn {:http-get-fn http-get})))
          (let [sets (jdbc/execute! conn ["SELECT code, name, card_count FROM sets ORDER BY code"])]
            (is (= [["2ed" "Beta" 301] ["lea" "Alpha" 281]]
                   (map (fn [s] [(:sets/code s) (:sets/name s) (:sets/card_count s)]) sets)))))
        (testing "a re-run updates in place - one row per code, new values"
          (let [http-get (fn [_]
                           {:status 200
                            :body (json/generate-string
                                   {:data [{:code "lea" :name "Alpha"
                                            :released_at "1993-08-05"
                                            :card_count 282 :set_type "core"
                                            :icon_svg_uri "http://i/lea2.svg"}]
                                    :has_more false})})]
            (is (= 1 (import/import-sets! conn {:http-get-fn http-get})))
            (let [lea (first (jdbc/execute! conn ["SELECT * FROM sets WHERE code = 'lea'"]))]
              (is (= 282 (:sets/card_count lea)))
              (is (= "http://i/lea2.svg" (:sets/icon_svg_uri lea)))
              (is (= 1 (count (jdbc/execute! conn ["SELECT code FROM sets WHERE code = 'lea'"])))))))))))

;; ── The pipeline around the rules ──────────────────────────────────────────

(deftest bulk-source-picks-the-default-cards-entry
  (let [http-get (fn [_]
                   {:status 200
                    :body (json/generate-string
                           {:data [{:type "oracle_cards"
                                    :download_uri "http://x/oracle.json"}
                                   {:type "unique_artwork"}
                                   {:type "default_cards"
                                    :jsonl_download_uri "http://x/cards.json.gz"
                                    :updated_at "2026-12-01T00:00:00+00:00"
                                    :compressed_size 104857600}]})})]
    (let [source (import/bulk-source http-get)]
      (is (= "http://x/cards.json.gz" (:jsonl_download_uri source)))
      (is (= "2026-12-01T00:00:00+00:00" (:updated_at source))))
    (testing "an index without one is an error, not a nil"
      (is (thrown? clojure.lang.ExceptionInfo
                   (import/bulk-source (fn [_]
                                         {:status 200
                                          :body (json/generate-string
                                                 {:data [{:type "oracle_cards"}]})})))))))

(deftest stream-cards-decompresses-gzipped-jsonl
  (let [cards [{:id "a" :name "A"} {:id "b" :name "B"}]]
    (testing "one card per line, gzip decompressed in-process"
      (is (= cards (vec (import/stream-cards
                         (ByteArrayInputStream. (gzipped cards)))))))
    (testing "wrapper punctuation and blank lines are skipped"
      (let [out (java.io.ByteArrayOutputStream.)]
        (with-open [gz (GZIPOutputStream. out)]
          (doseq [line ["[" "{\"id\":\"c\"}," "" "]"]]
            (.write gz (.getBytes (str line "\n") "UTF-8"))))
        (is (= [{:id "c"}]
               (vec (import/stream-cards (ByteArrayInputStream. (.toByteArray out))))))))))

(deftest full-import-writes-cards-sets-and-meta
  (with-db
    (fn [conn]
      (let [bytes (gzipped [(plain-card :id "c1")
                            (plain-card :id "star" :collector_number "13★"
                                        :finishes ["foil"] :prices {:eur_foil "7.50"})
                            (plain-card :id "no" :lang "ja" :games ["paper"])])
            sets-body {:data [{:code "lea" :name "Alpha"}]
                       :has_more false}
            bulk-body {:data [{:type "default_cards"
                               :jsonl_download_uri "local:fixture"
                               :updated_at "2026-12-06T00:00:00+00:00"}]}
            http-get (fn [url]
                       {:status 200
                        :body (json/generate-string
                               (if (= "https://api.scryfall.com/sets" url)
                                 sets-body
                                 bulk-body))})
            stream (constantly (ByteArrayInputStream. bytes))]
        (import/refresh! {:ds conn :http-get-fn http-get :source-stream-fn stream
                          :log (fn [_] nil)})
        ;; The star folds into c1 and is discarded; the Japanese printing is
        ;; dropped. Only c1 remains.
        (is (= #{"c1"} (set (keys (cards-by-id conn)))))
        (testing "the fold ran: the star's price and finish landed on c1"
          (let [c1 (get (cards-by-id conn) "c1")]
            (is (= 7.50 (:cards/price_eur_foil c1)))
            (is (= "nonfoil,foil" (:cards/finishes c1)))))
        (testing "the sets import ran"
          (is (= 1 (count (jdbc/execute! conn ["SELECT code FROM sets"])))))
        (testing "the meta timestamps are set"
          (is (= "2026-12-06T00:00:00+00:00" (vault/get-meta conn "bulk_data_updated_at")))
          (is (some? (vault/get-meta conn "prices_updated_at")))
          (is (some? (vault/get-meta conn "cards_imported_at"))))
        (testing "the post-import indexes are built"
          (is (cs/subset?
               #{"idx_cards_set" "idx_cards_name" "idx_cards_set_num" "idx_holdings_card"}
               (index-names conn))))))))

(deftest prices-only-touches-prices-and-nothing-else
  (with-db
    (fn [conn]
      ;; A card already in, with holdings and a name the pass must not touch.
      (jdbc/execute! conn
                     [(str "INSERT INTO cards (id, name, set_code, collector_number, finishes, price_eur, price_eur_foil)"
                           " VALUES ('c1', 'Old name', 'lea', '13', 'nonfoil', 1.0, NULL)")])
      (jdbc/execute! conn ["INSERT INTO holdings (card_id, collection) VALUES ('c1', 2)"])
      ;; A starred printing already in the database, so a prices-only run can
      ;; update its price - the meaningful case, since prices-only never inserts.
      (jdbc/execute! conn
                     [(str "INSERT INTO cards (id, name, set_code, collector_number, finishes, price_eur, price_eur_foil)"
                           " VALUES ('c1star', 'Star', 'lea', '13', 'foil', NULL, NULL)")])
      (let [bytes (gzipped [(plain-card :id "c1" :name "New name" :set "sld"
                                        :collector_number "99"
                                        :finishes ["foil" "etched"]
                                        :prices {:eur "2.50" :eur_foil "6.00"})
                            ;; A starred printing, even in prices-only mode:
                            ;; nothing is folded, prices are just prices.
                            (plain-card :id "c1star" :collector_number "13★"
                                        :prices {:eur_foil "99.00"})])
            ;; The bulk index the prices-only pass still consults for the
            ;; download URI and the updated_at stamp.
            bulk-body {:data [{:type "default_cards"
                               :jsonl_download_uri "local:fixture"
                               :updated_at "2026-12-06T00:00:00+00:00"}]}
            http-get (fn [_] {:status 200 :body (json/generate-string bulk-body)})
            stream (constantly (ByteArrayInputStream. bytes))]
        (import/refresh! {:ds conn :http-get-fn http-get :source-stream-fn stream
                          :prices-only? true :log (fn [_] nil)})
        (let [c1 (get (cards-by-id conn) "c1")]
          (testing "the two price columns updated"
            (is (= 2.50 (:cards/price_eur c1)))
            (is (= 6.00 (:cards/price_eur_foil c1))))
          (testing "every other column is untouched"
            (is (= "Old name" (:cards/name c1)))
            (is (= "lea" (:cards/set_code c1)))
            (is (= "13" (:cards/collector_number c1)))
            (is (= "nonfoil" (:cards/finishes c1))))
          (testing "holdings are untouched"
            (is (= 2 (:holdings/collection
                      (first (jdbc/execute! conn ["SELECT * FROM holdings WHERE card_id = 'c1'"]))))))
          (testing "the starred printing's price updated, not folded away"
            ;; Prices-only never folds and never inserts: an existing starred
            ;; printing gets its price; a new one would not be created.
            (let [c1star (get (cards-by-id conn) "c1star")]
              (is (some? c1star))
              (is (= 99.00 (:cards/price_eur_foil c1star)))
              (is (= "foil" (:cards/finishes c1star)))))
          (testing "no cards_imported_at on a prices-only run"
            (is (nil? (vault/get-meta conn "cards_imported_at")))
            (is (some? (vault/get-meta conn "prices_updated_at"))))
          (testing "no indexes built on a prices-only run"
            (is (not (contains? (index-names conn) "idx_cards_set")))))))))