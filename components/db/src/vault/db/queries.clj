(ns vault.db.queries
  "The holdings model and its queries, ported from the original project's
   queries.py: what a collection is worth, what counts as collected, and how
   grades and notes survive a save that did not mean to touch them.

   Each printing has at most one holdings row carrying four counts: regular and
   foil copies, each split into collection and playable. Foil is a column pair
   rather than a separate printing or a separate row, which is what removes
   Scryfall's inconsistent treatment of premium printings from every query
   below (the C1 vocabulary lives in vault.db.vault and is reused, not copied).

   Valuation rule: regular copies are worth the Cardmarket non-foil price, foil
   copies the foil price. A missing price contributes nothing *and is counted
   separately*, so a total is never quietly understated.

   The SQL is built as strings with `?` placeholders, as the original does:
   these fragments -- COALESCE pairs, CASE valuations, COLLATE NOCASE rankings
   -- are SQLite's own, and binding every value keeps injection out. Reads go
   through `as-unqualified-kebab-maps`, so a row's keys mirror the original's
   dict keys in kebab case: :set-name, :price-eur, :distinct-owned."
  (:require [clojure.string :as str]
            [next.jdbc :as jdbc]
            [next.jdbc.result-set :as rs]
            [vault.db.vault :as vault]))

;; ---- C1: the four-count vocabulary --------------------------------------------
;;
;; COUNT_COLUMNS and CONDITION_COLUMNS live in vault.db.vault (db.py:21, :28)
;; and are reused from here, never redefined: foil is a column pair, not a
;; separate printing, and every downstream rule depends on it. Etched printings
;; are counted as foil; Scryfall publishes no separate etched price in EUR, so
;; they are valued at the foil price.

(def count-columns vault/count-columns)

(def condition-columns vault/condition-columns)

;; ---- C2: the valuation SQL fragments -------------------------------------------

(def ^:private value-sql
  "What the held copies are worth: each finish at its own price. A finish with
   no published price contributes nothing here -- unpriced-sql counts those
   copies separately, so a total is never quietly understated as if the copies
   were free."
  "(COALESCE((h.collection + h.playable) * c.price_eur, 0)
            + COALESCE((h.collection_foil + h.playable_foil) * c.price_eur_foil, 0))")

(def ^:private unpriced-sql
  "Held copies whose finish has no published price. Reported beside every value
   total so 'no published price' never reads as 'worth zero'."
  "(CASE WHEN c.price_eur IS NULL THEN h.collection + h.playable ELSE 0 END
            + CASE WHEN c.price_eur_foil IS NULL
                   THEN h.collection_foil + h.playable_foil ELSE 0 END)")

(def ^:private copies-sql
  "Every copy held, in both finishes and both roles."
  "(h.collection + h.collection_foil + h.playable + h.playable_foil)")

;; Whether a printing counts as collected. Set completion -- progress bars, the
;; owned/missing filters, the rarity breakdown and the set-page values -- all ask
;; this one question: is there a collection copy, in either finish? Playable
;; copies are excluded, so a card sleeved in a deck is not a collected copy of
;; that printing. The dashboard totals count every copy instead; they are
;; asking what you hold, not what you have collected.
(def ^:private has-collection-sql
  "(COALESCE(h.collection, 0) + COALESCE(h.collection_foil, 0)) > 0")

;; Its counterpart: is there a copy set aside to be played, in either finish?
;; The two are independent questions about the same printing -- a card can be
;; collected and not playable, playable and not collected, both, or neither --
;; which is why the set page filters on them separately rather than offering one
;; combined "owned".
(def ^:private has-play-sql
  "(COALESCE(h.playable, 0) + COALESCE(h.playable_foil, 0)) > 0")

(def ^:private owned-price-sql
  "The price of the copy you hold: a foil if you have one, otherwise the
   regular printing. The outer COALESCE matters -- plenty of old foils have no
   published foil price, and without it a card whose regular price is perfectly
   well known would value at nothing merely because a foil copy is also owned."
  "COALESCE(CASE WHEN COALESCE(h.collection_foil, 0) > 0 THEN c.price_eur_foil END, c.price_eur)")

;; ---- C14: the Cardmarket grade vocabulary ---------------------------------------

(def conditions
  "Cardmarket's grading scale, best first -- the order the seller's dropdown
   uses, so a card graded here can be listed there without translating. Stored
   as the code; nil means the card has not been graded, which is what every
   card starts as and most stay."
  ["MT" "NM" "EX" "GD" "LP" "PL" "PO"])

(def condition-labels
  "The code-to-label map for the grade dropdown and the card page."
  {"MT" "Mint"
   "NM" "Near Mint"
   "EX" "Excellent"
   "GD" "Good"
   "LP" "Light Played"
   "PL" "Played"
   "PO" "Poor"})

;; ---- C13: the save sentinels -----------------------------------------------------

(def keep-notes
  "Sentinel distinguishing 'this form had no notes field' from 'the user
   cleared the note'. The tick lists submit no notes field and must leave notes
   alone."
  ::keep-notes)

(def keep-conditions
  "The same distinction for conditions, and for the same reason: the tick lists
   save four counts and nothing else, and a save that meant nothing by condition
   must not wipe the grade the card page recorded."
  ::keep-conditions)

;; ---- row reading -------------------------------------------------------------------

(def ^:private row-opts
  "Reads come back with plain kebab-case keys mirroring the original's dict
   keys: :set-name, :price-eur, :distinct-owned, not :cards/id."
  {:builder-fn rs/as-unqualified-kebab-maps})

(defn- select-rows
  [ds sql params]
  ;; The opts map is a separate trailing argument to execute!, not an element of
  ;; the form vector: the form is [sql p1 p2 ...], opts come after it.
  (jdbc/execute! ds (into [sql] params) row-opts))

(defn- select-one
  [ds sql params]
  (jdbc/execute-one! ds (into [sql] params) row-opts))

;; ---- the useful filter ---------------------------------------------------------------------------
;;
;; Which cards in a set are worth caring about. Price is the proxy -- what people
;; pay for a card follows how much they want to play it -- but a raw price sort
;; only re-sorts by rarity, because EUR 2 is unremarkable for a mythic and a
;; strong signal for a common. So each card is ranked against the other cards of
;; its own rarity *in the same set*.
;;
;; Ranking, not outlier detection. Commons and uncommons are bimodal -- three
;; quarters of commons sit at the bulk floor, where the price is handling cost
;; rather than demand -- so a robust z-score on log price finds their staples
;; nicely. Rares and mythics have no such floor and spread out continuously, and
;; there the same z-score breaks down badly: measured against this database, MH1
;; rares wanted a EUR 215 cutoff when the dearest rare in the set is EUR 48, so
;; nothing at all was flagged. A quantile has no such failure mode, needs no
;; assumption about the shape of the distribution, and -- being monotonic in
;; price -- collapses to one price per rarity, which is what lets the filter be
;; applied in SQL and therefore paginate and count correctly.

(def useful-fractions
  "The cutoffs the set page offers. The default is the one a bare ?useful=
   request gets; every other choice re-ranks the set from scratch."
  {"top5" 0.05 "top10" 0.10 "top20" 0.20})

(def useful-default
  "The fraction a request without one gets."
  "top10")

