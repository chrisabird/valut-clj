(ns vault.vault-web.views.cards
  "The shared card table: one printing per row, its four counts editable
   inline, and the per-row save form the no-JavaScript path posts.

   The original's macro of the same name (templates/_cards.html), ported. Its
   two rules survive the port:

   - A `<form>` is not valid inside a `<tr>` - a browser hoists it out of the
     table and the inputs stop submitting - so each row's form is declared
     after the table and its controls bind to it by the HTML5 `form`
     attribute. The row's Save button posts the same way.
   - A collection copy is a tick and a playable copy is a count, because a
     collection holds one of each card in each finish while a deck can want
     four. A tick is followed by a hidden 0 under the same name: a clear
     checkbox submits nothing, and a field the request omits keeps the value
     already stored, so on the no-JS path an untick would spring straight
     back. The hidden 0 must come second - the browser submits controls in
     document order and the route reads the first value, so a ticked box's 1
     wins and a clear one falls through to the 0.

   The counts, grades and the `data-card-id` attribute are also what the tick
   script (public/js/vault.js) saves on; the script is the progressive
   enhancement, and everything here works without it. Two hooks it reads are
   spelled out here because they are contracts, not styling: the grade select
   carries `gradebox` beside the script's field names, and the owned and value
   cells carry `vault-owned-total` / `vault-value` for the script to write the
   API's answer into. The Save button and its header carry `rowsave` and
   `rowsave-head`, which the stylesheet hides once the `js` class is set."
  (:require [clojure.string :as str]
            [vault.db.queries :as q]
            [vault.web_ui.interface :as views]))

(def ^:private tick-fields
  "The collection axis: a tick per finish, with the label the control reads."
  [["collection" "Coll"]
   ["collection_foil" "Coll ✦"]])

(def ^:private count-fields
  "The playable axis: a count per finish."
  [["playable" "Play"]
   ["playable_foil" "Play ✦"]])

(defn- tick-cell
  "One collection finish: the tick, its hidden 0, and the grade select that
   follows it in the same cell - one cell, one holding. Codes only: the card
   page spells the grades out, and here there are 250 rows of them. Rendered
   enabled whatever the tick says - without JavaScript the row is ticked and
   graded in one submit, and the script disables the ones with no copy to
   describe, which it can only do after the tick."
  [field label card]
  (let [condition (get q/condition-columns (keyword field))
        grade     (get card condition)
        foil?     (str/includes? field "foil")]
    [:td {:class (str "text-center vault-tickcell" (when foil? " vault-foilcol"))}
     [:div {:class "flex items-center justify-center gap-1"}
      [:input {:type       "checkbox"
               :class      "tickbox checkbox checkbox-sm"
               :name       field
               :value      "1"
               :data-role  field
               :form       (str "f-" (:id card))
               :aria-label (str label " - " (:name card))
               :checked    (pos? (or (get card (keyword field)) 0))}]
      [:input {:type "hidden" :name field :value "0" :form (str "f-" (:id card))}]
      ;; `gradebox` is the script's hook for "a control that saves with its
      ;; row"; the select is enabled whatever the tick says, for the reason in
      ;; the docstring above.
      [:select {:name       (name condition)
                :class      "select select-xs w-16 gradebox"
                :form       (str "f-" (:id card))
                :aria-label (str "Condition, " label " - " (:name card))
                :title      (get q/condition-labels grade "Ungraded")}
       [:option {:value ""} "-"]
       (for [code q/conditions]
         [:option (cond-> {:value code}
                    (= code grade) (assoc :selected true))
          code])]]]))

(defn- count-cell
  "One playable finish: a number input."
  [field label card]
  [:td {:class (str "text-center" (when (str/includes? field "foil") " vault-foilcol"))}
   [:input {:type     "number"
            :class    "input input-xs w-16 text-center"
            :name     field
            :min      "0"
            :step     "1"
            :form     (str "f-" (:id card))
            :value    (or (get card (keyword field)) 0)
            :aria-label (str label " — " (:name card))}]])

