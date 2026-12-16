(ns vault.vault-web.routes-test
  "The vault screens, end to end through the real router: every route the
   module mounts, answered against a fresh migrated database.

   These are the migration's promise in executable form - the screens the
   original served at /sets, /set/<code>, /search, /card/<id>, /sell,
   /update and /decks all exist here under /app, render a 200 with the page
   shell around them, and keep the original's rules where a request can see
   them: an unknown card goes home, a wants.txt is a download, a holding save
   writes and comes back.

   **A POST needs the session it came from**, as everywhere in this workspace:
   the middleware decodes the session from the request's cookie, so a test
   that writes does what a browser does - GET the page, keep the `Set-Cookie`,
   send it back with the CSRF token the page injected. `sign-in` and
   `post-with-session` below are that, ported from the router test."
  (:require [cheshire.core :as json]
            [clojure.string :as str]
            [clojure.test :refer [deftest is testing]]
            [next.jdbc :as jdbc]
            [next.jdbc.result-set :as rs]
            [vault.db.migrator :as migrator]
            [vault.db.password :as pw]
            [vault.db.queries :as q]
            [vault.db.users :as users]
            [vault.db.vault :as db-vault]
            [vault.module.interface :as module]
            [vault.notes-web.interface :as notes-web]
            [vault.vault-web.handlers.screens :as screens]
            [vault.vault-web.interface :as vault-web]
            [vault.vault-web.updater :as updater]
            [vault.scryfall.components.import :as scryfall-import]
            [vault.web.router :as router])
  (:import [java.util.zip GZIPOutputStream]))

(def ^:private config
  {:port    0
   :session {:secret "dev-cookie-secret-change-in-production"
             :max-age 28800}})

(defn- with-db
  "Runs `f` against a handler over a fresh, migrated SQLite file that is
   deleted afterwards. Every test gets its own file."
  [f]
  (let [path (.getAbsolutePath (java.io.File/createTempFile "vault-routes" ".db"))]
    (try
      (let [conn (jdbc/get-connection (str "jdbc:sqlite:" path))]
        (try
          (jdbc/execute! conn ["PRAGMA foreign_keys = ON"])
          (migrator/migrate! conn)
          (f {:db     {:datasource conn}
             :config config
             :conn   conn})
          (finally (.close conn))))
      (finally
        (doseq [p [path (str path "-wal") (str path "-shm")]]
          (.delete (java.io.File. p)))))))

(defn- handler-of
  "The web handler over a system-shaped map, as `router/handler` reads it.
   The modules are installed the way the base's `new-system` installs them,
   because the router lists each one's routes from that global list at
   request time. The returned handler carries the system map too, as
   `:system`, so a test's helpers can reach the connection."
  [{:keys [db config]}]
  (module/install! [vault-web/module notes-web/module])
  (router/handler {:config config :db db}))

(defn- set-cookie
  "The `Set-Cookie` of a response, as a string. Ring gives a vector when a
   response sets more than one."
  [response]
  (let [sc (get-in response [:headers "Set-Cookie"])]
    (cond (string? sc) sc
          (sequential? sc) (first sc)
          :else nil)))

