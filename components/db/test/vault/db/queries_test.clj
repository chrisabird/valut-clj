(ns vault.db.queries-test
  "The valuation and bookkeeping rules against a fresh migrated schema -- the
   port of the original project's test_queries.py, C-section scope. These are
   the invariants the queries module's docstrings promise: what a collection is
   worth, what counts as collected, how grades and notes survive a save that
   did not mean to touch them, and that the two-axis filters count what
   clicking them shows.

   Written against the public function API so that restructuring the SQL inside
   a rule cannot break the rule's tests. Rules covered here are the section C
   ones (C1-C14); the useful-ranking functions (section D) and the deck and
   sell queries (sections E/F) have their own tests.

   The Python suite covers C4, C5 and C11 only through the routes; the tests
   below assert them directly as well."
  (:require [clojure.test :refer [deftest is testing]]
            [next.jdbc :as jdbc]
            [next.jdbc.result-set :as rs]
            [vault.db.migrator :as migrator]
            [vault.db.queries :as q]))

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

(defn- add-card!
  "One card row with the fields the valuation rules turn on. Prices default to
   unpriced, exactly as the original's fixture does."
  ([conn] (add-card! conn {}))
  ([conn {:keys [id name set-code number rarity type-line colors price price-foil
                 released]
          :or   {id "c1" name "Lightning Bolt" set-code "lea" number "161"
                 rarity "common" type-line "Instant" colors "R"
                 released "1993-07-01"}}]
   (jdbc/execute! conn
                  ["INSERT INTO cards (id, name, set_code, collector_number, mana_cost, type_line, colors, rarity, price_eur, price_eur_foil, released_at) VALUES (?, ?, ?, ?, '{1}{R}', ?, ?, ?, ?, ?, ?)"
                   id name set-code number type-line colors rarity price price-foil released])))

(defn- add-set!
  ([conn] (add-set! conn {}))
  ([conn & {:keys [code name card-count]
            :or   {code "lea" name "Alpha" card-count 302}}]
   (jdbc/execute! conn
                  ["INSERT OR REPLACE INTO sets (code, name, card_count) VALUES (?, ?, ?)"
                   code name card-count])))

(defn- holding!
  "A holdings row straight into the table, for the fixtures that need state
   set_holding! did not produce."
  [conn card-id & {:keys [collection collection-foil playable playable-foil
                          condition condition-foil notes]
                   :or   {collection 0 collection-foil 0 playable 0 playable-foil 0}}]
  (jdbc/execute! conn
                 ["INSERT INTO holdings (card_id, collection, collection_foil, playable, playable_foil, condition, condition_foil, notes) VALUES (?, ?, ?, ?, ?, ?, ?, ?)"
                  card-id collection collection-foil playable playable-foil
                  condition condition-foil notes]))

(defn- note-of
  "Reads the notes column directly: the card row does not carry notes -- the
   card page fetches them with its own query."
  [conn card-id]
  (:notes (jdbc/execute-one! conn
                             ["SELECT notes FROM holdings WHERE card_id = ?" card-id]
                             {:builder-fn rs/as-unqualified-kebab-maps})))

(defn- holdings-rows
  [conn]
  (jdbc/execute-one! conn ["SELECT COUNT(*) AS n FROM holdings"]
                     {:builder-fn rs/as-unqualified-kebab-maps}))

;; ---- C2/C3: valuation ---------------------------------------------------------------

(deftest value-mixes-finishes-at-their-own-prices
  (with-db
    (fn [conn]
      (add-card! conn {:price 1.0 :price-foil 4.0})
      (holding! conn "c1" :collection 3 :collection-foil 1)
      (let [summary (q/collection-summary conn)]
        (is (= 7.0 (:total-value summary)) "3 regular at 1.0 + 1 foil at 4.0")
        (is (= 4 (:total-cards summary)))))))

(deftest missing-price-contributes-nothing-and-is-counted-separately
  (with-db
    (fn [conn]
      ;; A card with no price must not silently lower the total: it is reported
      ;; as unpriced instead, so 'no published price' never reads as 'worth zero'.
      (add-card! conn {:id "c1" :price nil})
      (add-card! conn {:id "c2" :price 2.0})
      (holding! conn "c1" :collection 1)
      (holding! conn "c2" :collection 2)
      (let [summary (q/collection-summary conn)]
        (is (= 4.0 (:total-value summary)))
        (is (= 1 (:unpriced-cards summary)))))))

(deftest rows-with-no-copies-are-not-part-of-the-collection
  (with-db
    (fn [conn]
      (add-card! conn {:price 1.0})
      (holding! conn "c1" :collection 0) ;; a zeroed row must not count
      (let [summary (q/collection-summary conn)]
        (is (= 0 (:distinct-cards summary)))
        (is (= 0 (:total-cards summary)))))))

(deftest playable-copies-are-not-collected-but-are-held
  (with-db
    (fn [conn]
      ;; Set completion counts collection copies only: a card sleeved in a deck
      ;; is not a collected copy of that printing. The dashboard totals count it.
      (add-card! conn {:price 1.0})
      (holding! conn "c1" :playable 4)
      (let [summary (q/collection-summary conn)]
        (is (= 4 (:total-cards summary)))
        (is (= 4 (:playable-cards summary)))
        (is (= 0 (:owned (q/set-stats conn "lea"))))
        (is (= 1 (:missing (q/set-stats conn "lea"))))))))

(deftest foil-only-is-collected
  (with-db
    (fn [conn]
      (add-card! conn {:price 1.0 :price-foil 2.0})
      (holding! conn "c1" :collection-foil 1)
      (is (= 1 (:owned (q/set-stats conn "lea")))))))

;; ---- C9: set stats --------------------------------------------------------------------

(deftest set-owned-value-prices-a-card-once-by-its-best-finish
  (with-db
    (fn [conn]
      ;; A collected card is worth one copy: foil price when a foil is held,
      ;; regular price otherwise -- not the sum of both holdings.
      (add-card! conn {:price 1.0 :price-foil 5.0})
      (holding! conn "c1" :collection 2 :collection-foil 1)
      (is (= 5.0 (:owned-value (q/set-stats conn "lea")))))))

