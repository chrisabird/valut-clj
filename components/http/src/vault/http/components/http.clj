(ns vault.http.components.http
  "The web Jetty server. It answers HTTP/1.1 on the config's `:port`.

   **Body limit.** A request whose `Content-Length` is over `max-body-bytes`
   is answered 413 before the handler reads it. Jetty 12's `Server` wraps one
   handler rather than a chain, so the limit is a ring middleware here, not a
   Jetty handler: `wrap-body-limit` sits outermost, and the handler only ever
   sees a request it is allowed to read.

   `handler-fn` is `(fn [system] handler)`; the system passes itself, so the
   handler is built once the `:db` and `:config` components are started."
  (:require [com.stuartsierra.component :as component]
            [ring.adapter.jetty :as jetty])
  (:import (org.eclipse.jetty.server Server)))

(def ^:private default-max-body-bytes
  "The largest request body a route accepts, in bytes."
  (* 1024 1024))

(def ^:private too-large
  {:status  413
   :headers {"Content-Type" "text/plain; charset=utf-8"}
   :body    "The request body is over the size limit."})

(defn wrap-body-limit
  "Answers 413 to a request whose `Content-Length` is over `max-bytes`.
   A request with no `Content-Length` - a chunked body - is not limited
   here; Jetty bounds what it buffers."
  ([handler] (wrap-body-limit handler default-max-body-bytes))
  ([handler max-bytes]
   (fn [request]
     (if (and (:content-length request)
              (> (:content-length request) max-bytes))
       too-large
       (handler request)))))

(defrecord HttpServer [config handler-fn server handler]
  component/Lifecycle

  (start [this]
    (if server
      this
      (let [port (:port config)
            h    (wrap-body-limit (handler-fn this))
            srv  (jetty/run-jetty h
                                  {:port port
                                   :join? false
                                   :async? false})]
        (println (str "Vault web server started on port " port))
        (assoc this :server srv :handler h))))

  (stop [this]
    (when server
      (.stop ^Server server))
    (assoc this :server nil :handler nil)))

(defn new-http-server
  "The `:http-server` component. `handler-fn` is `(fn [system] ...)` and is
   called once, at start, with the running system."
  [handler-fn]
  (map->HttpServer {:handler-fn handler-fn}))