(defn- row
  "One printing's row. `opts` carries the screen: `:show-set?`,
   `:show-useful?`, `:sale?`, `:free-only?`. The row posts back through
   `card-table`'s per-row forms, so it takes nothing but the card."
  [opts card]
  (let [collected (+ (or (:collection card) 0) (or (:collection-foil card) 0))
        played    (+ (or (:playable card) 0) (or (:playable-foil card) 0))
        owned     (+ collected played)
        row-class (cond (pos? collected) "vault-row-collected"
                        (pos? played)    "vault-row-playonly")]
    (views/table-row {:attrs {:data-card-id (:id card)
                              :class row-class}}
      ;; Collector number.
      (views/cell {:mono? true :muted? true} (:collector-number card))
      ;; Name, linking to the card page and carrying the image for the hover
      ;; preview to read.
      (views/cell {}
        [:a {:href (str "/app/card/" (:id card))
             :data-image (or (:image-url card) "")}
         (:name card)])
      (when (:show-set? opts)
        (views/cell {}
          [:a {:href (str "/app/set/" (:set-code card))}
           (str/upper-case (:set-code card))]))
      ;; Cost, type and rarity.
      (views/cell {} (views/mana (:mana-cost card)))
      (views/cell {:muted? true} (or (:type-line card) ""))
      (views/cell {:align :center}
        (if (seq (:colors card)) (:colors card) "—"))
      (views/cell {:align :center}
        (views/rarity-chip (or (:rarity card) "")))
      (when (:show-useful? opts)
        ;; An em dash, not x0: the rarity could not be ranked or the card has
        ;; no price, and "no opinion" is a different answer from
        ;; "unremarkable".
        (views/cell {:align :end}
          (if-let [mult (:useful-mult card)]
            [:span (when (:useful card) {:class "text-success font-semibold"})
             (if (< mult 10)
               (format "×%.1f" mult)
               (str "×" (Math/round (double mult))))]
            "—")))
      (views/cell {:align :end} (views/eur (:price-eur card)))
      (views/cell {:align :end} (views/eur (:price-eur-foil card)))
      ;; The owned total the tick script writes into after a save. The class is
      ;; the script's selector, not decoration.
      (views/cell {:align :center}
        [:span {:class "vault-owned-total font-semibold text-success"}
         (when (pos? owned) owned)])
      ;; A map, not a mapcat or a doseq. Each of these functions returns ONE
      ;; hiccup vector, so a mapcat would destructure it into its own elements
      ;; - `:td`, the attrs map, the children - and hiccup would print that
      ;; flattened tail as literal text (`td{:class ...}`) before the cells.
      ;; A doseq would evaluate to nil, and table-row's (remove nil?) would
      ;; drop the cells outright. A map returns each cell vector whole, as a
      ;; sequence of forms.
      (map (fn [[field label]] (tick-cell field label card)) tick-fields)
      (map (fn [[field label]] (count-cell field label card)) count-fields)
      (when (:sale? opts)
        ;; Both prices change subject with the free-only filter, so both say
        ;; which copies they are counting rather than leaving a reader to work
        ;; out on their own that a number moved.
        (views/cell {:align :end} (views/eur (:sell-unit card)))
        ;; Its own class, not the value cell's: the tick script writes the
        ;; saved row's value into the first `.vault-value`, and sharing the
        ;; class would paint the whole holding's worth into the Raise column.
        (views/cell {:align :end}
          [:span {:class "vault-sellvalue"}
           [:span {:class "vault-value"} (views/eur (:sell-value card))]
           (when-let [unpriced (:sell-unpriced card)]
             [:span {:class "text-warning ml-1" :title (str unpriced " copies have no price")} "*"])])
        ;; Counted by the query, not worked out again here: "free" is a rule
        ;; about finishes as well as copies. Zero does not forbid a sale - it
        ;; says the sale costs a deck a card.
        (views/cell {:align :center}
          [:span {:class (if (pos? (or (:free-copies card) 0)) "text-success" "text-warning")
                  :title (str (or (:in-decks card) 0) " of " (or (:playable-pool card) 0) " promised to decks")}
           (or (:free-copies card) 0)]))
      ;; The holding's worth, blank when there are no copies. The tick script
      ;; writes the API's `value_text` into this cell, which is why the cell -
      ;; not the row - carries the class.
      (views/cell {:align :end}
        [:span {:class "vault-value"}
         (when (pos? owned) (views/eur (:value card)))])
      ;; The no-JS save button: rendered for everyone, hidden by the stylesheet
      ;; once the script is running, where every control saves on its own.
      [:td {:class "rowsave"}
       [:button {:type  "submit"
                 :class "btn btn-xs btn-ghost"
                 :form  (str "f-" (:id card))}
        "Save"]])))

