(ns vault.vault-web.views.card
  "One printing's page: the art, its details and prices, the four-count form
   with its grades and notes, and the decks holding it.

   The one place a grade is spelled out - the set page's table cells show the
   code alone. The tick and its hidden 0 follow the card table's rule: a clear
   checkbox submits nothing, and the hidden 0 second in document order is what
   makes an untick actually save on the no-JavaScript path."
  (:require [clojure.string :as str]
            [vault.db.queries :as q]
            [vault.page-shell.interface :as page-shell]
            [vault.web_ui.interface :as views]))

(defn card-page
  "The card page: `card`, its `notes`, and the `decks` holding it."
  [{:keys [user card notes decks]}]
  (page-shell/page
   {:title (:name card) :user user :active-path (str "/app/card/" (:id card))}
   [:div {:class "grid md:grid-cols-[300px_1fr] gap-8"}
    ;; The art.
    [:div
     (when-let [art (:image-url card)]
       [:img {:src art :alt (:name card) :class "rounded-box w-full"}])]
    [:div {:class "space-y-6"}
     [:div
      [:h1 {:class "font-heading text-2xl font-bold tracking-tight"} (:name card)]
      [:p {:class "text-sm text-base-content/70 mt-1"}
       (views/link {:href (str "/app/set/" (:set-code card))} (:set-name card))
       " · #" (:collector-number card) " · " (:rarity card)]
      [:p {:class "mt-2"}
       (views/mana (:mana-cost card))
       [:span {:class "text-sm text-base-content/70 ml-2"} (:type-line card)]]
      [:p {:class "text-sm mt-2"}
       "Cardmarket: regular " [:strong (views/eur (:price-eur card))]
       ", foil " [:strong (views/eur (:price-eur-foil card))]
       (when-let [cmid (:cardmarket-id card)]
         [:span
          " · "
          (views/link {:href (str "https://www.cardmarket.com/en/Magic/Products/Singles?idProduct=" cmid)
                       :target "_blank" :rel "noopener"}
            "View on Cardmarket")])]]

     ;; The four counts, the grades, and the notes.
     [:div
      [:h2 {:class "font-heading text-lg font-bold mb-3"} "Your copies"]
      [:form {:method "post" :action (str "/app/card/" (:id card) "/holding")}
       [:input {:type "hidden" :name "next" :value (str "/app/card/" (:id card))}]
       (views/scroll-panel {}
        [:table {:class "table table-sm"}
         [:thead
          [:tr [:th {} ""] [:th {} "Regular"] [:th {:class "vault-foilcol"} "Foil"]]]
         [:tbody
          [:tr
           [:th {} "Collection"]
           ;; The tick, its hidden 0, and the grade - the same control pair as
           ;; the card table, through the library: `views/tick-pair` owns the
           ;; `tickbox checkbox checkbox-sm` classes and the checkbox-before-
           ;; hidden-0 document order, which are the no-JS contract.
           (doall
            (for [[field condition label] [["collection" :condition "regular"]
                                           ["collection-foil" :condition-foil "foil"]]]
              ^{:key field}
              [:td {:class (str "align-top" (when (= field "collection-foil") " vault-foilcol"))}
               [:div {:class "flex items-center gap-2"}
                (into [:div {:class "contents"}]
                      (views/tick-pair {:name field
                                        :label (str "Collection, " label)
                                        :checked (pos? (or (get card (keyword field)) 0))}))
                [:select {:name (name condition)
                          :class "select select-sm w-44"
                          :aria-label (str "Condition, " label)}
                 [:option {:value ""} "- ungraded"]
                 (doall
                  (for [code q/conditions]
                    ^{:key code}
                    [:option (cond-> {:value code}
                               (= code (get card condition)) (assoc :selected true))
                     (str code " · " (get q/condition-labels code))]))]]]))]
          [:tr
           [:th {} "Playable"]
           (doall
            (for [field ["playable" "playable-foil"]]
              ^{:key field}
              [:td {:class (when (= field "playable-foil") "vault-foilcol")}
               (views/input {:type "number" :name field :min "0"
                             :size :sm :class "w-24"
                             :value (or (get card (keyword field)) 0)})]))]]])
       [:div {:class "mt-4"}
        [:label {:class "label"} "Notes"]
        (views/input {:type "text" :name "notes" :value (or notes "")
                      :placeholder "condition, language, which deck…"
                      :size :sm :class "max-w-md"})]
       [:div {:class "mt-4"}
        (views/button {:type "submit" :variant :primary} "Save")]]]

     ;; The decks holding this printing.
     (when (seq decks)
       [:div
        [:h2 {:class "font-heading text-lg font-bold mb-3"} "In decks"]
        [:ul {:class "space-y-1"}
         (for [d decks]
           ^{:key (str (:id d) "-" (:section d))}
           [:li {}
            (views/link {:href (str "/app/deck/" (:id d))} (:name d))
            [:span {:class "text-xs text-base-content/60 ml-2"}
             (:quantity d) "× " (if (= "side" (:section d)) "sideboard" "mainboard")]])]])

     ;; The etched note, when this printing comes in etched foil.
     (when (str/includes? (or (:finishes card) "") "etched")
       [:p {:class "text-sm text-base-content/70"}
        "This printing comes in etched foil. Etched copies are counted as foil; Scryfall publishes no separate etched price in EUR."])]]))
