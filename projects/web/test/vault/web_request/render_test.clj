(ns vault.web-request.render-test
  "The Hiccup-to-HTML render, and the htmx detection."
  (:require [clojure.test :refer [deftest is testing]]
            [vault.web-request.render :as render]))

(deftest render-writes-html
  (is (= "<p>hi</p>" (render/render [:p "hi"]))))

(deftest render-escapes-text
  (testing "a value is escaped, so a note's body cannot inject markup"
    (is (= "<p>&lt;script&gt;</p>"
           (render/render [:p "<script>"])))))

(deftest render-writes-attributes
  (is (= "<div class=\"x\">y</div>"
         (render/render [:div {:class "x"} "y"]))))

(deftest htmx-request-is-true-for-an-htmx-header
  (is (true? (render/htmx-request? {:headers {"hx-request" "true"}}))))

(deftest htmx-request-is-false-without-the-header
  (is (false? (render/htmx-request? {})))
  (is (false? (render/htmx-request? {:headers {"hx-request" "false"}}))))

(deftest htmx-request-is-false-for-a-history-restore
  (testing "a history restore carries HX-Request too, and asks for the whole page"
    (is (false? (render/htmx-request? {:headers {"hx-request" "true"
                                                 "hx-history-restore-request" "true"}})))))

(deftest html-answers-200-by-default
  (let [r (render/html "<p>hi</p>")]
    (is (= 200 (:status r)))
    (is (= "text/html; charset=utf-8" (get-in r [:headers "Content-Type"])))))

(deftest html-takes-a-status
  (is (= 404 (:status (render/html 404 "nope")))))