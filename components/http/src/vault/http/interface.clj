;; This brick's interface. Each var forwards to the brick's own code.
(ns vault.http.interface
  (:require [vault.http.components.http :as http]
            [vault.http.middleware.exceptions :as exceptions]))

(defn new-http-server
  "Builds the `:http-server` component. `handler-fn` is `(fn [system] ...)`."
  [handler-fn]
  (http/new-http-server handler-fn))

(defn wrap-exceptions
  "Middleware that logs an error `handler` throws and answers with the page
   `render-error` renders. `render-error` is `(fn [request status message])`."
  [render-error handler]
  (exceptions/wrap-exceptions render-error handler))