(def min-useful-group
  "Below this many priced names a median says more about the sample than the
   set, and many groups are this small -- the median mythic group is 15 cards.
   Such a rarity is left unscored rather than given a number it cannot support."
  12)

(def min-useful-flagged
  "Floor on the count, so top-10% of a 15-card mythic group is not one card."
  3)

(def basic-prefix
  "Basic lands are excluded from the ranking: their price is print-run
   scarcity, not playability, and they crowd out the commons. 'Basic Land%'
   would miss the snow ones, whose type line reads 'Basic Snow Land - Island',
   so the rule is the prefix. The SQL fragment and the in-code check in
   annotate-useful! have to agree -- a basic that was left out of the ranking
   but still shown a multiple would read as a card the filter had wrongly
   passed over."
  "Basic")

(def ^:private not-basic-sql
  ;; Interpolated, not bound: a literal prefix compared against a literal
  ;; column, with no user input anywhere near it. COALESCE because type_line
  ;; is nullable and NOT LIKE against NULL is never true.
  (str "COALESCE(c.type_line, '') NOT LIKE '" basic-prefix "%'"))

(defn useful-threshold
  "The price a card must reach to be in the top `fraction` of its group.

   Returns nil when the group is too small to rank, which the caller must
   carry through as 'not scored' rather than as a threshold of zero -- the
   difference between having no opinion and flagging everything."
  [prices fraction]
  (let [n (count prices)]
    (if (< n min-useful-group)
      nil
      (let [k (min n (max min-useful-flagged (Math/ceil (* fraction n))))]
        (nth (sort > (mapv double prices)) (dec k))))))

(defn- median
  "The middle value, or the mean of the two middles for an even count."
  [sorted-asc]
  (let [n (count sorted-asc)]
    (cond
      (zero? n) nil
      (odd? n)  (nth sorted-asc (/ (dec n) 2))
      :else     (/ (+ (nth sorted-asc (dec (/ n 2)))
                      (nth sorted-asc (/ n 2)))
                   2.0))))

(defn set-useful-baselines
  "Per-rarity median and cutoff for one set, with the names that clear it.

   Grouped by name, at the cheapest printing. A set routinely prints the same
   card several times -- showcase, borderless, extended art -- and roughly a
   fifth of its rare and a quarter of its mythic names are duplicated that way.
   Scored per printing, a EUR 40 borderless version of a mediocre rare would
   read as a useful card, which is the treatment being priced and not the card.
   The cheapest printing is the one that reflects wanting to play it."
  ([ds set-code] (set-useful-baselines ds set-code useful-default))
  ([ds set-code fraction]
   (let [frac (get useful-fractions fraction (get useful-fractions useful-default))
         rows (select-rows ds
                           (str "SELECT COALESCE(c.rarity, 'unknown') AS rarity, c.name, MIN(c.price_eur) AS price
                                 FROM cards c
                                 WHERE c.set_code = ? AND c.price_eur IS NOT NULL AND c.price_eur > 0
                                   AND " not-basic-sql
                                " GROUP BY c.rarity, c.name")
                           [set-code])
         groups (update-vals (group-by :rarity rows)
                             (fn [pairs]
                               (let [prices (mapv :price pairs)
                                     threshold (useful-threshold prices frac)]
                                 {:n         (count pairs)
                                  :median    (median (sort prices))
                                  :threshold threshold
                                  ;; Unrankable groups flag nobody -- the names
                                  ;; list is what the filter consumes, and an
                                  ;; empty one must mean 'show nothing'.
                                  :names     (if (nil? threshold)
                                               []
                                               (sort (keep (fn [{p :price n :name}]
                                                             (when (>= p threshold) n))
                                                           pairs)))})))]
     groups)))

(defn annotate-useful!
  "Tag each card with how it compares to the middle of its rarity, in place.

   A quantile hands back the top slice of a group whether or not the group
   holds anything worth having, so the multiple is what says whether a flag
   means anything: x40 is a real card, x1.5 is a set with nothing in it. Left
   as nil when the rarity could not be ranked or the card has no price --
   unscored is a different answer from unremarkable, and the column says so.

   Computed over the returned page in code, not in SQL: the filter has to be
   in SQL because pagination counts rows; the number beside a card is only
   ever read on the rows already on screen. Mutates a persistent vector in
   place, as the original does."
  [cards baselines]
  (let [cards (transient cards)]
    (doseq [i (range (count cards))]
      (let [card   (nth cards i)
            group  (get baselines (or (:rarity card) "unknown"))
            price  (:price-eur card)
            mid    (:median group)
            ranked (not (str/starts-with? (or (:type-line card) "") basic-prefix))]
        (assoc! cards i
                (-> card
                    (assoc :useful (boolean (and group (contains? (set (:names group)) (:name card)))))
                    (assoc :useful-mult (when (and ranked group (:threshold group) price mid)
                                          (/ price mid)))))))
    (persistent! cards)))

(defn useful-names
  "Every flagged name across all rarities, deduplicated."
  [baselines]
  (sort (distinct (mapcat (fn [group] (:names group)) (vals baselines)))))

(defn useful-clause
  "The useful filter as a WHERE fragment and its parameters.

   Bound as a list of names rather than as a correlated MIN(price) subquery:
   the ranking has already happened in code, so what is left is a set membership
   test, and the subquery would otherwise re-scan the set once per row -- fine
   for 300 printings, not for The List's 5,000.

   Filtering on the name and not on the printing is deliberate: a card is useful
   or it is not, and while browsing a set you want to see whichever treatment you
   actually hold."
  [baselines]
  (if (nil? baselines)
    {:sql "" :params []}
    (let [names (useful-names baselines)]
      (if (empty? names)
        ;; No rarity in this set could be ranked, or none cleared its cutoff.
        ;; An empty list must show nothing, not everything.
        {:sql "AND 0" :params []}
        {:sql (str "AND c.name IN (" (str/join ", " (repeat (count names) "?")) ")")
         :params (vec names)}))))

;; ---- C3: collection summary (dashboard) ----------------------------------------------

