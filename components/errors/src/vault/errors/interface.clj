;; This brick's interface. Each var forwards to the brick's own code.
(ns vault.errors.interface
  (:require [vault.errors.core :as core]))

(defn duplicate-key?
  [error]
  (core/duplicate-key? error))

(defn foreign-key?
  [error]
  (core/foreign-key? error))

(defn throw-error
  [context message]
  (core/throw-error context message))

(defn throw-not-found
  [context message]
  (core/throw-not-found context message))

(defn throw-validation-error
  [context message]
  (core/throw-validation-error context message))