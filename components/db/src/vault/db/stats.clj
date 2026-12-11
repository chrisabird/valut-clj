(ns vault.db.stats
  "The stats report, ported from db.py:_stats (I1): `clojure -M:stats` (and
   `mise run stats`). Database size, card/set/holding counts, the priced
   share, and the three import timestamps - with a friendly message, not a
   stack trace, when there is no database yet.

   The target's jdbc url comes from config.edn (`:db`), so DB_URL overrides
   it exactly as it does for the app; there is no VAULT_DB name to keep
   (see docs/ops.md for the mapping)."
  (:require [clojure.java.io :as io]
            [next.jdbc :as jdbc]
            [vault.config.interface :as config]
            [vault.db.vault :as vault]))

(defn- count-one
  [conn sql]
  (:n (jdbc/execute-one! conn [sql])))

(defn print-stats
  "Prints the report to `out` (an IOWriter, default *out*) and returns the
   report map, so a caller can read the numbers without parsing the print.
   A missing database is a message, not an exception."
  ([out] (print-stats out (get-in (config/load-config) [:db :jdbc-url])))
  ([out jdbc-url]
   (let [path (second (re-find #"^jdbc:sqlite:(?!:)([^?]+)" jdbc-url))]
     (cond
       (nil? path)
       (do (println "stats: the configured database is not a file:" jdbc-url)
           nil)

       :else
       (let [file (io/file path)]
         (if-not (.exists file)
           (do (println (str "No database at " path
                             ". Run `mise run import` first."))
               nil)
           (let [conn (jdbc/get-connection jdbc-url)]
             (try
               (let [size-bytes  (.length file)
                     cards       (count-one conn "SELECT COUNT(*) AS n FROM cards")
                     priced      (count-one conn "SELECT COUNT(*) AS n FROM cards WHERE price_eur IS NOT NULL")
                     sets        (count-one conn "SELECT COUNT(*) AS n FROM sets")
                     holding-rows (count-one conn "SELECT COUNT(*) AS n FROM holdings")
                     owned       (count-one conn "SELECT COALESCE(SUM(collection + collection_foil + playable + playable_foil), 0) AS n FROM holdings")
                     stamps      (keep (fn [key]
                                         (when-let [value (vault/get-meta conn key)]
                                           [key value]))
                                       ["cards_imported_at" "prices_updated_at" "bulk_data_updated_at"])
                     report      {:path path
                                  :size-bytes size-bytes
                                  :cards cards
                                  :priced priced
                                  :sets sets
                                  :holding-rows holding-rows
                                  :owned owned}]
                 (binding [*out* out]
                   (println (format "database      %s" path))
                   (println (format "size          %.1f MB" (/ size-bytes 1024.0 1024.0)))
                   (println (format "cards         %,d" cards))
                   (when (pos? cards)
                     (println (format "  with price  %,d (%.1f%%)"
                                      priced (/ (* 100.0 priced) cards))))
                   (println (format "sets          %,d" sets))
                   (println (format "holdings      %,d rows, %,d physical cards"
                                    holding-rows owned))
                   (doseq [[key value] stamps]
                     (println (format "%-18s%s" key value))))
                 report)
               (finally
                 (.close conn))))))))))

(defn -main
  [& _args]
  (print-stats *out*)
  (System/exit 0))
