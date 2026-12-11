(ns vault.db.components.db
  "The database: a HikariCP pool over one SQLite file - the file being the
   sync mechanism, as in the original vault project. Every connection turns
   on foreign keys and a busy timeout; SQLite allows one writer at a time,
   so the pool stays small and `busy_timeout` lets a second writer wait
   instead of failing. The readers are required for their side effect: they
   extend next.jdbc's read path before the first query."
  (:require [clojure.java.io :as io]
            [clojure.string :as str]
            [com.stuartsierra.component :as component]
            [hikari-cp.core :as hikari]
            [vault.db.readers]))

(def sqlite-pragmas
  "The pragmas every SQLite connection opens with: foreign keys enforced
   (off by default), and a writer waits up to five seconds on a locked file
   instead of failing."
  ["PRAGMA foreign_keys = ON"
   "PRAGMA busy_timeout = 5000"])

(defn ensure-parent-dir!
  "SQLite creates the database file but never its parent directory - and
   sqlite-jdbc then silently opens an *in-memory* database, so a migration
   would run on nothing and vanish. Create the directory here rather than
   asking every deploy to remember. Public because the migrator opens its
   own connection and needs the same guarantee."
  [jdbc-url]
  (when-let [path (second (re-find #"^jdbc:sqlite:(?!:)([^?]+)" jdbc-url))]
    (when-let [^java.io.File parent (.getParentFile (io/file path))]
      (.mkdirs parent))))

(defrecord Database [config datasource]
  component/Lifecycle

  (start [this]
    (if datasource
      this
      (let [{:keys [jdbc-url pool-size]} (:db config)]
        (ensure-parent-dir! jdbc-url)
        (assoc this :datasource
               (hikari/make-datasource
                {:jdbc-url           jdbc-url
                 :maximum-pool-size  (or pool-size 5)
                 :minimum-idle       1
                 ;; hikari-cp passes a single init SQL string; the two pragmas
                 ;; are one SQLite-ready statement each, separated by `;`.
                 :connection-init-sql (str/join "; " sqlite-pragmas)
                 :connection-timeout 5000
                 :idle-timeout       600000
                 :max-lifetime       1800000})))))

  (stop [this]
    (when datasource
      (hikari/close-datasource datasource))
    (assoc this :datasource nil)))

(defn new-database []
  (map->Database {}))