(deftest set-owned-value-falls-back-when-foil-is-unpriced
  (with-db
    (fn [conn]
      ;; Plenty of old foils have no published foil price. A regular price that
      ;; is perfectly well known must not be lost because a foil copy is also held.
      (add-card! conn {:price 1.0 :price-foil nil})
      (holding! conn "c1" :collection 1 :collection-foil 1)
      (is (= 1.0 (:owned-value (q/set-stats conn "lea")))))))

(deftest set-missing-value-uses-regular-price
  (with-db
    (fn [conn]
      (add-card! conn {:price 3.0 :price-foil 9.0})
      (is (= 3.0 (:missing-value (q/set-stats conn "lea")))))))

(deftest set-stats-counts-unpriced-separately
  (with-db
    (fn [conn]
      ;; The owned/missing totals never quietly swallow unpriced cards: each is
      ;; counted beside its value so the page can say so.
      (add-card! conn {:id "c1" :price 1.0})
      (add-card! conn {:id "c2" :price nil})
      (holding! conn "c1" :collection 1)
      (holding! conn "c2" :collection 1)
      (let [stats (q/set-stats conn "lea")]
        (is (= 2 (:cards stats)))
        (is (= 2 (:owned stats)))
        (is (= 1 (:owned-unpriced stats)))
        (is (= 0 (:missing stats)))
        (is (= 0 (:missing-unpriced stats)))
        (is (= 1.0 (:owned-value stats)))))))

(deftest set-stats-orders-rarities-in-the-listing-order
  (with-db
    (fn [conn]
      ;; common, uncommon, rare, mythic -- inserted out of order, read back in
      ;; RARITY_ORDER; an unlisted rarity sorts last.
      (add-card! conn {:id "m" :rarity "mythic"})
      (add-card! conn {:id "c" :rarity "common"})
      (add-card! conn {:id "u" :rarity "uncommon"})
      (add-card! conn {:id "x" :rarity "something-new"})
      (is (= ["common" "uncommon" "mythic" "something-new"]
             (mapv :rarity (:rarities (q/set-stats conn "lea"))))))))

;; ---- C7/C10: the two-axis filters ----------------------------------------------------

(deftest axis-filters-combine-across-two-independent-questions
  (with-db
    (fn [conn]
      ;; collection=missing with play=owned is the card set aside to play but
      ;; never collected -- a question a single 'owned' filter cannot ask.
      (add-card! conn {:id "c1"}) ;; collected and playable
      (add-card! conn {:id "c2"}) ;; playable only
      (add-card! conn {:id "c3"}) ;; nothing
      (holding! conn "c1" :collection 1 :playable 1)
      (holding! conn "c2" :playable 1)
      (is (= ["c2"] (mapv :id (q/cards-in-set conn "lea" "missing" "owned")))))))

(deftest filter-counts-match-what-clicking-the-filter-shows
  (with-db
    (fn [conn]
      ;; Each axis's counts are taken within the other axis's current choice, so
      ;; every number beside a chip is what clicking it would actually display.
      (add-card! conn {:id "c1"})
      (add-card! conn {:id "c2"})
      (holding! conn "c1" :collection 1 :playable 1)
      (holding! conn "c2" :playable 1)
      (let [counts (q/set-filter-counts conn "lea" "owned")]
        ;; "In play" counts within "collected" cards: only c1 is both.
        (is (= 1 (get-in counts [:play :owned])))
        (is (= 1 (get-in counts [:play :all])))
        (is (= 1 (get-in counts [:collection :owned])))
        (is (= 2 (get-in counts [:collection :all])))))))

(deftest cards-page-orders-by-collector-number-numerically
  (with-db
    (fn [conn]
      ;; '10' sorts after '2', not after '1': collector numbers are strings in
      ;; the database and must be compared as numbers first.
      (doseq [[i num] (map vector (range) ["10" "2" "1" "161"])]
        (add-card! conn {:id (str "c" i) :number num}))
      (is (= ["1" "2" "10" "161"]
             (mapv :collector-number (q/cards-in-set conn "lea")))))))

(deftest count-cards-in-set-matches-the-page-filter
  (with-db
    (fn [conn]
      ;; The pagination footer's count and the page itself must agree.
      (add-card! conn {:id "c1"})
      (add-card! conn {:id "c2"})
      (holding! conn "c1" :collection 1 :playable 1)
      (holding! conn "c2" :playable 1)
      (is (= 1 (q/count-cards-in-set conn "lea" "missing" "owned")))
      (is (= 2 (q/count-cards-in-set conn "lea")))
      (is (= 1 (q/count-cards-in-set conn "lea" "owned"))))))

;; ---- C13: writing holdings ------------------------------------------------------------

(deftest saving-all-zero-removes-the-row
  (with-db
    (fn [conn]
      ;; An empty bookkeeping row is noise; the committed database stays free of
      ;; them and re-adding later starts clean.
      (add-card! conn)
      (q/set-holding! conn "c1" (zipmap q/count-columns (repeat 3)))
      (is (= 1 (:n (holdings-rows conn))))
      (q/set-holding! conn "c1" (zipmap q/count-columns (repeat 0)))
      (is (= 0 (:n (holdings-rows conn)))))))

(deftest partial-count-dicts-must-be-merged-by-the-caller
  (with-db
    (fn [conn]
      ;; set-holding! writes the complete state; a key left out is zero. This
      ;; is the contract the app's _counts relies on -- pinning it here so a
      ;; change to the SQL upsert cannot quietly flip it.
      (add-card! conn)
      (q/set-holding! conn "c1" {:collection 1 :collection-foil 0
                                 :playable 2 :playable-foil 0})
      (q/set-holding! conn "c1" {:collection 1}) ;; partial: the rest go to zero
      (let [row (q/card-by-id conn "c1")]
        (is (= 1 (:collection row)))
        (is (= 0 (:playable row)))))))

(deftest keep-conditions-sentinel-leaves-grades-alone
  (with-db
    (fn [conn]
      ;; The tick lists save counts and nothing else; a save that meant nothing
      ;; by condition must not wipe the grade the card page recorded.
      (add-card! conn)
      (q/set-holding! conn "c1" {:collection 1 :collection-foil 0
                                 :playable 0 :playable-foil 0}
                      nil {:condition "NM" :condition-foil nil})
      (q/set-holding! conn "c1" {:collection 2 :collection-foil 0
                                 :playable 0 :playable-foil 0}) ;; keep-conditions
      (let [row (q/card-by-id conn "c1")]
        (is (= "NM" (:condition row)))
        (is (= 2 (:collection row)))))))

