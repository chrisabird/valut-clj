(ns vault.web.router-test
  "The route table and the handler, end to end through ring.

   These need no database: every assertion here is about routing, headers and
   the session, not about a note.

   **A POST needs the session it came from.** `wrap-session` is the outermost
   middleware, so it decodes the session from the request's cookie and hands
   the handler that - a `:session` put in the request map by a test is
   overwritten. A test that posts therefore has to do what a browser does:
   GET the page, keep the `Set-Cookie`, and send it back. `session-of` and
   `post-with-session` below are that."
  (:require [clojure.test :refer [deftest is testing]]
            [vault.web.router :as router]))

(def ^:private config
  {:port    0
   :session {:secret "dev-cookie-secret-change-in-production"
             :max-age 28800}})

(defn- handler
  "The web handler over a config, with a datasource that is never queried."
  ([] (handler config))
  ([config]
   (router/handler {:config config
                    :db     {:datasource (constantly nil)}})))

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

(defn- sign-in
  "What a browser does: GET the sign-in page, keep its cookie and its token,
   then POST the pair back with both. Returns the POST's response."
  ([h] (sign-in h "demo@vault.test" "vault"))
  ([h email password]
   (let [form   (h {:request-method :get :uri "/sign-in"})
         cookie (set-cookie form)]
     (h {:request-method :post :uri "/sign-in"
         :form-params    {"email"    email
                          "password" password
                          "_csrf"    (csrf-token (:body form))}
         :headers        {"cookie" cookie}}))))

(deftest health-needs-no-session
  (let [response ((handler) {:request-method :get :uri "/health"})]
    (is (= 200 (:status response)))
    (is (= "{\"status\":\"ok\"}" (:body response)))))

(deftest the-sign-in-page-renders
  (let [response ((handler) {:request-method :get :uri "/sign-in"})]
    (is (= 200 (:status response)))
    (is (re-find #"Sign in" (:body response)))
    (is (re-find #"demo@vault.test" (:body response))
        "the page says which pair signs in")))

(deftest the-dashboard-sends-an-anonymous-visitor-to-sign-in
  (let [response ((handler) {:request-method :get :uri "/dashboard"})]
    (is (= 302 (:status response)))
    (is (= "/sign-in" (get-in response [:headers "Location"])))))

(deftest the-root-sends-an-anonymous-visitor-to-sign-in
  (let [response ((handler) {:request-method :get :uri "/"})]
    (is (= 302 (:status response)))
    (is (= "/sign-in" (get-in response [:headers "Location"])))))

(deftest an-unknown-page-is-a-404
  (let [response ((handler) {:request-method :get :uri "/no/such/page"})]
    (is (= 404 (:status response)))))

(deftest every-answer-carries-the-security-headers
  (doseq [uri ["/health" "/sign-in" "/dashboard"]]
    (let [response ((handler) {:request-method :get :uri uri})]
      (is (some? (get-in response [:headers "Content-Security-Policy"]))
          (str uri " carries a CSP"))
      (is (= "nosniff" (get-in response [:headers "X-Content-Type-Options"]))
          (str uri " is not sniffable")))))

(deftest an-html-answer-is-not-cached
  (let [response ((handler) {:request-method :get :uri "/sign-in"})]
    (is (= "private, no-store" (get-in response [:headers "Cache-Control"])))))

(deftest the-sign-in-form-carries-a-csrf-token
  (testing "so the browser's POST passes the guard"
    (let [response ((handler) {:request-method :get :uri "/sign-in"})]
      ;; Hiccup writes attributes in alphabetical order, so the pattern must
      ;; not assume an order.
      (is (some? (csrf-token (:body response)))
          "the form carries a hidden token input"))))

(deftest a-signing-in-with-the-demo-pair-is-accepted
  (testing "the redirect is the dashboard"
    (let [response (sign-in (handler))]
      (is (= 302 (:status response)))
      (is (= "/dashboard" (get-in response [:headers "Location"]))))))

(deftest a-signing-in-with-a-wrong-password-is-refused
  (let [response (sign-in (handler) "demo@vault.test" "wrong")]
    (is (= 200 (:status response)))
    (is (re-find #"do not match" (:body response))
        "the refused sign-in says why")))

(deftest a-writing-request-without-a-csrf-token-is-refused
  (testing "the skeleton's one guard: a POST that carries no token"
    (let [response ((handler) {:request-method :post :uri "/sign-in"
                               :form-params    {"email"    "demo@vault.test"
                                                "password" "vault"}})]
      (is (= 403 (:status response))
          "a POST with no token is refused before the handler sees it"))))

(deftest a-writing-request-with-a-forged-token-is-refused
  (testing "a token that is not the session's own"
    (let [form     ((handler) {:request-method :get :uri "/sign-in"})
          response ((handler) {:request-method :post :uri "/sign-in"
                               :form-params    {"email"    "demo@vault.test"
                                                "password" "vault"
                                                "_csrf"    "not-the-session-token"}
                               :headers        {"cookie" (set-cookie form)}})]
      (is (= 403 (:status response))))))

(deftest a-writing-request-to-an-unknown-path-is-refused-not-a-405
  (testing "the CSRF guard sits outside the router, on purpose"
    (let [response ((handler) {:request-method :post :uri "/no/such/path"
                               :form-params    {}})]
      (is (= 403 (:status response))
          "a POST to a path with no route is refused as a CSRF attempt, not \n           answered 405. A write that never had a form cannot carry a token, \n           and answering 405 would tell a prober the path exists."))))

(deftest the-build-id-prefix-serves-a-static-file
  (testing "a page links /static/<build id>/css/app.css"
    (let [response ((handler (assoc config :build-id "abc123"))
                    {:request-method :get
                     :uri "/static/abc123/css/app.css"})]
      (is (= 200 (:status response)))
      (is (= "public, max-age=31536000, immutable"
              (get-in response [:headers "Cache-Control"]))
          "an asset of this build is cached for a year"))))

(deftest a-static-url-of-another-build-is-revalidated
  (testing "a page cached from the previous release still links the old id"
    (let [response ((handler (assoc config :build-id "abc123"))
                    {:request-method :get
                     :uri "/static/old999/css/app.css"})]
      (is (= 200 (:status response))
          "the file is still served, for the old page's URL")
      (is (= "no-cache" (get-in response [:headers "Cache-Control"]))
          "but a URL that is not this build's is revalidated on every load,
           so the browser does not keep the previous release's bytes"))))