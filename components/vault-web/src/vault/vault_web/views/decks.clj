(ns vault.vault-web.views.decks
  "The two deck screens: the list with its create form, and one deck with its
   add-card search folded into the same page.

   The search lives on the deck page rather than on a screen of its own
   because adding cards is done in runs of several, and a round trip through a
   separate screen for each one is the slow way to build a list. Every
   mutation form carries `here` - this page with the search still in it - as
   its `next`, so adding a second card from the same results does not mean
   searching again."
  (:require [clojure.string :as str]
            [vault.page-shell.interface :as page-shell]
            [vault.web_ui.interface :as views]))

;; ---------------------------------------------------------------------------
;; The list
;; ---------------------------------------------------------------------------

(defn- deck-row
  [d]
  (views/table-row {:attrs {:class (when (pos? (or (:short d) 0)) "vault-row-collected")}}
    ;; The name, linking in, with the note beside it.
    (views/cell {}
      [:a {:href (str "/app/deck/" (:id d)) :class "link font-medium"} (:name d)]
      (when (seq (:notes d))
        [:span {:class "text-xs text-base-content/60 ml-2"} " — " (:notes d)]))
    (views/cell {:align :center} (:main-cards d))
    (views/cell {:align :center} (when (pos? (or (:side-cards d) 0)) (:side-cards d)))
    (views/cell {:align :center} (:distinct-cards d))
    ;; The value, with the unpriced mark: a deck total never reads as whole
    ;; when part of it could not be priced.
    (views/cell {:align :end}
      (views/eur (:value d))
      (when (pos? (or (:unpriced d) 0))
        [:span {:class "text-warning ml-1"
                :title (str (:unpriced d) " copies here have no Cardmarket price")} "*"]))
    (views/cell {}
      (cond (pos? (or (:short d) 0))
            [:span {:class "text-warning"
                    :title "Promised to more decks than you own copies of"}
             (:short d) " short"]
            (pos? (or (:main-cards d) 0))
            [:span {:class "text-success"} "buildable"]
            :else
            [:span {:class "text-xs text-base-content/60"} "empty"]))
    ;; The date only: the time adds nothing to a shelf list.
    (views/cell {:muted? true} (some-> (:updated-at d) str (subs 0 10)))))

(defn decks-page
  "The decks screen: `decks` with their headline numbers, and the create form."
  [{:keys [user decks toast]}]
  (page-shell/page
   {:title "Decks" :user user :active-path "/app/decks" :toast toast}
   (views/page-header {:title    "Decks"
                       :subtitle "Claims on your playable copies."})
   [:div {:class "space-y-6"}
    ;; The create form. A deck is a claim, not a withdrawal, and the fine
    ;; print says so - the model is the part people get wrong.
    [:div {:class "card bg-base-100 shadow p-5"}
     [:h3 {:class "font-heading text-sm font-bold uppercase tracking-wide text-base-content/70 mb-3"}
      "New deck"]
     [:form {:method "post" :action "/app/decks" :class "flex flex-wrap items-center gap-3"}
      [:input {:type "text" :name "name" :placeholder "Deck name" :required true
               :autocomplete "off"
               :class "input input-sm input-bordered w-56"}]
      [:input {:type "text" :name "notes" :placeholder "Notes (optional)"
               :autocomplete "off"
               :class "input input-sm input-bordered w-72"}]
      [:button {:type "submit" :class "btn btn-primary btn-sm"} "Create"]]
     [:p {:class "text-xs text-base-content/60 mt-3"}
      "A deck is a claim on your playable copies, not a withdrawal from them. "
      "Nothing you own changes when a deck is created, edited or deleted — the "
      "two are compared, so a card promised to more decks than you own copies "
      "of shows up as short in each of them."]]
    (if (seq decks)
      (views/table
       {:columns [{:label "Deck"}
                  {:label "Main" :align :center}
                  {:label "Side" :align :center}
                  {:label "Cards" :align :center}
                  {:label "Value" :align :end}
                  {:label "Status"}
                  {:label "Updated"}]
        :rows    (map deck-row decks)
        :label   "Decks"})
      [:p {:class "text-sm text-base-content/70"}
       "No decks yet. Create one above, then search your playable cards to fill it."])]))

