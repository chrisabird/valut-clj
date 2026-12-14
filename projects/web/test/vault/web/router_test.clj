(ns vault.web.router-test
  "The route table and the handler, end to end through ring, against a fresh
   migrated database.

   The assertions here are about routing, headers and the session - which
   route answers what, and what the session does - but the sign-in pair is
   now read from the users table, so the tests run against a real migrated
   file rather than a fake datasource.

   **A POST needs the session it came from.** `wrap-session` is the outermost
   middleware, so it decodes the session from the request's cookie and hands
   the handler that - a `:session` put in the request map by a test is
   overwritten. A test that posts therefore has to do what a browser does:
   GET the page, keep the `Set-Cookie`, and send it back. `sign-in` and
   `post-with-session` below are that.

   **The first account is the bootstrap.** With an empty users table the
   sign-in page renders the sign-up card instead (A4); these tests create a
   user first, so the sign-in card is the one they see."
  (:require [clojure.test :refer [deftest is testing]]
            [next.jdbc :as jdbc]
            [next.jdbc.result-set :as rs]
            [vault.db.migrator :as migrator]
            [vault.db.password :as pw]
            [vault.db.users :as users]
            [vault.module.interface :as module]
            [vault.notes-web.module :as notes-web]
            [vault.vault-web.module :as vault-web]
            [vault.web.router :as router]))

(def ^:private config
  {:port    0
   :session {:secret "dev-cookie-secret-change-in-production"
             :max-age 28800}})

