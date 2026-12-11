(ns vault.web-request.params-test
  "The param reads every screen uses to read a form."
  (:require [clojure.test :refer [deftest is testing]]
            [vault.web-request.params :as params]))

(deftest trimmed-reads-a-string
  (is (= "hi" (params/trimmed {"a" "hi"} "a"))))

(deftest trimmed-trims
  (is (= "hi" (params/trimmed {"a" "  hi  " } "a"))))

(deftest trimmed-reads-the-first-of-a-repeated-param
  (testing "ring gives a repeated parameter as a vector"
    (is (= "one" (params/trimmed {"a" ["one" "two"]} "a")))))

(deftest trimmed-is-nil-when-missing
  (is (nil? (params/trimmed {} "a"))))

(deftest trimmed-is-nil-when-blank
  (testing "a blank field is a missing field, so a form never saves an empty string"
    (is (nil? (params/trimmed {"a" "   "} "a")))))

(deftest first-value-reads-the-first-of-a-repeated-param
  (is (= "one" (params/first-value {"a" ["one" "two"]} "a")))
  (is (= "one" (params/first-value {"a" "one"} "a"))))

(deftest parse-int-reads-a-number
  (is (= 42 (params/parse-int "42" 0)))
  (is (= 42 (params/parse-int " 42 " 0))))

(deftest parse-int-falls-back
  (testing "something that is not a number is the default, not an exception"
    (is (= 7 (params/parse-int "abc" 7)))
    (is (= 7 (params/parse-int nil 7)))
    (is (= 7 (params/parse-int "" 7)))))