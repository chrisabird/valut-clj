(ns vault.vault-web.updater
  "Run a Scryfall update from the web app, in the background.

   A full import can outlast the request timeout, especially on a Raspberry
   Pi, so a button starts a thread and the page polls for progress instead
   of waiting on the request.

   State lives in this process's memory. That is only correct because the
   web service runs a single worker: with several, each would have its own
   idea of whether an update is running. A restart forgets a finished job's
   log, which is fine - the outcome is in the database's meta timestamps."
  (:require [vault.scryfall.interface :as scryfall]))

(def kinds
  "The update types the buttons offer, as {key label}."
  {"full"   "Full update"
   "prices" "Prices only"})

(def ^:private max-lines
  "The log is for watching progress, not an archive; a full import writes
   about a dozen lines, so this only ever trims a runaway."
  200)

(defonce ^:private lock (Object.))
(defonce ^:private job (atom nil))

(defn status
  "A snapshot of the current or last job, safe to hand to a template: the
   job map with a copy of its log, or nil when none has run."
  []
  (let [j @job]
    (when j
      (update j :log vec))))

(defn- stamp
  []
  (.format (java.text.SimpleDateFormat. "HH:mm:ss") (java.util.Date.)))

(def ^:private iso-format
  "The instant's shape: ISO-8601 with seconds, UTC, as the original wrote it.
   A formatter is not thread-safe and the log thread and a polling page read
   through the same one, so every use is under the job lock."
  (doto (java.text.SimpleDateFormat. "yyyy-MM-dd'T'HH:mm:ss'Z'")
    (.setTimeZone (java.util.TimeZone/getTimeZone "UTC"))))

(defn- now-iso
  "The instant now, in the ISO shape with seconds the original wrote."
  []
  (.format iso-format (java.util.Date.)))

(defn- log!
  [message]
  (let [line (locking iso-format (str (stamp) " " message))]
    (swap! job (fn [j]
                 (if j
                   (update j :log (fn [lines]
                                    (let [lines (conj (vec lines) line)]
                                      (if (> (count lines) max-lines)
                                        (subvec lines (- (count lines) max-lines))
                                        lines))))
                   j)))))

(defn- run-update!
  "Run one job on the app's datasource. `ds` is the datasource the handler
   was built with - the same pool every screen writes through - because
   `refresh!` has no database of its own to find: without `:ds` it writes to
   nil and the job fails on the first batch."
  [ds kind]
  (let [ok (try
             ;; Never bulk mode here: the app keeps serving saves during the
             ;; import, and an unsynced journal could cost the collection,
             ;; not just the cards.
             (scryfall/refresh! {:ds             ds
                                 :prices-only?   (= kind "prices")
                                 :log            log!})
             true
             (catch Exception e
               ;; Shown to the user, not swallowed: the type and the message
               ;; are what say whether a retry will help.
               (do (log! (str "Failed: " (class e) ": " (.getMessage e)))
                   false)))]
    (swap! job assoc :running false :ok ok
           :finished-at (locking iso-format (now-iso)))))

(defn start
  "Start an update on `ds` - the app's datasource, the pool the handler
   writes through - from the posted kind, returning a message when one
   cannot be started: an unknown kind, or one already running. The lock is
   held only long enough to claim the job, so a refused start cannot race a
   running one into two threads."
  [ds kind]
  (let [label (get kinds kind)]
    (if (nil? label)
      (str "Unknown update type " (pr-str kind) ".")
      (locking lock
        (let [j @job]
          (when (and j (:running j))
            "An update is already running.")
          (when-not (and j (:running j))
            (reset! job {:kind        kind
                         :label       label
                         :running     true
                         :ok          nil
                         :started-at  (locking iso-format (now-iso))
                         :finished-at nil
                         :log         []})
            ;; The daemon thread dies with the JVM, as the original's does.
            ;; A Clojure fn implements java.lang.Runnable, so it goes straight
            ;; to the Thread constructor. The form ends in nil on purpose:
            ;; `doto` answers the Thread itself, and a truthy return here
            ;; would read as a refusal to the caller - nil means started.
            (doto (Thread. ^Runnable (fn [] (run-update! ds kind)) "scryfall-update")
              (.setDaemon true)
              (.start))
            nil))))))
