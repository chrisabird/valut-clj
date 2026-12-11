(ns vault.web_ui.views.actions
  "Buttons and links, drawn as DaisyUI's `btn`."
  (:require [clojure.string :as str]))

(defn- button-sizes [size]
  (case size
    :form "w-full"
    :row  "btn-xs"
    nil))

(defn- button-colour
  [{:keys [variant destructive]}]
  (cond
    destructive "btn-error"
    (= :primary variant) "btn-primary"
    (= :link variant) "btn-link btn-ghost"
    (= :ghost variant) "btn-ghost"
    :else nil))

(defn button-attrs
  "The attrs of a `button` or a link from its `opts`."
  [{:keys [size disabled href class icon] :as opts}]
  (let [link?   (some? href)
        classes (->> ["btn" (button-sizes size) (button-colour opts)
                      (when icon "btn-square")
                      (when (and link? disabled) "btn-disabled") class]
                     (remove nil?)
                     (str/join " "))
        attrs   (assoc (dissoc opts :variant :size :icon :destructive :disabled)
                       :class classes)]
    (cond
      (not disabled) attrs
      link?          (-> attrs (dissoc :href) (assoc :aria-disabled "true"))
      :else          (assoc attrs :disabled true))))

(defn button
  "A button or a link. `:variant` is `:primary`, `:secondary` (the default),
   `:link` or `:ghost`. `:href` draws a link. `:destructive` and `:disabled`
   set states. `content` is the label or markup inside."
  [opts & content]
  (let [tag (if (:href opts) :a :button)]
    (into [tag (button-attrs opts)]
          (remove nil?)
          content)))