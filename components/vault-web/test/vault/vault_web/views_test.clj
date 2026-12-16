(ns vault.vault-web.views-test
  "The screens' markup, asserted where the route tests do not carry it.

   The route tests (routes_test) promise every screen answers; this namespace
   pins the pieces a markup refactor must not lose: the no-JS save pair on the
   card page, the card table's scroll wrapper and its script hooks, the set
   page's three filter joins and their counts, and the deck page's sections.

   The views are pure functions of plain maps, so they are called directly -
   no router, no database. A hiccup vector is rendered with `h/html`, the same
   way a handler renders it."
  (:require [clojure.test :refer [deftest is testing]]
            [hiccup2.core :as h]
            [vault.module.interface :as module]
            [vault.vault-web.views.card :as card-views]
            [vault.vault-web.views.cards :as cards-views]
            [vault.vault-web.views.decks :as decks-views]
            [vault.vault-web.views.search :as search-views]
            [vault.vault-web.views.set-detail :as set-detail-views]
            [vault.vault-web.views.update :as update-views]))

(module/install! [])

(defn- html
  "A view's markup, the way a handler renders it. A screen view returns a
   rendered string (the page shell wraps its own doctype), which is already
   markup; a hiccup vector is rendered here. `h/html` must never get a
   string - it would escape the quotes."
  [v]
  (if (string? v) v (str (h/html {:mode :html} v))))

(def ^:private card
  {:id "c1" :name "Lightning Bolt" :set-code "lea" :collector-number "161"
   :mana-cost "{1}{R}" :type-line "Instant" :colors "R" :rarity "common"
   :price-eur 10.0 :image-url ""
   :collection 1 :collection-foil 0 :playable 0 :playable-foil 0
   :condition "NM" :notes ""})

(def ^:private deck
  {:id 7 :name "Affinity" :notes "" :main-cards 60 :side-cards 15
   :value 123.45 :unpriced 0 :updated-at "2026-12-01"})

(def ^:private deck-sections
  [["main" "Main" [{:id "c1" :name "Lightning Bolt" :set-code "lea"
                    :collector-number "161" :mana-cost "{1}{R}"
                    :type-line "Instant" :quantity 4 :section "main"
                    :playable-pool 4 :in-decks 4 :line-value 40.0
                    :unit-price 10.0}]]
   ["side" "Side" []]])

;; ── the shared card table ────────────────────────────────────

