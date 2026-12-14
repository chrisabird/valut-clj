(ns vault.web.handlers.dashboard
  "The root redirect and the dashboard: the landing page of a signed-in
   session, and the card that counts what needs a person."
  (:require [ring.util.response :as resp]
            [vault.notes-web.interface :as notes]
            [vault.page-shell.interface :as page-shell]
            [vault.web-request.interface :as web-request]
            [vault.web_ui.interface :as views]))

(defn root-handler
  "Sends a signed-in visitor to the dashboard, and anyone else to sign in."
  [request]
  (resp/redirect (if (web-request/session-user request) "/dashboard" "/sign-in")))

(defn dashboard-handler [db]
  (fn [request]
    (let [notes (notes/list-notes db)]
      (web-request/html
       (page-shell/page
        {:title "Dashboard"
         :user  (web-request/session-user request)
         :active-path "/dashboard"}
        (views/page-header {:title "Dashboard"
                            :subtitle "What is happening in your vault."})
        (views/card {:title "Notes"
                     :subtitle (str (count notes) " note" (when (not= 1 (count notes)) "s"))
                     :action {:label "New note" :href "/app/notes/new"}}
         (if (seq notes)
           (views/table
            {:columns [{:label "Title"} {:label "Created"}]
             :rows    (map (fn [note]
                             (views/table-row {}
                              (views/cell {}
                               [:a {:href (str "/app/note/" (:note/id note) "/edit")}
                                (:note/title note)])
                              (views/cell {:muted? true} (str (:note/created_at note)))))
                           (take 5 notes))
             :label   "Recent notes"
             :scroll? true})
           (views/empty-state {:title        "No notes yet"
                               :description  "Write your first note."
                               :action-label "New note"
                               :action-url   "/app/notes/new"}))))))))