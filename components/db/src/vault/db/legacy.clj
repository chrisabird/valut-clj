(ns vault.db.legacy
  "The one-off migration of an existing user's vault.db (A7).

   The original vault was already SQLite with the same six tables -- there is
   no Postgres-era conversion to do here -- so this is verification + copy,
   not conversion:

     1. verify the source file: every table the vault schema needs exists and
        carries the columns the app reads (a pre-condition database is missing
        none of them either -- the condition columns were added by ALTER TABLE
        and an older file simply lacks them, which the app treats as
        ungraded, so they are NOT required);
     2. copy every row, column by column, into an already-migrated target.

   Holdings survive by card id, which is the Scryfall printing UUID -- stable
   across both versions -- so a holdings row outlives the cards table around
   it. The copy runs in foreign-key order (cards, sets, decks, holdings,
   deck_cards, meta) against an attached source, inside one transaction, with
   INSERT OR REPLACE: re-running after an interrupted copy converges instead
   of duplicating or failing on a primary key.

   CLI:
     clojure -M:migrate-vault --check /path/to/vault.db   (report only)
     clojure -M:migrate-vault /old/vault.db /new/vault.db (copy into target;
       the target must already be migrated -- run `clojure -M:migrate` first
       on a fresh file, or point this at the same file it just built)"
  (:require [clojure.java.io :as io]
            [clojure.string :as str]
            [next.jdbc :as jdbc]
            [next.jdbc.result-set :as rs]
            [vault.db.migrator :as migrator]))