(deftest giving-up-the-last-copy-gives-up-its-grade
  (with-db
    (fn [conn]
      ;; A grade describes a card you are keeping; a copy given up takes its
      ;; grade with it rather than leaving one on a card that is no longer there.
      (add-card! conn)
      (q/set-holding! conn "c1" {:collection 1 :collection-foil 0
                                 :playable 0 :playable-foil 0}
                      nil {:condition "MT" :condition-foil nil})
      (q/set-holding! conn "c1" {:collection 0 :collection-foil 0
                                 :playable 0 :playable-foil 0}
                      nil {:condition nil :condition-foil nil})
      ;; All-zero deletes the row outright, so re-add a playable copy to see that
      ;; the grade column came back empty rather than carrying "MT".
      (q/set-holding! conn "c1" {:collection 0 :collection-foil 0
                                 :playable 1 :playable-foil 0})
      (let [row (q/card-by-id conn "c1")]
        (is (nil? (:condition row)))
        (is (= 1 (:playable row)))))))

(deftest unrecognised-grade-is-stored-as-ungraded
  (with-db
    (fn [conn]
      ;; An unknown code is not passed through; the column only ever holds the
      ;; Cardmarket vocabulary or NULL.
      (add-card! conn)
      (q/set-holding! conn "c1" {:collection 1 :collection-foil 0
                                 :playable 0 :playable-foil 0}
                      nil {:condition "PRISTINE" :condition-foil nil})
      (is (nil? (:condition (q/card-by-id conn "c1")))))))

(deftest notes-survive-a-save-that-did-not-mention-them
  (with-db
    (fn [conn]
      ;; keep-notes is how the tick lists avoid erasing a note written on the
      ;; card page -- the same rule as conditions, for the same reason.
      (add-card! conn)
      (q/set-holding! conn "c1" {:collection 1 :collection-foil 0
                                 :playable 0 :playable-foil 0}
                      "German printing")
      (q/set-holding! conn "c1" {:collection 2 :collection-foil 0
                                 :playable 0 :playable-foil 0}) ;; keep-notes
      (is (= "German printing" (note-of conn "c1")))
      (q/set-holding! conn "c1" {:collection 2 :collection-foil 0
                                 :playable 0 :playable-foil 0}
                      "") ;; cleared on purpose
      ;; An empty note is stored as NULL, not as "": one meaning, however it is
      ;; written -- the card page renders both the same.
      (is (nil? (note-of conn "c1"))))))

;; ---- the useful filter's clause, as the C-scope queries consume it ------------------------

(deftest useful-filter-is-name-membership-and-an-empty-set-shows-nothing
  (with-db
    (fn [conn]
      ;; An empty flagged list must show nothing, not everything -- 'no rarity
      ;; could be ranked' is not licence to pass the whole set through.
      (add-card! conn {:id "k0" :name "Common 0" :set-code "chk" :number "0"})
      (add-card! conn {:id "k1" :name "Common 1" :set-code "chk" :number "1"})
      (let [empty {"common" {:n 15 :median 0.25 :threshold nil :names []}}]
        (is (= 0 (q/count-cards-in-set conn "chk" "all" "all" empty)))
        (is (= [] (q/cards-in-set conn "chk" "all" "all" empty))))
      (let [baselines {"common" {:n 15 :median 0.25 :threshold 0.25
                                 :names ["Common 0"]}}]
        (is (= ["Common 0"] (mapv :name (q/cards-in-set conn "chk" "all" "all" baselines))))
        (is (= 1 (q/count-cards-in-set conn "chk" "all" "all" baselines)))))))

(deftest useful-names-deduplicates-across-rarities
  (is (= ["Ancestral Recall" "Black Lotus"]
         (q/useful-names {"common" {:names ["Black Lotus"]}
                          "rare"   {:names ["Black Lotus" "Ancestral Recall"]}}))))

;; ---- D: useful ranking ----------------------------------------------------------------------

(defn- add-priced-group!
  "Insert a rarity group as one printing per price, non-basic types -- the
   fixture shape the original's make_priced_group uses."
  [conn rarity prices]
  (doseq [[i price] (map vector (range) prices)]
    (jdbc/execute! conn
                   ["INSERT INTO cards (id, name, set_code, collector_number, type_line, rarity, price_eur) VALUES (?, ?, 'chk', ?, 'Creature', ?, ?)"
                    (str rarity i)
                    (str (.toUpperCase (subs rarity 0 1)) (subs rarity 1) " " i)
                    (str i) rarity (double price)])))

