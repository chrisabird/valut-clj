(ns vault.session.core-test
  "The session's own rules: which secret is refused, which cookie needs the
   Secure flag, and what CSRF lets through."
  (:require [clojure.test :refer [deftest is testing]]
            [vault.session.core :as session]))

(def ^:private dev-secret "dev-cookie-secret-change-in-production")

(defn- config
  "A config map with `env` and the session secret set. The session reads the
   config map itself - `(:env config)`, `(get-in config [:session ...])` - not
   a nested `:config` key. A nested one is the shape of the running system, of
   which the config is a part; the session never sees it."
  [env secret]
  {:env env :session {:secret secret}})

(deftest a-blank-secret-is-refused-anywhere
  (is (thrown? Throwable (session/validate-secret! (config "dev" ""))) ))

(deftest the-dev-default-is-fine-outside-production
  (is (= dev-secret (session/validate-secret! (config "dev" dev-secret)))))

(deftest the-dev-default-is-refused-in-production
  (is (thrown? Throwable (session/validate-secret! (config "prod" dev-secret)))))

(deftest a-short-secret-is-refused-in-production
  (is (thrown? Throwable (session/validate-secret! (config "prod" "short")))))

(deftest a-long-secret-is-fine-in-production
  (is (= (apply str (repeat 40 "x"))
         (session/validate-secret! (config "prod" (apply str (repeat 40 "x")))))))

(deftest the-cookie-is-not-secure-by-default-in-dev
  (is (false? (session/secure-cookie? (config "dev" dev-secret)))))

(deftest the-cookie-is-secure-in-production-unless-said-otherwise
  (is (true? (session/secure-cookie? (config "prod" (apply str (repeat 40 "x"))))))
  (is (false? (session/secure-cookie? {:env "prod"
                                       :session {:secret (apply str (repeat 40 "x"))
                                                 :secure? false}}))
      "a prod config that says :secure? false is trusted"))

(deftest a-safe-method-needs-no-token
  (testing "GET, HEAD and OPTIONS carry no CSRF token and must not be refused"
    (let [handler (fn [request] {:status 200 :body (:uri request)})
          wrapped (session/wrap-csrf handler)]
      (doseq [method [:get :head :options]]
        (is (= 200 (:status (wrapped {:request-method method :uri "/app/notes"})))
            (str method " must pass"))))))

(deftest a-writing-method-without-a-token-is-refused
  (let [wrapped (session/wrap-csrf (fn [_] {:status 200 :body ""}))]
    (is (= 403 (:status (wrapped {:request-method :post :uri "/app/notes"
                                  :session {:csrf-token "the-token"}})))
        "a POST with no token is refused")))

(deftest a-writing-method-with-the-right-token-passes
  (let [wrapped (session/wrap-csrf (fn [_] {:status 200 :body ""}))]
    (is (= 200 (:status (wrapped {:request-method :post :uri "/app/notes"
                                  :session {:csrf-token "the-token"}
                                  :form-params {"_csrf" "the-token"}})))
        "a POST carrying the session's token passes")))

(deftest a-writing-method-with-a-wrong-token-is-refused
  (let [wrapped (session/wrap-csrf (fn [_] {:status 200 :body ""}))]
    (is (= 403 (:status (wrapped {:request-method :post :uri "/app/notes"
                                  :session {:csrf-token "the-token"}
                                  :form-params {"_csrf" "some-other-token"}})))
        "a POST with a token that is not the session's is refused")))

(deftest a-form-get-the-token-injected
  (testing "a page that renders a writing form never threads the token by hand"
    (let [wrapped (session/wrap-csrf (fn [_] {:status 200
                                              :headers {"Content-Type" "text/html; charset=utf-8"}
                                              :body "<html><head></head><body><form method=\"post\" action=\"/app/notes\"></form></body></html>"}))
          response (wrapped {:request-method :get :uri "/app/notes/new"
                             :session {:csrf-token "the-token"}})]
      (is (re-find #"name=\"_csrf\"" (:body response))
          "the hidden token input is injected into the writing form")
      (is (re-find #"csrf-token" (:body response))
          "the meta tag is injected for a script"))))