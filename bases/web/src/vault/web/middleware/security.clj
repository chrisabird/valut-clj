(ns vault.web.middleware.security
  "The headers every response carries: a content security policy that allows
   the local styles and scripts the page shell loads, and the caching headers
   a page needs."
  (:require [clojure.string :as str]))

(def ^:private csp
  (str "default-src 'self'; "
       "script-src 'self' 'unsafe-eval'; "
       "style-src 'self' 'unsafe-inline'; "
       "img-src 'self' data:; "
       "frame-ancestors 'none'; "
       "base-uri 'self'; "
       "form-action 'self'"))

(def ^:private security-headers
  {"Content-Security-Policy" csp
   "Referrer-Policy" "strict-origin-when-cross-origin"
   "X-Content-Type-Options" "nosniff"
   "X-Frame-Options" "DENY"})

(defn- html? [response]
  (str/starts-with? (str (get-in response [:headers "Content-Type"])) "text/html"))

(defn wrap-security-headers [handler]
  (fn [request]
    (let [response (handler request)]
      (cond-> response
        true          (update :headers merge security-headers)
        (html? response) (assoc-in [:headers "Cache-Control"] "private, no-store")))))