(def required-columns
  "The columns every table must carry to be a compatible source -- the ones
   the schema and the app treat as load-bearing. Nullable extras (the
   condition columns, prices, images) are optional: an older file without
   them is still a valid vault, and missing grades are NULL, never an error."
  ;; Values are plain strings, matching columns-of, so the set difference in
  ;; check! compares like with like.
  {:cards #{"id" "name" "set_code" "collector_number"}
   :sets #{"code" "name"}
   :holdings #{"card_id" "collection" "collection_foil" "playable" "playable_foil"}
   :decks #{"id" "name"}
   :deck_cards #{"deck_id" "card_id" "section" "quantity"}
   :meta #{"key" "value"}})

(def copy-order
  "Foreign-key order: a child table is only copied once everything it
   references is in place, so the target's enforced foreign keys never see a
   dangling card_id."
  [:cards :sets :decks :holdings :deck_cards :meta])

(defn- source-url
  "A bare file path becomes a jdbc url; a jdbc url passes through."
  [path-or-url]
  (if (str/starts-with? path-or-url "jdbc:")
    path-or-url
    (str "jdbc:sqlite:" path-or-url)))

(defn- file-of
  "The file path for ATTACH: strips a jdbc:sqlite: prefix if given one."
  [path-or-url]
  (.getAbsolutePath
   (io/file (if (str/starts-with? path-or-url "jdbc:sqlite:")
              (subs path-or-url (count "jdbc:sqlite:"))
              path-or-url))))

(defn- table-names
  "The database's table names as plain strings. next.jdbc namespaces result
   columns by table, so sqlite_master's name column is :sqlite_master/name,
   not :name - the unqualified builder reads it as :name directly."
  [conn]
  (set (keep (fn [row]
               (when-let [name (:name row)]
                 (str name)))
             (jdbc/execute! conn ["SELECT name FROM sqlite_master WHERE type = 'table'"]
                            {:builder-fn rs/as-unqualified-maps}))))

(defn- columns-of
  "The column names of a table as strings, or nil when it is absent.
   `table` may be schema-qualified (legacy.cards). PRAGMA table_info takes a
   bare table name, so the schema is parsed off; SELECTed columns carry the
   query's own table name, so qualification is the caller's business."
  [conn table]
  (let [table-name (name table)
        bare (if-let [i (.lastIndexOf table-name ".")]
               (subs table-name (inc i))
               table-name)
        rows (jdbc/execute! conn [(str "PRAGMA table_info(" bare ")")]
                            {:builder-fn rs/as-unqualified-maps})]
    (when (seq rows)
      (set (map (comp str :name) rows)))))

(defn check!
  "Inspect a legacy source, write nothing. Returns
   {:compatible? bool :missing {table [columns]} :counts {table n}} where
   :missing lists tables that are absent (their value is [:table]) or carry
   columns the schema requires but the source lacks, and :counts is every
   present table's row count. Keys are the keyword table names; :missing
   values are plain strings."
  [path-or-url]
  (let [url (source-url path-or-url)
        conn (jdbc/get-connection url)]
    (try
      (let [tables (table-names conn)
            present (filter (fn [[table _]] (tables (name table)))
                            required-columns)
            missing (into {}
                          (for [[table required] present
                                :let [have (columns-of conn table)
                                      absent (remove have required)]
                                :when (seq absent)]
                            [table (vec absent)]))
            missing (into missing
                          (for [[table _] required-columns
                                :when (not (tables (name table)))]
                            [table ["table"]]))
            counts (into {}
                         (for [[table _] present]
                           [table (:n (jdbc/execute-one! conn
                                                         [(str "SELECT COUNT(*) AS n FROM " (name table))]))]))]
        {:compatible? (empty? missing)
         :missing missing
         :counts counts})
      (finally (.close conn)))))

(defn verify!
  "check! but throws :not-compatible when the source cannot be migrated.
   Nothing is copied until this passes, so a bad source is refused before the
   target sees a single row."
  [path-or-url]
  (let [report (check! path-or-url)]
    (when-not (:compatible? report)
      (throw (ex-info (str "The legacy database is not compatible with the vault schema: "
                           (pr-str (:missing report)))
                      {:type :not-compatible
                       :missing (:missing report)})))
    report))

(defn migrate!
  "Copy `legacy-path` into `target-jdbc-url`, which must exist and be
   migrated (this migrates it first -- idempotent -- so a fresh target file
   works too). Columns are matched by name, never position: the old database
   stores holdings' notes before its condition columns and the order the
   target's migration emits is irrelevant. Returns the same report as check!,
   plus :copied -- the rows moved, per table."
  [legacy-path target-jdbc-url]
  (verify! legacy-path)
  (let [target (jdbc/get-connection target-jdbc-url)
        ;; The source on its own connection. PRAGMA table_info ignores schema
        ;; qualification, so asking the ATTACHed target connection for
        ;; legacy.<table> silently reads MAIN's columns; only the source's
        ;; own connection reports the source's real columns.
        source (jdbc/get-connection (source-url legacy-path))]
    (try
      ;; Foreign keys on for the same bargain the app makes: the copy is
      ;; ordered, and the cascade rules stay real for whatever lands.
      (jdbc/execute! target ["PRAGMA foreign_keys = ON"])
      ;; The target must carry the schema; migrating it is a no-op when it
      ;; already has every object.
      (migrator/migrate! target)
      ;; A sets table without icon_svg_uri still migrates -- code and name
      ;; are all that is required -- but its sets would then show no icons
      ;; on every screen, so say so rather than leaving it silent.
      (when-not (contains? (columns-of source "sets") "icon_svg_uri")
        (println "warning: the legacy sets table has no icon_svg_uri column; migrated sets will show no icons"))
      ;; The source joins the target's connection as a second schema, so the
      ;; copy is a set of INSERT..SELECT statements inside one transaction --
      ;; rows never cross the JVM as Java objects.
      (jdbc/execute! target ["ATTACH ? AS legacy" (file-of legacy-path)])
      (let [copied (volatile! {})]
        (jdbc/with-transaction [t target {:isolation-level :serializable}]
          (doseq [table copy-order]
            (let [table-name (name table)
                  ;; True intersection, now on both sides' real columns: a
                  ;; column only the target has (icon_svg_uri on an old sets
                  ;; table, condition columns on old holdings) is simply not
                  ;; copied, and stays NULL/DEFAULT in the target.
                  source-cols (columns-of source table-name)
                  target-cols (columns-of target table-name)
                  cols (vec (filter target-cols source-cols))
                  col-sql (str/join ", " cols)
                  source-count (:n (jdbc/execute-one! t
                                                      [(str "SELECT COUNT(*) AS n FROM legacy." table-name)]))]
              (jdbc/execute! t [(str "INSERT OR REPLACE INTO main." table-name
                                     " (" col-sql ")"
                                     " SELECT " col-sql " FROM legacy." table-name)])
              (vswap! copied assoc table source-count)
              ;; The report counts what the source held, so a re-run reports
              ;; the same numbers and converges.
              (println (format "%-12s %d rows" table-name source-count)))))
        (merge (check! legacy-path) {:copied @copied}))
      (finally
        (.close source)
        (.close target)))))

(defn -main
  "clojure -M:migrate-vault [--check] <legacy-path> [target-path]"
  [& args]
  (if (= "--check" (first args))
    (let [report (check! (second args))]
      (println (if (:compatible? report)
                 "The legacy database is compatible."
                 (str "NOT compatible: " (pr-str (:missing report)))))
      (doseq [[table n] (:counts report)]
        (println (format "%-12s %d rows" table n)))
      (when-not (:compatible? report)
        (System/exit 1)))
    (let [[legacy target] (remove #{nil} args)]
      (if (or (nil? legacy) (nil? target))
        (do (println "usage: clojure -M:migrate-vault [--check] <legacy-path> [target-path]")
            (System/exit 2))
        (do (migrate! legacy target)
            (println "Done. Point DB_URL at the target database."))))))
