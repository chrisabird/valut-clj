(ns vault.vault-web.handlers.misc
  "The four screens left: the sell listing, the update screen, stats, and the
   one-time legacy migration.

   The sell screen is its own question rather than another filter on the set
   pages - what in the play pile has quietly become worth more than the game
   it was kept for - and reads every filter through the vocabulary, dropping
   what it does not recognise. The update screen reads the job's in-memory
   state and the database's freshness timestamps. The legacy screen is the
   migration's face: a path in, a report out, and the target always the app's
   own database."
  (:require [clojure.java.io :as io]
            [clojure.string :as str]
            [next.jdbc :as jdbc]
            [ring.util.response :as resp]
            [vault.db.interface :as db]
            [vault.db.legacy :as legacy]
            [vault.db.queries :as q]
            [vault.vault-web.updater :as updater]
            [vault.vault-web.vocabulary :as vocab]
            [vault.vault-web.views.migrate-legacy :as migrate-views]
            [vault.vault-web.views.sell :as sell-views]
            [vault.vault-web.views.stats :as stats-views]
            [vault.vault-web.views.update :as update-views]
            [vault.web-request.interface :as web-request]))

(defn- user-of [request] (web-request/session-user request))

(defn sell-handler
  "Playable copies worth more than a threshold, narrowed by colour and
   rarity. The colour and rarity choices are validated against the two
   vocabularies rather than passed through, and the free-only filter changes
   what every price on the row means, not just which rows show."
  [db]
  (fn [request]
    (let [params    (web-request/params-of request)
          ;; Blank means "no threshold" rather than an error, so an emptied
          ;; box widens the screen instead of breaking it; garbage and
          ;; negatives clamp to zero rather than excluding everything.
          min-value (try
                      (max 0.0 (Double/parseDouble (str (or (web-request/first-value params "min") "0"))))
                      (catch Exception _ 0.0))
          colors    (filter vocab/color-codes (web-request/values-of params "color"))
          rarities  (filter (set vocab/rarity-order) (web-request/values-of params "rarity"))
          free-only (= "1" (web-request/first-value params "free"))
          cards     (q/sell-candidates db min-value colors rarities free-only vocab/sell-limit)
          totals    (q/sell-totals db colors rarities free-only)]
      (web-request/html
       (sell-views/sell-page
        {:user        (user-of request)
         :cards       cards
         :min-value   min-value
         :colors      colors
         :rarities    rarities
         :free-only   free-only
         :totals      totals
         ;; The pile the filters show, summed over the rows on screen - not
         ;; the totals above, which are the whole pile before the threshold.
         :shown-value (reduce (fn [sum c] (+ sum (or (:sell-value c) 0))) 0.0 cards)
         :capped      (= vocab/sell-limit (count cards))
         :next-url    (web-request/full-uri request)
         :toast       (web-request/saved-toast request)})))))

(defn update-handler
  "The update screen: the meta timestamps and the current or last job."
  [db]
  (fn [request]
    (web-request/html
     (update-views/update-page
      {:user  (user-of request)
       :job   (updater/status)
       :meta  {"cards_imported_at"    (db/get-meta db "cards_imported_at")
               "prices_updated_at"    (db/get-meta db "prices_updated_at")
               "bulk_data_updated_at" (db/get-meta db "bulk_data_updated_at")}
       :toast (web-request/saved-toast request)}))))

(defn- stats-report
  "The same report map `vault.db.stats/print-stats` returns, read off the
   datasource in hand rather than the configured URL - the screen measures
   the database the app serves, whichever file that is. The path and the
   file size are the one part the SQL cannot answer, so they come from the
   datasource's own JDBC spec when it carries one, with the file path as
   the fallback. A datasource with no findable file - a memory database, a
   pool without the spec - still answers every count, just without the
   path and size rows."
  [db]
  (let [one    (fn [sql] (:n (jdbc/execute-one! db [sql])))
        path   (some-> (get-in (meta db) [:jdbcspec :subname]) str)
        file   (when path (java.io.File. path))
        exists (when (and file (.exists file)) file)]
    {:path         (:path (when exists (.getAbsolutePath exists)))
     :size-bytes   (when exists (.length ^java.io.File exists))
     :cards        (one "SELECT COUNT(*) AS n FROM cards")
     :priced       (one "SELECT COUNT(*) AS n FROM cards WHERE price_eur IS NOT NULL")
     :sets         (one "SELECT COUNT(*) AS n FROM sets")
     :holding-rows (one "SELECT COUNT(*) AS n FROM holdings")
     :owned        (one "SELECT COALESCE(SUM(collection + collection_foil + playable + playable_foil), 0) AS n FROM holdings")
     :stamps       {"cards_imported_at"    (db/get-meta db "cards_imported_at")
                    "prices_updated_at"    (db/get-meta db "prices_updated_at")
                    "bulk_data_updated_at" (db/get-meta db "bulk_data_updated_at")}}))

