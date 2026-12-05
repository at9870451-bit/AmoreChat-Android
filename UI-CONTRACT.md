# Android UI implementation contract (internal development)
Package app.amorechat.android. Domain.kt is canonical. Native Compose Material3, Kotlin2.1.20. min26 compile35.

`AmoreViewModel(application: Application) : AndroidViewModel`; `val state: StateFlow<AppState>`.
UI functions (main-thread non-suspend unless stated):
- `updateDraft(text:String)`, `newSession()`, `selectSession(id:String)`, `renameSession(id:String,title:String)`, `pinSession(id:String)`, `deleteSession(id:String)`, `clearChats()`
- `send()`, `stop()`, `regenerate(messageId:String)`, `continueReply(messageId:String)`, `reexecute(messageId:String)`, `deleteFrom(messageId:String)`; preserve failed prefix/context, explicit user initiated requests
- `preferences(change: (Preferences)->Preferences)`; `selectModel(id:String)`; `saveModel(profile:ModelProfile,key:String)`; `deleteModel(id:String)`; `suspend discover(base:String,key:String):List<String>`
- `login(username:String,password:String,inviteCode:String="",register:Boolean=false)`; `logout()`; `refreshAccount()`; `loadHelp()`; `submitFeedback(content:String,contact:String)`; `foreground()` (only when resumed and logged in)
- `addAttachment(uri:Uri)`, `removeAttachment(id:String)`, `setAvatar(uri:Uri)`
- `prepareImport(uri:Uri)`, `commitImport()`, `dismissImport()`; `exportTo(uri:Uri)` (SAF create JSON), `dismissNotice()`
`state.notice` simple AlertDialog and dismiss, no raw backend content; `importPreview` must confirm before commit.
`current` session/null and selectedModel getters provided by AppState.
Server model ID prefix server:; local model API key always blank in editor; editing same URL+model blank retains old secret, changed target requires key.
Core screen optional guest startup (no login gate); reference iOS neutral/blue, no bottom tabs. Drawer, rounded floating composer, thought/search chips, send/stop, in-message failures/copy/select/share/continue/regenerate, conversation CRUD, settings/modal account/models/data/theme/font/help/privacy. Native selection system clipboard only on user click.
Foreground `vm.foreground` in Lifecycle resume; never server bypass. Manual CDN WebView opens the selected HTTPS origin’s `/api/v1/public/health` only by explicit in-app action; no bypass/captcha solver, no auth headers/JS bridge/files access, disable third-party cookies; `guard/guarddata` handoff done by network layer CookieManager. Anonymous health GETs select the backend before API calls. Never open the WebView automatically or capture login/password or token. Always HTTPS exact origin, external links only explicit system intents.
Capabilities not implemented must be disclosed not fake controls. Android background generation not guaranteed; cancel actual network on App clearing/explicit stop, process death recovers stored partial as interrupted.