(defn- with-db
  "Runs `f` against a handler over a fresh, migrated SQLite file that is
   deleted afterwards. Every test gets its own file."
  [f]
  (let [path (.getAbsolutePath (java.io.File/createTempFile "vault-router" ".db"))]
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
   request time - the dashboard route needs the vault module to answer like
   the app's landing page."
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
  "The token a page injected, read out of its hidden form input. Hiccup writes
   attributes in alphabetical order, so the pattern matches each on its own."
  [body]
  (when-let [[input] (re-seq #"<input[^>]*name=\"_csrf\"[^>]*>" body)]
    (second (re-find #"value=\"([^\"]+)\"" input))))

(defn- create-user!
  "One account in the table, hashed as the sign-up path will hash it."
  ([conn] (create-user! conn "ada@vault.test" "correct horse"))
  ([conn email password]
   (users/create-user! conn {:email         email
                             :name          "Ada"
                             :password-hash (pw/hash-password password)})))

(defn- sign-in
  "What a browser does: GET the sign-in page, keep its cookie and its token,
   then POST the pair back with both. Returns the POST's response."
  ([h] (sign-in h "ada@vault.test" "correct horse"))
  ([h email password]
   (let [form   (h {:request-method :get :uri "/sign-in"})
         cookie (set-cookie form)]
     (h {:request-method :post :uri "/sign-in"
         :form-params    {"email"    email
                          "password" password
                          "_csrf"    (csrf-token (:body form))}
         :headers        {"cookie" cookie}}))))

(defn- sign-up
  "What a browser does on the sign-up card: GET the page (the sign-up card
   while the table is empty), keep its cookie and token, then POST the
   fields back with both."
  ([h] (sign-up h "Ada" "ada@vault.test" "correct horse"))
  ([h name email password]
   (let [form   (h {:request-method :get :uri "/sign-up"})
         cookie (set-cookie form)]
     (h {:request-method :post :uri "/sign-up"
         :form-params    {"name"     name
                          "email"    email
                          "password" password
                          "_csrf"    (csrf-token (:body form))}
         :headers        {"cookie" cookie}}))))

(deftest health-needs-no-session
  (with-db
    (fn [sys]
      (let [h (handler-of sys)]
        (is (= 200 (:status (h {:request-method :get :uri "/health"})))
            "the probe answers without a session")))))

(deftest the-sign-in-page-renders
  (with-db
    (fn [sys]
      (let [h (handler-of sys)]
        (create-user! (:conn sys))
        (let [response (h {:request-method :get :uri "/sign-in"})]
          (is (= 200 (:status response)))
          (is (re-find #"Sign in" (:body response))
              "the sign-in card is there once an account exists"))))))

(deftest the-sign-in-card-is-built-from-the-library
  "The raw card/button markup of the sign-in page went through the library.
   The card shell keeps the same classes the raw markup drew; the heading is
   the library card-title, kept an h1 because this page has no other h1."
  (with-db
    (fn [sys]
      (let [h (handler-of sys)]
        (create-user! (:conn sys))
        (let [body (:body (h {:request-method :get :uri "/sign-in"}))]
          (is (re-find #"class=\"card bg-base-100 shadow w-full max-w-sm mx-auto\"" body)
              "the card shell is the same one the library draws")
          (is (re-find #"class=\"card-body\"" body)
              "the body is the library's card-body")
          (is (re-find #"<h1 class=\"card-title justify-center\">Sign in</h1>" body)
              "the heading is the library's centred card-title, as the page's h1")
          (is (re-find #"<button[^>]*class=\"btn w-full btn-primary\"[^>]*>Sign in</button>" body)
              "the submit is a library block primary button"))))))

(deftest the-dashboard-card-uses-the-library
  "The dashboard's Notes card goes through views/card: the section shell
   carries the library's card classes, and the empty state's action is the
   library button link. The vault module is not installed, so /dashboard is
   the skeleton's dashboard card; with it installed the vault module owns the
   route instead. The session must ride in the cookie the sign-in POST set:
   a GET with no cookie is the anonymous session, which never sees this page."
  (with-db
    (fn [sys]
      (module/install! [])
      (let [h      (router/handler {:config config :db (:db sys)})
            _      (create-user! (:conn sys))
            signed (sign-in h)
            body   (:body (h {:request-method :get
                              :uri            "/dashboard"
                              :headers        {"cookie" (set-cookie signed)}}))]
        (is (re-find #"<title>Dashboard - Vault</title>" body)
            "the dashboard answers the signed-in session")
        (is (re-find #"<section class=\"card bg-base-100 shadow min-w-0\"" body)
            "the Notes card is the library's section shell")
        (is (re-find #"<h2 class=\"font-heading text-lg font-bold tracking-tight\">Notes</h2>" body)
            "the card's heading is the library's")
        (is (re-find #"No notes yet" body)
            "the empty state is there before any note")
        (is (re-find #"<a class=\"btn btn-primary\" href=\"/app/notes/new\">New note</a>" body)
            "the empty state's action is a library button link")))))

(deftest the-dashboard-sends-an-anonymous-visitor-to-sign-in
  (with-db
    (fn [sys]
      (let [h (handler-of sys)
            response (h {:request-method :get :uri "/dashboard"})]
        (is (= 302 (:status response)))
        (is (= "/sign-in" (get-in response [:headers "Location"])))))))

(deftest the-root-sends-an-anonymous-visitor-to-sign-in
  (with-db
    (fn [sys]
      (let [h (handler-of sys)
            response (h {:request-method :get :uri "/"})]
        (is (= 302 (:status response)))
        (is (= "/sign-in" (get-in response [:headers "Location"])))))))

(deftest an-unknown-page-is-a-404
  (with-db
    (fn [sys]
      (let [h (handler-of sys)
            response (h {:request-method :get :uri "/no/such/page"})]
        (is (= 404 (:status response)))))))

(deftest every-answer-carries-the-security-headers
  (with-db
    (fn [sys]
      (let [h (handler-of sys)]
        (create-user! (:conn sys))
        (doseq [uri ["/health" "/sign-in" "/dashboard"]]
          (let [response (h {:request-method :get :uri uri})]
            (is (some? (get-in response [:headers "Content-Security-Policy"]))
                (str uri " carries a CSP"))
            (is (= "nosniff" (get-in response [:headers "X-Content-Type-Options"]))
                (str uri " is not sniffable"))))))))

(deftest an-html-answer-is-not-cached
  (with-db
    (fn [sys]
      (let [h (handler-of sys)
            response (h {:request-method :get :uri "/sign-in"})]
        (is (= "private, no-store" (get-in response [:headers "Cache-Control"])))))))

(deftest the-sign-in-form-carries-a-csrf-token
  (testing "so the browser's POST passes the guard"
    (with-db
      (fn [sys]
        (let [h (handler-of sys)]
          (create-user! (:conn sys))
          (let [response (h {:request-method :get :uri "/sign-in"})]
            ;; Hiccup writes attributes in alphabetical order, so the pattern
            ;; must not assume an order.
            (is (some? (csrf-token (:body response)))
                "the form carries a hidden token input")))))))

(deftest a-signing-in-with-a-real-account-is-accepted
  (testing "the redirect is the dashboard"
    (with-db
      (fn [sys]
        (let [h (handler-of sys)]
          (create-user! (:conn sys))
          (let [response (sign-in h)]
            (is (= 302 (:status response)))
            (is (= "/dashboard" (get-in response [:headers "Location"])))))))))

(deftest a-signing-in-with-a-wrong-password-is-refused
  (with-db
    (fn [sys]
      (let [h (handler-of sys)]
        (create-user! (:conn sys))
        (let [response (sign-in h "ada@vault.test" "wrong")]
          (is (= 200 (:status response)))
          (is (re-find #"do not match" (:body response))
              "the refused sign-in says why"))))))

(deftest a-signing-in-with-an-unknown-email-is-refused
  (testing "the same answer as a wrong password: the page cannot tell which half was wrong"
    (with-db
      (fn [sys]
        (let [h (handler-of sys)]
          (create-user! (:conn sys))
          (let [response (sign-in h "nobody@vault.test" "correct horse")]
            (is (= 200 (:status response)))
            (is (re-find #"do not match" (:body response)))))))))

(deftest the-demo-pair-is-gone
  (testing "the skeleton's hardcoded account no longer signs in anywhere"
    (with-db
      (fn [sys]
        (let [h (handler-of sys)]
          (create-user! (:conn sys))
          (let [response (sign-in h "demo@vault.test" "vault")]
            (is (= 200 (:status response)))
            (is (re-find #"do not match" (:body response))
                "the demo pair is refused like any other wrong pair")))))))

(deftest the-page-no-longer-hints-the-demo-pair
  (with-db
    (fn [sys]
      (let [h (handler-of sys)]
        (create-user! (:conn sys))
        (let [response (h {:request-method :get :uri "/sign-in"})]
          (is (not (re-find #"demo@vault.test" (:body response)))
              "the page carries no credentials hint any more"))))))

(deftest a-writing-request-without-a-csrf-token-is-refused
  (testing "the skeleton's one guard: a POST that carries no token"
    (with-db
      (fn [sys]
        (let [h (handler-of sys)
              response (h {:request-method :post :uri "/sign-in"
                           :form-params    {"email"    "ada@vault.test"
                                            "password" "correct horse"}})]
          (is (= 403 (:status response))
              "a POST with no token is refused before the handler sees it"))))))

(deftest a-writing-request-with-a-forged-token-is-refused
  (testing "a token that is not the session's own"
    (with-db
      (fn [sys]
        (let [h (handler-of sys)]
          (create-user! (:conn sys))
          (let [form     (h {:request-method :get :uri "/sign-in"})
                response (h {:request-method :post :uri "/sign-in"
                             :form-params    {"email"    "ada@vault.test"
                                              "password" "correct horse"
                                              "_csrf"    "not-the-session-token"}
                             :headers        {"cookie" (set-cookie form)}})]
            (is (= 403 (:status response)))))))))

(deftest a-writing-request-to-an-unknown-path-is-refused-not-a-405
  (testing "the CSRF guard sits outside the router, on purpose"
    (with-db
      (fn [sys]
        (let [h (handler-of sys)
              response (h {:request-method :post :uri "/no/such/path"
                           :form-params    {}})]
          (is (= 403 (:status response))
              "a POST to a path with no route is refused as a CSRF attempt, not \n           answered 405. A write that never had a form cannot carry a token, \n           and answering 405 would tell a prober the path exists."))))))

(deftest the-build-id-prefix-serves-a-static-file
  (testing "a page links /static/<build id>/css/app.css"
    (with-db
      (fn [sys]
        (let [h (handler-of (assoc sys :config (assoc config :build-id "abc123")))
              response (h {:request-method :get
                           :uri "/static/abc123/css/app.css"})]
          (is (= 200 (:status response)))
          (is (= "public, max-age=31536000, immutable"
                  (get-in response [:headers "Cache-Control"]))
              "an asset of this build is cached for a year"))))))

(deftest a-static-url-of-another-build-is-revalidated
  (testing "a page cached from the previous release still links the old id"
    (with-db
      (fn [sys]
        (let [h (handler-of (assoc sys :config (assoc config :build-id "abc123")))
              response (h {:request-method :get
                           :uri "/static/old999/css/app.css"})]
          (is (= 200 (:status response))
              "the file is still served, for the old page's URL")
          (is (= "no-cache" (get-in response [:headers "Cache-Control"]))
              "but a URL that is not this build's is revalidated on every load,
           so the browser does not keep the previous release's bytes"))))))

(deftest a-first-run-shows-the-sign-up-card
  (testing "zero users: the sign-in page renders the sign-up card instead"
    (with-db
      (fn [sys]
        (let [h (handler-of sys)
              response (h {:request-method :get :uri "/sign-in"})]
          (is (= 200 (:status response)))
          (is (re-find #"Create your account" (:body response))
              "the sign-up card is there while no account exists")
          (is (not (re-find #"Sign in</h1>" (:body response)))
              "and the sign-in card is not"))))))

(deftest one-user-shows-only-the-sign-in-card
  (testing "the sign-up card is gone once an account exists"
    (with-db
      (fn [sys]
        (let [h (handler-of sys)]
          (create-user! (:conn sys))
          (let [response (h {:request-method :get :uri "/sign-in"})]
            (is (= 200 (:status response)))
            (is (re-find #"Sign in</h1>" (:body response)))
            (is (not (re-find #"Create your account" (:body response)))
                "the sign-up card is not shown to a second visitor")))))))

(deftest the-sign-up-page-redirects-once-an-account-exists
  (with-db
    (fn [sys]
      (let [h (handler-of sys)]
        (create-user! (:conn sys))
        (let [response (h {:request-method :get :uri "/sign-up"})]
          (is (= 302 (:status response)))
          (is (= "/sign-in" (get-in response [:headers "Location"]))
              "the sign-up page is a redirect to the sign-in once a user exists"))))))

(deftest a-first-sign-up-creates-the-user-and-signs-them-in
  (with-db
    (fn [sys]
      (let [h        (handler-of sys)
            response (sign-up h)]
        (is (= 302 (:status response)))
        (is (= "/dashboard" (get-in response [:headers "Location"])))
        (is (= 1 (count (jdbc/execute! (:conn sys) ["SELECT id FROM users"])))
            "exactly one account was created")
        (let [row (jdbc/execute-one! (:conn sys) ["SELECT email, name, password_hash FROM users"]
                                     {:builder-fn rs/as-unqualified-kebab-maps})]
          (is (= "ada@vault.test" (:email row)))
          (is (= "Ada" (:name row)))
          (is (re-find #"^\d+\$" (:password-hash row))
              "the password is stored as a hash, never as plaintext"))))))

(deftest a-second-sign-up-is-refused
  (testing "the race: two POSTs past an empty table must not make two users"
    (with-db
      (fn [sys]
        (let [h (handler-of sys)
              ;; Both POSTs are formed from the same empty-table page; the
              ;; first wins, the second is refused by the re-check or the
              ;; UNIQUE index.
              first  (sign-up h "Ada" "ada@vault.test" "correct horse")
              second (sign-up h "Eve" "eve@vault.test" "another horse")]
          (is (= 302 (:status first)))
          (is (= "/dashboard" (get-in first [:headers "Location"])))
          (is (= 1 (count (jdbc/execute! (:conn sys) ["SELECT id FROM users"])))
              "the table holds exactly one account")
          (is (not= "/dashboard" (get-in second [:headers "Location"]))
              "the second sign-up did not reach the dashboard"))))))

(deftest a-sign-up-with-a-missing-field-is-refused
  (with-db
    (fn [sys]
      (let [h      (handler-of sys)
            form   (h {:request-method :get :uri "/sign-up"})
            cookie (set-cookie form)
            response (h {:request-method :post :uri "/sign-up"
                         :form-params    {"name"     ""
                                          "email"    "ada@vault.test"
                                          "password" "correct horse"
                                          "_csrf"    (csrf-token (:body form))}
                         :headers        {"cookie" cookie}})]
        (is (= 200 (:status response)))
        (is (re-find #"all required" (:body response)))
        (is (= 0 (count (jdbc/execute! (:conn sys) ["SELECT id FROM users"])))
            "no account was created")))))

(deftest a-signed-in-visitor-is-not-shown-the-sign-up-card
  (with-db
    (fn [sys]
      (let [h (handler-of sys)]
        (create-user! (:conn sys))
        ;; Sign in first, then ask for the sign-up page.
        (let [signed (sign-in h)]
          (is (= 302 (:status signed)))
          (let [response (h {:request-method :get :uri "/sign-up"
                             :headers        {"cookie" (set-cookie signed)}})]
            (is (= 302 (:status response)))
            (is (= "/dashboard" (get-in response [:headers "Location"]))
                "a signed-in visitor is sent to the dashboard, not the card")))))))

(deftest a-module-route-is-guarded
  (testing "every module route answers an anonymous visitor with the redirect"
    (with-db
      (fn [sys]
        (let [h (handler-of sys)]
          (doseq [[method uri] [[:get  "/app/sets"]
                                [:get  "/app/decks"]
                                [:get  "/app/search"]
                                [:post "/app/set/LEA/holding"]]]
            (let [response (h (cond-> {:request-method method :uri uri}
                                (= :post method) (assoc :form-params {})))]
              ;; A GET is refused by the guard itself; an anonymous POST is
              ;; refused one layer out - the CSRF guard sits outside the
              ;; router, so a write without a session can never carry a
              ;; token and answers 403 before routing can answer 302. Both
              ;; are refusals; the point is the handler never runs.
              (is (or (= 302 (:status response))
                      (= 403 (:status response)))
                  (str (name method) " " uri " is refused anonymously: "
                       (:status response)))
              (is (or (= "/sign-in" (get-in response [:headers "Location"]))
                      (= 403 (:status response)))
                  (str (name method) " " uri " redirects to the sign-in"))
              (is (not (re-find #"My Sets|All Sets|Vault cannot" (:body response)))
                  (str (name method) " " uri " leaks no app content")))))))))

(deftest the-guard-is-the-only-thing-a-module-forgets
  (testing "the JSON endpoint behaves sanely unauthenticated: a redirect, no data"
    (with-db
      (fn [sys]
        ;; The CSRF guard is the outermost layer: an anonymous POST never
        ;; even reaches the guard-or-handler pair, it is refused 403 here.
        ;; A 403 with no JSON body is the sane answer for a write with no
        ;; session; the note in the final report covers the 302-vs-403 choice.
        (let [response ((handler-of sys) {:request-method :post
                                          :uri            "/app/api/holding"
                                          :form-params    {}})]
          (is (= 403 (:status response))
              "the anonymous write is refused before routing")
          (is (not (re-find #"[\[{]" (:body response)))
              "no JSON body reaches the anonymous caller"))))))

(deftest the-guard-lets-signed-in-visitors-through
  (testing "a signed-in session still reaches the module routes"
    (with-db
      (fn [sys]
        (let [h     (handler-of sys)
              ;; The account exists first, so the sign-in page is the sign-in
              ;; card and the POST signs in rather than bootstrapping.
              _     (create-user! (:conn sys))
              signed (sign-in h)]
          (is (= 302 (:status signed)))
          ;; The session rides in the cookie the sign-in POST set; the
          ;; browser sends that cookie to every route it visits next.
          (let [response (h {:request-method :get
                             :uri            "/app/sets"
                             :headers        {"cookie" (set-cookie signed)}})]
            (is (= 200 (:status response))
                "the signed-in session passes the guard: the module route answers")))))))