;; ---------------------------------------------------------------------------
;; One deck
;; ---------------------------------------------------------------------------

(defn- qty-form
  "One printing's row form: set an exact count, move it to the other section,
   or remove it. The three actions share the form because the server reads
   which button was pressed from `action`, and the form's `next` carries the
   search back.

   A deck quantity is a plain form, submitted on change where there is
   JavaScript and by the Save button without it: deck edits are one at a time
   and a reload is cheap, so there is no optimistic state here to get out of
   step with the database. `deckqty` is the script's hook for the submits-on-change
   behaviour - with no submitter the server sees no `action` and applies its
   default of setting the count, which is exactly what changing the number
   means."
  [deck-id here card section]
  [:form {:method "post"
          :action (str "/app/deck/" deck-id "/cards/" (:id card))
          :class "flex items-center justify-center gap-1"}
   [:input {:type "hidden" :name "section" :value section}]
   [:input {:type "hidden" :name "next" :value here}]
   [:input {:type "number" :name "quantity" :min "0" :step "1"
            :value (:quantity card)
            :aria-label (str "Copies of " (:name card))
            :class "input input-xs w-16 text-center deckqty"}]
   [:button {:type "submit" :name "action" :value "set"
             :class "btn btn-xs btn-ghost rowsave"} "Save"]
   [:button {:type "submit" :name "action" :value "move"
             :class "btn btn-xs btn-ghost"
             :title (str "Move to " (if (= section "main") "sideboard" "mainboard"))}
    (if (= section "main") "→ Side" "→ Main")]
   [:button {:type "submit" :name "action" :value "remove"
             :class "btn btn-xs btn-ghost text-error"
             :title "Remove from deck"} "×"]])

(defn- result-row
  "One search result, with the two add buttons - main and side."
  [deck-id here c]
  (let [pool (+ (or (:playable c) 0) (or (:playable-foil c) 0))
        coll (+ (or (:collection c) 0) (or (:collection-foil c) 0))]
    (views/table-row {}
      (views/cell {}
        [:a {:href (str "/app/card/" (:id c))
             :data-image (or (:image-url c) "")
             :class "link"} (:name c)])
      (views/cell {}
        [:a {:href (str "/app/set/" (:set-code c)) :class "link"}
         (str/upper-case (:set-code c))])
      (views/cell {:mono? true :muted? true} (:collector-number c))
      (views/cell {} (views/mana (:mana-cost c)))
      (views/cell {:muted? true} (or (:type-line c) ""))
      (views/cell {:align :center} (when (pos? pool) pool))
      (views/cell {:align :center} (when (pos? coll) coll))
      (views/cell {:align :center} (when (pos? (or (:in-decks c) 0)) (:in-decks c)))
      (views/cell {:align :end} (views/eur (:price-eur c)))
      [:td {}
       [:div {:class "flex items-center gap-1"}
        (doall
         (for [[section label] [["main" "Main"] ["side" "Side"]]]
           ^{:key section}
           [:form {:method "post"
                   :action (str "/app/deck/" deck-id "/cards")}
            [:input {:type "hidden" :name "card-id" :value (:id c)}]
            [:input {:type "hidden" :name "section" :value section}]
            [:input {:type "hidden" :name "next" :value here}]
            [:button {:type "submit" :class "btn btn-xs btn-outline"}
             (str "+ " label)]]))]])))

(defn- deck-card-row
  "One printing already in the deck."
  [deck-id here c section]
  (let [short? (> (or (:in-decks c) 0) (or (:playable-pool c) 0))]
    (views/table-row {:attrs {:class (when short? "vault-row-collected")}}
      ;; The qty form sits in the first cell, where the count is read.
      [:td {:class "text-center"} (qty-form deck-id here c section)]
      (views/cell {}
        [:a {:href (str "/app/card/" (:id c))
             :data-image (or (:image-url c) "")
             :class "link"} (:name c)])
      (views/cell {}
        [:a {:href (str "/app/set/" (:set-code c)) :class "link"}
         (str/upper-case (:set-code c))])
      (views/cell {} (views/mana (:mana-cost c)))
      (views/cell {:muted? true} (or (:type-line c) ""))
      (views/cell {:align :center} (:playable-pool c))
      (views/cell {:align :center}
        [:span (cond-> {:class (when short? "text-warning")}
                 short? (assoc :title "Promised to more decks than you own copies of"))
         (:in-decks c)])
      (views/cell {:align :end}
        (views/eur (:line-value c))
        (when (nil? (:unit-price c))
          [:span {:class "text-warning ml-1"
                  :title "No Cardmarket price"} "*"])))))

