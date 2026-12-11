(ns vault.http.middleware.exceptions
  "Catches an error `handler` throws and answers it. An error that carries a
   `:status` is answered at that status; a status of 500 or more never shows
   the thrown message, because a message from a stack trace is not something
   to show a visitor.

   `vault.errors` throws with `throw+`, which wraps the map in an
   `ExceptionInfo` - so a plain `catch Exception` catches it, and `ex-data`
   reads the `:status` and `:message` back. There is no `try+` here: its
   `catch Object` compiles to a JVM handler typed `Throwable`, so it cannot
   catch a thrown value that is not one.

   `render-error` renders the answer, given `(render-error request status
   message)` and returning an HTML string. `vault.web-request` supplies it:
   an alert fragment for htmx, a full error page for a page request. This
   brick holds no page of its own.

   `log` is `(fn [request status throwable])`; with none, one line goes to
   stderr, so a failure is never silent."
  (:import (java.io IOException)))

(defn- default-log
  "The fallback: one line on stderr. A visitor who went away mid-request is
   not a failure, and says so in the line rather than in a stack trace."
  [request status throwable]
  (println (str "vault web: " status " " (:request-method request) " " (:uri request)
                " - " (if (instance? IOException throwable)
                        "connection closed"
                        (or (.getMessage throwable) (str throwable))))))

(defn wrap-exceptions
  "Wraps `handler` so an error it throws is answered by `render-error`.
   `log` is `(fn [request status throwable])`, or nil to log nothing.

   A thrown map with a `:status` - what `vault.errors` throws - is answered
   at that status. Everything else is a 500, and its message is never shown."
  ([render-error handler] (wrap-exceptions render-error handler default-log))
  ([render-error handler log]
   (let [log (or log default-log)]
     (fn [request]
       (try
         (handler request)
         (catch Exception e
           (let [data    (ex-data e)
                 status  (or (:status data) 500)
                 message (:message data)]
             (log request status e)
             {:status  status
              :headers {"Content-Type" "text/html; charset=utf-8"}
              :body    (render-error request status
                                     ;; A 5xx never shows what the stack said.
                                     (when (< status 500) message))})))))))