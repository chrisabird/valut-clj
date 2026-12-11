(ns vault.web-request.params
  "Reading request params the way every screen reads them: trimmed, first of
   a repeated param, all of a repeated param, or a default. It also carries
   the JSON body middleware: the tick lists save through a fetch that posts
   JSON, and no other layer of this workspace reads that shape."
  (:require [cheshire.core :as json]
            [clojure.string :as str]))

(defn trimmed
  "The value at `k` in `params`, trimmed, or nil when it is missing or blank.
   Ring gives a repeated parameter as a vector; `trimmed` reads its first value."
  [params k]
  (let [v (get params k)]
    (when (seq v)
      (let [s (if (vector? v) (first v) v)]
        (when (string? s)
          (let [t (str/trim s)]
            (when (not= "" t) t)))))))

(defn first-value
  "The value at `k` in `params`, the first of a repeated one, or nil."
  [params k]
  (let [v (get params k)]
    (if (vector? v) (first v) v)))

(defn values-of
  "Every value at `k` in `params`, as strings. A repeated parameter arrives as
   a vector, a single one as a string, and a missing one as nil - this reads
   all three as a list, so a filter that reads several boxes of the same name
   does not have to care how the browser sent them."
  [params k]
  (when-let [v (get params k)]
    (if (sequential? v) v [v])))

(defn params-of
  "The params of a request map: `:form-params` when the request carried any,
   otherwise `:query-params`. Reading one source at a time rather than a
   merge, because the two share a name space on a GET-with-a-body, and the
   body is what a form writes."
  [request]
  (let [fp (:form-params request)]
    (if (and (map? fp) (seq fp)) fp (:query-params request {}))))

(defn parse-int
  "The integer in `s`, trimmed, or `default` when `s` is not a string that
   parses. Anything that does not parse - a word, a blank, a nil, a number
   too big for an int - is the default, never an exception: these read a URL's
   query string, where a visitor types whatever they like."
  [s default]
  (if (string? s)
    (let [t (str/trim s)]
      (if (re-matches #"[+-]?[0-9]+" t)
        (try (Integer/parseInt t)
             (catch NumberFormatException _ default))
        default))
    default))

(defn full-uri
  "The request's own URI with its query string, the address to come back to.
   This is the reading of Flask's `request.full_path` that the card tables'
   `next` fields write."
  [request]
  (let [uri  (str (:uri request))
        qs   (:query-string request)]
    (if (and qs (not (str/blank? qs)))
      (str uri "?" qs)
      uri)))
(defn wrap-json-body
  "Ring middleware: a request whose body is JSON arrives with its decoded
   map in `:json-params`, which is where the holding API reads it from.

   The original's `/api/holding` read `request.get_json(silent=True) or {}` -
   a body that is not JSON, or is missing, reads as an empty map rather than
   an error, and this follows that: a body that does not parse leaves the
   request untouched, so the handler sees no JSON and answers as if none had
   been sent. Only `application/json` content types are read; a form post
   keeps its `:form-params` and is never touched."
  [handler]
  (fn [request]
    (let [content-type (get-in request [:headers "content-type"] "")]
      (if (and (string? content-type)
               (str/includes? (str/lower-case content-type) "application/json"))
        (let [body (:body request)]
          (if (nil? body)
            (handler request)
            (let [body-str (if (string? body) body (slurp body))
                  parsed (try
                           (json/parse-string body-str true)
                           (catch Exception _ ::unparseable))]
              (if (= ::unparseable parsed)
                (handler request)
                (handler (assoc request :json-params parsed))))))
        (handler request)))))
