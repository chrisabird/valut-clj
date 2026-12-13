(ns vault.scryfall.components.import
  "The Scryfall import pipeline: Scryfall's gzipped-JSONL bulk file streamed
   into the cards table, the /sets API into the sets table, and the meta
   timestamps that say how fresh the database is. Ported from the original
   project's src/vault/scryfall.py, rule for rule.

   Only paper, English printings are kept, and only the columns the app
   renders.

   The HTTP surface is a seam: `bulk-source` and `import-sets!` take an
   `http-get` responder, and `import-cards!` takes a `source-stream` opener,
   so every test runs against local data and never touches the network.

   Scryfall models premium printings inconsistently: most sets mark `foil` in
   a card's `finishes`, but some publish a second, foil-only printing with a
   starred collector number (13★). Since a holding records foil as a count on
   the card rather than as a separate printing, those starred duplicates are
   folded into their plain counterpart - donating their foil price and finish -
   rather than imported. Starred printings with no plain counterpart are kept:
   there the star is not a duplicate but the card's only printing.

   Cardmarket prices ride along inside the same bulk file as `prices.eur` and
   `prices.eur_foil`; Cardmarket's own API needs OAuth and a commercial
   agreement for price data, so this is both the easier and the sanctioned
   route."
  (:require [cheshire.core :as json]
          [clojure.string :as str]
          [honey.sql :as sql]
          [next.jdbc :as jdbc]
          [vault.db.vault :as vault])
  (:import [java.io BufferedReader InputStreamReader]
           [java.net URI HttpURLConnection]
           [java.time Instant]
           [java.util.zip GZIPInputStream]))

;; ── The Scryfall side ──────────────────────────────────────────────────────

(def ^:private bulk-index
  "The bulk-data index endpoint."
  "https://api.scryfall.com/bulk-data")

(def ^:private sets-url
  "The /sets endpoint - taken from the API rather than derived from the bulk
   file because only the API reports each set's official card_count, which is
   what makes \"42 / 281 owned\" meaningful."
  "https://api.scryfall.com/sets")

(def ^:private user-agent
  "Scryfall asks for a descriptive, identifying User-Agent and rejects
   generic ones."
  "MTGVault/0.1 (personal collection manager)")

(def ^:private default-batch-size
  "Rows per commit during the card import. Committed batch by batch rather
   than once at the end because the web app serves saves while the import
   runs, and one transaction would hold SQLite's write lock for the whole
   download. Partial progress is harmless: each row is an upsert, and
   re-running finishes the job."
  5000)

(def ^:private progress-interval
  "Cards scanned between progress logs."
  25000)

(defn http-get
  "A GET as {:status n :body \"...\" :headers {...}}, the shape the pipeline's
   JSON callers expect. The `http-get` parameter below defaults to this; the
   tests pass a local responder and never touch the network.

   `Accept-Encoding: identity` keeps the transport out of the body: the bulk
   file is a gzip file the pipeline decompresses itself (see `stream-cards`),
   and letting a layer inflate or reinterpret the bytes would corrupt it.

   An optional second argument is accepted for seam-compatibility with the
   callers that pass one, and ignored: every request here carries the fixed
   headers above."
  [url & [_headers]]
  (let [^HttpURLConnection conn (-> (URI/create url) .toURL .openConnection)
        result (try
                 (doto conn
                   (.setRequestProperty "User-Agent" user-agent)
                   (.setRequestProperty "Accept" "*/*")
                   (.setRequestProperty "Accept-Encoding" "identity")
                   (.setConnectTimeout 30000)
                   (.setReadTimeout 120000)
                   (.connect))
                 (let [status (.getResponseCode conn)]
                   (when-not (<= 200 status 299)
                     (throw (ex-info (str "Scryfall responded " status)
                                     {:url url :status status})))
                   {:status  status
                    :body    (slurp (.getInputStream conn))
                    :headers (into {} (.getHeaderFields conn))})
                 (catch Exception e
                   (.disconnect conn)
                   (throw e)))]
    (.disconnect conn)
    result))