(defn collection-summary
  "The dashboard's one row: distinct cards, total copies, the collection /
   playable / foil splits, distinct sets, total value, and the copies whose
   finish has no published price. Only rows with at least one copy count."
  [ds]
  (select-one ds
              (str "SELECT COUNT(*)                                       AS distinct_cards,
                      COALESCE(SUM(" copies-sql "), 0)                    AS total_cards,
                      COALESCE(SUM(h.collection + h.collection_foil), 0)  AS collection_cards,
                      COALESCE(SUM(h.playable + h.playable_foil), 0)      AS playable_cards,
                      COALESCE(SUM(h.collection_foil + h.playable_foil), 0) AS foil_cards,
                      COUNT(DISTINCT c.set_code)                          AS distinct_sets,
                      COALESCE(SUM(" value-sql "), 0)                     AS total_value,
                      COALESCE(SUM(" unpriced-sql "), 0)                  AS unpriced_cards
                   FROM holdings h JOIN cards c ON c.id = h.card_id
                   WHERE " copies-sql " > 0")
              []))

;; ---- C4: "My Sets" tables ---------------------------------------------------------------

(defn sets-holding
  "Sets you hold cards in, on one of the two axes, in release order.

   `kind` picks which question decides membership and what :distinct-owned
   counts: :collection for printings you have collected, :play for printings
   you have set aside to play. A set routinely appears under both -- they are
   different claims on the same shelf, not a partition of it.

   Completion is measured against the printings actually in this database, not
   Scryfall's :card_count. The two differ: :card_count includes the starred foil
   printings that are folded into their plain counterpart on import, plus
   digital and non-English printings that are never imported. For Seventh
   Edition that is 708 against 350 real cards, which understated completion by
   half. Owning a card in foil, regular, or both counts once either way."
  ([ds] (sets-holding ds :collection))
  ([ds kind]
   (let [predicate (case kind
                     (:play "play") has-play-sql
                     ;; :collection / "collection" both land here, and so does
                     ;; anything unrecognised -- the collection axis is the
                     ;; default, as in the original's dict lookup.
                     has-collection-sql)
         ;; Spelled out rather than referred to by its alias: `released_at` is
         ;; also a real column on `sets`, so the alias is ambiguous in ORDER BY.
         release "COALESCE(s.released_at, MIN(c.released_at))"]
     (select-rows ds
                 (str "SELECT c.set_code,
                             COALESCE(s.name, c.set_code)             AS set_name,
                             s.icon_svg_uri,
                             (SELECT COUNT(*) FROM cards cc WHERE cc.set_code = c.set_code) AS set_total,
                             s.card_count                             AS scryfall_card_count,
                             s.set_type,
                             " release "                              AS released_at,
                             COALESCE(SUM(CASE WHEN " predicate " THEN 1 ELSE 0 END), 0) AS distinct_owned,
                             SUM(" copies-sql ")                      AS total_cards,
                             SUM(h.collection + h.collection_foil)    AS collection_cards,
                             SUM(h.playable + h.playable_foil)        AS playable_cards,
                             SUM(h.collection_foil + h.playable_foil) AS foil_cards,
                             COALESCE(SUM(" value-sql "), 0)          AS value,
                             COALESCE(SUM(" unpriced-sql "), 0)       AS unpriced_cards
                          FROM holdings h
                          JOIN cards c ON c.id = h.card_id
                          LEFT JOIN sets s ON s.code = c.set_code
                          WHERE " copies-sql " > 0
                          GROUP BY c.set_code
                          -- The axis decides which sets appear, not which copies
                          -- are counted: the copies/collection/play columns still
                          -- describe everything held in the set, so the same numbers
                          -- mean the same thing in both tables.
                          HAVING distinct_owned > 0
                          -- Release order, oldest first: these read as a shelf, and
                          -- a shelf runs forwards. Sets with no release date sort
                          -- last rather than first.
                          ORDER BY " release " IS NULL, " release ", set_name")
                 []))))

;; ---- C5: browse-sets query -------------------------------------------------------------------

(defn all-sets
  "Every set in the database, newest first, with a per-set collected count.
   `search` matches the set name or code, case-insensitively. Completion is
   measured against the printings held here, not Scryfall's :card_count; see
   `sets-holding` for why they differ. The owned=1 post-filter is the route's
   job, not this query's."
  ([ds] (all-sets ds ""))
  ([ds search]
   (let [where (when (seq search)
                 "WHERE s.name LIKE ? COLLATE NOCASE OR s.code LIKE ? COLLATE NOCASE")
         params (when (seq search) [(str "%" search "%") (str "%" search "%")])]
     (select-rows ds
                 (str "SELECT s.code AS set_code, s.name AS set_name, s.icon_svg_uri,
                          -- Completion is measured against the printings held here,
                          -- not Scryfall's card_count; see sets-holding for why.
                          (SELECT COUNT(*) FROM cards c WHERE c.set_code = s.code) AS set_total,
                          s.card_count AS scryfall_card_count, s.set_type, s.released_at,
                          COALESCE((
                              SELECT SUM(CASE WHEN " has-collection-sql " THEN 1 ELSE 0 END)
                              FROM holdings h
                              JOIN cards c2 ON c2.id = h.card_id
                              WHERE c2.set_code = s.code
                          ), 0) AS distinct_owned
                       FROM sets s
                       " (or where " ") "
                       ORDER BY s.released_at DESC, s.name")
                 (or params [])))))

;; ---- C6: the one reusable card row ----------------------------------------------------------

(def ^:private card-select-sql
  "One row per printing, with its four counts folded in. A plain LEFT JOIN is
   enough now that a printing has at most one holdings row. The one row shape
   reused by the set listing, search, card lookup, and (later) the deck CTEs."
  (str "SELECT c.id, c.name, c.set_code, c.collector_number, c.image_url, c.image_url_small,
              c.mana_cost, c.type_line, c.colors, c.rarity, c.finishes,
              c.price_eur, c.price_eur_foil, c.cardmarket_id,
              COALESCE(s.name, c.set_code)   AS set_name,
              COALESCE(h.collection, 0)      AS collection,
              COALESCE(h.collection_foil, 0) AS collection_foil,
              COALESCE(h.playable, 0)        AS playable,
              COALESCE(h.playable_foil, 0)   AS playable_foil,
              -- Not COALESCEd: ungraded is a real answer here, and NULL is how
              -- it is told apart from a grade that happens to sort first.
              h.condition, h.condition_foil,
              COALESCE(" value-sql ", 0)     AS value
       FROM cards c
       LEFT JOIN sets s ON s.code = c.set_code
       LEFT JOIN holdings h ON h.card_id = c.id"))

;; ---- C7: the two-axis set filters ---------------------------------------------------------

(def set-filters
  "The three choices each axis offers."
  ["all" "owned" "missing"])

(def filter-axes
  "The two independent questions a set listing filters on. They combine:
   collection=missing with play=owned is 'cards I have sleeved but have never
   actually collected', which no single filter could ask."
  ["collection" "play"])

(defn- axis-clause
  "One axis as a WHERE fragment. \"all\" contributes nothing. The axis and the
   choice may be keywords or strings: the routes pass keywords, the query
   API's docstrings use the string vocabulary, and both must work."
  [axis choice]
  (let [predicate (case axis
                    :collection has-collection-sql
                    "collection" has-collection-sql
                    :play       has-play-sql
                    "play" has-play-sql
                    (throw (ex-info (str "unknown filter axis " axis) {:axis axis})))]
    (case (name choice)
      "owned"   (str "AND " predicate)
      "missing" (str "AND NOT " predicate)
      "")))

(defn- filter-clause
  "Both axes as one WHERE fragment, combined."
  ([collection play]
   (str (axis-clause :collection collection) " "
        (axis-clause :play play)))
  ([] (filter-clause "all" "all")))

;; ---- C8: filter chip counts ------------------------------------------------------------------

(defn set-filter-counts
  "The numbers beside each filter choice, for both axes in one pass.

   Each axis is counted *within the other axis's current selection*, so every
   number is what clicking it would actually show. Counting each axis against
   the whole set instead would put totals on screen that no click reproduces as
   soon as the other filter is narrowed.

   The `useful` filter narrows both axes for the same reason: it is in force
   while the chips are being read, so a count that ignored it would not be what
   clicking gives either."
  ([ds set-code] (set-filter-counts ds set-code "all" "all" nil))
  ([ds set-code collection] (set-filter-counts ds set-code collection "all" nil))
  ([ds set-code collection play] (set-filter-counts ds set-code collection play nil))
  ([ds set-code collection play useful]
   (let [other-play       (axis-clause :play play)
         other-collection (axis-clause :collection collection)
         {:keys [sql params]} (useful-clause useful)
         row (select-one ds
                        (str "SELECT COALESCE(SUM(CASE WHEN 1 " other-play " THEN 1 ELSE 0 END), 0) AS coll_scope,
                                COALESCE(SUM(CASE WHEN " has-collection-sql " " other-play "
                                                  THEN 1 ELSE 0 END), 0)                     AS coll_owned,
                                COALESCE(SUM(CASE WHEN 1 " other-collection " THEN 1 ELSE 0 END), 0) AS play_scope,
                                COALESCE(SUM(CASE WHEN " has-play-sql " " other-collection "
                                                  THEN 1 ELSE 0 END), 0)                     AS play_owned
                             FROM cards c LEFT JOIN holdings h ON h.card_id = c.id
                             WHERE c.set_code = ? " sql)
                        (into [set-code] params))]
     {:collection {:all     (:coll-scope row)
                   :owned   (:coll-owned row)
                   :missing (- (:coll-scope row) (:coll-owned row))}
      :play       {:all     (:play-scope row)
                   :owned   (:play-owned row)
                   :missing (- (:play-scope row) (:play-owned row))}})))

;; ---- C9: set stats + rarity breakdown -------------------------------------------------------

(def rarity-order
  "The order rarities are listed in on the set page."
  ["common" "uncommon" "rare" "mythic" "special" "bonus"])

(defn set-stats
  "Headline numbers for one set.

   Values are per card rather than per copy, so owned and still-to-collect sum
   to what the whole set is worth. Cards with no published Cardmarket price
   contribute nothing and are counted separately, so neither total is quietly
   understated."
  [ds set-code]
  (let [totals (select-one ds
                          (str/join " "
                            ["SELECT COUNT(*)                                                    AS cards,"
                             (format "COALESCE(SUM(CASE WHEN %s THEN 1 ELSE 0 END), 0) AS owned," has-collection-sql)
                             (format "COALESCE(SUM(CASE WHEN %s THEN %s END), 0)           AS owned_value," has-collection-sql owned-price-sql)
                             (format "COALESCE(SUM(CASE WHEN %s AND %s IS NULL THEN 1 ELSE 0 END), 0) AS owned_unpriced," has-collection-sql owned-price-sql)
                             (format "COALESCE(SUM(CASE WHEN NOT %s THEN c.price_eur END), 0) AS missing_value," has-collection-sql)
                             (format "COALESCE(SUM(CASE WHEN NOT %s AND c.price_eur IS NULL THEN 1 ELSE 0 END), 0) AS missing_unpriced" has-collection-sql)
                             "FROM cards c LEFT JOIN holdings h ON h.card_id = c.id"
                             "WHERE c.set_code = ?"])
                          [set-code])
        rows (select-rows ds
                         (str "SELECT COALESCE(c.rarity, 'unknown') AS rarity,
                                 COUNT(*)                                               AS total,
                                 COALESCE(SUM(CASE WHEN " has-collection-sql " THEN 0 ELSE 1 END), 0) AS missing
                              FROM cards c LEFT JOIN holdings h ON h.card_id = c.id
                              WHERE c.set_code = ?
                              GROUP BY rarity")
                         [set-code])
        order (into {} (map (fn [r i] [r i]) rarity-order (range)))
        rarities (->> rows
                      (map (fn [r] {:rarity (:rarity r) :total (:total r) :missing (:missing r)}))
                      (sort-by (fn [r] (get order (:rarity r) (count order))))
                      vec)]
    (-> totals
        (assoc :missing (- (:cards totals) (:owned totals))
               :rarities rarities))))

;; ---- C10: the paginated set listing -----------------------------------------------------------

(defn count-cards-in-set
  "How many printings of a set a filter shows, for the pagination footer."
  ([ds set-code] (count-cards-in-set ds set-code "all" "all" nil))
  ([ds set-code collection play] (count-cards-in-set ds set-code collection play nil))
  ([ds set-code collection] (count-cards-in-set ds set-code collection "all" nil))
  ([ds set-code collection play useful]
   (let [{:keys [sql params]} (useful-clause useful)]
     ;; Aliased so the count can be read by name rather than position.
     (:count (select-one ds
                        (str "SELECT COUNT(*) AS count FROM cards c
                              LEFT JOIN holdings h ON h.card_id = c.id
                              WHERE c.set_code = ? " (filter-clause collection play) " " sql)
                        (into [set-code] params))))))

(defn cards-in-set
  "One page of a set's printings, in collector-number order.

   Paged because a handful of sets are enormous -- The List has over 5,000
   printings, and rendering that as one table produces a multi-megabyte page.
   Collector numbers are strings in the database and compared as numbers first,
   with the text as tiebreak, so '10' sorts after '2', not after '1'."
  ([ds set-code] (cards-in-set ds set-code "all" "all" nil nil 0))
  ([ds set-code collection play] (cards-in-set ds set-code collection play nil nil 0))
  ([ds set-code collection play useful] (cards-in-set ds set-code collection play useful nil 0))
  ([ds set-code collection play useful limit offset]
   (let [{:keys [sql params]} (useful-clause useful)
         limit (if (nil? limit) -1 limit)]
     (select-rows ds
                 (str card-select-sql
                      " WHERE c.set_code = ? " (filter-clause collection play) " " sql
                      " ORDER BY CAST(c.collector_number AS INTEGER), c.collector_number
                       LIMIT ? OFFSET ?")
                 (into [set-code] (concat params [limit offset]))))))

;; ---- C11: name search ---------------------------------------------------------------------------

(def search-limit
  "The cap on a name search's result page."
  200)

(defn- search-where
  "The name clause plus the search page's filters, as [where-sql params].

   Every entry of `filters` is optional: nil or empty contributes no clause,
   so an absent filter widens the search rather than breaking it. The name
   clause and its parameter order are the ones the unfiltered search has
   always used; the filter clauses append after it, one bound parameter per
   selected colour, so the search page and the old callers run the same
   query with extra WHEREs."
  [term filters]
  (let [{:keys [set-code type colors rarity]
         :or   {colors []}} filters
        color-clauses (mapv (fn [_] "AND c.colors LIKE '%' || ? || '%'") colors)]
    [(str " WHERE c.name LIKE ? COLLATE NOCASE "
          (when set-code "AND c.set_code = ? ")
          (when type "AND COALESCE(c.type_line, '') LIKE ? COLLATE NOCASE ")
          (when (seq color-clauses) (str/join " " color-clauses))
          (when rarity "AND c.rarity = ? "))
     (into [(str "%" term "%")]
           (concat (when set-code [set-code])
                   (when type [(str type "%")])
                   colors
                   (when rarity [rarity])))]))

(defn- search-limit-clause
  "The LIMIT/OFFSET tail for a filters map: `limit` rows from `offset`, with
   the no-limit default (-1) SQLite treats as 'all rows'. The count query
   never calls this -- its answer is the total the filters match."
  [filters]
  (let [{:keys [limit offset]} filters]
    [" LIMIT ? OFFSET ?" [(or limit -1) (or offset 0)]]))

(defn search-cards
  "Name search. Exact matches first, then prefix, then substring.

   `filters` is the search page's map {:set-code :type :colors :rarity
   :limit :offset}; the one- and two-argument arities are the pre-filter
   search, kept for the callers that do not filter yet."
  ([ds term] (search-cards ds term nil))
  ([ds term filters]
   (let [[where-sql params] (search-where term filters)
         [limit-sql limit-params] (search-limit-clause filters)]
     (select-rows ds
                 (str card-select-sql where-sql
                      " ORDER BY CASE WHEN c.name = ? COLLATE NOCASE THEN 0
                                    WHEN c.name LIKE ? COLLATE NOCASE THEN 1
                                    ELSE 2 END,
                           c.name, c.released_at DESC"
                      limit-sql)
                 ;; Placeholder order across the whole statement: the WHERE's
                 ;; name and filter params, then the two ORDER BY name params,
                 ;; then the LIMIT/OFFSET tail.
                 (into (into params [term (str "%" term "%")])
                       limit-params)))))

(defn count-search-cards
  "How many rows the same filters show, for the pagination footer: the
   search-cards WHERE and no ORDER BY or LIMIT, so the count is the total
   the page's filters match rather than the size of one slice."
  [ds term filters]
  (let [[where-sql params] (search-where term filters)]
    (:count (select-one ds
                       (str "SELECT COUNT(*) AS count FROM cards c"
                            " LEFT JOIN sets s ON s.code = c.set_code"
                            " LEFT JOIN holdings h ON h.card_id = c.id"
                            where-sql)
                       params))))

;; ---- C12: card lookup -----------------------------------------------------------------------------

(defn card-by-id
  "One printing by its Scryfall UUID, or nil. The route redirects home on a miss."
  [ds card-id]
  (select-one ds
              (str card-select-sql " WHERE c.id = ?")
              [card-id]))

;; ---- C13: the holding save --------------------------------------------------------------------------

(defn- lookup-key
  "A column given either way round: the snake_case spelling the schema uses, or
   the kebab-case reading the row readers produce. Same convention as the
   filter choices -- accept both spellings, store one."
  [m column]
  (let [kebab (keyword (.replace (name column) "_" "-"))]
    (or (get m column) (get m kebab))))

(defn- sanitize-counts
  "The complete new state: every count column, never negative. A key left out is
   written as zero -- callers holding only a partial update must merge it over
   the current values first, or they will wipe the counts they did not mention.
   Keys may be the snake_case schema spelling or its kebab-case reading."
  [counts]
  (into {} (for [c count-columns]
             [c (max 0 (int (or (lookup-key counts c) 0)))])))

(defn set-holding!
  "Write one printing's four counts, and optionally its notes and grades.
   All-zero deletes the row, so the committed database stays free of empty
   bookkeeping.

   `counts` is the complete new state: any key left out is written as zero.
   Callers holding only a partial update must merge it over the current values
   first, or they will wipe the counts they did not mention. `notes` and
   `grades` are the exception -- left at their sentinels they are not written
   at all, which is how the tick lists save counts without touching what the
   card page recorded.

   A condition describes a card you are keeping, so a copy given up takes its
   grade with it rather than leaving one attached to a card that is no longer
   there. An unrecognised grade is stored as ungraded rather than passed
   through. `grades` maps the condition columns (`:condition`,
   `:condition-foil`) to Cardmarket codes; keys may use either spelling."
  ([ds card-id counts] (set-holding! ds card-id counts keep-notes keep-conditions))
  ([ds card-id counts notes] (set-holding! ds card-id counts notes keep-conditions))
  ([ds card-id counts notes grades]
   (let [values (sanitize-counts counts)
         ;; The Cardmarket vocabulary the stored grade must be a member of --
         ;; the ns-level `conditions` def. The caller's map says which column
         ;; gets which grade; it does not define what a grade is.
         conditions-vocab (set conditions)]
     (if (not-any? pos? (vals values))
       ;; An empty bookkeeping row is noise; delete the row outright.
       (do (jdbc/execute! ds ["DELETE FROM holdings WHERE card_id = ?" card-id])
           nil)
       (let [;; The statement is built from whichever of the three the caller
             ;; supplied rather than branching over the combinations: with two
             ;; sentinels that would be four near-identical statements to keep
             ;; in step.
             fields (cond-> (into {} values)
                      (not= keep-conditions grades)
                      (into (for [[count-column condition-column] condition-columns
                                  :let [grade (lookup-key grades condition-column)]]
                              ;; No copy, no grade: a condition describes a card
                              ;; you are keeping, so a copy given up takes its
                              ;; grade with it. An unrecognised grade is stored
                              ;; as ungraded rather than passed through.
                              ;; The vocabulary check is against CONDITIONS --
                              ;; the caller's map supplies which column gets
                              ;; which grade, it does not define the vocabulary.
                              [condition-column (when (and grade
                                                           (contains? conditions-vocab grade)
                                                           (pos? (get values count-column)))
                                                  grade)]))

                      (not= keep-notes notes)
                      (assoc :notes (not-empty notes)))
             ;; Column order: the four counts, then the two conditions, then
             ;; notes -- the order the original's dict literal produces.
             cols (cond-> (vec count-columns)
                    (not= keep-conditions grades) (into (vals condition-columns))
                    (not= keep-notes notes)        (conj :notes))
             assignments (str/join ", " (map (fn [c] (str (name c) " = excluded." (name c))) cols))
             placeholders (str/join ", " (repeat (count cols) "?"))
             sql (str "INSERT INTO holdings (card_id, " (str/join ", " (map name cols)) ")
                      VALUES (?," placeholders ")
                      ON CONFLICT(card_id) DO UPDATE SET " assignments ",
                               updated_at = datetime('now')")
             ordered (map (fn [c] (get fields c)) cols)]
         (jdbc/execute! ds (into [sql card-id] ordered)))))))

;; ---- want lists --------------------------------------------------------------------------------------

(defn want-list
  "The cards still to collect from a set, as name/quantity pairs.

   Grouped by name and counted, because several printings of one card can be
   missing at once -- Seventh Edition has four Forests -- and Cardmarket matches
   on the name, so four separate '1 Forest' lines would be four requests for the
   same thing. '4 Forest' says it once and correctly."
  [ds set-code]
  (select-rows ds
              (str "SELECT c.name, COUNT(*) AS quantity, COALESCE(s.name, c.set_code) AS set_name
                   FROM cards c
                   LEFT JOIN holdings h ON h.card_id = c.id
                   LEFT JOIN sets s ON s.code = c.set_code
                   WHERE c.set_code = ? AND NOT " has-collection-sql "
                   GROUP BY c.name
                   ORDER BY c.name COLLATE NOCASE")
              [set-code]))
;; ---- E: decks --------------------------------------------------------------------------------------
;;
;; A deck names where playable copies went. It does not spend them: `playable`
;; is how many copies exist to sleeve and a deck is a claim on them, so the two
;; are reconciled by comparison. That is what makes a card promised to two decks
;; read as short in both without either deck's numbers lying, and what makes a
;; deleted deck leave the collection exactly as it was.
;;
;; The same two questions asked of the holdings table (h.) and of the `card`
;; CTE (card.), whose counts are already COALESCEd, so the search can be filtered
;; after the join rather than before.

(def deck-sections
  "The two sections a printing can sit in. Mainboard and sideboard are separate
   rows for the same printing, because a card is routinely in both and the two
   counts have to stay distinguishable."
  ["main" "side"])

(def ^:private playable-pool-sql
  ;; h.-prefixed because the deck totals join holdings directly.
  "(COALESCE(h.playable, 0) + COALESCE(h.playable_foil, 0))")

(def ^:private in-decks-sql
  "Copies of one printing sleeved across every deck, both sections -- a sideboard
   card is a physical card too. Compared against the playable pool, this is what
   says a printing is promised more times than it exists."
  "(SELECT COALESCE(SUM(x.quantity), 0) FROM deck_cards x WHERE x.card_id = c.id)")

(def ^:private deck-price-sql
  "Unit price of a sleeved copy, following the same rule as the rest of the app:
   the regular price unless the only playable copies are foil. A card with no
   published price contributes nothing and is counted separately, so a deck total
   is never quietly understated."
  "(COALESCE(CASE WHEN COALESCE(h.playable, 0) = 0 AND COALESCE(h.playable_foil, 0) > 0
                  THEN c.price_eur_foil END, c.price_eur))")

(def ^:private deck-price-cte-sql
  "The same rule against the `card` CTE, whose counts are already COALESCEd."
  "(COALESCE(CASE WHEN card.playable = 0 AND card.playable_foil > 0
                  THEN card.price_eur_foil END, card.price_eur))")

(def ^:private deck-totals-sql
  "Deck totals, written once and used for both the list and a single deck."
  (str "COALESCE(SUM(CASE WHEN dc.section = 'main' THEN dc.quantity END), 0) AS main_cards,
           COALESCE(SUM(CASE WHEN dc.section = 'side' THEN dc.quantity END), 0) AS side_cards,
           COUNT(DISTINCT dc.card_id)                                          AS distinct_cards,
           COALESCE(SUM(dc.quantity * " deck-price-sql "), 0)                  AS value,
           COALESCE(SUM(CASE WHEN " deck-price-sql " IS NULL
                             THEN dc.quantity ELSE 0 END), 0)                  AS unpriced,
           COUNT(DISTINCT CASE WHEN " in-decks-sql " > " playable-pool-sql "
                               THEN dc.card_id END)                            AS short"))

(def ^:private deck-joins-sql
  "FROM clause for the two headline-number queries, written once and shared."
  "FROM decks d
   LEFT JOIN deck_cards dc ON dc.deck_id = d.id
   LEFT JOIN cards c       ON c.id = dc.card_id
   LEFT JOIN holdings h    ON h.card_id = c.id")

(def ^:private cte-has-playable-sql
  "(card.playable + card.playable_foil) > 0")

(def ^:private cte-has-collection-sql
  "(card.collection + card.collection_foil) > 0")

;; ---- E1: deck CRUD ---------------------------------------------------------------------------------

(defn create-deck!
  "A new empty deck. Returns its id. Blank-name refusal is the route's job
   (G12): this layer writes what it is told.

   The id comes from last_insert_rowid() rather than :return-keys: the SQLite
   driver here hands back only the rowid under :return-keys, not the columns,
   and the decks table's id *is* its rowid (INTEGER PRIMARY KEY)."
  [ds name & [notes]]
  (jdbc/execute-one! ds
                     ["INSERT INTO decks (name, notes) VALUES (?, ?)"
                      name (or notes nil)])
  (:id (jdbc/execute-one! ds ["SELECT last_insert_rowid() AS id"]
                          {:builder-fn rs/as-unqualified-kebab-maps})))

(defn update-deck!
  "Rename a deck and/or replace its notes."
  [ds deck-id name notes]
  (jdbc/execute! ds
                 ["UPDATE decks SET name = ?, notes = ?, updated_at = datetime('now') WHERE id = ?"
                  name (or notes nil) deck-id]))

(defn delete-deck!
  "Delete a deck and its list. The cards themselves are untouched: deck rows
   never held the copies, only a claim on them."
  [ds deck-id]
  (jdbc/execute! ds ["DELETE FROM decks WHERE id = ?" deck-id]))

(defn list-decks
  "Every deck with its headline numbers, newest activity first."
  [ds]
  (select-rows ds
              (str "SELECT d.id, d.name, d.notes, d.created_at, d.updated_at, "
                   deck-totals-sql " "
                   deck-joins-sql " "
                   "GROUP BY d.id ORDER BY d.name COLLATE NOCASE")
              []))

(defn deck-by-id
  "One deck with its headline numbers, or nil."
  [ds deck-id]
  (select-one ds
             (str "SELECT d.id, d.name, d.notes, d.created_at, d.updated_at, "
                  deck-totals-sql " "
                  deck-joins-sql " "
                  "WHERE d.id = ? GROUP BY d.id")
             [deck-id]))

(defn deck-cards
  "Every printing in one deck, with what the collection can actually field.

   `in-decks` counts copies sleeved across *all* decks rather than this one,
   so a printing promised to two decks reads as short in both -- which is the
   point of tracking decks separately from the counts they draw on."
  [ds deck-id]
  (select-rows ds
              (str "WITH card AS (" card-select-sql ") "
                   "SELECT card.*, dc.section, dc.quantity, "
                   deck-price-cte-sql " AS unit_price, "
                   "dc.quantity * COALESCE(" deck-price-cte-sql ", 0) AS line_value, "
                   "card.playable + card.playable_foil AS playable_pool, "
                   "(SELECT COALESCE(SUM(x.quantity), 0) FROM deck_cards x "
                   " WHERE x.card_id = card.id) AS in_decks "
                   "FROM deck_cards dc "
                   "JOIN card ON card.id = dc.card_id "
                   "WHERE dc.deck_id = ? "
                   "ORDER BY card.name COLLATE NOCASE, card.set_code")
              [deck-id]))

;; ---- E2: deck-card mutations -----------------------------------------------------------------------

(defn- touch-deck!
  [ds deck-id]
  (jdbc/execute! ds ["UPDATE decks SET updated_at = datetime('now') WHERE id = ?" deck-id]))

(defn add-deck-card!
  "Add copies, adding to any already in that section rather than replacing.

   Adding is what the search does, and adding the same card twice means a
   second copy -- overwriting would make the second click undo the first.
   An invalid section or a quantity below one is silently ignored, as in the
   original: the layer that decides whether a mutation is legal is the route."
  ([ds deck-id card-id] (add-deck-card! ds deck-id card-id "main" 1))
  ([ds deck-id card-id section] (add-deck-card! ds deck-id card-id section 1))
  ([ds deck-id card-id section quantity]
   (when (and (contains? (set deck-sections) section) (>= quantity 1))
     (jdbc/execute! ds
                    ["INSERT INTO deck_cards (deck_id, card_id, section, quantity)
                      VALUES (?, ?, ?, ?)
                      ON CONFLICT(deck_id, card_id, section) DO UPDATE SET
                          quantity = quantity + excluded.quantity"
                     deck-id card-id section quantity])
     (touch-deck! ds deck-id))))

(defn set-deck-card!
  "Set an exact count. Zero removes the row, so the table holds no
   quantity-nothing entries -- the same rule holdings follow. An invalid
   section is silently ignored."
  [ds deck-id card-id section quantity]
  (when (contains? (set deck-sections) section)
    (if (< quantity 1)
      (jdbc/execute! ds
                     ["DELETE FROM deck_cards WHERE deck_id = ? AND card_id = ? AND section = ?"
                      deck-id card-id section])
      (jdbc/execute! ds
                     ["INSERT INTO deck_cards (deck_id, card_id, section, quantity)
                       VALUES (?, ?, ?, ?)
                       ON CONFLICT(deck_id, card_id, section) DO UPDATE SET
                           quantity = excluded.quantity"
                      deck-id card-id section quantity]))
    (touch-deck! ds deck-id)))

(defn move-deck-card!
  "Move every copy of a printing into the other section, merging with any
   copies already there. An invalid section is silently ignored."
  [ds deck-id card-id section]
  (when (contains? (set deck-sections) section)
    (let [other (if (= section "main") "side" "main")
          row (select-one ds
                          "SELECT quantity FROM deck_cards
                           WHERE deck_id = ? AND card_id = ? AND section = ?"
                          [deck-id card-id section])]
      (when row
        (jdbc/execute! ds
                       ["DELETE FROM deck_cards WHERE deck_id = ? AND card_id = ? AND section = ?"
                        deck-id card-id section])
        (jdbc/execute! ds
                       ["INSERT INTO deck_cards (deck_id, card_id, section, quantity)
                         VALUES (?, ?, ?, ?)
                         ON CONFLICT(deck_id, card_id, section) DO UPDATE SET
                             quantity = quantity + excluded.quantity"
                        deck-id card-id other (:quantity row)])
        (touch-deck! ds deck-id)))))

;; ---- E4: deck candidate search ----------------------------------------------------------------------

(defn search-deck-candidates
  "Name search over what a deck can be built from.

   Playable copies only by default: a deck is built from cards set aside to be
   played, and offering the collection by default is how binder copies end up
   sleeved by accident. `include-collection` widens it to anything owned.
   Results carry :playable-pool and :in-decks beside the usual card row."
  ([ds term] (search-deck-candidates ds term false))
  ([ds term include-collection] (search-deck-candidates ds term include-collection 100))
  ([ds term include-collection limit]
   (let [scope (if include-collection
                 (str "(" cte-has-playable-sql " OR " cte-has-collection-sql ")")
                 cte-has-playable-sql)]
     (select-rows ds
                 (str "WITH card AS (" card-select-sql ")
                  SELECT card.*,
                         card.playable + card.playable_foil AS playable_pool,
                         (SELECT COALESCE(SUM(x.quantity), 0) FROM deck_cards x
                          WHERE x.card_id = card.id)        AS in_decks
                  FROM card
                  WHERE card.name LIKE ? COLLATE NOCASE AND " scope "
                  ORDER BY
                      CASE WHEN card.name = ? COLLATE NOCASE THEN 0
                           WHEN card.name LIKE ? COLLATE NOCASE THEN 1
                           ELSE 2 END,
                      card.name, card.set_code
                  LIMIT ?")
                 [(str "%" term "%") term (str term "%") limit]))))

;; ---- E5: decks-using lookup ------------------------------------------------------------------------

(defn decks-using
  "Which decks hold a printing, for the card page."
  [ds card-id]
  (select-rows ds
               "SELECT d.id, d.name, dc.section, dc.quantity
                FROM deck_cards dc JOIN decks d ON d.id = dc.deck_id
                WHERE dc.card_id = ?
                ORDER BY d.name COLLATE NOCASE, dc.section DESC"
               [card-id]))

;; ---- E6: the short list ----------------------------------------------------------------------------

(defn short-list
  "The printings in one deck that are promised to more decks than exist.

   Reconciliation by comparison, never by deduction: `in-decks` counts every
   claim across all decks and both sections, `playable-pool` counts the copies
   that exist, and a printing is short when the first exceeds the second. The
   holdings are never touched -- a deck is a claim, not a withdrawal."
  [ds deck-id]
  (->> (deck-cards ds deck-id)
       (filter (fn [c] (> (:in-decks c) (:playable-pool c))))
       vec))


;; ---- F: the sell screen -------------------------------------------------------------------------
;;
;; The sell screen asks a different question from the collection's: not "the
;; price of the copy you hold" -- the foil price only when there are no regular
;; copies -- because the question is what a shelf is worth, once, per card.
;; Here the question is what one card would fetch if it were listed, so what
;; matters is the *best* single copy in the pile: a EUR 40 foil must not be
;; hidden behind a EUR 0.10 regular merely because both are set aside to play.
;;
;; The screen has two possible subjects and the free-only filter switches
;; between them: every playable copy, or only the copies no deck has claimed.
;; Each rule below is written against a *pair of count expressions* rather than
;; against the columns, so one set of rules serves both subjects and the two
;; cannot drift apart.

(defn- best-price
  "What one copy would fetch, given expressions for the copies in scope.

   Only finishes actually held are considered, so a card held as a single
   ordinary copy is priced at the ordinary price however dear its foil printing
   happens to be.

   SQLite's multi-argument MAX() returns NULL if *any* argument is NULL, which
   is exactly wrong here -- most printings are priced in one finish and not the
   other. The COALESCE around it falls back to whichever side is actually
   priced, and still gives NULL when neither is, so 'no published price'
   survives as a distinct answer instead of becoming zero."
  [regular foil]
  (let [dearest-regular (str "CASE WHEN " regular " > 0 THEN card.price_eur END")
        dearest-foil    (str "CASE WHEN " foil " > 0 THEN card.price_eur_foil END")]
    (str "COALESCE(MAX(" dearest-regular ", " dearest-foil "), "
         dearest-regular ", " dearest-foil ")")))

(defn- copies-value
  "What the copies in scope would raise together, each finish at its own price.
   Unpriced copies contribute nothing and are counted by copies-unpriced
   instead, the same bargain the rest of the app makes so that a total is never
   quietly understated."
  [regular foil]
  (str "COALESCE(" regular " * card.price_eur, 0) "
       "+ COALESCE(" foil " * card.price_eur_foil, 0)"))

(defn- copies-unpriced
  "Copies in scope with no published Cardmarket price."
  [regular foil]
  (str "CASE WHEN card.price_eur IS NULL THEN " regular " ELSE 0 END "
       "+ CASE WHEN card.price_eur_foil IS NULL THEN " foil " ELSE 0 END"))

;; The two subjects. Playable copies are the columns themselves; free copies are
;; what the decks have not claimed.
;;
;; Which *finish* a deck claims is not recorded -- deck_cards counts copies of a
;; printing, not of a finish -- so it has to be assumed, and the assumption is
;; already made elsewhere in this file: deck-price-sql values a sleeved copy at
;; the regular price unless there are no regular playable copies, which is to
;; say decks sleeve regular copies first. Said from the selling side, the
;; copies left over are the remaining regulars plus the foils. It is also the
;; reading that cannot flatter the total, since the copies it frees are the ones
;; a deck was least likely to want.
;;
;; Both expressions clamp at zero rather than going negative, because a printing
;; can be promised to more decks than you own -- that reads as short on the deck
;; page, and as nothing free to sell here.
(def ^:private playable-copies
  "The default subject: the columns themselves."
  ["card.playable" "card.playable_foil"])

(def ^:private free-copies
  "The free-only subject: what the decks have not claimed. The regular side
   subtracts only what is actually claimable (in-decks, capped at the regulars
   held); the foil side subtracts the claims that spill past the regulars."
  ["(card.playable - MIN(card.in_decks, card.playable))"
   "MAX(card.playable_foil - MAX(card.in_decks - card.playable, 0), 0)"])

(def ^:private free-total-sql
  "The free copies as one expression: what the page counts, and what the
   free-only clause filters on, from the same definition."
  (str "(" (first free-copies) " + " (second free-copies) ")"))

;; Copies already promised to a deck. Selling one that is sleeved somewhere is
;; a different decision from selling a spare, which is the one thing a price
;; cannot tell you.
(def ^:private in-decks-base-sql
  "(SELECT COALESCE(SUM(x.quantity), 0) FROM deck_cards x WHERE x.card_id = base.id)")

;; The playable pool, as something to join against rather than a predicate on
;; the card selection. The C6 predicate would say the same thing, but
;; card-select-sql reads *from* cards, so a predicate inside it scans every
;; printing to find the handful held playable. Joining from holdings makes it
;; an indexed lookup.
;;
;; MATERIALIZED is doing real work, not decorating. Left to itself the planner
;; flattens these back into the same full scan and the join buys nothing
;; (measured in the original: 293ms against 0.4ms). SQLite 3.35+, which the
;; bundled driver is well past.
;;
;; The wrapper exists so card.in-decks is there for the free-copy rules to
;; read; wrapping card-select-sql rather than editing it leaves its other
;; callers alone.
(def ^:private sell-card-sql
  (str "played AS MATERIALIZED (
            SELECT card_id FROM holdings WHERE playable + playable_foil > 0
        ),
        base AS (" card-select-sql "),
        card AS MATERIALIZED (
            SELECT base.*,
                   base.playable + base.playable_foil AS playable_pool,
                   " in-decks-base-sql "               AS in_decks
            FROM base JOIN played ON played.card_id = base.id
        )"))

(def sell-limit
  "The listing's default page size."
  500)

;; ---- F4: the colour and rarity filters ---------------------------------------------------------

(def color-filters
  "The colour filter's vocabulary. Colours are stored as a WUBRG string, so
   colourless is the empty string rather than a letter -- 'C' is this screen's
   name for it, not something the database knows about."
  [["W" "White"] ["U" "Blue"] ["B" "Black"]
   ["R" "Red"] ["G" "Green"] ["C" "Colourless"]])

(defn- sell-scope
  "The colour and rarity filters as a WHERE clause and its parameters, or
   nil when neither is set.

   Both are 'any of these', and an empty selection means all of them rather
   than none: an untouched filter must not empty the screen. Colours match on
   containment, so a Boros card answers to both W and R -- the convention every
   Magic search uses, and the only one that makes a gold card findable.

   The values are bound rather than interpolated. Every other string in this
   section carries a constant defined here; these come from the query string."
  [colors rarities]
  (let [colors (or colors [])
        rarities (or rarities [])
        [color-clause color-params]
        (when (seq colors)
          [(str "(" (str/join " OR "
                              (for [code colors]
                                (if (= "C" code)
                                  "COALESCE(card.colors, '') = ''"
                                  "instr(COALESCE(card.colors, ''), ?) > 0")))
                ")")
           (vec (remove #(= "C" %) colors))])
        [rarity-clause rarity-params]
        (when (seq rarities)
          [(str "card.rarity IN (" (str/join ", " (repeat (count rarities) "?")) ")")
           (vec rarities)])]
    {:clauses (remove nil? [color-clause rarity-clause])
     :params  (vec (concat color-params rarity-params))}))

(defn- sell-where
  "The clauses as a WHERE, or nothing at all when none of them are set. The
   scope is already the playable pool -- `played` does that in the join -- so an
   untouched filter has no work left to do."
  [clauses]
  (when (seq clauses)
    (str "WHERE " (str/join " AND " clauses))))

;; ---- F3/F6: the listing -------------------------------------------------------------------------

(defn sell-candidates
  "Playable printings worth listing, biggest total first.

   Scoped to the playable pool: this is about cards set aside to be played that
   have quietly become worth more than the game they were kept for. Collection
   copies are a different decision and are not offered here -- though the row
   still shows them, because holding a collection copy as well is exactly what
   makes a playable one easy to let go of.

   `free-only` narrows the subject to the copies no deck has claimed, and
   changes what every price on the row means with it: :sell-unit becomes the
   price of a copy you could actually part with and :sell-value what those
   copies alone would raise. Filtering the rows without repricing them would
   put a total on screen that only holds if you strip your decks."
  ([ds] (sell-candidates ds 0.0))
  ([ds min-value] (sell-candidates ds min-value [] [] false))
  ([ds min-value colors rarities] (sell-candidates ds min-value colors rarities false))
  ([ds min-value colors rarities free-only]
   (sell-candidates ds min-value colors rarities free-only sell-limit))
  ([ds min-value colors rarities free-only limit]
   (let [[regular foil] (if free-only free-copies playable-copies)
         {:keys [clauses params]} (sell-scope colors rarities)
         clauses (cond-> (vec clauses)
                   free-only       (conj (str free-total-sql " > 0"))
                   (> min-value 0) (conj (str (best-price regular foil) " >= ?")))
         params (cond-> (vec params)
                  (> min-value 0) (conj min-value))]
     (select-rows ds
                  (str "WITH " sell-card-sql "
        SELECT card.*,
               " (best-price regular foil) "      AS sell_unit,
               " (copies-value regular foil) "    AS sell_value,
               " (copies-unpriced regular foil) " AS sell_unpriced,
               -- Free copies are counted here rather than worked out again in
               -- the template: one definition of \"free\", in the file that
               -- already carries the rest of the pricing rules.
               " free-total-sql "                 AS free_copies
        FROM card
        " (or (sell-where clauses) "") "
        -- COALESCE on the tie-break: NULLs sort first under DESC, which would
        -- head the list with the cards that have no price at all.
        ORDER BY sell_value DESC, COALESCE(sell_unit, 0) DESC,
                 card.name COLLATE NOCASE, card.set_code
        LIMIT ?")
                  (conj params limit)))))

;; ---- F5: the totals --------------------------------------------------------------------------------

(defn sell-totals
  "The whole pile matching the colour and rarity filters, before the value
   threshold applies -- so the page can say how much of it the threshold is
   showing rather than leaving the rest invisible. `free-only` narrows this to
   the copies no deck has claimed, in step with the listing."
  ([ds] (sell-totals ds [] [] false))
  ([ds colors rarities] (sell-totals ds colors rarities false))
  ([ds colors rarities free-only]
   (let [[regular foil] (if free-only free-copies playable-copies)
         {:keys [clauses params]} (sell-scope colors rarities)
         clauses (cond-> (vec clauses)
                   free-only (conj (str free-total-sql " > 0")))]
     (select-one ds
                 (str "WITH " sell-card-sql "
        SELECT COUNT(*)                              AS cards,
               COALESCE(SUM(" regular " + " foil "), 0) AS copies,
               COALESCE(SUM(" (copies-value regular foil) "), 0)    AS value,
               COALESCE(SUM(" (copies-unpriced regular foil) "), 0) AS unpriced
        FROM card
        " (or (sell-where clauses) ""))
                 (vec params)))))
