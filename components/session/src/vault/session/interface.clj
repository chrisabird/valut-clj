;; This brick's interface. Each var forwards to the brick's own code.
(ns vault.session.interface
  (:require [vault.session.core :as core]
            [vault.session.users :as users]))

(defn secure-cookie?
  "Whether the session cookie needs the Secure flag under `config`."
  [config]
  (core/secure-cookie? config))

(defn session-user
  "The user in the session of `request`, or nil."
  [request]
  (core/session-user request))

(defn signed-in?
  "Whether the session holds a user."
  [request]
  (core/signed-in? request))

(defn require-session
  "Ring middleware: redirects to /sign-in if no user is in the session."
  [handler]
  (core/require-session handler))

(defn wrap-web
  "Wraps handler with cookie-session, CSRF and form-param parsing."
  [handler config]
  (core/wrap-web handler config))

(defn authenticate
  "Returns the demo user when `email` and `password` are the skeleton's pair,
   and nil otherwise."
  [email password]
  (users/authenticate email password))