(ns vault.web-request.interface
  "Every web-request var other bricks may use, through one door: rendering,
   params, the responses a screen answers with, the session reads a page's
   header needs, and the exception middleware the base wires in."
  (:require [vault.http.interface :as http]
            [vault.session.interface :as session]
            [vault.web-request.exceptions :as exceptions]
            [vault.web-request.params :as params]
            [vault.web-request.render :as render]
            [vault.web-request.response :as response]))

(defn error-page
  "A full error page for `request`: an `empty-state` in the shell when signed
   in, in a centred card when not. A status of 500 or more never shows
   `message`."
  [request status message]
  (exceptions/error-page request status message))

(defn first-value
  "The value at `k` in `params`, the first of a repeated one, or nil."
  [params k]
  (params/first-value params k))

(defn full-uri
  "The request's own URI with its query string - the address to come back to,
   which the card tables' `next` fields write. The reading of Flask's
   `request.full_path`."
  [request]
  (params/full-uri request))

(defn params-of
  "The params of `request`: `:form-params` when the request carried any,
   otherwise `:query-params`. A write reads its body, a screen its URL; this
   reads whichever one the request has."
  [request]
  (params/params-of request))

(defn values-of
  "Every value at `k` in `params`, as a list of strings. A filter that reads
   several boxes of one name does not have to care how the browser sent them."
  [params k]
  (params/values-of params k))

(defn html
  "An HTML response of `body`, at `status`, or 200 when you give none."
  ([body]
   (render/html body))
  ([status body]
   (render/html status body)))

(defn htmx-request?
  "Returns true if htmx made the request for a fragment. A history restore
   carries `HX-Request` too, and asks for the whole page."
  [request]
  (render/htmx-request? request))

(defn parse-int
  "The integer in `s`, trimmed, or `default` when `s` is not a string that
   parses."
  [s default]
  (params/parse-int s default))

(defn render
  "Renders a Hiccup vector to an HTML string."
  [hiccup-vec]
  (render/render hiccup-vec))

(defn require-session
  "Ring middleware: redirects to /sign-in if no user is in the session."
  [handler]
  (session/require-session handler))

(defn render-error
  "The answer to an error: the alert fragment for htmx, the error page for a
   page request."
  [request status message]
  (exceptions/render-error request status message))

(def saved-outcomes
  "What `?saved=` may say, and the verb each one reads as. An outcome has to
   be in this map for `saved-redirect` to be able to say it."
  response/saved-outcomes)

(defn saved-redirect
  "A redirect to `path` that tells the page there what the save did."
  [path outcome]
  (response/saved-redirect path outcome))

(defn saved-toast
  "The toast for `request`'s `?saved=`. With `noun`, the noun and what the
   save did, such as *Note created.*"
  ([request]
   (response/saved-toast request))
  ([request noun]
   (response/saved-toast request noun)))

(defn refused-toast
  "A refused row action: a 200 that swaps nothing, with `message` in an error
   toast."
  [message]
  (response/refused-toast message))

(defn session-user
  "The user in the session of `request`, for a page's header."
  [request]
  (response/session-user request))

(defn trimmed
  "The value at `k` in `params`, trimmed, or nil when it is missing or blank."
  [params k]
  (params/trimmed params k))

(defn wrap-web
  "Wraps handler with cookie-session, CSRF, form-param parsing and JSON-body
   parsing. The JSON wrap sits outside the session's, so a tick list's fetch
   arrives with its `:json-params` decoded before the CSRF check reads the
   request - the header token that check wants is a header, not a body field,
   so nothing about the JSON shape changes what the guard sees."
  [handler config]
  (params/wrap-json-body (session/wrap-web handler config)))

(defn wrap-exceptions
  "Middleware that logs an error that `handler` throws, and answers with the
   error page this brick's `render-error` renders."
  [handler]
  (http/wrap-exceptions exceptions/render-error handler))