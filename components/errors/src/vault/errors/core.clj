(ns vault.errors.core
  "Throwing errors the web layer knows how to answer. Each `throw-*` throws a
   map that carries a `:status`; `vault.web-request.exceptions` catches it and
   answers with the error page of its status."
  (:require [slingshot.slingshot :refer [throw+]]))

(defn throw-error
  [context message]
  (throw+ (assoc context :message message) message))

(defn throw-validation-error
  [context message]
  (throw-error (merge {:type :validation-error
                       :status 422}
                      context)
               message))

(defn throw-not-found
  [context message]
  (throw-error (merge {:type :not-found
                       :status 404}
                      context)
               message))

(defn duplicate-key? [error]
  (or (= "23505" (:sql-state error))
      (some-> error :db-message (.contains "duplicate key"))))

(defn foreign-key? [error]
  (or (= "23503" (:sql-state error))
      (some-> error :db-message (.contains "foreign key"))))