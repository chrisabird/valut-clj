(ns vault.web-ui.interface-test
  "The view brick through its interface: what each view's markup says, and
   what it refuses to render. Every assertion here is on the vector or the
   string a screen composes into a page."
  (:require [clojure.test :refer [deftest is testing]]
            [hiccup2.core :as h]
            [vault.web_ui.interface :as views]))

(defn- html
  "A view vector as markup, the way a handler renders it."
  [v]
  (str (h/html {:mode :html} v)))

;; ── alert ────────────────────────────────────────────────────

(deftest an-alert-names-its-level-in-its-class
  (is (re-find #"alert-error" (html (views/alert {:level :error} "Bad"))))
  (is (re-find #"alert-warning" (html (views/alert {:level :warning} "Careful"))))
  (is (re-find #"alert-info" (html (views/alert {:level :info} "Note")))))

(deftest an-error-alert-is-a-live-region
  (testing "so a screen reader announces it without a focus move"
    (is (re-find #"role=\"alert\"" (html (views/alert {:level :error} "Bad"))))))

(deftest an-alert-with-no-head-is-nothing
  (testing "a screen passes an error through without checking it first"
    (is (nil? (views/alert {:level :error} nil)))))

(deftest an-alert-carries-its-body
  (let [v (views/alert {:level :error} "Bad" "Because the form was refused.")]
    (is (re-find #"Because the form was refused\." (html v)))))

;; ── toast ────────────────────────────────────────────────────

(deftest a-toast-swaps-into-the-page-slot-out-of-band
  (testing "so a fragment can raise one without the shell rendering it"
    (let [v (views/toast :success "Note saved.")]
      (is (re-find #"id=\"toast-slot\"" (html v)))
      (is (re-find #"hx-swap-oob=\"true\"" (html v)))
      (is (re-find #"Note saved\." (html v))))))

(deftest an-error-toast-is-drawn-as-one
  (is (re-find #"alert-error" (html (views/toast :error "Nope"))))
  (is (re-find #"alert-success" (html (views/toast :success "Saved")))))

;; ── empty-state ──────────────────────────────────────────────

(deftest an-empty-state-names-what-is-empty
  (is (re-find #"No notes yet" (html (views/empty-state {:title "No notes yet"})))))

(deftest an-empty-state-offers-its-action-only-when-it-can
  (testing "a label with no url is not a link"
    (is (not (re-find #"<a " (html (views/empty-state {:title "Empty"
                                                       :action-label "Go"})))))
    (is (re-find #"<a " (html (views/empty-state {:title "Empty"
                                                  :action-label "Go"
                                                  :action-url "/x"}))))))

;; ── table ────────────────────────────────────────────────────

(deftest a-table-names-itself-to-a-screen-reader
  (is (re-find #"aria-label=\"Notes\""
               (html (views/table {:columns [{:label "Title"}]
                                   :rows    []
                                   :label   "Notes"})))))

(deftest a-table-with-no-rows-has-an-empty-body
  (testing "the screen draws the empty-state above it"
    (is (re-find #"<tbody></tbody>"
                 (html (views/table {:columns [{:label "Title"}]
                                     :rows    []}))))))

(deftest a-table-row-takes-its-cells
  (let [v (views/table-row {}
          (views/cell {} "a")
          (views/cell {} "b"))]
    (is (re-find #"<tr>" (html v)))
    (is (re-find #"<td[^>]*>a</td>" (html v)))
    (is (re-find #"<td[^>]*>b</td>" (html v)))))

(deftest a-cell-can-be-dimmed
  (is (re-find #"text-base-content/70"
               (html (views/cell {:muted? true} "x")))))

;; ── forms ────────────────────────────────────────────────────

(deftest a-text-field-carries-its-name-and-value
  (let [v (views/text-field {:label "Title" :name "title" :value "Hi"})]
    ;; Hiccup writes attributes in alphabetical order, so no pattern here
    ;; assumes one.
    (is (re-find #"name=\"title\"" (html v)))
    (is (re-find #"value=\"Hi\"" (html v)))
    (is (re-find #">Title<" (html v))
        "the label is above it")))

(deftest a-text-field-marks-what-is-required
  (is (re-find #"required" (html (views/text-field {:name "title" :required? true})))))

(deftest a-refused-field-says-why
  (let [v (views/text-field {:name "title" :error "A title is required."})]
    (is (re-find #"input-error" (html v)))
    (is (re-find #"A title is required\." (html v)))))

(deftest a-textarea-puts-its-value-in-its-body
  (testing "a textarea's text is its content, not an attribute"
    (let [v (views/textarea-field {:name "body" :value "First line"})]
      (is (re-find #"<textarea[^>]*>First line</textarea>" (html v))))))

(deftest a-textarea-escapes-its-value
  (testing "so a body cannot inject markup into the form"
    (is (not (re-find #"<script>" (html (views/textarea-field {:name "body"
                                                               :value "<script>alert(1)</script>"}))))
        "the angle brackets are escaped, not passed through")))

(deftest a-select-marks-its-selected-option
  (let [v (views/select-field {:name "state"
                               :options [["ca" "California"] ["ny" "New York"]]
                               :value "ny"})]
    (is (re-find #"<option[^>]*selected[^>]*value=\"ny\"" (html v))
        "the option matching :value is selected")
    (is (not (re-find #"<option[^>]*selected[^>]*value=\"ca\"" (html v)))
        "and no other is")))

(deftest a-form-actions-row-has-a-submit
  (is (re-find #"type=\"submit\"" (html (views/form-actions "Save")))))

;; ── page-header ──────────────────────────────────────────────

(deftest a-page-header-names-the-screen
  (let [v (views/page-header {:title "Notes" :subtitle "Everything you have written."})]
    (is (re-find #">Notes<" (html v)))
    (is (re-find #"Everything you have written\." (html v)))))