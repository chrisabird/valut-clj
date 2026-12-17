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
                                   :rows []
                                   :label "Notes"})))))

(deftest a-table-with-no-rows-has-an-empty-body
  (testing "the screen draws the empty-state above it"
    (is (re-find #"<tbody></tbody>"
                 (html (views/table {:columns [{:label "Title"}]
                                     :rows []}))))))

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
;; ── button (extended) ────────────────────────────────────────

(deftest a-button-takes-its-new-variants
  (is (re-find #"btn-outline" (html (views/button {:variant :outline} "x"))))
  (is (re-find #"btn-error" (html (views/button {:variant :error} "x"))))
  (is (re-find #"btn-error" (html (views/button {:destructive true} "x")))
      ":destructive still draws btn-error"))

(deftest a-button-takes-its-new-sizes
  (is (re-find #"btn-xs" (html (views/button {:size :xs} "x"))))
  (is (re-find #"btn-sm" (html (views/button {:size :sm} "x"))))
  (is (re-find #"btn-xs" (html (views/button {:size :row} "x")))
      ":row still draws btn-xs")
  (is (re-find #"w-full" (html (views/button {:size :form} "x")))
      ":form still draws w-full"))

(deftest a-button-can-be-active-and-block
  (is (re-find #"btn-active" (html (views/button {:active? true} "x"))))
  (is (re-find #"w-full" (html (views/button {:block? true} "x")))))

(deftest a-button-still-draws-both-tags
  (is (re-find #"<button " (html (views/button {} "x"))))
  (is (re-find #"<a " (html (views/button {:href "/x"} "x")))))

(deftest a-button-still-handles-disabled
  (is (re-find #"disabled" (html (views/button {:disabled true} "x"))))
  (is (re-find #"aria-disabled" (html (views/button {:href "/x" :disabled true} "x")))
      "a disabled link drops its href and says so"))

;; ── link ─────────────────────────────────────────────────────

(deftest a-link-draws-the-daisyui-link
  (let [v (html (views/link {:href "/x" :hover? true :bold? true} "go"))]
    (is (re-find #"class=\"link link-hover font-medium\"" v))
    (is (re-find #"href=\"/x\"" v)))
  (is (not (re-find #"link-hover" (html (views/link {:href "/x"} "go"))))
      "neither class appears unasked"))

(deftest a-link-passes-extra-attrs-through
  (is (re-find #"target=\"_blank\"" (html (views/link {:href "/x" :target "_blank"} "go")))))

;; ── join ─────────────────────────────────────────────────────

(deftest a-join-is-a-row-of-joined-choices
  (let [v (html (views/join [{:label "All" :href "/a" :count 12}
                             {:label "Owned" :href "/o" :active? true}]))]
    (is (re-find #"<div class=\"join\">" v))
    (is (re-find #"join-item btn" v))
    (is (re-find #"btn-active" v) "the active choice is marked")
    (is (re-find #">12<" v) "the count is drawn")))

(deftest a-join-takes-its-size
  (is (re-find #"btn-xs" (html (views/join [{:label "All" :href "/a" :size :xs}])))))

(deftest a-join-with-no-items-is-nothing
  (is (nil? (views/join [])))
  (is (nil? (views/join nil))))

;; ── card (extended) ──────────────────────────────────────────

(deftest a-card-takes-width-and-border-opts
  (is (re-find #"w-full" (html (views/card {:width :full}))))
  (is (re-find #"w-full max-w-sm mx-auto" (html (views/card {:width :narrow}))))
  (is (re-find #"border border-base-300" (html (views/card {:border? true}))))
  (is (re-find #"max-w-2xl" (html (views/card {:narrow? true})))
      ":narrow? still draws max-w-2xl")
  (is (re-find #"min-w-0" (html (views/card {})))))

(deftest a-card-takes-extra-classes
  (is (re-find #"shadow-xl" (html (views/card {:class "shadow-xl"})))))

;; ── card-title / card-body / card-actions ────────────────────

(deftest a-card-title-can-be-centred
  (let [v (html (views/card-title {:center? true} "Sign in"))]
    (is (re-find #"card-title" v))
    (is (re-find #"justify-center" v))))

(deftest a-card-body-can-be-centred
  (is (re-find #"card-body items-center text-center"
               (html (views/card-body {:center? true})))))

(deftest a-card-actions-row-draws
  (let [v (html (views/card-actions {:justify :end} "ok"))]
    (is (re-find #"card-actions" v))
    (is (re-find #"justify-end" v))))

;; ── panel ────────────────────────────────────────────────────

(deftest a-panel-is-a-card-with-the-uppercase-heading
  (let [v (html (views/panel {:title "Report"} "Body."))]
    (is (re-find #"card bg-base-100 shadow p-5" v))
    (is (re-find #"font-heading text-sm font-bold uppercase tracking-wide text-base-content/70 mb-3" v))
    (is (re-find #">Report<" v))
    (is (re-find #"Body\." v))))

(deftest a-panel-takes-its-width-and-class-opts
  (is (re-find #"max-w-2xl" (html (views/panel {:title "Report" :width :wide}))))
  (is (re-find #"max-w-2xl" (html (views/panel {:title "Report" :narrow? true}))))
  (is (re-find #"border border-base-300" (html (views/panel {:title "Report" :border? true})))))

;; ── table (extended) / scroll-panel ──────────────────────────

(deftest a-table-takes-its-size-and-nowrap
  (let [v (html (views/table {:columns [{:label "A"}] :rows [] :size :sm :nowrap? true}))]
    (is (re-find #"table table-sm whitespace-nowrap" v))))

(deftest a-table-takes-its-id
  (is (re-find #"id=\"notes-table\""
               (html (views/table {:columns [{:label "A"}] :rows [] :id "notes-table"})))))

(deftest a-table-can-scroll-itself
  (is (re-find #"overflow-x-auto rounded-box border border-base-300"
               (html (views/table {:columns [{:label "A"}] :rows [] :scroll? true})))))

(deftest a-scroll-panel-is-the-duplicated-wrapper
  (let [v (html (views/scroll-panel {:max-height "calc(100vh-250px)"
                                     :class "vault-tablewrap"}
                                    [:table]))]
    (is (re-find #"overflow-x-auto" v))
    (is (re-find #"rounded-box border border-base-300" v))
    (is (re-find #"max-h-\[calc\(100vh-250px\)\]" v))
    (is (re-find #"vault-tablewrap" v))))

(deftest scroll-panel-renders-no-fn-object
  (let [v (html (views/scroll-panel {} [:table]))]
    (is (not (re-find #"filter\$fn" v))
        "no leaked filter fn object in the panel")
    (is (not (re-find #"#object" v))
        "no object representation in the panel")
    (is (re-find #"border-base-300\"><table" v)
        "the table tag follows the opening div tag directly")))

;; ── alert (extended) ─────────────────────────────────────────

(deftest a-standing-alert-takes-its-size-and-shadow
  (let [v (html (views/alert {:level :error :shadow? true :size :sm} "Bad"))]
    (is (re-find #"alert alert-error shadow-sm text-sm" v)))
  (let [v (html (views/alert {:level :warning :shadow? true :size :sm} "Careful"))]
    (is (re-find #"alert alert-warning shadow-sm text-sm" v))))

(deftest an-alert-still-draws-its-neutral-box-by-default
  (is (re-find #"bg-base-100 shadow border border-base-300"
               (html (views/alert {} "Note")))))

;; ── input / checkbox-field / tick-pair ───────────────────────

(deftest a-bare-input-takes-its-size-and-width
  (let [v (html (views/input {:size :sm :width :sm}))]
    (is (re-find #"input input-sm w-24" v))))

(deftest a-bare-input-takes-its-other-attrs
  (let [v (html (views/input {:type "search" :name "q" :placeholder "Filter…"}))]
    (is (re-find #"type=\"search\"" v))
    (is (re-find #"name=\"q\"" v))))

(deftest a-checkbox-field-is-a-label-around-its-box
  (let [v (html (views/checkbox-field {:name "owned" :label "Only mine"}))]
    (is (re-find #"<label " v))
    (is (re-find #"cursor-pointer gap-2" v))
    (is (re-find #"checkbox checkbox-sm" v))
    (is (re-find #">Only mine<" v))))

(deftest a-checkbox-field-takes-its-size-and-block-layout
  (is (re-find #"checkbox-xs" (html (views/checkbox-field {:name "x" :size :xs}))))
  (is (re-find #"cursor-pointer justify-start gap-3"
               (html (views/checkbox-field {:name "x" :block? true})))))

(deftest a-checkbox-field-checks-when-asked
  (is (re-find #"checked" (html (views/checkbox-field {:name "x" :checked true})))))

(deftest a-tick-pair-is-the-verbatim-no-js-contract
  (testing "the tickbox first, the hidden 0 second in document order, classes exact"
    (let [v (html (into [:div] (views/tick-pair {:name "collection"
                                                 :label "Coll - X"
                                                 :checked true})))]
      (is (re-find #"<input [^>]*class=\"tickbox checkbox checkbox-sm\"[^>]*type=\"checkbox\"[^>]*value=\"1\"" v)
          "the tickbox comes first, with its classes exact")
      (is (re-find #"<input [^>]*type=\"hidden\"[^>]*value=\"0\"" v)
          "the hidden 0 follows it")
      (is (< (.indexOf v "type=\"checkbox\"") (.indexOf v "type=\"hidden\""))
          "the checkbox is before the hidden input in the markup")
      (is (re-find #"name=\"collection\"" v)))))

(deftest a-tick-pair-takes-its-form-and-role
  (let [v (html (into [:div] (views/tick-pair {:name "playable"
                                               :label "Play"
                                               :form "f-42"})))]
    (is (re-find #"form=\"f-42\"" v))
    (is (re-find #"data-role=\"playable\"" v)
        "the data-role defaults to the field name")))

;; ── navbar / dropdown-menu / menu / drawer / sidebar ─────────

(deftest a-navbar-has-its-three-zones
  (let [v (html (views/navbar {:start [:a "Vault"]
                               :center [:input]
                               :end [:span "me"]}))]
    (is (re-find #"navbar bg-base-100 shadow-sm px-6 gap-3" v))
    (is (re-find #"navbar-start" v))
    (is (re-find #"navbar-center" v))
    (is (re-find #"navbar-end" v))))

(deftest a-dropdown-menu-is-details-wrapped
  (testing "the summary must have a details parent, or it opens nothing"
    (let [v (html (views/dropdown-menu {:label "Menu"
                                        :items [{:label "Update" :href "/app/update"}]}))]
      (is (re-find #"dropdown dropdown-end" v))
      (is (re-find #"<details" v))
      (is (< (.indexOf v "<details") (.indexOf v "<summary"))
          "the details opens before the summary")
      (is (re-find #"dropdown-content menu menu-sm bg-base-100 shadow w-56 rounded-box" v))
      (is (re-find #"href=\"/app/update\"" v)))))

(deftest a-dropdown-menu-avatar-summary-is-a-circle
  (testing "the :avatar opt draws the summary as a circle carrying the
            initial, named by the label"
    (let [v (html (views/dropdown-menu {:label "ada@vault.test"
                                        :avatar "A"}))]
      (is (re-find #"<summary [^>]*class=\"[^\"]*btn-circle[^\"]*\"[^>]*>" v)
          "the summary is a circle button, not the text-sized one")
      (is (re-find #"<div [^>]*class=\"avatar\"[^>]*>" v)
          "wrapped as a DaisyUI avatar")
      (is (re-find #"<div [^>]*class=\"[^\"]*w-10 rounded-full bg-primary text-primary-content[^\"]*\"[^>]*>A</div>" v)
          "the circle carries the initial")
      (is (re-find #"<summary [^>]*aria-label=\"ada@vault.test\"[^>]*>" v)
          "the summary keeps its accessible name"))))

(deftest a-menu-is-a-list-of-links
  (let [v (html (views/menu {:items [{:label "a" :href "/a"} {:label "b" :href "/b"}]
                             :size :sm}))]
    (is (re-find #"menu menu-sm" v))
    (is (re-find #"<li><a href=\"/a\">a</a></li>" v))))

(deftest a-drawer-holds-its-side-and-content
  (let [v (html (views/drawer {:side (views/sidebar {:brand [:span "Vault"]
                                                     :content [:nav "rows"]})
                               :open? true}))]
    (is (re-find #"drawer lg:drawer-open" v))
    (is (re-find #"drawer-side border-r border-base-300 bg-base-100 w-64" v))
    (is (re-find #"drawer-content" v))
    (is (re-find #"Vault" v))
    (is (re-find #"rows" v))))

(deftest a-nav-row-marks-its-current-page
  (let [v (html (views/nav-row {:label "Home" :href "/" :active? true}))]
    (is (re-find #"aria-current=\"page\"" v))
    (is (re-find #"border-primary" v)))
  (is (not (re-find #"aria-current"
                    (html (views/nav-row {:label "Home" :href "/"}))))))

;; ── fragments ─────────────────────────────────────────────────

(deftest a-component-with-content-emits-no-stray-fragment-tag
  "hiccup2 has no fragment tag: `(into [:<>] content)` draws a literal
   `<<>>` element around the content. Every component that wraps its content
   in one - card, panel, text-field, empty-state, scroll-panel, navbar,
   dropdown-menu, drawer, sidebar - must emit the children, not a fragment."
  (testing "card, panel and text-field carry their content as plain children"
    (is (not (re-find #"<[>]" (html (views/card {:title "T"} [:p "body"]))))
        "the card's body has no fragment wrapper")
    (is (not (re-find #"<[>]" (html (views/panel {:title "P"} [:p "body"]))))
        "the panel's body has no fragment wrapper")
    (is (not (re-find #"<[>]" (html (views/text-field {:label "L"
                                                       :name "n"
                                                       :hint "The hint."}))))
        "the text-field's hint has no fragment wrapper"))
  (testing "the navigation and wrapper components too"
    (is (not (re-find #"<[>]" (html (views/navbar {:start [:a "Vault"]
                                                   :center [:input]
                                                   :end [:span "me"]}))))
        "the navbar's zones have no fragment wrapper")
    (is (not (re-find #"<[>]" (html (views/dropdown-menu {:label "Menu"
                                                          :content [:li "x"]}))))
        "the dropdown's custom content has no fragment wrapper")
    (is (not (re-find #"<[>]" (html (views/drawer {:side [:div "side"]
                                                   :content [:main "page"]}))))
        "the drawer's content has no fragment wrapper")
    (is (not (re-find #"<[>]" (html (views/sidebar {:brand [:span "V"]
                                                    :content [:nav "rows"]}))))
        "the sidebar's content has no fragment wrapper")
    (is (not (re-find #"<[>]" (html (views/empty-state {:title "E"
                                                        :action-label "Go"
                                                        :action-url "/x"}
                                                       [:p "extra"]))))
        "the empty state's extra content has no fragment wrapper")
    (is (not (re-find #"<[>]" (html (views/scroll-panel {:class "c"} [:table]))))
        "the scroll panel's content has no fragment wrapper")))