(defn- section-table
  "One section's table: the printings in it, with their totals in the heading."
  [deck-id here label cards]
  (let [total (reduce + 0 (map (fn [c] (or (:quantity c) 0)) cards))]
    [:div
     [:h2 {:class "font-heading text-lg font-bold mb-2"}
      label " "
      [:span {:class "text-sm font-normal text-base-content/60"}
       total " card" (when (not= 1 total) "s")]]
     (if (seq cards)
       ;; Deck lists are read in one go rather than scrolled at length, so the
       ;; wrapper gets a shorter viewport than a 250-row set page.
       [:div {:class "vault-tablewrap overflow-x-auto rounded-box border border-base-300 max-h-[calc(100vh-320px)]"}
        [:table {:class "table table-sm whitespace-nowrap"}
         [:thead
          [:tr
           [:th {:class "text-center"} "Qty"]
           [:th {} "Name"]
           [:th {} "Set"]
           [:th {} "Cost"]
           [:th {} "Type"]
           [:th {:class "text-center" :title "Playable copies you own"} "Pool"]
           [:th {:class "text-center" :title "Copies sleeved across every deck"} "In decks"]
           [:th {:class "text-right"} "Value"]]]
         [:tbody (map (fn [c] (deck-card-row deck-id here c (:section c))) cards)]]]
       [:p {:class "text-sm text-base-content/70"}
        "Nothing here yet — search above to add cards."])]))