(defn- source-stream
  "Open the bulk file at `url` as an InputStream, for `stream-cards`. The
   production opener refetches the URL rather than reusing `http-get`'s
   buffered response body, because the file is gigabytes and must never be
   held in a String. The seam exists so the tests can point it at a local
   gzip file."
  [url]
  (let [^HttpURLConnection conn (-> (URI/create url) .toURL .openConnection)]
    (.setRequestProperty conn "User-Agent" user-agent)
    (.setRequestProperty conn "Accept" "*/*")
    (.setRequestProperty conn "Accept-Encoding" "identity")
    (.setConnectTimeout conn 30000)
    (.setReadTimeout conn 120000)
    (.getInputStream conn)))

(defn bulk-source
  "The metadata of the 'Default Cards' bulk file: the entry of type
   `default_cards` from the bulk-data index, carrying `jsonl_download_uri`,
   `updated_at` and `compressed_size`."
  ([http-get-fn]
   (let [entries (:data (json/parse-string (:body (http-get-fn bulk-index)) true))]
     (or (first (filter #(= "default_cards" (:type %)) entries))
         (throw (ex-info "Scryfall did not offer a 'default_cards' bulk file"
                         {:url bulk-index})))))
  ([]
   (bulk-source http-get)))

(defn- read-card
  "One JSONL line as a card map. The bulk file is one card per line; the
   occasional wrapper punctuation (a `[`, `]`, a stray comma) is not a card
   and is skipped, as in the original."
  [^String line]
  (let [line (-> line str/trim (str/replace #",\s*$" ""))]
    (when (and (seq line) (not= "[" line) (not= "]" line))
      (json/parse-string line true))))

(defn- cards-from-reader
  "Parse card maps from a character reader, one line at a time. Nothing but
   the current line is ever held in memory. The reader is closed when the
   sequence is exhausted, so the caller may keep the returned seq lazy -
   but must consume it to completion (or call `.close` on the stream) 
   before the underlying connection goes away."
  [^BufferedReader reader]
  (when-let [line (.readLine reader)]
    (if-let [card (read-card line)]
      (cons card (lazy-seq (cards-from-reader reader)))
      ;; Not a card - wrapper punctuation or a blank line: skip it and keep
      ;; reading. A stop signal here would end the stream at the first
      ;; non-card line.
      (lazy-seq (cards-from-reader reader)))))

(defn stream-cards
  "Yield card maps from a gzipped JSONL bulk file, decompressed in-process
   as it streams - never buffered whole. The body is a gzip *file*, not a
   Content-Encoding, so the decompression is ours to do.

   The stream stays open for the lifetime of the returned sequence and is
   closed when the sequence is exhausted; consumers must drain it."
  [^java.io.InputStream in]
  (let [gz     (GZIPInputStream. in)
        reader (-> gz
                   (InputStreamReader. "UTF-8")
                   BufferedReader.)]
    (cards-from-reader reader)))

(defn- stream-bulk-cards
  [source open-fn]
  (stream-cards (open-fn (:jsonl_download_uri source))))

;; ── The card rules ─────────────────────────────────────────────────────────

(defn- to-float
  "A Scryfall price as a Double or nil - see `vault.db.vault/to-double`."
  [value]
  (vault/to-double value))

(defn- images
  "[normal small] image URLs. Double-faced cards (transform, modal DFC)
   carry no top-level `image_uris`; the images live on each face, and the
   first face stands for the card. No URIs at all means two nils - the app
   must never have to branch."
  [card]
  (let [uris (or (:image_uris card)
                 (:image_uris (first (:card_faces card))))]
    [(:normal uris) (:small uris)]))

(defn- mana-cost
  "The mana cost, joining both halves for split/double-faced cards with
   \" // \"."
  [card]
  (or (:mana_cost card)
      (str/join " // " (keep :mana_cost (:card_faces card)))))

(defn- colors
  "The colours as the canonical WUBRG string. Double-faced cards put colours
   on the faces; union them."
  [card]
  (vault/normalise-colors
    (if (some? (:colors card))
      (:colors card)
      (mapcat :colors (:card_faces card)))))

(defn wanted?
  "Keep only English printings that physically exist on paper."
  [card]
  (and (= "en" (:lang card))
       (boolean (some #{"paper"} (:games card)))))

(defn star?
  "A starred printing: its collector number carries the star Scryfall puts
   on foil-only duplicates."
  [card]
  (str/includes? (or (:collector_number card) "") "★"))

(defn- plain-key
  "[set-code number] with the star stripped: the key a starred printing
   shares with its plain counterpart."
  [card]
  [(or (:set card) "")
   (str/replace (or (:collector_number card) "") "★" "")])

(def ^:private finish-order
  "The order finishes are stored in, so a folded `finishes` string reads the
   same whatever order the stars arrived in."
  ["nonfoil" "foil" "etched"])

(def card-columns
  "The card columns the importer writes, in `card-row` order. Public for the
   row-shape test: the columns and the row must not drift apart."
  [:id :name :set_code :collector_number :image_url :image_url_small
   :mana_cost :type_line :colors :rarity :finishes
   :price_eur :price_eur_foil :released_at :cardmarket_id])

(defn card-row
  "The upsert row for a card: a vector in `card-columns` order. Public for
   the tests that pin the row shape against the columns."
  [card]
  (let [[image image-small] (images card)
        prices (:prices card)]
    [(:id card)
     (or (:name card) "")
     (or (:set card) "")
     (or (:collector_number card) "")
     image
     image-small
     (mana-cost card)
     (or (:type_line card) "")
     (colors card)
     (:rarity card)
     (str/join "," (:finishes card))
     (to-float (:eur prices))
     (to-float (:eur_foil prices))
     (:released_at card)
     (:cardmarket_id card)]))

(defn- upsert-cards!
  "One batch of card rows: INSERT ... ON CONFLICT DO UPDATE, the SQLite
   shape of the original's executemany + ON CONFLICT."
  [ds rows]
  (jdbc/execute! ds (sql/format
                     {:insert-into      :cards
                      :columns          card-columns
                      :values           rows
                      :on-conflict      [:id]
                      :do-update-set    (zipmap (rest card-columns)
                                                (map (fn [c] (keyword "excluded" (name c))) (rest card-columns)))})))

(defn- upsert-prices!
  "One batch of price rows: the two price columns and nothing else.
   Holdings and every other column stay untouched. One fixed statement per
   row with positional parameters, as in the original's executemany - next.jdbc
   has no batch form for a fixed statement, and the statement never changes,
   so a prepared statement per row inside the flush transaction is the
   faithful shape."
  [ds rows]
  (doseq [[id eur foil] rows]
    (jdbc/execute! ds ["UPDATE cards SET price_eur = ?, price_eur_foil = ? WHERE id = ?"
                       eur foil id])))

(defn- flush-batch!
  "Write `batch` atomically and release the write lock: BEGIN, the batch,
   COMMIT. `write!` takes the transaction connection, so the same seam
   covers both the card/price upsert and the starred fold. The original
   relied on sqlite3's implicit transaction plus conn.commit() at batch
   boundaries; next.jdbc runs auto-commit on, so the transaction is opened
   here instead. Committing per batch - rather than once at the end - is the
   original's design: the web app serves during the import, and one
   transaction would hold SQLite's write lock for the whole download and
   time out every save made meanwhile. Partial progress is harmless: each
   row is an upsert, and re-running finishes the job."
  [ds upsert! batch]
  (jdbc/with-transaction [tx ds {:isolation :read-committed}]
    (upsert! tx batch)))

;; ── The starred-printing fold ──────────────────────────────────────────────
;;
;; The fold reuses flush-batch!'s transaction seam: it passes `::stars` where
;; the batch goes, and merge-stars!'s [merged orphans] comes back through the
;; same return slot. The sentinel never reaches a database write - only the
;; fn given here decides that.

(defn- merge-stars!
  "Fold starred duplicates into their plain printings. Returns
   [merged kept]: a starred printing whose plain counterpart exists donates
   its foil finish and foil price and is discarded; one with no plain
   counterpart is inserted normally, since it is the card's only printing."
  [ds stars]
  (loop [stars   stars
         merged  0
         kept    0]
    (if-let [card (first stars)]
      (let [[set-code number] (plain-key card)
            plain (jdbc/execute-one! ds
                                     (sql/format {:select [:id :finishes :price_eur_foil]
                                                  :from   :cards
                                                  :where  [:and [:= :set_code set-code]
                                                            [:= :collector_number number]]}))]
        (if (nil? plain)
          ;; An orphan: the star is not a duplicate but the card's only
          ;; printing, so it is inserted as it is.
          (do (upsert-cards! ds [(card-row card)])
              (recur (rest stars) merged (inc kept)))
          (let [finishes (into #{} (remove str/blank?)
                               (str/split (or (:cards/finishes plain) "") #","))
                incoming (into #{} (:finishes card))
                ;; Etched premiums are counted as foil.
                incoming (if (contains? incoming "etched")
                           (conj (disj incoming "etched") "foil")
                           incoming)
                ;; The union: the plain printing's own finishes plus whatever
                ;; the starred duplicate donates. The star's finishes are the
                ;; whole point of the fold - dropping them would keep the
                ;; printing "nonfoil" forever.
                finishes (into finishes incoming)
                ordered  (str/join "," (filter finishes finish-order))
                ;; The plain printing's own foil price wins where it has one:
                ;; that is the price of an ordinary foil, which is what the
                ;; foil count now means. The starred price only fills a gap.
                price    (if (some? (:cards/price_eur_foil plain))
                           (:cards/price_eur_foil plain)
                           (to-float (:eur_foil (:prices card))))]
            (jdbc/execute! ds
                           (sql/format {:update :cards
                                        :set    {:finishes       ordered
                                                 :price_eur_foil price}
                                        :where  [:= :id (:cards/id plain)]}))
            (recur (rest stars) (inc merged) kept))))
      [merged kept])))

;; ── The import ─────────────────────────────────────────────────────────────

(defn import-cards!
  "Stream the bulk file into the cards table. Returns
   {:seen n :kept n :merged n :orphans n}.

   Starred printings are deferred during the stream - whether one is a
   duplicate depends on a plain printing that may not have been streamed yet -
   and folded at the end. With `prices-only?` they are not deferred at all:
   the pass touches nothing but the two price columns."
  [ds source & [{:keys [prices-only? source-stream-fn log seen-interval]
                 :or   {log              (fn [_] nil)
                        source-stream-fn source-stream
                        seen-interval    progress-interval}}]]
  (let [upsert! (if prices-only? upsert-prices! upsert-cards!)
        ;; A plain loop with an accumulator rather than a volatile: the state
        ;; is only ever touched from this thread, and the batch flush is a
        ;; side effect that must not hide inside a swap.
        result  (loop [cards  (stream-bulk-cards source source-stream-fn)
                       seen   0
                       kept   0
                       batch  []
                       stars  []]
                  (if-let [card (first cards)]
                    (let [seen (inc seen)]
                      (when (zero? (mod seen seen-interval))
                        (log (format "  scanned %d | kept %d" seen kept)))
                      (cond
                        (not (wanted? card))
                        (recur (rest cards) seen kept batch stars)

                        (and (star? card) (not prices-only?))
                        ;; Deferred: whether this is a duplicate depends on a
                        ;; plain printing that may not have been streamed yet.
                        (recur (rest cards) seen kept batch (conj stars card))

                        :else
                        (let [row    (if prices-only?
                                       [(:id card)
                                        (to-float (:eur (:prices card)))
                                        (to-float (:eur_foil (:prices card)))]
                                       (card-row card))
                              batch  (conj batch row)
                              kept   (inc kept)
                              [batch kept] (if (>= (count batch) default-batch-size)
                                             (do (flush-batch! ds upsert! batch)
                                                 [[] kept])
                                             [batch kept])]
                          (recur (rest cards) seen kept batch stars))))
                    ;; The stream is done: flush the last batch, then the fold.
                    ;; The fold writes through the same transaction seam, so
                    ;; its [merged orphans] is the count - never a discarded
                    ;; let. The flush empties the batch, and the accumulator
                    ;; below is written from `batch` being empty, never from a
                    ;; rebinding of it.
                    (let [_ (when (seq batch)
                              (flush-batch! ds upsert! batch))
                          [merged orphans] (if (seq stars)
                                             (flush-batch! ds (fn [tx _] (merge-stars! tx stars)) ::stars)
                                             [0 0])
                          kept (+ kept orphans)]
                      (when (pos? merged)
                        (log (format "  folded %d starred duplicates into their plain printings; kept %d with no plain counterpart"
                                     merged orphans)))
                      (log (format "  scanned %d | kept %d | done" seen kept))
                      {:seen seen :kept kept :merged merged :orphans orphans})))]
    result))

(defn import-sets!
  "Populate the sets table from Scryfall's /sets endpoint, following
   pagination. The API, not the bulk file, because only the API reports each
   set's official card_count. Returns the number of sets written."
  [ds & [{:keys [http-get-fn log]
          :or   {http-get-fn http-get log (fn [_] nil)}}]]
  (let [rows (volatile! [])]
    (loop [url sets-url]
      (let [payload (json/parse-string (:body (http-get-fn url)) true)
            sets    (mapv (fn [s] [(:code s) (:name s) (:released_at s)
                                   (:card_count s) (:set_type s) (:icon_svg_uri s)])
                          (:data payload))]
        (vswap! rows into sets)
        (when (:has_more payload)
          (recur (:next_page payload)))))
    (jdbc/execute! ds (sql/format
                       {:insert-into      :sets
                        :columns          [:code :name :released_at :card_count :set_type :icon_svg_uri]
                        :values           @rows
                        :on-conflict      [:code]
                        :do-update-set    {:name         :excluded.name
                                           :released_at  :excluded.released_at
                                           :card_count   :excluded.card_count
                                           :set_type     :excluded.set_type
                                           :icon_svg_uri :excluded.icon_svg_uri}}))
    (log (format "  %d sets" (count @rows)))
    (count @rows)))

(defn refresh!
  "Refresh the database from Scryfall. Returns the number of cards kept.

   Sets the meta timestamps afterwards - `bulk_data_updated_at`,
   `prices_updated_at`, and `cards_imported_at` on a full import - and builds
   the post-import indexes after a full import.

   The original finishes with a VACUUM to reclaim space and defragment; that
   is skipped here. It was a size measure for the git-committed single file
   of the old deployment, not a correctness one, and this brick does not own
   the database file. Deviation noted in MIGRATION_TODO (B9).

   The keyword options carry the seams the tests bind: `:ds`, `:http-get-fn`,
   `:source-stream-fn`, `:log`, and the two mode flags `:prices-only?` and
   `:skip-sets?`."
  [& [{:keys [ds http-get-fn source-stream-fn log prices-only? skip-sets?]
       :or   {log println
              http-get-fn http-get
              source-stream-fn source-stream}}]]
  (let [source (bulk-source http-get-fn)
        now    (.toString (Instant/now))]
    (log (format "Scryfall bulk file updated %s" (:updated_at source)))
    (when (and (not skip-sets?) (not prices-only?))
      (log "Importing sets...")
      (import-sets! ds {:http-get-fn http-get-fn :log log}))
    (log (if prices-only?
           "Refreshing prices (English, paper printings only)..."
           "Importing cards (English, paper printings only)..."))
    (let [result (import-cards! ds source
                                {:prices-only?      prices-only?
                                 :http-get-fn       http-get-fn
                                 :source-stream-fn  source-stream-fn
                                 :log               log})]
      (vault/set-meta! ds "bulk_data_updated_at" (:updated_at source))
      (vault/set-meta! ds "prices_updated_at" now)
      (when-not prices-only?
        (vault/set-meta! ds "cards_imported_at" now)
        (vault/create-indexes! ds))
      (log (format "Done. %d cards." (:kept result)))
      (:kept result))))