(deftest threshold-is-a-quantile-with-a-floor-and-a-minimum-group
  (let [prices (mapv double (range 1 31))]            ; 30 cards
    ;; top10% of 30 is 3 cards; the threshold is the 3rd dearest price, so
    ;; exactly three cards clear it.
    (is (= 28.0 (q/useful-threshold prices 0.10)))
    (is (= 3 (count (filter #(>= % (q/useful-threshold prices 0.10)) prices))))
    ;; A 15-card group has its top 10% (1.5 -> 2) floored at 3 flagged cards.
    (let [small (mapv double (range 1 16))]
      (is (= 13.0 (q/useful-threshold small 0.10)))
      (is (= 3 (count (filter #(>= % (q/useful-threshold small 0.10)) small)))))
    ;; Below MIN_USEFUL_GROUP there is no opinion at all, not a zero threshold.
    (is (nil? (q/useful-threshold (repeat 11 1.0) 0.10)))))

(deftest baselines-rank-by-name-at-the-cheapest-printing
  (with-db
    (fn [conn]
      ;; Two treatments of one name are priced once, at the cheaper printing:
      ;; a EUR 40 borderless version of a mediocre card is not a useful card.
      ;;
      ;; The duplicate has to sit *above* the cutoff the group would otherwise
      ;; set for the name to prove the point: if every price in the group is the
      ;; same, the threshold lands on that price and the expensive treatment is
      ;; flagged anyway, testing nothing.
      ;;
      ;; Common 0 exists twice: at EUR 0.5 (its plain printing) and EUR 9.0
      ;; (its "borderless" treatment). The rest of the group is priced below
      ;; the cutoff the group's own top slice would set, so a name can only be
      ;; flagged by clearing EUR 2.0 on its cheapest printing.
      (add-priced-group! conn "common" (concat (repeat 6 0.5) [1.0 1.1 1.2] (repeat 9 2.0)))
      (jdbc/execute! conn
                     ["INSERT INTO cards (id, name, set_code, collector_number, type_line, rarity, price_eur) VALUES ('dup', 'Common 0', 'chk', '99', 'Creature', 'common', 9.0)"])
      (let [baselines (q/set-useful-baselines conn "chk")
            flagged (:names (get baselines "common"))]
        ;; The group ranks Common 0 at EUR 0.5, below the EUR 2.0 cutoff: the
        ;; EUR 9 treatment is the treatment being priced, not the card.
        (is (not (contains? (set flagged) "Common 0")))
        ;; The nine EUR 2.0 printings carry nine distinct names and clear together.
        (is (= ["Common 10" "Common 11" "Common 12" "Common 13" "Common 14"
                "Common 15" "Common 16" "Common 17" "Common 9"]
               flagged))))))

(deftest baselines-exclude-basic-lands
  (with-db
    (fn [conn]
      ;; A basic land's price is print-run scarcity, not playability, and it
      ;; crowds out the commons. Snow basics are included in the exclusion.
      (add-priced-group! conn "common" (repeat 15 0.25))
      (jdbc/execute! conn
                     ["INSERT INTO cards (id, name, set_code, collector_number, type_line, rarity, price_eur) VALUES ('b1', 'Snow-Covered Forest', 'chk', '260', 'Basic Snow Land - Forest', 'common', 5.0)"])
      (jdbc/execute! conn
                     ["INSERT INTO cards (id, name, set_code, collector_number, type_line, rarity, price_eur) VALUES ('b2', 'Mountain', 'chk', '262', 'Basic Land - Mountain', 'common', 6.0)"])
      (let [baselines (q/set-useful-baselines conn "chk")
            names (set (:names (get baselines "common")))]
        (is (not (contains? names "Mountain")))
        (is (not (contains? names "Snow-Covered Forest")))))))

(deftest annotate-marks-unranked-and-unpriced-as-no-opinion
  (with-db
    (fn [_conn]
      ;; Unscored is a different answer from unremarkable: a card whose rarity
      ;; could not be ranked gets no multiple, and neither does an unpriced one.
      (let [baselines {"common" {:n 20 :median 1.0 :threshold 2.0 :names ["Cheap"]}}
            cards (q/annotate-useful!
                   [{:name "Cheap" :rarity "common" :price-eur 2.5 :type-line "Creature"}
                    {:name "Unranked" :rarity "mythic" :price-eur 50.0 :type-line "Creature"}
                    {:name "Cheap" :rarity "common" :price-eur nil :type-line "Creature"}]
                   baselines)
            [c0 c1 c2] cards]
        (is (true? (:useful c0)))
        (is (= 2.5 (:useful-mult c0)))
        (is (false? (:useful c1)))
        (is (nil? (:useful-mult c1)))
        (is (true? (:useful c2)))
        (is (nil? (:useful-mult c2)))))))

;; ---- C11/C12: search and lookup (route-covered in Python, asserted here directly) --------

(deftest search-cards-ranks-exact-then-prefix-then-substring
  (with-db
    (fn [conn]
      ;; Exact matches first, then prefix, then substring -- the order a name
      ;; search shows them in.
      (add-card! conn {:id "s1" :name "Lightning Bolt"})
      (add-card! conn {:id "s2" :name "Lightning"})
      (add-card! conn {:id "s3" :name "The Lightning Bolt of Doom"})
      ;; "Lightning" is an exact match and sorts first; then the prefix match
      ;; "Lightning Bolt"; then the substring-only match.
      (is (= ["Lightning" "Lightning Bolt" "The Lightning Bolt of Doom"]
             (mapv :name (q/search-cards conn "lightning")))))))

(deftest search-cards-is-case-insensitive-and-limited
  (with-db
    (fn [conn]
      (add-card! conn {:id "s1" :name "Counterspell"})
      (is (= 1 (count (q/search-cards conn "COUNTERSPELL"))))
      (is (= [] (q/search-cards conn "nope"))))))

(deftest card-by-id-folds-in-the-holdings
  (with-db
    (fn [conn]
      (add-card! conn {:price 2.0})
      (holding! conn "c1" :collection 2)
      (let [row (q/card-by-id conn "c1")]
        (is (= "Lightning Bolt" (:name row)))
        (is (= 2 (:collection row)))
        (is (= 4.0 (:value row)) "the card row values every held copy, unlike set-stats' per-card price")
        (is (= "lea" (:set-name row)) "no sets row, so the code stands in for the name"))
      (testing "an unknown id is nil, not an error"
        (is (nil? (q/card-by-id conn "nope")))))))

;; ---- C4: My Sets tables (route-covered in Python, asserted here directly) ------------------

(deftest sets-holding-lists-sets-in-release-order-on-either-axis
  (with-db
    (fn [conn]
      (add-set! conn {:code "lea" :name "Alpha" :card-count 302})
      (add-set! conn {:code "som" :name "Mystery Booster" :card-count 100})
      (jdbc/execute! conn ["UPDATE sets SET released_at = '1993-07-01' WHERE code = 'lea'"])
      (jdbc/execute! conn ["UPDATE sets SET released_at = '2019-11-15' WHERE code = 'som'"])
      (add-card! conn {:id "a1" :set-code "lea"})
      (add-card! conn {:id "a2" :set-code "som"})
      ;; a2 is playable-only: it must appear under :play but not :collection.
      (q/set-holding! conn "a1" {:collection 1})
      (q/set-holding! conn "a2" {:playable 1})
      (is (= ["lea"] (mapv :set-code (q/sets-holding conn :collection))))
      (is (= ["som"] (mapv :set-code (q/sets-holding conn :play))))
      ;; Both tables describe everything held in the set identically.
      (is (= 1 (:total-cards (first (q/sets-holding conn :play)))))
      ;; The default axis is :collection; a1 also playable does not change that.
      (q/set-holding! conn "a1" {:collection 1 :playable 1})
      (is (= ["lea"] (mapv :set-code (q/sets-holding conn))))
      ;; Release order, oldest first: lea (1993) before som (2019).
      (is (= ["lea" "som"] (mapv :set-code (q/sets-holding conn :play)))))))

(deftest sets-holding-completion-uses-the-local-printings
  (with-db
    (fn [conn]
      ;; Completion is measured against the printings in this database, not
      ;; Scryfall's card_count -- the two differ and only one is real here.
      (add-set! conn {:code "lea" :name "Alpha" :card-count 302})
      (add-card! conn {:id "a1" :set-code "lea"})
      (holding! conn "a1" :collection 1)
      (let [row (first (q/sets-holding conn))]
        (is (= 1 (:set-total row)))
        (is (= 302 (:scryfall-card-count row)))
        (is (= 1 (:distinct-owned row)))))))

;; ---- C5: browse-sets (route-covered in Python, asserted here directly) --------------------

(deftest all-sets-lists-every-set-with-its-collected-count
  (with-db
    (fn [conn]
      (add-set! conn {:code "lea" :name "Alpha" :card-count 302})
      (add-set! conn {:code "som" :name "Mystery Booster" :card-count 100})
      (jdbc/execute! conn ["UPDATE sets SET released_at = '1993-07-01' WHERE code = 'lea'"])
      (jdbc/execute! conn ["UPDATE sets SET released_at = '2019-11-15' WHERE code = 'som'"])
      (add-card! conn {:id "a1" :set-code "lea"})
      (holding! conn "a1" :collection 1)
      ;; Newest first.
      (is (= ["som" "lea"] (mapv :set-code (q/all-sets conn))))
      (is (= 0 (:distinct-owned (first (q/all-sets conn))))
          "a set with no holdings reports 0, not nil")
      (is (= 1 (:distinct-owned (second (q/all-sets conn))))))))

(deftest all-sets-search-matches-name-or-code-case-insensitively
  (with-db
    (fn [conn]
      (add-set! conn {:code "lea" :name "Alpha" :card-count 302})
      (add-set! conn {:code "som" :name "Mystery Booster" :card-count 100})
      (is (= ["lea"] (mapv :set-code (q/all-sets conn "alpha"))))
      (is (= ["som"] (mapv :set-code (q/all-sets conn "SOM"))))
      (is (= [] (q/all-sets conn "nope"))))))

;; ---- want lists ----------------------------------------------------------------------------

(deftest want-list-groups-by-name-across-printings
  (with-db
    (fn [conn]
      ;; Several printings of one card can be missing at once (four Forests);
      ;; Cardmarket matches on the name, so '4 Forest' says it once and correctly.
      (add-card! conn {:id "f1" :name "Forest" :number "260"})
      (add-card! conn {:id "f2" :name "Forest" :number "261"})
      (add-card! conn {:id "b" :name "Lightning Bolt" :number "161"})
      (is (= {"Forest" 2 "Lightning Bolt" 1}
             (into {} (map (fn [w] [(:name w) (:quantity w)]) (q/want-list conn "lea"))))))))

(deftest want-list-excludes-collected-cards
  (with-db
    (fn [conn]
      (add-card! conn)
      (holding! conn "c1" :collection-foil 1) ;; a foil copy still collects
      (is (= [] (q/want-list conn "lea"))))))

;; ---- C14: the grade vocabulary ---------------------------------------------------------------

(deftest the-grade-vocabulary-matches-cardmarket
  (is (= ["MT" "NM" "EX" "GD" "LP" "PL" "PO"] q/conditions))
  (is (= {"MT" "Mint" "NM" "Near Mint" "EX" "Excellent" "GD" "Good"
          "LP" "Light Played" "PL" "Played" "PO" "Poor"}
         q/condition-labels))
  (testing "the save sentinels are distinct from any real value"
    (is (not= q/keep-notes nil))
    (is (not= q/keep-conditions nil))
    (is (not= q/keep-notes q/keep-conditions))))
;; ---- E: decks -------------------------------------------------------------------------------------

(deftest deck-value-prices-sleeved-copies-at-the-regular-price
  (with-db
    (fn [conn]
      ;; Decks sleeve regular copies first; the foil price only prices a copy
      ;; whose regular playable pool is empty.
      (add-card! conn {:price 1.0 :price-foil 8.0})
      (holding! conn "c1" :playable 2 :playable-foil 1)
      (let [deck (q/create-deck! conn "Budget")]
        (q/add-deck-card! conn deck "c1" "main" 2)
        (q/add-deck-card! conn deck "c1" "main" 1)
        (let [row (q/deck-by-id conn deck)]
          (is (= 3 (:main-cards row)))
          (is (= 3.0 (:value row)) "regular price, not foil"))))))

(deftest deck-value-uses-foil-only-when-no-regular-pool-exists
  (with-db
    (fn [conn]
      (add-card! conn {:price 1.0 :price-foil 8.0})
      (holding! conn "c1" :playable-foil 2)
      (let [deck (q/create-deck! conn "Foil only")]
        (q/add-deck-card! conn deck "c1" "side" 2)
        (is (= 16.0 (:value (q/deck-by-id conn deck))))))))

(deftest deck-short-is-a-comparison-not-a-deduction
  (with-db
    (fn [conn]
      ;; A deck is a claim on playable copies, not a withdrawal: promising a
      ;; printing to more decks than you own shows as short, in every deck
      ;; holding it, without the holdings ever changing.
      (add-card! conn {:price 1.0})
      (holding! conn "c1" :playable 1)
      (let [a (q/create-deck! conn "A")
            b (q/create-deck! conn "B")]
        (q/add-deck-card! conn a "c1" "main" 1)
        (q/add-deck-card! conn b "c1" "main" 1)
        (is (= 1 (:short (q/deck-by-id conn a))))
        (is (= 1 (:short (q/deck-by-id conn b))))
        (is (= 1 (:playable (q/card-by-id conn "c1"))) "untouched")))))

(deftest deleting-a-deck-never-touches-the-cards
  (with-db
    (fn [conn]
      (add-card! conn)
      (holding! conn "c1" :playable 4)
      (let [deck (q/create-deck! conn "Gone")]
        (q/add-deck-card! conn deck "c1" "main" 4)
        (q/delete-deck! conn deck)
        (is (= [] (q/list-decks conn)))
        (is (= 4 (:playable (q/card-by-id conn "c1"))))))))

(deftest deck-moves-merge-and-zero-removes
  (with-db
    (fn [conn]
      ;; Main and side are separate rows for one printing; moving merges with
      ;; what is already there, and a zero quantity removes the row entirely.
      (add-card! conn)
      (let [deck (q/create-deck! conn "M")]
        (q/add-deck-card! conn deck "c1" "main" 2)
        (q/add-deck-card! conn deck "c1" "side" 1)
        (q/move-deck-card! conn deck "c1" "main")
        (let [rows (jdbc/execute! conn ["SELECT section, quantity FROM deck_cards ORDER BY section"]
                                  {:builder-fn rs/as-unqualified-kebab-maps})]
          (is (= [["side" 3]] (mapv (fn [r] [(:section r) (:quantity r)]) rows))))
        (q/set-deck-card! conn deck "c1" "side" 0)
        (is (= 0 (:n (jdbc/execute-one! conn ["SELECT COUNT(*) AS n FROM deck_cards"]
                                        {:builder-fn rs/as-unqualified-kebab-maps}))))))))

(deftest adding-twice-accumulates-rather-than-replacing
  (with-db
    (fn [conn]
      ;; Adding the same card twice means a second copy; overwriting would make
      ;; the second click undo the first.
      (add-card! conn)
      (let [deck (q/create-deck! conn "D")]
        (q/add-deck-card! conn deck "c1" "main" 1)
        (q/add-deck-card! conn deck "c1" "main" 1)
        (let [row (q/deck-by-id conn deck)]
          (is (= 2 (:main-cards row)))
          (is (= 1 (:distinct-cards row))))))))

(deftest deck-cards-carry-the-playable-pool-and-in-decks
  (with-db
    (fn [conn]
      ;; The deck page shows in_decks/playable_pool per printing; both come
      ;; from the query, not from post-processing.
      (add-card! conn {:price 2.0})
      (holding! conn "c1" :playable 3)
      (let [deck (q/create-deck! conn "D")
            _    (q/add-deck-card! conn deck "c1" "main" 2)
            row  (first (q/deck-cards conn deck))]
        (is (= 2 (:quantity row)))
        (is (= "main" (:section row)))
        (is (= 3 (:playable-pool row)))
        (is (= 2 (:in-decks row)))
        (is (= 2.0 (:unit-price row)))
        (is (= 4.0 (:line-value row)))))))

(deftest search-deck-candidates-is-playable-only-by-default
  (with-db
    (fn [conn]
      ;; A deck is built from cards set aside to be played; offering the
      ;; collection by default is how binder copies end up sleeved by accident.
      (add-card! conn {:id "p1" :name "Lightning Bolt" :number "1"})
      (add-card! conn {:id "p2" :name "Counterspell" :number "2"})
      (holding! conn "p1" :playable 1)
      (holding! conn "p2" :collection 1)
      (let [default-results (q/search-deck-candidates conn "lightning")
            widened-results (q/search-deck-candidates conn "lightning" true)]
        (is (= 1 (count default-results)) "playable-only by default")
        (is (= 1 (count widened-results)) "include-collection widens"))
      ;; A card that is only collected must appear when include-collection is true.
      (let [results (q/search-deck-candidates conn "counterspell" true)]
        (is (= 1 (count results)))
        (is (= 0 (:playable-pool (first results))))))))

(deftest decks-using-lists-which-decks-hold-a-printing
  (with-db
    (fn [conn]
      (add-card! conn)
      (let [d1 (q/create-deck! conn "Alpha")
            d2 (q/create-deck! conn "Beta")]
        (q/add-deck-card! conn d1 "c1" "main" 2)
        (q/add-deck-card! conn d2 "c1" "side" 1)
        (let [rows (q/decks-using conn "c1")]
          (is (= 2 (count rows)))
          (is (= #{"Alpha" "Beta"} (set (map :name rows))))
          (is (= #{"main" "side"} (set (map :section rows)))))))))

(deftest short-list-is-in-decks-exceeding-playable-pool
  (with-db
    (fn [conn]
      ;; Reconciliation by comparison, never by deduction.
      (add-card! conn {:id "short1" :name "Short Card" :number "1"})
      (add-card! conn {:id "ok1" :name "Fine Card" :number "2"})
      (holding! conn "short1" :playable 1)
      (holding! conn "ok1" :playable 2)
      (let [deck (q/create-deck! conn "D")]
        (q/add-deck-card! conn deck "short1" "main" 2) ;; 2 promised, 1 exists
        (q/add-deck-card! conn deck "ok1" "main" 2)    ;; 2 promised, 2 exist
        (let [shorts (q/short-list conn deck)]
          (is (= 1 (count shorts)))
          (is (= "Short Card" (:name (first shorts))))
          (is (= 2 (:in-decks (first shorts))))
          (is (= 1 (:playable-pool (first shorts)))))))))

(deftest invalid-section-and-qty-below-one-are-ignored
  (with-db
    (fn [conn]
      ;; The layer that decides whether a mutation is legal is the route;
      ;; this layer silently ignores what it cannot honour.
      (add-card! conn)
      (let [deck (q/create-deck! conn "D")]
        (q/add-deck-card! conn deck "c1" "extra" 1)  ;; invalid section
        (q/add-deck-card! conn deck "c1" "main" 0)   ;; qty < 1
        (is (= 0 (:n (jdbc/execute-one! conn ["SELECT COUNT(*) AS n FROM deck_cards"]
                                        {:builder-fn rs/as-unqualified-kebab-maps}))))
        (q/set-deck-card! conn deck "c1" "bogus" 5)  ;; invalid section
        (q/move-deck-card! conn deck "c1" "bogus")   ;; invalid section
        (is (= 0 (:n (jdbc/execute-one! conn ["SELECT COUNT(*) AS n FROM deck_cards"]
                                        {:builder-fn rs/as-unqualified-kebab-maps}))))))))

;; ---- F: the sell screen ---------------------------------------------------------------------------

(deftest sell-prices-the-dearest-finish-held
  (with-db
    (fn [conn]
      ;; A EUR 40 foil must not hide behind a EUR 0.10 regular merely because
      ;; both are set aside to play: sell is what one copy would fetch.
      (add-card! conn {:price 0.10 :price-foil 40.0})
      (holding! conn "c1" :playable 1 :playable-foil 1)
      (let [rows (q/sell-candidates conn)]
        (is (= 1 (count rows)))
        (is (= 40.0 (:sell-unit (first rows))))
        (is (= 40.10 (:sell-value (first rows))))))))

(deftest sell-ignores-a-finish-you-dont-hold
  (with-db
    (fn [conn]
      ;; Only finishes actually held are considered: a card held as a single
      ;; ordinary copy is priced at the ordinary price however dear its foil
      ;; printing happens to be.
      (add-card! conn {:price 0.5 :price-foil 99.0})
      (holding! conn "c1" :playable 2)
      (let [rows (q/sell-candidates conn)]
        (is (= 0.5 (:sell-unit (first rows))))
        (is (= 1.0 (:sell-value (first rows))))))))

(deftest sell-never-offers-collection-copies
  (with-db
    (fn [conn]
      (add-card! conn {:price 5.0})
      (holding! conn "c1" :collection 4)
      (is (= [] (q/sell-candidates conn)))
      (is (= 0 (:cards (q/sell-totals conn)))))))

(deftest free-copies-are-whats-left-after-decks-claim-them
  (with-db
    (fn [conn]
      ;; Free counts copies no deck has claimed; selling past that costs a deck
      ;; a card, and the page must be able to say so.
      (add-card! conn {:price 2.0})
      (holding! conn "c1" :playable 4)
      (let [deck (q/create-deck! conn "Claimed")]
        (q/add-deck-card! conn deck "c1" "main" 3)
        (let [rows (q/sell-candidates conn 0 [] [] true)]
          (is (= 1 (:free-copies (first rows))))
          (is (= 2.0 (:sell-value (first rows)))))))))

(deftest a-deck-claiming-more-than-exists-frees-nothing
  (with-db
    (fn [conn]
      ;; Over-promising clamps at zero rather than going negative: the deck page
      ;; shows it as short, the sell page shows nothing free.
      (add-card! conn {:price 2.0})
      (holding! conn "c1" :playable 1)
      (let [a (q/create-deck! conn "A")
            b (q/create-deck! conn "B")]
        (q/add-deck-card! conn a "c1" "main" 1)
        (q/add-deck-card! conn b "c1" "main" 1)
        (is (= [] (q/sell-candidates conn 0 [] [] true)))))))

(deftest sell-threshold-excludes-unpriced-cards
  (with-db
    (fn [conn]
      ;; A card with no published price cannot clear a threshold, so it drops
      ;; out rather than being read as worth nothing -- but with no threshold it
      ;; stays, and sell-totals still counts it.
      (add-card! conn {:id "c1"})
      (add-card! conn {:id "c2" :price 3.0})
      (holding! conn "c1" :playable 1)
      (holding! conn "c2" :playable 1)
      (is (= ["c2" "c1"] (map :id (q/sell-candidates conn))))
      (is (= ["c2"] (map :id (q/sell-candidates conn 1.0))))
      (is (= 1 (:unpriced (q/sell-totals conn)))))))

(deftest sell-colour-and-rarity-filters-are-bound-not-interpolated
  (with-db
    (fn [conn]
      ;; The filter values come from the query string; a code that is valid has
      ;; to be matched as data, and colourless is the empty string, not a letter.
      (add-card! conn {:id "c1" :colors "RW" :rarity "rare"})
      (add-card! conn {:id "c2" :colors "U" :rarity "common"})
      (holding! conn "c1" :playable 1)
      (holding! conn "c2" :playable 1)
      (is (= ["c1"] (map :id (q/sell-candidates conn 0 ["R"] [] false))))
      (is (= [] (q/sell-candidates conn 0 ["C"] [] false)))
      (is (= ["c2"] (map :id (q/sell-candidates conn 0 [] ["common"] false)))))))

(deftest sell-totals-narrow-in-step-with-the-listing
  (with-db
    (fn [conn]
      ;; free-only narrows the totals to the copies no deck has claimed, so the
      ;; page never shows a total that only holds if you strip your decks.
      (add-card! conn {:price 2.0})
      (holding! conn "c1" :playable 4)
      (let [deck (q/create-deck! conn "Claimed")]
        (q/add-deck-card! conn deck "c1" "main" 3)
        (is (= 4 (:copies (q/sell-totals conn))))
        (is (= 1 (:copies (q/sell-totals conn [] [] true))))
        (is (= 8.0 (:value (q/sell-totals conn))))
        (is (= 2.0 (:value (q/sell-totals conn [] [] true))))))))

(deftest search-cards-filters-test
  (with-db
    (fn [conn]
      ;; The search page's filters, each narrowing the same term: a set filter,
      ;; a prefix type filter, AND colour chips, an exact rarity, and a
      ;; limit/offset slice with a matching count for the footer.
      (add-card! conn {:id "bolt" :name "Lightning Bolt" :set-code "lea" :number "161"
                       :type-line "Instant" :rarity "common" :colors "R"})
      (add-card! conn {:id "cs" :name "Counterspell" :set-code "lea" :number "61"
                       :type-line "Instant" :rarity "rare" :colors "U"})
      ;; "Light Up" matches the term "light" but not "lightning": the
      ;; substring test is the whole term, not a fragment of it.
      (add-card! conn {:id "lu" :name "Light Up" :set-code "lea" :number "43"
                       :type-line "Instant" :rarity "common" :colors "W"})
      (add-card! conn {:id "strike" :name "Lightning Strike" :set-code "som" :number "161"
                       :type-line "Instant" :rarity "uncommon" :colors "R"})
      ;; "creature" type_line prefix: Grizzly Bears matches, Squirrel -- whose
      ;; type_line only mentions creature as a subtype -- must not.
      (add-card! conn {:id "grizzly" :name "Grizzly Bears" :set-code "lea" :number "169"
                       :type-line "Creature — Bear" :rarity "common" :colors "GU"})
      (add-card! conn {:id "squirrel" :name "Squirrel" :set-code "lea" :number "170"
                       :type-line "Subtype creature" :rarity "common" :colors "G"})
      ;; "G" alone lacks U; the WUBRG card carries both among five; the
      ;; colourless card's empty colors string carries no chip.
      (add-card! conn {:id "g-leaf" :name "G Leaf" :set-code "lea" :number "173"
                       :type-line "Instant" :rarity "common" :colors "G"})
      (add-card! conn {:id "wubrg" :name "Wubrg Bolt" :set-code "lea" :number "171"
                       :type-line "Instant" :rarity "common" :colors "WUBRG"})
      (add-card! conn {:id "colourless" :name "Colourless Bolt" :set-code "lea" :number "172"
                       :type-line "Instant" :rarity "common" :colors ""})

      (testing "unfiltered: every match, existing ranking preserved"
        ;; Both matches are prefix matches ("Lightning *"), ranked equally and
        ;; ordered alphabetically: "Lightning Bolt" precedes "Lightning Strike".
        (is (= ["Lightning Bolt" "Lightning Strike"]
               (mapv :name (q/search-cards conn "lightning")))))

      (testing "set filter: only that set's printings"
        (is (= ["Lightning Bolt"]
               (mapv :name (q/search-cards conn "lightning" {:set-code "lea"}))))
        (is (= ["Lightning Strike"]
               (mapv :name (q/search-cards conn "lightning" {:set-code "som"})))))

      (testing "type filter: case-insensitive prefix, not substring"
        (is (= ["Grizzly Bears"]
               (mapv :name (q/search-cards conn "" {:type "creature"}))))
        ;; Uppercase the same prefix matches the same rows.
        (is (= ["Grizzly Bears"]
               (mapv :name (q/search-cards conn "" {:type "CREATURE"})))))

      (testing "colours AND: a card must carry every requested colour"
        ;; "GU" carries both; the WUBRG card carries both among five.
        (is (= ["Grizzly Bears" "Wubrg Bolt"]
               (mapv :name (q/search-cards conn "" {:colors ["G" "U"]}))))
        ;; "G" alone lacks U; the colourless "" carries neither.
        (is (not (contains? (set (mapv :name (q/search-cards conn "" {:colors ["G" "U"]})))
                            "Squirrel")))
        (is (not (contains? (set (mapv :name (q/search-cards conn "" {:colors ["G" "U"]})))
                            "G Leaf")))
        (is (not (contains? (set (mapv :name (q/search-cards conn "" {:colors ["G" "U"]})))
                            "Colourless Bolt"))))

      (testing "rarity: exact; nil or absent means any"
        (is (= ["Lightning Bolt"]
               (mapv :name (q/search-cards conn "lightning" {:rarity "common"}))))
        ;; nil rarity means any: both "lightning" matches, the uncommon
        ;; Strike included.
        (is (= ["Lightning Bolt" "Lightning Strike"]
               (mapv :name (q/search-cards conn "lightning" {:rarity nil})))))

      (testing "combined filters AND together"
        ;; lea + common + colours G,U: Grizzly Bears (GU) and Wubrg Bolt
        ;; (WUBRG carries both among five); the rare, uncommon and
        ;; other-colour cards all drop out.
        (is (= ["Grizzly Bears" "Wubrg Bolt"]
               (mapv :name (q/search-cards conn ""
                                           {:set-code "lea" :rarity "common"
                                            :colors ["G" "U"]}))))
        ;; The task's worked example: "light" inside lea. Both are prefix
        ;; matches, so alphabetical order decides: "Light Up" first.
        (is (= ["Light Up" "Lightning Bolt"]
               (mapv :name (q/search-cards conn "light" {:set-code "lea"})))))

      (testing "pagination: limit/offset slices, count totals"
        ;; The two lea "light" matches, ordered, sliced from offset 1:
        ;; only "Lightning Bolt" remains.
        (is (= ["Lightning Bolt"]
               (mapv :name (q/search-cards conn "light"
                                           {:set-code "lea" :limit 2 :offset 1}))))
        ;; The count ignores pagination: it is the total the filters match.
        (is (= 2 (q/count-search-cards conn "light" {:set-code "lea"})))
        (is (= 2 (q/count-search-cards conn "light"
                                        {:set-code "lea" :limit 2 :offset 1})))))))

(deftest count-search-cards-test
  (with-db
    (fn [conn]
      ;; Four "lightning" matches across two sets and three colours: the
      ;; count must report the total the filters match, never the page size.
      (add-card! conn {:id "bolt" :name "Lightning Bolt" :set-code "lea" :number "161"
                       :type-line "Instant" :rarity "common" :colors "R"})
      (add-card! conn {:id "strike" :name "Lightning Strike" :set-code "som" :number "161"
                       :type-line "Instant" :rarity "uncommon" :colors "R"})
      (add-card! conn {:id "grizzly" :name "Grizzly Lightning" :set-code "lea" :number "169"
                       :type-line "Creature — Bear" :rarity "common" :colors "GU"})
      (add-card! conn {:id "squirrel" :name "Lightning Squirrel" :set-code "som" :number "170"
                       :type-line "Subtype creature" :rarity "common" :colors "G"})

      (testing "empty filters count every name match"
        (is (= 4 (q/count-search-cards conn "lightning" {})))
        (is (= 4 (q/count-search-cards conn "lightning" nil))))

      (testing "the count ignores :limit and :offset"
        ;; More matches than the page size: the count is still the total.
        (is (= 4 (q/count-search-cards conn "lightning" {:limit 2})))
        (is (= 4 (q/count-search-cards conn "lightning" {:limit 2 :offset 2})))
        ;; And the row query really is paginated: the same filters show a
        ;; slice, while the count keeps reporting the whole.
        (is (= 2 (count (q/search-cards conn "lightning" {:limit 2}))))
        (is (= 4 (q/count-search-cards conn "lightning" {:limit 2}))))

      (testing "each filter narrows the count identically to the row query"
        ;; Set: only that set's printings.
        (is (= 2 (q/count-search-cards conn "lightning" {:set-code "lea"})))
        (is (= 2 (q/count-search-cards conn "lightning" {:set-code "som"})))
        ;; Type: a case-insensitive prefix on type_line.
        (is (= 2 (q/count-search-cards conn "lightning" {:type "instant"})))
        ;; "Subtype creature" does not start with "creature", so only
        ;; Grizzly Lightning counts.
        (is (= 1 (q/count-search-cards conn "lightning" {:type "CREATURE"})))
        ;; Colours: AND semantics, one bound param per letter.
        (is (= 2 (q/count-search-cards conn "lightning" {:colors ["R"]})))
        (is (= 1 (q/count-search-cards conn "lightning" {:colors ["G" "U"]})))
        ;; Rarity: exact; nil means any.
        (is (= 3 (q/count-search-cards conn "lightning" {:rarity "common"})))
        (is (= 4 (q/count-search-cards conn "lightning" {:rarity nil})))
        ;; The count and the row query agree on every filter combination.
        (is (= (count (q/search-cards conn "lightning" {:set-code "lea" :rarity "common"}))
               (q/count-search-cards conn "lightning" {:set-code "lea" :rarity "common"})))))))