(defn deck-page
  "One deck: `deck` with its headline numbers, `sections` as [key label cards]
   pairs, `short` (the printings promised past what exists), the search's
   `term` and `results`, and `include-collection` as the search was run."
  [{:keys [user deck sections short term include-collection results toast]}]
  (let [deck-id (:id deck)
        ;; The address every add returns to: this page with the search still
        ;; in it, so the same results can be used again.
        here (str "/app/deck/" deck-id
                  (when (or (seq term) include-collection)
                    (str "?" (when (seq term) (str "q=" term))
                         (when include-collection "&collection=1"))))]
    (page-shell/page
     {:title (:name deck) :user user :active-path (str "/app/deck/" deck-id) :toast toast}
     [:div {:class "space-y-6"}
      [:div
       [:h1 {:class "font-heading text-2xl font-bold tracking-tight"}
        (:name deck)
        [:span {:class "font-mono text-sm text-base-content/60 ml-2"}
         (:main-cards deck) " main"
         (when (pos? (or (:side-cards deck) 0))
           (str " · " (:side-cards deck) " side"))]]]

      [:div {:class "grid md:grid-cols-2 gap-4"}
       ;; The headline numbers, and the short-list note when there is one.
       [:div {:class "card bg-base-100 shadow p-5"}
        [:h3 {:class "font-heading text-sm font-bold uppercase tracking-wide text-base-content/70 mb-3"}
         "Deck"]
        [:div {:class "flex items-end gap-6"}
         [:div
          [:div {:class "text-xl font-bold tabular-nums"} (:main-cards deck)]
          [:div {:class "text-xs text-base-content/70"} "mainboard"]]
         [:div
          [:div {:class "text-xl font-bold tabular-nums"} (:side-cards deck)]
          [:div {:class "text-xs text-base-content/70"} "sideboard"]]
         [:div
          [:div {:class (str "text-xl font-bold tabular-nums "
                              (when (empty? short) "text-success"))}
           (views/eur (:value deck))]
          [:div {:class "text-xs text-base-content/70"}
           "value"
           (when (pos? (or (:unpriced deck) 0))
             [:span {:class "text-warning"
                     :title (str (:unpriced deck) " copies have no Cardmarket price")}
              " · " (:unpriced deck) " unpriced"])]]]
        (cond
          (seq short)
          [:p {:class "text-sm mt-3"}
           [:strong (str (count short) " card" (when (not= 1 (count short)) "s"))]
           " promised to more decks than you own playable copies of:"
           (for [c short]
             [:span {:key (:id c) :class "ml-1 whitespace-nowrap"}
              (:name c) " "
              [:span {:class "font-mono text-xs"}
               (:in-decks c) "/" (:playable-pool c)]])
           "."]

          (pos? (or (:main-cards deck) 0))
          [:p {:class "text-sm text-success mt-3"}
           "Every card here is covered by a playable copy."])]

       ;; The rename form and the delete, side by side in one card.
       [:div {:class "card bg-base-100 shadow p-5"}
        [:h3 {:class "font-heading text-sm font-bold uppercase tracking-wide text-base-content/70 mb-3"}
         "Details"]
        [:form {:method "post" :action (str "/app/deck/" deck-id)
                :class "flex flex-wrap items-center gap-2"}
         [:input {:type "text" :name "name" :value (:name deck) :required true
                  :autocomplete "off" :class "input input-sm input-bordered w-44"}]
         [:input {:type "text" :name "notes" :value (or (:notes deck) "")
                  :placeholder "Notes" :autocomplete "off"
                  :class "input input-sm input-bordered w-52"}]
         [:button {:type "submit" :class "btn btn-sm btn-primary"} "Save"]]
        ;; The confirmation is the browser's own: deleting is a form post like
        ;; any other, and the guard is a nicety, not a control.
        [:form {:method "post"
                :action (str "/app/deck/" deck-id "/delete")
                :class "flex items-center gap-3 mt-3"
                :onsubmit (str "return confirm('Delete " (:name deck)
                               "? The cards themselves are not touched.')")}
         [:button {:type "submit" :class "btn btn-sm btn-error btn-outline"}
          "Delete deck"]
         [:span {:class "text-xs text-base-content/60"}
          "Deleting a deck releases its claim on your playable copies. "
          "No holdings change."]]]]

      ;; The add-card search, folded into this page.
      [:div
       [:h2 {:class "font-heading text-lg font-bold mb-2"} "Add cards"]
       [:form {:method "get" :action (str "/app/deck/" deck-id)
               :class "flex flex-wrap items-center gap-3"}
        [:input {:type "search" :name "q" :value (or term "")
                 :autocomplete "off" :autofocus true
                 :placeholder "Search your playable cards by name…"
                 :class "input input-sm input-bordered w-72"}]
        [:label {:class "label cursor-pointer gap-2"}
         [:input {:type "checkbox" :name "collection" :value "1"
                  :class "checkbox checkbox-sm"
                  :checked (boolean include-collection)}]
         [:span {:class "label-text text-sm"} "include collection copies"]]
        [:button {:type "submit" :class "btn btn-sm btn-primary"} "Search"]]
       (when (seq term)
         (if (seq results)
           [:div {:class "vault-tablewrap overflow-x-auto rounded-box border border-base-300 mt-4"}
            [:table {:class "table table-sm whitespace-nowrap"}
             [:thead
              [:tr
               [:th {} "Name"]
               [:th {} "Set"]
               [:th {:class "text-center"} "#"]
               [:th {} "Cost"]
               [:th {} "Type"]
               [:th {:class "text-center" :title "Playable copies you own"} "Play"]
               [:th {:class "text-center" :title "Collection copies you own"} "Coll"]
               [:th {:class "text-center" :title "Copies already sleeved across all decks"} "In decks"]
               [:th {:class "text-right"} "Price"]
               [:th {} "Add"]]]
             [:tbody (map (fn [c] (result-row deck-id here c)) results)]]]
           [:p {:class "text-sm text-base-content/70 mt-4"}
            "No " (if include-collection "owned" "playable") " cards match “" term "”. "
            (when-not include-collection
              (list "Tick " [:em "include collection copies"] " to search the rest of what you own."))]))]

      ;; The two sections, main first and always shown.
      (doall
       (for [[key label cards] sections
             :when (or (seq cards) (= "main" key))]
         ^{:key key}
         (section-table deck-id here label cards)))])))
