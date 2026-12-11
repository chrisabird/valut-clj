(ns vault.db.vault
  "The vault domain's shared vocabulary and its two oldest helpers, ported
   from the original project's db.py: the count and condition column lists
   every query builds on (C1), the WUBRG colour normalisation (A4), the meta
   key-value upsert (A3), and the post-import index set (A2).

   The six tables themselves live in the create-vault-schema migration. The
   four card indexes are NOT in it: the original defers them until after a
   bulk import because creating them up front makes the import dramatically
   slower, so they are a function for the importer to call, not DDL. Only
   idx_deck_cards_card is in the migration - the deck tables are tiny and the
   over-allocation check needs it from the first deck page."
  (:require [honey.sql :as sql]
            [next.jdbc :as jdbc]))

(def count-columns
  "The four counts kept per printing. Foil is a pair of columns rather than a
   separate holding row or a separate printing: Scryfall models premium
   versions inconsistently, and folding it into columns removes that
   inconsistency from everything downstream. Etched foils are counted as foil."
  ;; Kept as snake_case keywords because set_holding! builds its INSERT column
  ;; list from them verbatim: the schema spells these collection_foil and
  ;; playable_foil, and the row readers kebab-case the other way on the way out.
  [:collection :collection_foil :playable :playable_foil])

(def condition-columns
  "The condition of each collection copy, keyed by the count it describes.
   Only collection copies carry one: a grade says what the card you are
   keeping is like, and playable copies are the ones being shuffled. Two
   columns rather than one because the two finishes are two different cards."
  ;; Same snake_case reason as count-columns: these name real schema columns.
  {:collection      :condition
   :collection_foil :condition_foil})

(def ^:private wubrg-order
  "Magic's canonical colour order, as the single-character strings Scryfall
   uses in its colours array."
  ["W" "U" "B" "R" "G"])

(defn normalise-colors
  "Scryfall's colours array as a canonical WUBRG-ordered string. nil or []
   is the empty string - colourless - never nil, so a stored column is
   always text and an index on it stays useful."
  [colors]
  (let [present (set colors)]
    (apply str (keep #(when (present %) %) wubrg-order))))

(defn to-double
  "Scryfall prices arrive as strings or null, like \"4.20\". Null is common
   and stays null - coercing a missing price to zero would silently
   understate the collection's value. Anything unparseable is null too:
   a price the importer cannot read is not a price."
  [value]
  (when value
    (let [^double d (try (Double/parseDouble (str value))
                         (catch Exception _ nil))]
      d)))

(defn get-meta
  "One meta value, or `default` when the key is absent."
  [ds key & [default]]
  (let [row (jdbc/execute-one! ds
                               (sql/format {:select [:value]
                                            :from   :meta
                                            :where  [:= :key (str key)]}))]
    (if row (:meta/value row) default)))

(defn set-meta!
  "Stores `value` under `key`, replacing any previous value."
  [ds key value]
  (jdbc/execute! ds
                 (sql/format {:insert-into      :meta
                              :columns          [:key :value]
                              :values           [[(str key) (str value)]]
                              :on-conflict      [:key]
                              :do-update-set    {:value :excluded.value}}))
  nil)

(def ^:private card-indexes
  "The four indexes built after a bulk import, never before: with them in
   place every imported row pays for four index writes, and the import is
   slower by a wide margin. Idempotent, so re-running is safe."
  [["idx_cards_set"     "CREATE INDEX IF NOT EXISTS idx_cards_set ON cards (set_code)"]
   ["idx_cards_name"    "CREATE INDEX IF NOT EXISTS idx_cards_name ON cards (name COLLATE NOCASE)"]
   ["idx_cards_set_num" "CREATE INDEX IF NOT EXISTS idx_cards_set_num ON cards (set_code, collector_number)"]
   ["idx_holdings_card" "CREATE INDEX IF NOT EXISTS idx_holdings_card ON holdings (card_id)"]])

(defn create-indexes!
  "Builds the post-import card indexes. The importer calls this once, after
   the bulk insert; running it early is allowed but slow. Idempotent."
  [ds]
  (doseq [[_ ddl] card-indexes]
    (jdbc/execute! ds [ddl])))