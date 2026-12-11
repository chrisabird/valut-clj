(ns vault.web_ui.views.forms
  "Form fields, in DaisyUI's `label` + `input` shape. Every field takes a
   `:name`, and `:value` pre-fills it - a re-render after a refused write
   keeps what the person typed.")

(defn field
  "A labelled field. `:label` is the word above it, `:hint` the sentence under
   it, `:error` the sentence in its error colour. `input` is the control's
   attrs merged with `:name`, `:value` and `:class`."
  [{:keys [label hint error name value type placeholder required?]} input-attrs & content]
  [:div {:class "form-control w-full"}
   (when label
     [:label {:class "label py-1"}
      [:span {:class "label-text"}
       label
       (when required? [:span {:class "text-error ml-0.5"} "*"])]])
   [:input (cond-> (merge {:type (or type "text")
                           :name name
                           :class (str "input input-bordered w-full"
                                       (when error " input-error"))}
                          input-attrs)
             (some? value) (assoc :value value)
             placeholder   (assoc :placeholder placeholder)
             required?     (assoc :required true))]
   (when error
     [:label {:class "label-text-alt text-error"} error])
   (when hint
     [:label {:class "label-text-alt text-base-content/70"} hint])
   (when (seq content)
     [:div {:class "mt-1"}
      (into [:<>] content)])])

(defn text-field
  "A one-line field."
  [opts]
  (field opts {}))

(defn textarea-field
  "A multi-line field: `:rows` sets its height, `:value` its content."
  [{:keys [rows] :as opts}]
  [:div {:class "form-control w-full"}
   (when (:label opts)
     [:label {:class "label py-1"}
      [:span {:class "label-text"} (:label opts)]])
   ;; A textarea's text is its element's content, not an attribute, so the
   ;; value is a child of the vector, not an attribute of it. `h/html` escapes
   ;; it, so a body cannot inject markup.
   ;;
   ;; The `when` is `into`'s second argument, outside the element vector. Put
   ;; it inside and its own vector becomes the child, which hiccup renders as a
   ;; tag: `<First line></First line>`.
   (into [:textarea (cond-> {:name  (:name opts)
                             :rows  (or rows 4)
                             :class (str "textarea textarea-bordered w-full"
                                         (when (:error opts) " textarea-error"))})]
         (when (some? (:value opts))
           [(str (:value opts))]))
   (when (:error opts)
     [:label {:class "label-text-alt text-error"} (:error opts)])
   (when (:hint opts)
     [:label {:class "label-text-alt text-base-content/70"} (:hint opts)])])

(defn select-field
  "A select field. `:options` is a sequence of `[value label]` pairs, or of
   bare values; `:value` selects one."
  [{:keys [label name options value error hint]}]
  [:div {:class "form-control w-full"}
   (when label
     [:label {:class "label py-1"}
      [:span {:class "label-text"} label]])
   [:select {:name name
             :class (str "select select-bordered w-full"
                         (when error " select-error"))}
    (for [option options]
      (let [[v l] (if (vector? option) option [option option])]
        [:option (cond-> {:value v} (= v value) (assoc :selected true)) l]))]
   (when error
     [:label {:class "label-text-alt text-error"} error])
   (when hint
     [:label {:class "label-text-alt text-base-content/70"} hint])])

(defn form-actions
  "A form's submit row: its submit button and a cancel link."
  ([label] (form-actions {} label))
  ([{:keys [cancel-label cancel-href secondary-label secondary-href]} label]
   [:div {:class "flex items-center gap-3 pt-2"}
    [:button {:type "submit" :class "btn btn-primary"} label]
    (when secondary-label
      [:a {:href secondary-href :class "btn btn-ghost"} secondary-label])
    (when cancel-label
      [:a {:href cancel-href :class "btn btn-ghost"} cancel-label])]))