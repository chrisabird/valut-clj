(ns vault.vault-web.views.sell
  "The sell screen: playable copies worth more than a threshold, narrowed by
   colour and rarity.

   A screen of its own rather than another filter on the set pages, because
   the question crosses every set at once: what in the play pile has quietly
   become worth more than the game it was kept for. Scoped to playable copies,
   so the collection is never offered up by accident - the same rule the deck
   search follows, for the same reason.

   The filters are a GET form, so a threshold worth returning to is a
   bookmarkable URL."
  (:require [vault.page-shell.interface :as page-shell]
            [vault.vault-web.vocabulary :as vocab]
            [vault.vault-web.views.cards :as cards]
            [vault.web_ui.interface :as views]))

(defn- chip
  "One filter chip: a checkbox that submits on change where there is
   JavaScript, and the Apply button is what makes the same form work without
   it. The chip's look follows the box, so the label wraps both - a hand-rolled
   chip, not a checkbox-field, because the chip's whole look is the label's.
   `content` is the chip's own mark - a colour pip, a rarity chip - and
   `label` the word beside it; the free-to-sell chip passes its word as both,
   since it has no separate mark."
  [name value checked content label]
  [:label {:class (str "flex items-center gap-2 px-3 py-1.5 rounded-field border text-sm cursor-pointer select-none "
                       (if checked
                         "border-primary bg-primary/10 font-medium"
                         "border-base-300 hover:bg-base-200"))}
   [:input {:type "checkbox" :name name :value value
            :checked (boolean checked)
            :class "checkbox checkbox-xs"
            :onchange "this.form.submit()"}]
   content
   label])