(defn card-table
  "The card table for `cards`, posting back to `next-url`.

   `opts`: `:show-set?` (the Set column), `:show-useful?` (the vs-med column,
   the set page's ranking), `:sale?` and `:free-only?` (the sell screen's
   three columns, and which subject they describe)."
  [opts cards next-url]
  [:div {:class "space-y-4"}
   ;; The wide table scrolls inside its own panel rather than pushing the page
   ;; sideways. The scrolling lives on this wrapper, not on the table: setting
   ;; `display: block` on a `<table>` drops table layout, so thead and tbody
   ;; stop sharing column widths and the columns visibly misalign. Scrolling
   ;; the wrapper also gives the sticky header a scroll container to stick to.
   [:div {:class "vault-tablewrap overflow-x-auto max-h-[calc(100vh-250px)] min-h-45 rounded-box border border-base-300"}
    [:table {:class "table table-sm vault-cards-table whitespace-nowrap"}
     [:thead
      [:tr
       [:th {} "#"]
       [:th {} "Name"]
       (when (:show-set? opts) [:th {} "Set"])
       [:th {} "Cost"]
       [:th {} "Type"]
       [:th {:class "text-center"} "Colour"]
       [:th {:class "text-center"} "Rarity"]
       (when (:show-useful? opts)
         [:th {:class "text-right" :title "Price as a multiple of the median for this rarity in this set"} "vs med"])
       [:th {:class "text-right"} "Price"]
       [:th {:class "text-right"} "Foil"]
       [:th {:class "text-center" :title "Total copies owned"} "Owned"]
       [:th {:class "text-center" :title "Collected, regular — one per card, with its Cardmarket grade"} "Coll"]
       [:th {:class "text-center vault-foilcol" :title "Collected, foil — one per card, with its Cardmarket grade"} "Coll ✦"]
       [:th {:class "text-center" :title "Playable copies, regular"} "Play"]
       [:th {:class "text-center vault-foilcol" :title "Playable copies, foil"} "Play ✦"]
       (when (:sale? opts)
         ;; A list, not a vector: hiccup reads a vector as one malformed
         ;; element, so the three sibling cells must be a sequence of forms.
         (list
          [:th {:class "text-right"
                :title (str "What one copy would fetch: the dearer finish among the "
                            (if (:free-only? opts) "copies free to sell" "copies you hold playable"))}
           "Sell"]
          [:th {:class "text-right"
                :title (str "What " (if (:free-only? opts) "the copies no deck has claimed" "every playable copy") " would raise together")}
           "Raise"]
          [:th {:class "text-center" :title "Playable copies not promised to a deck"} "Free"]))
       [:th {:class "text-right"} "Value"]
       ;; The Save button's own header, hidden with the button once the script
       ;; is running - the column would otherwise leave an empty gap.
       [:th {:class "rowsave-head"}]]]
     [:tbody
      (if (seq cards)
        ;; A map, not a mapv: hiccup reads a vector of element vectors as one
        ;; malformed element, a sequence of forms as content it flattens.
        (map (fn [card] (row opts card)) cards)
        ;; The empty table's one row, as a list for the same reason.
        (list [:tr [:td {:colspan 20 :class "text-center text-base-content/60 py-8"} "No cards."]]))]]]
   ;; One form per row, after the table: a form inside a tr is hoisted out by
   ;; the browser and its inputs stop submitting.
   (for [card cards]
     [:form {:id (str "f-" (:id card))
             :method "post"
             :action (str "/app/card/" (:id card) "/holding")
             :hidden true}
      ;; Only when there is somewhere to come back to: an empty `next` would
      ;; send the save to the site's root instead of the page it was made
      ;; from, and the route's own fallback is the safer default.
      (when (and (string? next-url) (not (str/blank? next-url)))
        [:input {:type "hidden" :name "next" :value next-url}])])])