(deftest the-card-table-scrolls-inside-its-hooked-wrapper
  (let [v (html (cards-views/card-table {:show-set? false} [card] "/app/sets"))]
    (is (re-find #"vault-tablewrap" v)
        "the wrapper keeps the script's hook")
    (is (re-find #"overflow-x-auto" v)
        "and the scrolling lives on the wrapper, not the table")
    (is (re-find #"rounded-box border border-base-300" v))
    (is (re-find #"vault-cards-table" v)
        "the table keeps its script hook")
    (is (re-find #"data-card-id=\"c1\"" v)
        "and each row its card id")))

(deftest the-card-table-saves-without-javascript
  (let [v (html (cards-views/card-table {:show-set? false} [card] ""))]
    (is (re-find #"id=\"f-c1\"" v) "the row's form is declared after the table")
    (is (re-find #"<input [^>]*type=\"checkbox\"" v))
    (is (re-find #"<input [^>]*type=\"hidden\"[^>]*value=\"0\"" v)
        "every tick is followed by its hidden 0")
    (is (< (.indexOf v "type=\"checkbox\"") (.indexOf v "type=\"hidden\""))
        "the tick comes first in document order, the no-JS rule")
    (is (re-find #"rowsave" v)
        "the no-JS Save button and its header are there")))

(deftest the-card-table-draws-its-tick-and-count-cells-as-real-elements
  (testing "Each tick and count cell must be an element, not printed text.
            The row once built them with a mapcat over functions that each
            return ONE hiccup vector, which flattened every cell into its
            own elements - `:td`, the attrs map, the children - so the page
            displayed the literal text `td{:class ...}` before the cells")
  (let [v (html (cards-views/card-table {:show-set? false} [card] ""))]
    (is (re-find #"<td class=\"text-center vault-tickcell" v)
        "each collection finish draws a real tick cell")
    (is (not (re-find #"\btd\{" v))
        "no hiccup cell leaks onto the page as printed text")))

;; ── the card page ────────────────────────────────────────────

(deftest the-card-page-holds-the-no-js-tick-pair
  (let [v (html (card-views/card-page {:user {:email "ada@vault.test"}
                                       :card card
                                       :notes ""
                                       :decks []}))]
    (is (re-find #"class=\"tickbox checkbox checkbox-sm\"" v)
        "the tick carries the exact no-JS classes")
    (is (re-find #"<input [^>]*name=\"collection\"[^>]*value=\"1\"" v))
    (is (re-find #"<input [^>]*name=\"collection\"[^>]*value=\"0\"" v)
        "its hidden 0 follows under the same name")
    (is (< (.indexOf v "value=\"1\"") (.indexOf v "value=\"0\""))
        "the checkbox is before the hidden input in the markup")
    (is (re-find #"action=\"/app/card/c1/holding\"" v)
        "the form posts to the holding route")))

;; ── the set page's filters ───────────────────────────────────

(def ^:private set-page-args
  {:user      {:email "ada@vault.test"}
   :set-code  "lea"
   :set-info  {:name "Alpha" :icon-svg-uri nil}
   :filters   {:collection "all" :play "all"}
   :link-params {}
   :counts    {:collection {:owned 3 :missing 7}
               :play       {:owned 2 :missing 8}}
   :stats     {:cards 10 :missing 7 :owned 3
               :rarities [{:rarity "common" :missing 3 :total 5}]}
   :baselines {}
   :useful-on nil
   :useful-counts {"all" 10}
   :top       nil
   :useful-fractions {"top5" 0.05}
   :page 1 :pages 1 :cards [] :next-url nil})

(deftest the-set-page-carries-its-three-filter-joins
  (let [v (html (set-detail-views/set-page set-page-args))]
    (is (re-find #"join" v) "the filter rows are joins")
    (doseq [label ["All" "Owned" "Missing"]]
      (is (re-find (re-pattern label) v) (str "the " label " choice is there")))
    (is (re-find #"btn-active" v) "a current choice is marked")
    (is (re-find #">3<" v) "the owned count is drawn")
    (is (re-find #"Top 5%" v) "the useful cutoffs are offered")))

;; ── the update screen ────────────────────────────────────────

(def ^:private update-page-args
  {:user {:email "ada@vault.test"}
   :job  {:kind "full" :label "Full update" :running true :ok nil
          :started-at "2026-12-15T10:00:00Z" :finished-at nil
          :log ["10:00:00 started"]}
   :meta {}
   :toast nil})

(deftest the-update-screen-polls-a-running-job-with-a-meta-refresh
  (testing "The refresh must land in the head as a real element. A hiccup
            vector handed to a non-literal content position is escaped by
            hiccup 2's render-html to its printed form, which is how the
            page once displayed the literal text `meta{:http-equiv ...}`")
  (let [v (html (update-views/update-page update-page-args))
        head (re-find #"<head>.*?</head>" v)]
    (is (re-find #"<meta [^>]*refresh[^>]*>" head)
        "the running job asks the page to refresh")
    (is (not (re-find #"meta\{" v))
        "no hiccup vector leaks onto the page as printed text"))
  (let [v (html (update-views/update-page (update update-page-args :job assoc :running false :ok true)))
        head (re-find #"<head>.*?</head>" v)]
    (is (not (re-find #"refresh" head))
        "a finished job does not poll, so the head carries no refresh")))

;; ── the search page's filter bar and pager ───────────────────

(def ^:private search-page-args
  {:user    {:email "ada@vault.test"}
   :term    "lightning"
   :cards   [card]
   :filters {:set-code "lea" :type "Instant" :colors ["R"] :rarity "common"}
   :page    1 :pages 3 :total 120})

(deftest the-search-page-draws-its-filter-bar
  (let [v (html (search-views/search-page search-page-args))]
    (is (re-find #"name=\"q\"" v) "the term box is there")
    (is (re-find #"value=\"lightning\"" v) "the term survives")
    (is (re-find #"value=\"lea\"" v) "the set code is in force")
    (is (re-find #">common</option>" v) "the rarity options are drawn")
    (is (re-find #"selected" v) "the rarity in force is marked selected")
    (is (re-find #"colors=R" v) "the colour chips carry the term and filters")
    (is (re-find #"btn-active" v) "the colour in force is marked active")
    (is (re-find #">120 matches</span>" v) "the count line shows the total")
    (is (not (re-find #"capped" v)) "the old 200-cap label is gone")
    (is (not (re-find #"meta\{" v))
        "no hiccup vector leaks onto the page as printed text")))

(deftest the-search-page-pager-carries-the-params
  (let [v (html (search-views/search-page search-page-args))]
    (is (re-find #"/app/search\?" v) "the pager links are search URLs")
    (is (re-find #"q=lightning" v) "a pager link carries the term")
    (is (re-find #"rarity=common" v) "a pager link carries the filters")
    (is (re-find #">1 / 3</span>" v) "the pager shows page and pages")))

(deftest a-colour-chip-toggles-without-duplicating-the-param
  (testing "A chip link overrides the colours param in place. If the override
            key type did not match the params' keys, merge would keep both and
            the link would carry colors twice - the handler reads the first,
            so toggling a colour off would leave the stale value in force")
  (let [v     (html (search-views/search-page
                     (update search-page-args :filters
                             assoc :colors ["R" "U"])))
            ;; The U chip, with two colours in force, is the toggle-off link.
            chip  (first (re-seq #"<a class=\"btn btn-xs btn-active\" href=\"([^\"]+)\"[^>]*>U</a>" v))
            href  (second chip)]
    (is chip "the active U chip is rendered")
    (is (not (re-find #"colors=[^&]*&colors=" href))
        "the toggle-off link carries the colours param exactly once")
    (is (re-find #"colors=R&" href)
        "and toggling U off leaves just R, with the other choices kept")))

;; ── the deck page ────────────────────────────────────────────

(deftest the-deck-page-shows-its-two-sections
  (let [v (html (decks-views/deck-page {:user   {:email "ada@vault.test"}
                                        :deck   deck
                                        :sections deck-sections
                                        :short  []
                                        :term   nil
                                        :results nil
                                        :include-collection false}))]
    (is (re-find #"Affinity" v) "the deck is named")
    (is (re-find #"Main" v) "the main section is there")
    (is (re-find #"Add cards" v) "the add-card search is folded in")
    ;; An empty non-main section is omitted entirely - no section heading is
    ;; drawn for it. The word "side" still appears in the deck's own summary
    ;; (sideboard count, move buttons), so the assertion is on the heading.
    (is (not (re-find #">Side <" v))
        "the empty side section is omitted, not drawn bare")))