(defn stats-handler
  "The stats screen: the database report as a table, and the empty state when
   the database is not there yet."
  [db]
  (fn [request]
    (let [report (stats-report db)]
      (web-request/html
       (stats-views/stats-page
        {:user   (user-of request)
         :report report
         :stamps (:stamps report)})))))

(defn start-update-handler
  "Start an update from the posted kind, on the app's own datasource - the
   pool every other write goes through, which the update job imports into.
   A refusal - an unknown kind, or one already running - comes back as a
   flash on the update page."
  [db]
  (fn [request]
    (let [error (updater/start db (web-request/first-value (:form-params request) "kind"))]
      (resp/redirect (if error
                       "/app/update?saved=refused"
                       "/app/update")))))

(defn- first-param
  "A form field's first value as a trimmed string, or nil."
  [request key]
  (when-let [v (web-request/first-value (:form-params request) key)]
    (let [s (str/trim (str v))]
      (when (seq s) s))))

(defn- target-url
  "The app's own database URL, read off the datasource in hand: the Hikari
   pool carries its JDBC spec, and the spec carries the SQLite sub-URL. This
   is the one place the target could come from - the legacy screen never
   accepts a target from its form."
  [db]
  (when-let [subname (some-> (get-in (meta db) [:jdbcspec]) .getSubname)]
    (str "jdbc:sqlite:" subname)))

(defn- readable-file?
  "A path the server can actually open: an existing, readable, regular file."
  [path]
  (let [f (io/file path)]
    (and (.exists f) (.isFile f) (.canRead f))))

(defn migrate-legacy-handler
  "The one-time legacy migration, in the browser. `db` is the app's own
   datasource - the migration's target, always; the form only ever names the
   source file. Check renders the compatibility report read-only. Migrate is
   destructive and needs the confirmation checkbox; every refusal - no path,
   a path that is not a readable file, a missing confirmation, an
   incompatible source - comes back as an inline error on the page, never a
   stack trace."
  [db]
  (fn [request]
    (let [path    (first-param request "legacy")
          action  (first-param request "action")
          confirm (= "yes" (first-param request "confirm"))
          user    (user-of request)
          render  (fn [page]
                    (web-request/html
                     (migrate-views/migrate-legacy-page
                      (merge {:user user :path path} page))))]
      (case action
        "check"
        (if (and path (readable-file? path))
          (try
            (render {:report (legacy/check! path)})
            (catch Exception _
              (render {:error "That file is not a readable SQLite database."})))
          (render {:error "The legacy database file was not found."}))

        "migrate"
        (cond
          (not path)
          (render {:error "The legacy database file was not found."})

          (not (readable-file? path))
          (render {:error "The legacy database file was not found."})

          (not confirm)
          (render {:error "Migrate was refused: tick the confirmation first."})

          :else
          (let [url (target-url db)]
            (if-not url
              (render {:error "The app's database has no file URL to migrate into."})
              (try
                (render {:report (legacy/migrate! path url)})
                (catch clojure.lang.ExceptionInfo e
                  (if (= :not-compatible (:type (ex-data e)))
                    (render {:error (str "The legacy database is not compatible: "
                                         (pr-str (:missing (ex-data e))))})
                    (throw e)))
                (catch Exception _
                  (render {:error "The migration failed. Nothing was copied."}))))))

        ;; Anything else - a bare GET or a made-up action - is the plain form.
        (render {})))))
