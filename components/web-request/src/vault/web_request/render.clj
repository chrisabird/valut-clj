(ns vault.web-request.render
  "Turn Hiccup into an HTML string with `render`, and into a Ring response with
   `respond-html`. `htmx-request?` tells a fragment request from a page one."
  (:require [hiccup2.core :as h]))

(defn htmx-request?
  "Returns true if htmx made the request for a fragment. A history restore
   carries `HX-Request` too, and asks for the whole page."
  [request]
  (and (= "true" (get-in request [:headers "hx-request"]))
       (not= "true" (get-in request [:headers "hx-history-restore-request"]))))

(defn html
  "An HTML response of `body`, at `status`, or 200 when you give none."
  ([body] (html 200 body))
  ([status body]
   {:status  status
    :headers {"Content-Type" "text/html; charset=utf-8"}
    :body    body}))

(defn respond-html
  "Returns an HTML response. If an htmx request, returns the fragment;
   otherwise the full page. Both are functions of `data`."
  [request full-page-fn fragment-fn data]
  (html (if (htmx-request? request)
          (fragment-fn data)
          (full-page-fn data))))

(defn render
  "Renders a Hiccup vector to an HTML string."
  [hiccup-vec]
  (str (h/html hiccup-vec)))