(defn sell-page
  "The sell screen. Every number on it says what it is counting: `subject`
   names whether the prices describe every playable copy or only the copies
   no deck has claimed, and both the shown and the whole-pile totals are on
   screen together, so a threshold can never read as an empty collection."
  [{:keys [user cards min-value colors rarities free-only totals shown-value
           capped toast next-url]}]
  (let [subject (if free-only "copies free to sell" "playable copies")
        any-set? (or (pos? (or min-value 0)) (seq colors) (seq rarities) free-only)]
    (page-shell/page
     {:title "Worth Selling" :user user :active-path "/app/sell" :toast toast}
     (views/page-header {:title "Worth Selling"
                         :subtitle (str "—" subject)})
     [:div {:class "space-y-6"}
      [:div {:class "grid md:grid-cols-2 gap-4"}
       ;; The filters.
       (views/panel {:title "Filters"}
                    [:form {:method "get" :action "/app/sell" :class "space-y-4"}
                     [:div {:class "flex items-center gap-2 flex-wrap"}
                      [:span {:class "text-xs uppercase tracking-wide text-base-content/60 w-24"} "Worth at least"]
                      [:span {:class "flex items-center gap-1"}
                       "€"
                       (views/input {:type "number" :name "min" :min "0" :step "0.5"
                                     :value (when (pos? (or min-value 0)) min-value)
                                     :placeholder "0.00"
                                     :aria-label "Minimum price per copy, in euros"
                                     :size :sm :class "w-24"})]
                      (views/button {:type "submit" :size :sm :variant :primary} "Apply")
          ;; Gated on every filter, free-only included: a bookmarked free-only
          ;; URL must still offer a way back to the whole pile.
                      (when any-set?
                        (views/button {:href "/app/sell" :size :sm :variant :ghost} "Clear"))]
                     [:div {:class "flex items-center gap-2 flex-wrap"}
                      [:span {:class "text-xs uppercase tracking-wide text-base-content/60 w-24"} "Copies"]
                      (chip "free" "1" free-only nil "Only copies free to sell")]
                     [:div {:class "flex items-center gap-2 flex-wrap"}
                      [:span {:class "text-xs uppercase tracking-wide text-base-content/60 w-24"} "Colour"]
                      (doall
                       (for [[code label] vocab/color-filters]
                         ^{:key code}
             ;; The pip's classes are the theme's own tokens, passed through
             ;; as written - not a component's business.
                         (chip "color" code (contains? (set colors) code)
                               [:span {:class (str "inline-flex items-center justify-center min-w-4 h-4 rounded-full text-[10px] font-bold px-0.5 "
                                                   (case code
                                                     "W" "bg-pip-w text-base-content"
                                                     "U" "bg-pip-u text-base-content"
                                                     "B" "bg-pip-b text-base-content"
                                                     "R" "bg-pip-r text-base-content"
                                                     "G" "bg-pip-g text-base-content"
                                                     "bg-pip text-base-content"))}
                                code]
                               label)))]
                     [:div {:class "flex items-center gap-2 flex-wrap"}
                      [:span {:class "text-xs uppercase tracking-wide text-base-content/60 w-24"} "Rarity"]
                      (doall
                       (for [rarity vocab/rarity-order]
                         ^{:key rarity}
                         (chip "rarity" rarity (contains? (set rarities) rarity)
                               (views/rarity-chip rarity) rarity)))]
                     [:p {:class "text-xs text-base-content/60"}
                      "Nothing ticked means every colour and every rarity, not none of them. "
                      "A colour matches any card containing it, so a Boros card answers to "
                      "both White and Red."]])

       ;; The value the filters are showing.
       (views/panel {:title "Value"}
                    [:div {:class "space-y-3"}
                     [:div
                      [:span {:class "text-xl font-bold text-success tabular-nums"} (views/eur shown-value)]
                      [:div {:class "text-xs text-base-content/70 mt-0.5"}
                       "shown · " (count cards)
                       (if (= 1 (count cards)) " printing" " printings")
                       (when capped
                         [:span {:class "text-warning"
                                 :title (str "Only the " (count cards) " dearest are listed")}
                          " · capped"])]]
                     [:div
                      [:span {:class "text-xl font-bold tabular-nums"} (views/eur (:value totals))]
                      [:div {:class "text-xs text-base-content/70 mt-0.5"}
                       (if free-only "everything free to sell" "whole play pile")
                       " · " (or (:cards totals) 0)
                       (if (= 1 (:cards totals)) " printing" " printings")
                       ", " (or (:copies totals) 0)
                       (if (= 1 (:copies totals)) " copy" " copies")
                       (when (pos? (or (:unpriced totals) 0))
                         [:span {:class "text-warning"
                                 :title (str (:unpriced totals) " of those copies have no Cardmarket price and are not counted here")}
                          " · " (:unpriced totals) " unpriced"])]]]
                    [:p {:class "text-xs text-base-content/60 mt-3"}
                     "Sell is what one copy would fetch — the dearer of the finishes you "
                     "hold, so a foil is never hidden behind a cheap regular. Raise is "
                     "what those copies would make together, each finish at its own price. "
                     "Free counts the copies no deck has claimed: selling past that costs "
                     "a deck a card. Cards with no published Cardmarket price cannot clear "
                     "a threshold and drop out once one is set."]
                    (when free-only
          ;; The repricing is the surprise, so it is spelled out rather than
          ;; left to be discovered: a card can leave the list on a threshold
          ;; it cleared a moment ago, and that is the filter working.
                      [:p {:class "text-xs text-base-content/60 mt-2"}
                       "Every price here now describes the copies free to sell, not the "
                       "whole pile — so a card can drop below a threshold it cleared a "
                       "moment ago. Which finish a deck holds is not recorded, so decks "
                       "are taken to sleeve regular copies first, the same assumption deck "
                       "values already make. A dear regular sleeved beside a cheap foil "
                       "therefore prices at the foil, that being the copy actually going "
                       "spare."]))]

      ;; Why the list is empty, when it is.
      (when (empty? cards)
        (cond
          (zero? (or (:cards totals) 0))
          (if free-only
            [:p {:class "text-sm text-base-content/70"}
             "Nothing is free to sell — every playable copy"
             (when (or (seq colors) (seq rarities)) " in those colours and rarities")
             " is promised to a "
             (views/link {:href "/app/decks"} "deck")
             ". "
             ;; The way back to the whole pile, keeping the other filters.
             (views/link {:href (str "/app/sell"
                                     (when (pos? (or min-value 0)) (str "?min=" min-value)))}
                         "Show every playable copy")
             " to sell one anyway."]
            [:p {:class "text-sm text-base-content/70"}
             "Nothing here to sell — no copies are set aside to play"
             (when (or (seq colors) (seq rarities)) " in those colours and rarities")
             ". Playable copies are the ones "
             (views/link {:href "/app/decks"} "decks")
             " are built from."])

          (pos? (or min-value 0))
          [:p {:class "text-sm text-base-content/70"}
           "Nothing " (if free-only "free to sell" "in the play pile")
           " is worth " (views/eur min-value) " or more a copy. The "
           (or (:cards totals) 0)
           (if (= 1 (:cards totals)) " printing" " printings")
           " that match come to " (views/eur (:value totals)) " altogether."]))

      ;; The table. `next-url` carries the whole filter URL, so the no-JS
      ;; tick saves come back to the same screen.
      (cards/card-table {:sale? true :free-only? free-only}
                        cards
                        (or next-url ""))])))