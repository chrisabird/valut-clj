(ns vault.session.core
  "The session: a signed cookie session, a CSRF token per session, and the
   two redirects the sign-in and sign-out handlers answer with.

   **CSRF.** A writing request (POST, PUT, DELETE) must carry the session's
   token, as the `X-CSRF-Token` header or a `_csrf` form field, or it is
   refused with 403. `wrap-web` injects the token into every HTML answer - a
   `<meta>` for a script, and a hidden `_csrf` input into every writing form -
   so a page that renders a form never has to thread the token by hand.

   **The secret.** The dev default is refused in production: production must
   set `SESSION_SECRET` to at least 32 characters. `validate-secret!` is the
   check; `wrap-web` calls it, so a bad config refuses the start."
  (:require [clojure.string :as str]
            [hiccup2.core :as h]
            [ring.middleware.params :as params]
            [ring.middleware.session :as session]
            [ring.middleware.session.cookie :as cookie]
            [vault.errors.interface :as errors])
  (:import (java.security MessageDigest SecureRandom)
           (java.util Arrays Base64)))

(def ^:private dev-session-secret "dev-cookie-secret-change-in-production")

(defn- sha-256-bytes [s]
  (.digest (MessageDigest/getInstance "SHA-256")
           (.getBytes s "UTF-8")))

(defn- session-key
  "Derive a stable 16-byte AES key from the session secret string."
  [secret]
  (Arrays/copyOf (sha-256-bytes secret) 16))

(defn- production? [config]
  (#{"prod" "production"} (some-> (get config :env) name str/lower-case)))

(defn validate-secret!
  "Refuses a blank secret, and the dev default or a short one in production.
   Returns the secret."
  [config]
  (let [secret (get-in config [:session :secret])]
    (when (str/blank? secret)
      (errors/throw-error {:type :config/error :status 500}
                          "Session secret is required"))
    (when (and (production? config) (= dev-session-secret secret))
      (errors/throw-error {:type :config/error :status 500}
                          "Production must not use the default session secret"))
    (when (and (production? config) (< (count secret) 32))
      (errors/throw-error {:type :config/error :status 500}
                          "Production session secret must be at least 32 characters"))
    secret))

(defn secure-cookie?
  "Whether the session cookie needs the Secure flag under `config`: where
   `:session :secure?` is true, or in production unless it is false. Always
   answers true or false - the value is written into the cookie's `:cookie-
   -attrs`, and a nil there is not the same as a false."
  [config]
  (boolean
    (or (true? (get-in config [:session :secure?]))
        (and (production? config)
             (not (false? (get-in config [:session :secure?])))))))

(def ^:private csrf-rng (SecureRandom.))

(defn- new-csrf-token []
  (let [bytes (byte-array 32)]
    (.nextBytes csrf-rng bytes)
    (-> (Base64/getUrlEncoder)
        (.withoutPadding)
        (.encodeToString bytes))))

(defn- safe-method? [request]
  (contains? #{:get :head :options} (:request-method request)))

(defn- csrf-token-from-request
  "The token from the `X-CSRF-Token` header or the first `_csrf` of the form
   body. This does not read a token in the query string alone."
  [request]
  (or (get-in request [:headers "x-csrf-token"])
      (let [fp (:form-params request)]
        (if (vector? (get fp "_csrf")) (first (get fp "_csrf")) (get fp "_csrf")))))

(defn- tokens-match?
  "True when `expected` and `actual` match, compared in constant time."
  [^String expected ^String actual]
  (boolean
    (and expected actual
         (MessageDigest/isEqual (.getBytes expected "UTF-8")
                                (.getBytes actual "UTF-8")))))

(defn- html-response? [response]
  (and (string? (:body response))
       (some-> (get-in response [:headers "Content-Type"])
               (str/starts-with? "text/html"))))

(defn- csrf-html [token]
  (str (h/html [:meta (array-map :name "csrf-token" :content token)])))

(defn- csrf-input
  "The hidden token input of a form that writes. A page's script reads it as
   page state, never as a field."
  [token]
  (str (h/html [:input (array-map :type "hidden" :name "_csrf" :value token)])))

(def ^:private writing-form
  "The opening tag of a form whose method writes: post, put or delete."
  #"(?i)<form([^>]*\bmethod=\"?(?:post|put|delete)\"?[^>]*)>")

(defn- inject-form-csrf [body token]
  (str/replace body writing-form (str "<form" "$1>" (csrf-input token))))

(defn- inject-csrf-token [response token]
  (if (html-response? response)
    (update response :body
            (fn [body]
              (let [snippet (csrf-html token)]
                (cond-> (inject-form-csrf body token)
                  (str/includes? body "</head>")
                  (str/replace-first "</head>" (str snippet "</head>"))))))
    response))

(defn wrap-csrf
  "Wraps handler with the session's CSRF token: a writing request without it
   is refused with 403, and an HTML answer carries it as a meta and a hidden
   form field. The token rides in the session, so the cookie store persists
   it; this middleware must sit inside `wrap-session`."
  [handler]
  (fn [request]
    (let [session      (or (:session request) {})
          token        (or (:csrf-token session) (new-csrf-token))
          session-data (assoc session :csrf-token token)
          request'     (assoc request :session session-data)]
      (if (or (safe-method? request')
              (tokens-match? token (csrf-token-from-request request')))
        (let [response (handler request')
              ;; The handler may have written to the session (sign-in puts
              ;; :user in it). Merge the handler's session into the CSRF
              ;; session-data so the token survives AND the handler's writes
              ;; survive - replacing would lose them.
              handler-session (:session response)
              merged-session (cond-> session-data
                               (map? handler-session) (merge handler-session))]
          (-> response
              (inject-csrf-token token)
              (assoc :session merged-session)))
        {:status  403
         :headers {"Content-Type" "text/html; charset=utf-8"}
         :body    (str (h/html [:div {:class "p-6"} "Your session has ended. Reload the page and try again."]))}))))

(defn wrap-web
  "Wraps handler with cookie-session and form-param parsing. Validates the
   secret first, so a bad production config refuses the start rather than
   signing sessions with a known key.

   The order matters, and it is easy to get backwards. Read in the order a
   request passes through them - outermost first:

     1. `wrap-session` - so the token `wrap-csrf` writes into `:session` is
        the one the cookie store persists and reads back;
     2. `wrap-params` - so a request reaching `wrap-csrf` already has its
        `:form-params` parsed. Without them the CSRF check finds no `_csrf`
        in every POST body and refuses it;
     3. `wrap-csrf` - innermost of the three, closest to the handler."
  [handler config]
  (let [secret  (validate-secret! config)
        max-age (get-in config [:session :max-age])
        store   (cookie/cookie-store {:key (session-key secret)})]
    (-> handler
        wrap-csrf
        params/wrap-params
        (session/wrap-session {:store        store
                               :cookie-name  "vault-session"
                               :cookie-attrs {:http-only true
                                              :same-site :lax
                                              :secure    (secure-cookie? config)
                                              :max-age   max-age}}))))

(defn require-session
  "Ring middleware: redirects to /sign-in if no user is in the session."
  [handler]
  (fn [request]
    (if (get-in request [:session :user])
      (handler request)
      {:status  302
       :headers {"Location" "/sign-in"}
       :body    ""})))

(defn signed-in?
  "Whether the session holds a user."
  [request]
  (some? (get-in request [:session :user])))

(defn session-user
  "The user in the session of `request`, or nil."
  [request]
  (get-in request [:session :user]))