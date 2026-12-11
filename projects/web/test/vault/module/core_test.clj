(ns vault.module.core-test
  "The module registry: what a module may declare, and what happens when it
   does not."
  (:require [clojure.test :refer [deftest is testing use-fixtures]]
            [vault.module.core :as module]))

(defn reset-after-each [f]
  (try
    (f)
    (finally (module/install! nil))))

(use-fixtures :each reset-after-each)

(defn- notes-like []
  {:key    :notes
   :name   "Notes"
   :nav    [{:label "Notes" :href "/app/notes"}]
   :routes (fn [_db] [])})

(deftest a-well-formed-module-installs
  (module/install! [(notes-like)])
  (is (= [:notes] (mapv :key (module/modules)))))

(deftest nav-entries-come-from-the-modules
  (module/install! [(notes-like)])
  (is (= [{:label "Notes" :href "/app/notes"}] (vec (module/nav-entries)))))

(deftest nav-entries-are-empty-with-no-modules
  (module/install! [])
  (is (empty? (module/nav-entries))))

(deftest installing-nil-clears-the-modules
  (module/install! [(notes-like)])
  (module/install! nil)
  (is (nil? (module/modules))))

(deftest a-module-without-a-key-is-refused
  (testing "the check names the module and what differs, rather than failing later at a request"
    (is (thrown-with-msg? clojure.lang.ExceptionInfo #"declares itself in a shape"
                          (module/install! [{:name "Notes" :routes (fn [_db] [])}])))))

(deftest a-module-with-an-unknown-key-is-refused
  (testing "the map is closed: a typo is an error, not an ignored field"
    (is (thrown? clojure.lang.ExceptionInfo
                 (module/install! [{:key    :notes
                                    :name   "Notes"
                                    :routes (fn [_db] [])
                                    :route  (fn [_db] [])}])))))

(deftest a-module-with-non-string-nav-href-is-refused
  (is (thrown? clojure.lang.ExceptionInfo
               (module/install! [{:key    :notes
                                 :name   "Notes"
                                 :nav    [{:label "Notes" :href :notes}]
                                 :routes (fn [_db] [])}]))))