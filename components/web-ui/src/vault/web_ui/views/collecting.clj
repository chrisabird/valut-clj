(ns vault.web_ui.views.collecting
  "The collecting vocabulary a card screen renders with: mana pips, Cardmarket
   money, and a set's completion bar. Ported from the original's template
   filters (`eur`, `mana`) and its progress bar, kept here rather than in each
   page because the card table, the card page, the sell screen and the decks
   all read through it."
  (:require [clojure.string :as str]))

(def ^:private pip-base
  "The shared pip shape: a small round chip. The colour comes from the token
   the symbol's own text picks."
  "inline-flex items-center justify-center min-w-4 h-4 rounded-full text-[10px] font-bold mr-0.5 px-0.5 align-middle")

(defn- emit-symbol
  "One closed `{...}` symbol as its pip span: the class is the symbol's own
   text, lower-cased with any split marker dropped, so `{2}/2` is still the
   hybrid pip `2`. A symbol outside the known colours takes the neutral pip."
  [symbol]
  [:span {:class (str pip-base " "
                      (case (str/lower-case (str/replace symbol "/" ""))
                        "w" "bg-pip-w text-base-content"
                        "u" "bg-pip-u text-base-content"
                        "b" "bg-pip-b text-base-content"
                        "r" "bg-pip-r text-base-content"
                        "g" "bg-pip-g text-base-content"
                        "bg-pip text-base-content"))}
   symbol])

(defn mana
  "One mana cost as compact pips: `'{2}{U}{U}'` becomes two spans, the number
   and the blue. A cost splits across two faces with `'//'`, and a split cost
   is rendered as the two sides in sequence with the separator between them -
   which face is which is not something the stored string can say.

   Every pip's class is derived from its own text and every span of text is
   escaped, so nothing a cost contains can become markup; a cost outside the
   `{...}` shape (Scryfall publishes some) passes through as plain text.
   Returns a Hiccup fragment, or nil for a nil or blank cost."
  [cost]
  (when (seq cost)
    ;; The result is a list, not a vector: hiccup reads a vector of element
    ;; vectors as one malformed element and refuses to render it, while a
    ;; sequence of forms is content it flattens. The loop accumulates into a
    ;; transient vector for speed and the result is converted once, here.
    (loop [[ch & more] (seq cost)
           inside?     false
           symbol      (transient [])
           out         (transient [])]
      (cond
        (nil? ch)
        ;; Whatever is left open at the end was never closed: its text was a
        ;; cost fragment, not a symbol, and renders as plain text.
        (let [tail (let [s (persistent! symbol)]
                     (when (seq s) (str/join s)))]
          (apply list (persistent! (if tail (conj! out tail) out))))

        (= ch \{)
        (recur more true (transient []) out)

        (= ch \})
        ;; A closed symbol: emit its pip, then continue outside any symbol.
        ;; The pip's class is its own text, lower-cased with any split marker
        ;; dropped, so `{2}/2` is still the hybrid pip `2`.
        (recur more
               false
               (transient [])
               (conj! out (emit-symbol (str/join (persistent! symbol)))))

        inside?
        (recur more true (conj! symbol ch) out)

        ;; A slash outside any symbol is the split-face separator of a two-faced
        ;; cost; the original renders it as spaced `//`. Any other plain
        ;; character outside a symbol is dropped, as the original's loop drops
        ;; it - but the loop must still continue, so this recurs without
        ;; emitting.
        (= ch \/)
        (recur more false (transient []) (conj! out " // "))

        :else
        (recur more inside? symbol out)))))

(defn eur
  "Money, with an explicit em dash for 'no published price', so a missing
   Cardmarket price never reads as free. The grouping is the original's:
   thousands separated, exactly two decimals - `1234.5` reads `€1,234.50`."
  [value]
  (if (nil? value)
    "—"
    (let [s             (str (Math/abs (double value)))
          [whole cents] (str/split s #"\.")
          ;; Group the integer part in threes from the right, the way the
          ;; original's `:,` format does: reverse the digits, chunk in threes,
          ;; reverse each chunk's digits and the chunk order back, then join
          ;; the chunks with commas.
          grouped       (str/join "," (map #(str/join (reverse %))
                                           (reverse (partition-all 3 (reverse (seq whole))))))
          cents         (str (or cents "") "00")]
      (str (when (neg? (double value)) "-")
           "€" grouped "." (subs cents 0 2)))))

(def ^:private rarity-initial
  "One letter standing for a rarity, for the small rarity chip. The chip's
   colour carries the meaning; the letter is the reading without the colour."
  {:common   "C"
   :uncommon "U"
   :rare     "R"
   :mythic   "M"
   :special  "S"
   :bonus    "B"})

(defn rarity-chip
  "A rarity as a small coloured chip: one letter, coloured by `rarity`, with
   the word as its tooltip. A rarity outside the vocabulary keeps its own
   first letter rather than vanishing - an unknown rarity is still a rarity."
  [rarity]
  (when (seq rarity)
    [:span {:class (str "inline-flex items-center justify-center w-4 h-4 rounded-[3px] text-[10px] font-bold text-white "
                        (case rarity
                          "common"   "bg-rar-common"
                          "uncommon" "bg-rar-uncommon"
                          "rare"     "bg-rar-rare"
                          "mythic"   "bg-rar-mythic"
                          "special"  "bg-rar-special"
                          "bonus"    "bg-rar-bonus"
                          "bg-neutral"))
            :title rarity}
     (or (rarity-initial (keyword rarity))
         (str/upper-case (str (first rarity))))]))

(defn progress-bar
  "A set's completion: the owned over the total printings, as a bar and its
   percentage. nil when there is no total to measure against - a set with no
   printings here has nothing to complete."
  [owned total]
  (when (pos? (or total 0))
    (let [pct (min 100.0 (* 100.0 (/ (or owned 0) (or total 0))))]
      [:div {:class "flex items-center gap-2 min-w-24"}
       [:div {:class "flex-1 h-1.5 bg-base-300 rounded-full overflow-hidden"}
        [:div {:class "h-full bg-primary rounded-full"
               :style {:width (format "%.1f%%" pct)}}]]
       [:span {:class "text-xs tabular-nums text-base-content/70"}
        (format "%.1f%%" pct)]])))
