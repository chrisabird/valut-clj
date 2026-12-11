(ns vault.web.router
  "The web route table and the ring handler. The shared routes, the sign-in
   and out, the dashboard, and the routes of each installed module.

   The middleware order, outermost first: the security headers, the static
   files, then session and CSRF, then the exception renderer. A request that
   only wants a file never reaches the session or the exception handler.

   One consequence is deliberate. The CSRF guard sits outside the router, so a
   writing request to a path that has no route is refused 403 before routing
   can answer 405. A write that never had a form cannot carry a token anyway,
   and answering 405 would confirm to a prober that the path exists."
  (:require [reitit.ring :as ring]
            [ring.middleware.content-type :as wrap-content-type]
            [ring.middleware.not-modified :as wrap-not-modified]
            [ring.middleware.resource :as wrap-resource]
            [ring.util.response :as ring-response]
            [vault.module.interface :as module]
            [vault.page-shell.interface :as page-shell]
            [vault.vault-web.interface :as vault-web]
            [vault.web_ui.interface :as views]
            [vault.web-request.interface :as web-request]
            [vault.web.handlers.access :as access]
            [vault.web.handlers.dashboard :as dashboard]
            [vault.web.middleware.security :as security]))

(defn- wrap-static
  "Serves a file under `public`, at its plain path or under `/static/<id>`,
   the prefix that the page shell's `static-href` writes. A cache stores the
   URL with this build's id until the next release, and revalidates any other
   on each load. Passes anything else on.

   `resource-request` answers only a GET or a HEAD, so a POST to a static URL
   falls through to the handler and is answered 405, as it should be."
  [handler build-id]
  (fn [request]
    (let [[_ id path] (re-matches #"/static/([^/]+)(/.+)" ^String (:uri request))
          file        (cond-> request path (assoc :uri path))]
      (if-let [response (wrap-resource/resource-request file "public")]
        (ring-response/header response "Cache-Control"
                              (if (and build-id (= build-id id))
                                "public, max-age=31536000, immutable"
                                "no-cache"))
        (handler request)))))

(defn- wrap-build-id
  "Binds the page shell's `*build-id*` through `page-shell/with-build-id`, so
   every page links this build's static URLs."
  [handler build-id]
  (fn [request]
    (page-shell/with-build-id build-id #(handler request))))

(defn- not-found-response
  "A page request gets the error page; an htmx one gets the shell with the
   `empty-state` inside it."
  [request status title]
  (web-request/html
   status
   (if (web-request/htmx-request? request)
     (page-shell/page {:title title}
                      (views/empty-state {:title title
                                          :action-label "Go to the dashboard"
                                          :action-url "/dashboard"}))
     (web-request/error-page request status nil))))

(defn- health-response
  "The liveness probe: a plain 200, with no session and no page."
  [_request]
  {:status  200
   :headers {"Content-Type" "application/json"}
   :body    "{\"status\":\"ok\"}"})

(defn- dashboard-handler-for
  "The handler /dashboard answers with.

   When the vault module is installed it owns the dashboard: the collection's
   own tiles and My Sets tables - the app's landing page, ported from the
   original's index. Any other module set keeps the skeleton's dashboard card.
   Whichever it is, the route carries the base's `require-session`, so the
   sign-in redirect and the security headers are unchanged."
  [db modules]
  (if (some #(= :vault (:key %)) modules)
    (vault-web/index-handler db)
    (dashboard/dashboard-handler db)))

(defn routes
  "The web route table: the shared routes, then the routes of each installed
   module. `db` is the datasource each handler closes over."
  [db modules]
  (let [module-routes (vec (mapcat #((:routes %) db) modules))]
    (into
     [["/"
       {:get dashboard/root-handler}]

      ["/health"
       {:get health-response}]

      ["/sign-in"
       {:get  (access/sign-in-page-handler db)
        :post (access/sign-in-handler db)}]

      ["/sign-up"
       {:get  (access/sign-up-page-handler db)
        :post (access/sign-up-handler db)}]

      ["/sign-out"
       {:post (access/sign-out-handler db)}]

      ;; Everything past the door: the dashboard and every installed module's
      ;; routes share one parent, so a module cannot install an unguarded
      ;; route by forgetting its own middleware. The parent's own empty path
      ;; rewrites children's :uri from the match root, so each carries a
      ;; path-prefix to keep its absolute route. The module routes are the
      ;; parent's children, spread by into - a vector here would be one
      ;; child of its own.
      [(into [""
              {:middleware [web-request/require-session]
               :path-parameters {:path-prefix "/"}}
             ["/dashboard" {:get (dashboard-handler-for db modules)}]]
             module-routes)]])))

(defn handler
  "The web service's ring handler, for a running `system`."
  [system]
  (let [config   (:config system)
        db       (get-in system [:db :datasource])
        build-id (not-empty (:build-id config))
        routed   (ring/ring-handler
                  (ring/router (routes db (or (module/modules) [])))
                  (ring/create-default-handler
                   {:not-found          (fn [request] (not-found-response request 404 "Vault cannot find this page"))
                    :method-not-allowed (fn [request] (not-found-response request 405 "Vault did not accept that request"))}))]
    (-> routed
        (wrap-build-id build-id)
        (web-request/wrap-web config)
        (web-request/wrap-exceptions)
        security/wrap-security-headers
        (wrap-static build-id)
        wrap-not-modified/wrap-not-modified
        wrap-content-type/wrap-content-type)))