(defn- csrf-token
  "The token a page injected, read out of its `<meta name=\"csrf-token\">` tag,
   which the session middleware puts in every HTML answer's head. The hidden
   `_csrf` form input is the fallback, for a body that carries one without a
   meta tag. Hiccup writes attributes in alphabetical order, so each pattern
   matches one attribute on its own. Returns nil when the body has neither."
  [body]
  (when (string? body)
    (or (when-let [[_ meta] (re-find #"<meta[^>]*content=\"([^\"]+)\"[^>]*name=\"csrf-token\"" body)]
          meta)
        (when-let [[_ input] (re-find #"<input[^>]*name=\"_csrf\"[^>]*value=\"([^\"]+)\"" body)]
          input))))

(defn- sign-in
  "What a browser does: GET the sign-in page, keep its cookie and its token,
   then POST the pair back with both. Returns the signed-in response.

   The pair is a real account, created on the fly: the users table is the
   only source of a sign-in now, and an empty table shows the sign-up card
   instead of the sign-in one (A4)."
  ([h] (sign-in h "ada@vault.test" "correct horse"))
  ([h email password]
   (let [form   (h {:request-method :get :uri "/sign-in"})
         cookie (set-cookie form)]
     (h {:request-method :post :uri "/sign-in"
         :form-params    {"email"    email
                          "password" password
                          "_csrf"    (csrf-token (:body form))}
         :headers        {"cookie" cookie}}))))

(defn- create-user!
  "One account in the users table, hashed as the sign-up path will hash it."
  [conn email password]
  (users/create-user! conn {:email         email
                            :name          "Ada"
                            :password-hash (pw/hash-password password)}))

(defn- session-of
  "The browser state a signed-in user has: the cookie from the sign-in POST,
   and the dashboard page that follows it, whose body carries the CSRF token.
   The account is created first - the users table is the only source of a
   sign-in now."
  ([h conn] (session-of h conn "ada@vault.test" "correct horse"))
  ([h conn email password]
   (when conn (create-user! conn email password))
   (let [signed (sign-in h email password)]
      {:cookie (set-cookie signed)
      :page   (h {:request-method :get :uri "/dashboard"
                  :headers        {"cookie" (set-cookie signed)}})})))

(defn- post-with-session
  "A form POST from the signed-in session: the cookie the sign-in set, plus
   the CSRF token of whatever page the session last saw."
  ([h session uri] (post-with-session h session uri {}))
  ([h session uri form-params]
   (h {:request-method :post
       :uri            uri
       :form-params    (merge {"_csrf" (csrf-token (:body (session :page)))}
                              form-params)
       :headers        {"cookie" (session :cookie)}})))

(defn- add-set!
  [conn & {:keys [code name] :or {code "lea" name "Alpha"}}]
  (jdbc/execute! conn
                 ["INSERT OR REPLACE INTO sets (code, name, card_count) VALUES (?, ?, ?)"
                  code name 302]))

(defn- add-card!
  ([conn] (add-card! conn {}))
  ([conn {:keys [id name set-code number rarity colors price]
          :or   {id "c1" name "Lightning Bolt" set-code "lea" number "161"
                 rarity "common" colors "R" price 10.0}}]
   (jdbc/execute! conn
                  ["INSERT INTO cards (id, name, set_code, collector_number, mana_cost, type_line, colors, rarity, price_eur, released_at) VALUES (?, ?, ?, ?, '{1}{R}', ?, ?, ?, ?, '1993-07-01')"
                   id name set-code number "Instant" colors rarity price])))

(defn- temp-legacy-file
  "A real, readable SQLite file the legacy screen can be pointed at: migrated
   to the same schema, so the check's happy path finds the tables it needs.
   Deleted afterwards, wal and shm included."
  [f]
  (let [path (.getAbsolutePath f)]
    (try
      (let [conn (jdbc/get-connection (str "jdbc:sqlite:" path))]
        (try
          (jdbc/execute! conn ["PRAGMA foreign_keys = ON"])
          (migrator/migrate! conn)
          (finally (.close conn))))
      (finally
        (doseq [p [path (str path "-wal") (str path "-shm")]]
          (.delete (java.io.File. p)))))
    path))

(deftest every-screen-answers
  (with-db
    (fn [{:keys [db conn]}]
      (add-set! conn)
      (add-card! conn)
      (let [h (handler-of {:db db :config config})
            s (session-of h conn)]
        (testing "the session's pages carry the CSRF token the writes need"
          (is (some? (csrf-token (:body (s :page))))
              "a signed-in page injects the token"))
        (testing "the five filter-and-list screens, signed in"
          (doseq [uri ["/app/sets" "/app/search" "/app/decks" "/app/sell" "/app/update"]]
            (let [r (h {:request-method :get :uri uri
                        :headers        {"cookie" (:cookie s)}})]
              (is (= 200 (:status r)) (str uri " answered " (:status r)))
              (is (re-find #"<!DOCTYPE html>" (:body r)) (str uri " is a page")))))
        (testing "the two record screens"
          (doseq [uri ["/app/set/lea" "/app/card/c1"]]
            (let [r (h {:request-method :get :uri uri
                        :headers        {"cookie" (:cookie s)}})]
              (is (= 200 (:status r)) (str uri " answered " (:status r)))
              (is (re-find #"<!DOCTYPE html>" (:body r)) (str uri " is a page")))))))))

(deftest search-handler-filters-test
  ;; The search screen's filter parsing lives in a pure helper that
  ;; task 007's search-handler calls, so the rules below are pinned without
  ;; a request or a database. `pages` is the total page count the handler
  ;; derives from the count query and vocab/search-page-size; the helper
  ;; clamps :page into [1 pages], so a URL can never ask for a page past
  ;; the last one.
  (testing "the worked example: bogus rarity drops, colours normalise, page clamps"
    (is (= {:set-code nil :type nil :colors ["G" "U"] :rarity nil :page 1}
           (screens/search-filters-of {"q" "light" "colors" "g,u"
                                       "rarity" "bogus" "page" "99"} 1))))
  (testing "colors: comma-split, upper-case, WUBRG only, deduped, trimmed"
    (is (= ["G" "W"]
           (:colors (screens/search-filters-of {"colors" "g, g ,x,W,g"} 1))
           ) "invalid letters drop, duplicates collapse, first-seen order")
    (is (= [] (:colors (screens/search-filters-of {"colors" ""} 1))))
    (is (= [] (:colors (screens/search-filters-of {} 1)))))
  (testing "rarity: validated against the vocabulary, else any"
    (is (= "rare" (:rarity (screens/search-filters-of {"rarity" "rare"} 1))))
    (is (nil? (:rarity (screens/search-filters-of {"rarity" "bogus"} 1))))
    (is (nil? (:rarity (screens/search-filters-of {} 1)))))
  (testing "set and type: trimmed, blank means absent"
    (is (= {:set-code "lea" :type "creature"}
           (select-keys (screens/search-filters-of {"set" "  lea  "
                                                    "type" " creature "} 1)
                        [:set-code :type])))
    (is (nil? (:set-code (screens/search-filters-of {"set" "   " "type" ""} 1))))
    (is (nil? (:type (screens/search-filters-of {"set" "   " "type" ""} 1)))))
  (testing "page: parse-int default 1, clamped into [1 pages]"
    (is (= 1 (:page (screens/search-filters-of {} 5))))
    (is (= 1 (:page (screens/search-filters-of {"page" "abc"} 5))))
    (is (= 1 (:page (screens/search-filters-of {"page" "0"} 5))))
    (is (= 1 (:page (screens/search-filters-of {"page" "-3"} 5))))
    (is (= 2 (:page (screens/search-filters-of {"page" "2"} 5))))
    (is (= 3 (:page (screens/search-filters-of {"page" "99"} 3))))))

(deftest unknown-paths-under-app-are-404
  (with-db
    (fn [{:keys [db] :as _sys}]
      (let [h (handler-of {:db db :config config})]
        (testing "the module mounts real routes, so a made-up path still 404s"
          (let [r (h {:request-method :get :uri "/app/definitely-not-a-route"})]
            (is (= 404 (:status r)))))))))

(deftest unknown-card-goes-home
  (with-db
    (fn [{:keys [db conn]}]
      (let [h (handler-of {:db db :config config})
            s (session-of h conn)
            r (h {:request-method :get :uri "/app/card/does-not-exist"
                  :headers        {"cookie" (:cookie s)}})]
        (is (= 302 (:status r)) "an unknown printing redirects, as the original does")
        (is (= "/dashboard" (get-in r [:headers "Location"])))))))

(deftest wants-txt-is-a-download
  (with-db
    (fn [{:keys [db conn]}]
      (add-set! conn)
      (add-card! conn {:id "c9" :name "Birds of Paradise" :number "1G"})
      ;; One playable copy, no collection copy: the card is missing, so the
      ;; want list carries it.
      (q/set-holding! db "c9" {:owned 0 :play 1})
      (let [h (handler-of {:db db :config config})
            s (session-of h conn)
            r (h {:request-method :get :uri "/app/set/lea/wants.txt"
                  :headers        {"cookie" (:cookie s)}})]
        (is (= 200 (:status r)))
        (is (= "text/plain; charset=utf-8"
               (get-in r [:headers "Content-Type"])))
        (is (re-find #"attachment; filename=\"lea-wants.txt\""
                     (get-in r [:headers "Content-Disposition"])))))))

(deftest holding-save-writes
  (with-db
    (fn [{:keys [db conn]}]
      (add-set! conn)
      (add-card! conn)
      (let [h (handler-of {:db db :config config})
            s (session-of h conn)
            ;; The form's field names are the schema's four count columns, not
            ;; the row's read aliases: `counts-from` reads each column by name
            ;; and keeps a stored count a field does not mention.
            r (post-with-session h s "/app/card/c1/holding"
                                 {"collection" "2" "playable" "0"
                                  "next"       "/app/card/c1"})]
        (is (= 302 (:status r)) "a save returns to where it came from")
        ;; The design deliberately redirects to `?saved=`, not to the bare
        ;; path the Flask original flashed to: every screen reads the outcome
        ;; back with `saved-toast`, which only fires on that parameter.
        (is (= "/app/card/c1?saved=saved" (get-in r [:headers "Location"])))
        (let [card (q/card-by-id db "c1")]
          (is (= 2 (:collection card)) "the collection count was written")
          (is (= 0 (:playable card)) "the playable count was written"))))))

(deftest api-holding-saves-without-a-reload
  (with-db
    (fn [{:keys [db conn]}]
      (add-set! conn)
      (add-card! conn {:price 10.0})
      (let [h (handler-of {:db db :config config})
            s (session-of h conn)
            ;; The tick list's fetch: JSON body, token in the header. The
            ;; token comes from the page the session last saw, as the form
            ;; path reads it - a fetch cannot read a form field.
            token (csrf-token (:body (:page s)))
            r (h {:request-method :post
                  :uri            "/app/api/holding"
                  :headers        {"cookie" (:cookie s)
                                   "x-csrf-token" token
                                   "content-type" "application/json"}
                  :body           (json/generate-string
                                   {"card_id" "c1" "collection" 3})})]
        (is (= 200 (:status r)))
        (is (= "application/json; charset=utf-8"
               (get-in r [:headers "Content-Type"])))
        (testing "the response carries the row's new state"
          (let [body (json/parse-string (:body r) true)]
            (is (= "c1" (:card-id body)))
            (is (= 3 (:owned-total body))))
          (let [card (q/card-by-id db "c1")]
            (is (= 3 (:collection card)) "the JSON save wrote the count"))))))

(deftest deck-create-and-delete
  (with-db
    (fn [{:keys [db conn]}]
      (let [h (handler-of {:db db :config config})
            s (session-of h conn)
            created (post-with-session h s "/app/decks"
                                       {"name" "Burn" "notes" "goblins and bolts"})]
        (is (= 302 (:status created)))
        (let [decks (q/list-decks db)]
          (is (= 1 (count decks)))
          (is (= "Burn" (:name (first decks))))
          (let [id (str (:id (first decks)))]
            (testing "the deck's page renders"
              (let [r (h {:request-method :get :uri (str "/app/deck/" id)
                          :headers        {"cookie" (:cookie s)}})]
                (is (= 200 (:status r)))))
            (testing "delete removes it"
              (let [r (post-with-session h s (str "/app/deck/" id "/delete"))]
                (is (= 302 (:status r)))
                (is (empty? (q/list-decks db)))))))))))

;; ── The ported rules of the original's test_app.py ─────────────────────────
;; The API tests are the important ones: the tick lists save without
;; reloading, so a save that quietly loses a note or a grade, or that answers
;; a broken request with a 200, is a silent data bug rather than a visible
;; failure.

(defn- api-post
  "The tick list's JSON save: content-type, header token, JSON body."
  [h session body]
  (h {:request-method :post
      :uri            "/app/api/holding"
      :headers        {"cookie"       (:cookie session)
                       "x-csrf-token" (csrf-token (:body (:page session)))
                       "content-type" "application/json"}
      :body           (json/generate-string body)}))

(defn- api-body
  "A parsed JSON API response body."
  [r]
  (json/parse-string (:body r) true))

(deftest form-save-keeps-the-counts-it-did-not-mention
  (with-db
    (fn [{:keys [db conn]}]
      (add-set! conn)
      (add-card! conn {:price 1.0})
      (let [h (handler-of {:db db :config config})
            s (session-of h conn)]
        ;; A partial request must not wipe the counts it did not mention: a
        ;; foil-only payload would erase the regular copies of a card owned in
        ;; both. Two form saves, each mentioning a different subset.
        (post-with-session h s "/app/card/c1/holding"
                           {"collection" "1" "playable" "2" "playable-foil" "3"})
        (post-with-session h s "/app/card/c1/holding"
                           {"collection-foil" "1"})
        (let [row (q/card-by-id db "c1")]
          (is (= [1 2 3 1] [(:collection row) (:playable row)
                            (:playable-foil row) (:collection-foil row)])))))))

(deftest form-save-without-notes-keeps-the-note
  (with-db
    (fn [{:keys [db conn]}]
      (add-set! conn)
      (add-card! conn {:price 1.0})
      (let [h (handler-of {:db db :config config})
            s (session-of h conn)
            note-of (fn []
                      (:notes (jdbc/execute-one!
                               db ["SELECT notes FROM holdings WHERE card_id = 'c1'"]
                               {:builder-fn rs/as-unqualified-kebab-maps})))]
        ;; Only the card detail page submits a notes field; a save from a tick
        ;; list must not erase what was written there.
        (post-with-session h s "/app/card/c1/holding"
                           {"collection" "1" "notes" "German printing"})
        (is (= "German printing" (note-of)))
        (post-with-session h s "/app/card/c1/holding"
                           {"collection" "2" "playable" "0" "playable-foil" "0"})
        (is (= "German printing" (note-of))
            "a save that did not mention notes leaves them alone")))))

(deftest form-save-clamps-negatives-and-keeps-unparseable
  (with-db
    (fn [{:keys [db conn]}]
      (add-set! conn)
      (add-card! conn {:price 1.0})
      (let [h (handler-of {:db db :config config})
            s (session-of h conn)]
        (post-with-session h s "/app/card/c1/holding"
                           {"collection" "-5" "playable" "x" "playable-foil" "0"})
        (let [row (q/card-by-id db "c1")]
          (is (= 0 (:collection row)) "a negative clamps to zero, not an error page")
          (is (nil? (:playable row)) "an unparseable count keeps the stored value"))))))

(deftest unknown-card-holding-post-goes-home
  (with-db
    (fn [{:keys [db conn]}]
      (let [h (handler-of {:db db :config config})
            s (session-of h conn)
            r (post-with-session h s "/app/card/does-not-exist/holding"
                                 {"collection" "1"})]
        (is (= 302 (:status r)))
        (is (= "/dashboard" (get-in r [:headers "Location"])))))))

(deftest api-save-returns-the-rows-new-state
  (with-db
    (fn [{:keys [db conn]}]
      (add-set! conn)
      (add-card! conn {:price 1.0})
      ;; The foil price rides on the same row: seeded directly, since the
      ;; route fixture's add-card! carries price_eur only.
      (jdbc/execute! conn ["UPDATE cards SET price_eur_foil = 4.0 WHERE id = 'c1'"])
      (let [h (handler-of {:db db :config config})
            s (session-of h conn)
            r (api-post h s {"card_id" "c1" "collection" 1 "playable-foil" 2})]
        (is (= 200 (:status r)))
        (let [body (api-body r)]
          (is (= 3 (:owned-total body)))
          ;; Each finish at its own price: 1 regular at EUR 1 + 2 foil at EUR 4.
          (is (= "€9.00" (:value-text body)))
          (is (= 1 (get body "collection")))
          (is (= 2 (get body "playable-foil"))))))))

(deftest api-save-giving-up-a-copy-returns-its-cleared-grade
  (with-db
    (fn [{:keys [db conn]}]
      (add-set! conn)
      (add-card! conn {:price 1.0})
      (let [h (handler-of {:db db :config config})
            s (session-of h conn)]
        ;; The grade comes back from the server: it clears the grade of a copy
        ;; just given up, and the row has to show that rather than the pick
        ;; that no longer applies.
        (api-post h s {"card_id" "c1" "collection" 1 "condition" "NM"})
        (is (= "NM" (:condition (q/card-by-id db "c1"))))
        (let [body (api-body (api-post h s {"card_id" "c1" "collection" 0}))]
          (is (= 0 (:owned-total body)))
          (is (nil? (get body "condition")) "the cleared grade is echoed"))))))

(deftest api-save-with-no-counts-keeps-everything-stored
  (with-db
    (fn [{:keys [db conn]}]
      (add-set! conn)
      (add-card! conn {:price 1.0})
      (let [h (handler-of {:db db :config config})
            s (session-of h conn)]
        (api-post h s {"card_id" "c1" "collection" 1 "condition" "MT"})
        (let [body (api-body (api-post h s {"card_id" "c1"}))]
          (is (= 1 (get body "collection")))
          (is (= "MT" (get body "condition")))
          (is (= 1 (:owned-total body))))))))

(deftest api-unknown-card-is-404
  (with-db
    (fn [{:keys [db conn]}]
      (let [h (handler-of {:db db :config config})
            s (session-of h conn)
            r (api-post h s {"card_id" "nope"})]
        (is (= 404 (:status r)))))))

(deftest api-malformed-counts-keep-the-stored-value
  (with-db
    (fn [{:keys [db conn]}]
      (add-set! conn)
      (add-card! conn {:price 1.0})
      (let [h (handler-of {:db db :config config})
            s (session-of h conn)]
        (api-post h s {"card_id" "c1" "playable" 3})
        (let [body (api-body (api-post h s {"card_id" "c1" "playable" "many"}))]
          (is (= 3 (get body "playable")) "a word keeps the stored count"))))))

(deftest api-all-zero-deletes-and-prices-nothing
  (with-db
    (fn [{:keys [db conn]}]
      (add-set! conn)
      (add-card! conn {:price 1.0})
      (let [h (handler-of {:db db :config config})
            s (session-of h conn)]
        (api-post h s {"card_id" "c1" "collection" 1})
        (let [body (api-body (api-post h s {"card_id" "c1" "collection" 0}))]
          (is (= 0 (:owned-total body)))
          (is (empty? (:value-text body)) "no copies: no value shown"))
        (is (= 0 (:collection (q/card-by-id db "c1")))
            "the holdings row is gone; the printing itself is not"))))))

(deftest set-detail-rejects-unknown-filter-choices
  (with-db
    (fn [{:keys [db conn]}]
      (add-set! conn)
      (add-card! conn)
      (let [h (handler-of {:db db :config config})
            s (session-of h conn)]
        ;; A filter choice outside the vocabulary is dropped, not passed
        ;; through - the same rule the sell screen follows.
        ;; A ring request carries its query as :query-params, never glued
        ;; onto :uri - the router matches the path alone.
        (doseq [qs [{"collection" "nonsense" "play" "alsononsense"}
                    {"page" "2"}
                    {"page" "not-a-number"}]]
          (let [r (h {:request-method :get
                      :uri            "/app/set/lea"
                      :query-params   qs
                      :headers        {"cookie" (:cookie s)}})]
            (is (= 200 (:status r)) (str qs " answered " (:status r)))))))))

(deftest sell-threshold-is-parsed-not-trusted
  (with-db
    (fn [{:keys [db conn]}]
      (let [h (handler-of {:db db :config config})
            s (session-of h conn)]
        ;; A blank box widens the screen; nonsense and negatives clamp rather
        ;; than erroring.
        (doseq [qs [{"min" ""} {"min" "abc"} {"min" "-10"}]]
          (let [r (h {:request-method :get
                      :uri            "/app/sell"
                      :query-params   qs
                      :headers        {"cookie" (:cookie s)}})]
            (is (= 200 (:status r)) (str qs " answered " (:status r)))))))))

(deftest wants-txt-carries-quantity-first-cardmarket-lines
  (with-db
    (fn [{:keys [db conn]}]
      (add-set! conn)
      (add-card! conn {:id "c9" :name "Birds of Paradise" :number "1G"})
      (q/set-holding! db "c9" {:owned 0 :play 1})
      (let [h (handler-of {:db db :config config})
            s (session-of h conn)
            r (h {:request-method :get :uri "/app/set/lea/wants.txt"
                  :headers        {"cookie" (:cookie s)}})
            body (:body r)]
        ;; One card per line, no header: anything Cardmarket cannot parse
        ;; comes back flagged rather than ignored. Every line opens with its
        ;; quantity.
        (is (seq body) "the file is not empty")
        (is (not (.startsWith ^String body "#")) "no comment header")
        (doseq [line (seq (str/split-lines body))]
          (is (re-matches #"[0-9]+ .*" line) (str "Cardmarket line: " line)))))))

(deftest deck-rename-and-blank-name-are-refused
  (with-db
    (fn [{:keys [db conn]}]
      (let [h (handler-of {:db db :config config})
            s (session-of h conn)
            _  (post-with-session h s "/app/decks" {"name" "Affinity"})
            id (str (:id (first (q/list-decks db))))]
        (testing "rename"
          (let [r (post-with-session h s (str "/app/deck/" id)
                                     {"name" "Affinity v2" "notes" "n"})]
            (is (= 302 (:status r)))
            (is (= "Affinity v2" (:name (q/deck-by-id db (parse-long id)))))))
        (testing "a blank name is refused with a flash, not a crash"
          (let [r (post-with-session h s "/app/decks" {"name" "  "})]
            (is (= 302 (:status r)))
            (is (re-find #"refused" (get-in r [:headers "Location"]))))
          (is (= 1 (count (q/list-decks db))) "the refused deck was not created"))
        (testing "a deck that is gone redirects, as the original's does"
          (let [r (h {:request-method :get :uri "/app/deck/999"
                      :headers        {"cookie" (:cookie s)}})]
            (is (= 302 (:status r)))))))))

(deftest deck-card-add-edit-remove-round-trip
  (with-db
    (fn [{:keys [db conn]}]
      (add-card! conn {:id "c9" :name "Ornithopter" :number "1"})
      (let [h (handler-of {:db db :config config})
            s (session-of h conn)
            _  (post-with-session h s "/app/decks" {"name" "D"})
            id (:id (first (q/list-decks db)))
            main (fn [] (:main-cards (q/deck-by-id db id)))]
        (let [r (post-with-session h s (str "/app/deck/" id "/cards")
                                   {"card-id" "c9" "section" "main" "quantity" "2"})]
          (is (= 302 (:status r)))
          (is (= 2 (main)) "two copies added"))
        (let [r (post-with-session h s (str "/app/deck/" id "/cards/c9")
                                   {"section" "main" "action" "set" "quantity" "3"})]
          (is (= 302 (:status r)))
          (is (= 3 (main)) "the count was set, not added to"))
        (let [r (post-with-session h s (str "/app/deck/" id "/cards/c9")
                                   {"section" "main" "action" "remove"})]
          (is (= 302 (:status r)))
          (is (= 0 (main)) "remove empties the section"))))))

(deftest stats-screen-reports-the-database
  (with-db
    (fn [{:keys [db conn]}]
      (add-set! conn)
      (add-card! conn {:price 10.0})
      (q/set-holding! db "c1" {:collection 2 :playable 1})
      (db-vault/set-meta! db "cards_imported_at" "2026-12-01T00:00:00Z")
      (let [h (handler-of {:db db :config config})
            s (session-of h conn)
            r (h {:request-method :get :uri "/app/stats"
                  :headers        {"cookie" (:cookie s)}})
            body (:body r)]
        (is (= 200 (:status r)))
        (is (re-find #"<!DOCTYPE html>" body) "the stats screen is a page")
        (is (re-find #">Cards<" body) "the card count row is there")
        (is (re-find #"1 with a price \(100\.0%\)" body)
            "the priced share reads the one card")
        (is (re-find #">Sets<" body) "the set count row is there")
        (is (re-find #"1 rows, 3 physical cards" body)
            "the holdings row counts the three physical cards")
        (is (re-find #"2026-12-01T00:00:00Z" body)
            "the import timestamp is shown")))))

(deftest stats-screen-with-nothing-imported-is-an-empty-state
  (with-db
    (fn [{:keys [db conn]}]
      ;; Migrated but never imported: an empty state, not a table of zeros.
      (let [h (handler-of {:db db :config config})
            s (session-of h conn)
            r (h {:request-method :get :uri "/app/stats"
                  :headers        {"cookie" (:cookie s)}})]
        (is (= 200 (:status r)))
        (is (re-find #"Nothing imported yet" (:body r))
            "the empty state names what is missing")
        (is (not (re-find #">Cards<" (:body r)))
            "no table of zeros is drawn")))))

(deftest update-page-rejects-an-unknown-kind
  (with-db
    (fn [{:keys [db conn]}]
      (let [h (handler-of {:db db :config config})
            s (session-of h conn)
            r (post-with-session h s "/app/update" {"kind" "reimport-everything"})]
        ;; Refused with a flash on the update page, not a crash.
        (is (= 302 (:status r)))
        (is (= "/app/update?saved=refused" (get-in r [:headers "Location"])))))))

(defn- scryfy-fixture-bytes
  "One gzipped JSONL bulk file holding one plain card, the shape of a real
   bulk file, built in memory."
  []
  (let [card   {:id               "c1"
                :name             "Lightning Bolt"
                :set              "lea"
                :collector_number "161"
                :lang             "en"
                :games            ["paper"]
                :finishes         ["nonfoil"]
                :rarity           "common"
                :type_line        "Instant"
                :colors           ["R"]
                :released_at      "1993-07-01"
                :prices           {:eur "10.0"}}
        out    (java.io.ByteArrayOutputStream.)]
    (with-open [gz (GZIPOutputStream. out)]
      (.write gz (.getBytes (str (json/generate-string card) "\n") "UTF-8")))
    (.toByteArray out)))

(defn- scryfy-fixture-server
  "A tiny local HTTP server holding the one-card fixture file, so the
   pipeline's own opener - which refetches the bulk URI itself - never
   touches the network. Returns [server base-url], with `base-url` the
   server's root; `stop!` shuts it down."
  [bytes]
  (let [server (com.sun.net.httpserver.HttpServer/create (java.net.InetSocketAddress. "127.0.0.1" 0) 0)
        _      (.createContext server "/"
                 (reify com.sun.net.httpserver.HttpHandler
                   (handle [_ exchange]
                     (.sendResponseHeaders exchange 200 (alength bytes))
                     (with-open [os (.getResponseBody exchange)]
                       (.write os bytes)))))
        _      (.start server)]
    [server (str "http://127.0.0.1:" (.getPort (.getAddress server)))]))

(defn- scryfy-http-get
  "The `http-get` responder's stand-in: the bulk-data index offering the
   fixture file on the local server, the /sets endpoint answering one set.
   Never the network for the JSON; the bulk file itself is fetched by the
   pipeline from the local server above."
  [url fixture-base]
  (cond
    (= "https://api.scryfall.com/sets" url)
    {:status 200
     :body   (json/generate-string
              {:data     [{:code "lea" :name "Alpha" :card_count 302
                           :set_type "core" :released_at "1993-08-05"}]
               :has_more false})}

    :else
    {:status 200
     :body   (json/generate-string
              {:data     [{:type               "default_cards"
                           :jsonl_download_uri (str fixture-base "/bulk.jsonl.gz")
                           :updated_at         "2026-12-06T00:00:00+00:00"}]
               :has_more false})}))

(deftest starting-an-update-kicks-the-job-off-on-the-apps-datasource
  "The full-update button's end-to-end promise, and the regression this pins:
   a known kind redirects to /app/update with no `saved=refused` - a start
   that took - and the job the POST kicked off runs against the datasource
   the route was built with, finishing successfully and stamping the meta
   timestamps it updates. The network seams are stubbed; the pipeline, the
   job thread and the database are the real ones.

   Two bugs lived behind this promise before it was pinned: the updater ran
   `refresh!` with no `:ds` (so every job died on the first batch writing to
   nil, the failure text rendered in the job's log - the 'JSON dump' the
   button showed), and `start` answered the started Thread instead of nil,
   so even a successful start redirected as refused."
  (with-db
    (fn [{:keys [db conn]}]
      ;; The HTTP responder is stubbed for the whole test: the job runs on a
      ;; daemon thread, so it reads the stub while the POST and the wait
      ;; below run - the stub must be in place for all of it. The pipeline
      ;; (`refresh!` itself) and the database are still the real ones; the
      ;; job calls `refresh!` with no seam options of its own, so the stub
      ;; replaces the responder the pipeline defaults to.
      (let [[server fixture-base] (scryfy-fixture-server (scryfy-fixture-bytes))
            stubbed-get           (fn [url] (scryfy-http-get url fixture-base))
            original-get          @#'scryfall-import/http-get]
        (try
          ;; The job thread dereferences the responder's root
          ;; binding, so the swap has to be at the root: with-redefs
          ;; binds thread-locally and the job would never see it.
          (alter-var-root (var scryfall-import/http-get) (constantly stubbed-get))
          (let [h (handler-of {:db db :config config})
                s (session-of h conn)
                r (post-with-session h s "/app/update" {"kind" "full"})]
            ;; A start that took: the update page, no refusal.
            (is (= 302 (:status r)))
            (is (= "/app/update" (get-in r [:headers "Location"]))
                "a known kind starts, it is not refused like an unknown one")
            ;; Wait for the job thread to finish.
            (let [deadline (+ (System/currentTimeMillis) 30000)]
              (loop []
                (when (and (:running (updater/status))
                           (< (System/currentTimeMillis) deadline))
                  (Thread/sleep 100)
                  (recur))))
            (let [job (updater/status)]
              (is (= "full" (:kind job)) "the job the POST started ran")
              (is (false? (:running job)) "the job finished, it is not stuck")
              (is (true? (:ok job))
                  (str "the job succeeded - the regression's failure text was: "
                       (pr-str (:log job))))
              (is (some? (db-vault/get-meta conn "prices_updated_at"))
                  "the job wrote through the datasource the route was built with")
              (is (some? (db-vault/get-meta conn "bulk_data_updated_at"))
                  "the bulk timestamp is stamped too")))
          (finally
            (alter-var-root (var scryfall-import/http-get) (constantly original-get))
            (.stop server 0)))))))

(deftest legacy-screen-renders-check-and-migrate
  (with-db
    (fn [{:keys [db conn]}]
      (let [h (handler-of {:db db :config config})
            s (session-of h conn)
            r (h {:request-method :get :uri "/app/migrate-legacy"
                  :headers        {"cookie" (:cookie s)}})
            body (:body r)]
        (is (= 200 (:status r)))
        (is (re-find #"<!DOCTYPE html>" body) "the screen is a page")
        (testing "the form is the one field it allows"
          (is (re-find #"name=\"legacy\"" body) "the path field is there"))
        (testing "both actions are on the page"
          (is (re-find #"name=\"action\"[^>]*value=\"check\"" body)
              "the check action is there")
          (is (re-find #"name=\"action\"[^>]*value=\"migrate\"" body)
              "the migrate action is there"))
        (testing "the one-time, overwriting note is visible"
          (is (re-find #"I understand this overwrites" body)
              "the confirmation checkbox is on the form"))))))

(deftest legacy-screen-refuses-a-path-that-is-not-a-file
  (with-db
    (fn [{:keys [db conn]}]
      (let [h (handler-of {:db db :config config})
            s (session-of h conn)
            r (post-with-session h s "/app/migrate-legacy"
                                 {"legacy" "/definitely/not/a/file.db"
                                  "action" "check"})]
        (is (= 200 (:status r)))
        (is (re-find #"not found" (:body r))
            "the refusal says so inline")))))

(deftest legacy-migrate-without-confirmation-is-refused
  (with-db
    (fn [{:keys [db conn]}]
      ;; A real, readable file - but the destructive action must still refuse
      ;; without the checkbox.
      (let [h      (handler-of {:db db :config config})
            s      (session-of h conn)
            legacy (temp-legacy-file (java.io.File/createTempFile "legacy-ok" ".sqlite"))
            r      (post-with-session h s "/app/migrate-legacy"
                                      {"legacy" legacy "action" "migrate"})]
        (is (= 200 (:status r)))
        (is (re-find #"confirm" (:body r))
            "the refusal asks for the confirmation")))))

(deftest deck-search-hint-is-real-content
  (with-db
    (fn [{:keys [db conn]}]
      (add-set! conn)
      ;; create-deck! answers the id directly, so the deck's page is one GET
      ;; away without reading it back out of a table.
      (let [h  (handler-of {:db db :config config})
            s  (session-of h conn)
            id (q/create-deck! db "Affinity")
            r  (h {:request-method :get
                   :uri            (str "/app/deck/" id)
                   :query-params   {"q" "zzzz-no-such-card"}
                   :headers        {"cookie" (:cookie s)}})
            body (:body r)]
        (is (= 200 (:status r)))
        ;; The hint reads as a sentence: the emphasis rides on an <em> inside
        ;; the paragraph, not on a bare string beside the words it should
        ;; wrap.
        (is (str/includes? body "cards match") body)
        (is (re-find #"<em[^>]*>include collection copies</em>" body) body)))))

(deftest sell-screen-counts-printings-and-copies-in-plain-english
  (with-db
    (fn [{:keys [db conn]}]
      (add-set! conn)
      (add-card! conn {:id "c1" :name "Lightning Bolt" :price 10.0})
      (add-card! conn {:id "c2" :name "Birds of Paradise" :price 5.0 :number "1G"})
      ;; set-holding! is told the complete new state, so every count the
      ;; holdings schema carries is named -- a key left out is written as zero.
      (q/set-holding! db "c1" {:collection 0 :collection-foil 0 :playable 1 :playable-foil 0})
      (q/set-holding! db "c2" {:collection 0 :collection-foil 0 :playable 3 :playable-foil 0})
      (let [h (handler-of {:db db :config config})
            s (session-of h conn)
            r (h {:request-method :get
                  :uri            "/app/sell"
                  :headers        {"cookie" (:cookie s)}})
            body (:body r)]
        (is (= 200 (:status r)))
        (is (str/includes? body "2 printings") body)
        (is (str/includes? body "4 copies") body)
        (is (not (re-find #">ies<" body)) "no bare 'ies' tail left where a count ends")
        (is (not (re-find #"\b1 copies\b" body)) "a singular count never takes the plural")))))
