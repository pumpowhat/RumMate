# Android techniques by feature

The Android app is graded against the CSC13009 course content, plus at least one of the course's extended topics. The backend is not graded against the course. This file says which technique each Android screen uses, so every task, issue and PR stays inside that scope. Write each Android task issue from the feature's row below.

Scope check for anything new: you can say what it does, which lesson or extended topic it comes from, and you can fix the code yourself.

## Shared stack (every screen)

| Need | Use | Course basis |
| --- | --- | --- |
| UI | Jetpack Compose + Material 3, following the [UI design](https://claude.ai/artifact/6UMCUNp1tXNCPswxtWTKMw#page-dcb81aee8d83) and the shared components in `ui/components` | W05 Compose |
| Screen state | `@HiltViewModel` class, obtained with `hiltViewModel()`. Form input in `rememberSaveable` so it survives rotation | W05 state, ViewModel; extended: DI |
| Data access | Repository class with an `@Inject` constructor that calls a Retrofit interface with `suspend` functions through `ApiCall` / `ApiResult` | W06–W07 Retrofit; extended: DI, Coroutine + Flow |
| Async work | `viewModelScope.launch`; streams as `Flow` / `StateFlow`, collected in Compose | Extended: Coroutine + Flow |
| Navigation | Navigation Compose with the type-safe routes in `ui/navigation/RmRoutes.kt` | W05; extended: Navigation component |
| Lists | `LazyColumn` / `LazyVerticalGrid`, with loading, empty and error states | W05 |
| Delete or other destructive action | `AlertDialog` confirmation | W03, W05 |
| Dates and times | Material 3 `DatePicker` / `DateRangePicker` / `TimePicker` | W03 |
| Take or pick a photo | Activity Result contracts `TakePicture` / `PickVisualMedia` (system camera and photo picker) | Intents: open a system app and get a result |
| Upload a photo | Retrofit `@Multipart` to `POST /files`, then send the returned `fileId` | W07 Retrofit |
| Show an image | Coil `AsyncImage` | W05 Coil |
| Small settings and session tokens | DataStore Preferences (already in `core/`); do not add SharedPreferences next to it | W03 preferences; extended: Flow |
| Local cache | Room (Entity, DAO, Database) | W06–W07 local DB |
| Push notifications | FCM `FirebaseMessagingService` (data messages) + one `NotificationChannel` per tab + `PendingIntent` to the screen; `POST_NOTIFICATIONS` asked with `ActivityResultContracts.RequestPermission`. Code in `feature/notification/` | W08 |
| Unread counts and the notification list | Material 3 `BadgedBox` on the bottom-bar tabs and the top-bar bell, reloaded from `GET /rooms/{roomId}/badges` on socket and push events; the list screen is a `LazyColumn` over `GET /me/notifications` | W05; extended: Coroutine + Flow |
| Strings | `res/values/*_strings.xml`, Vietnamese UI text | W03 resources |

The backend owns all business logic: split totals, balances, minimum transfers, tiered utility prices, chore rotation, OCR and receipt parsing. The app sends input and shows what the server returns.

## Do not use

| Avoid | Use instead |
| --- | --- |
| ML Kit (text recognition or barcode), CameraX, in-app QR scanning | OCR on the server; QR invites as a deep link opened from the phone's own camera (F3) |
| A "use case" / domain layer, extra Gradle modules | Screen → ViewModel → Repository |
| Passing repositories down through composable parameters, `viewModel(factory = …)` | `hiltViewModel()` |
| LiveData, RxJava | `Flow` / `StateFlow` |
| XML layouts, Fragments, RecyclerView | Compose (one UI system only) |
| Firebase Auth / Realtime Database / Cloud Storage | Our REST API (FCM is used only to deliver pushes) |
| Paging 3, WorkManager, AlarmManager | Plain paged REST calls; reminders come from server jobs as FCM pushes |
| Gson | kotlinx.serialization |
| Computing money results on the phone | Server endpoints (e.g. split preview) |

Already in the code and kept, outside the core lessons: the token refresh in `core/auth/TokenAuthenticator.kt` (explained as the *Thread* extended topic: `synchronized`), Credential Manager for Google sign-in, and edge-to-edge insets. Planned and kept: the Socket.IO client for realtime events (receive only, all writes go through REST) and MPAndroidChart for F19 charts, shown in Compose through `AndroidView`.

## Extended topics applied

| Topic | Where |
| --- | --- |
| Dependency Injection (Hilt) | `RoomMateApp`, `core/di/NetworkModule.kt`, every `@HiltViewModel` and repository |
| Kotlin Coroutine + Flow | Repositories, ViewModels, `TokenStore`, realtime events as `Flow` |
| Navigation component | `RmNavHost`, `RoomShell`, deep links (F3) |
| Java/Kotlin Thread | `TokenAuthenticator` |
| Printing and custom document printing | F19 PDF export |
| Tabs | F24 inventory |
| Biometric authentication (optional) | F17 confirm a payment |

## Per feature

| Feature | Owner | Android techniques, on top of the shared stack |
| --- | --- | --- |
| F1 Authentication | Nhật | Done: forms with validation, Credential Manager + Google ID token sent to `POST /auth/google`, tokens in `TokenStore`; profile & settings screen (`GET /me`, theme in DataStore, bank account link) opened from the top-bar avatar, edit profile form (`PATCH /me`, avatar picked via `PickVisualMedia`, uploaded `@Multipart` to `POST /files`, displayed with Coil `AsyncImage`), sign-out via `POST /auth/logout` + `TokenStore.clear()` behind an `AlertDialog`; forgot password screen (email, then the emailed code and a new password; the step survives process death in `SavedStateHandle`), a code step that ends sign-up (`rememberSaveable` keeps it through process death, the password is never saved), email verification in a `ModalBottomSheet` on the profile for older accounts |
| F2 Rooms | Khang | Done: room picker, create/edit form, archive `AlertDialog`. Move `RoomEditorModel` and `RoomArchiveModel` to `@HiltViewModel` |
| F3 Invite and approve | Khang | Show the invite QR as an image from the server (Coil); it encodes `roommate://join?code=…`. Share the link or code with an `ACTION_SEND` Intent. `intent-filter` in `AndroidManifest.xml` + Navigation Compose `deepLinks` open the join screen. Manual code entry as a fallback. Join request list with approve/reject. No in-app scanner |
| F4 Permissions | Khang | Permission matrix with `Switch`/`Checkbox`, remove member and transfer ownership behind `AlertDialog`, history list |
| F5 Stay calendar | Nghĩa | Done: month grid with `LazyVerticalGrid`, absence form in a `ModalBottomSheet` with `DateRangePicker`, move-in `DatePickerDialog`, approve/reject `AlertDialog` |
| F6 Leave room | Nghĩa | Done: settlement summary from the server, successor chosen with `RadioButton`, confirm `AlertDialog`; review list for the owner or the successor, refreshed by the Socket.IO `request:status` event |
| F7 Chat | Nhật | `LazyColumn(reverseLayout = true)`; send through REST; receive `message:*` events from the Socket.IO client as a `Flow` in the repository; cache recent messages in Room; photo messages through photo pick + upload; quick actions open F12, F13 and F9 |
| F8 Announcements | Khang | List with pin and read count, form with photo, delete `AlertDialog` |
| F9 Polls | Nhật | Single or multiple choice with `RadioButton`/`Checkbox`, deadline `DatePicker`; results as `LinearProgressIndicator` bars (no chart library) |
| F10 Events | Nhật | Month view, `DatePicker` + `TimePicker`, participant checkboxes; reminders arrive as FCM pushes from the server |
| F11 Issues | Nhật | Report form with photo, status chips (`StatusChip`), assignee picker, history list |
| F12 Expenses | Nghĩa | Done: split mode with `RmSegmented`, per-member `Checkbox` or −/+ stepper inputs, debounced split preview from the server, payer `DropdownMenu`, category `FilterChip`, `DatePickerDialog`, delete `AlertDialog` |
| F13 Receipt OCR | Nhật | `TakePicture`/`PickVisualMedia` → `POST /files` → `POST /rooms/{roomId}/receipts { fileId }`. The server runs OCR and parsing. Show "Đang đọc hóa đơn…", then the editable draft with low-confidence fields highlighted, a duplicate warning `AlertDialog`, and the manual expense form when nothing is read |
| F14 Recurring charges | Nghĩa | Form with cycle and due day, pause and end actions |
| F15 Utilities | Khang | Meter reading form with photo, tiered price table form, results from the server, history list |
| F16 Balances | Nghĩa | Show server balances and suggested transfers; no money math on the phone |
| F17 Payments | Nghĩa | Server-rendered VietQR PNG shown with Coil (authenticated `ImageLoader`), copy account to `ClipboardManager`, proof photo via `PickVisualMedia` + multipart upload, confirm/reject with reason, live status from the Socket.IO `payment:status` event; optional `BiometricPrompt` before confirming |
| F18 Fund | Nghĩa | Contribute and spend forms, balance and history list |
| F19 Reports | Nhật | MPAndroidChart in `AndroidView`; PDF export with `PdfDocument` + `PrintManager`; CSV written to a file and shared with an `ACTION_SEND` Intent |
| F20 Chores | Khang | Form with deadline and priority, filter chips by person and status; swap requests in a `ModalBottomSheet`, live over Socket.IO `chore:changed` |
| F21 Rotation | Khang | Rotation setup form, upcoming roster list generated by the server |
| F22 Chore completion | Khang | Proof photo upload, approve or ask to redo, on-time rate per member |
| F23 Shopping | Khang | Checklist, claim item, mark bought with price, "create expense" opens F12 prefilled |
| F24 Inventory | Nhật | `TabRow` with two tabs (consumables, assets), low-stock badge, use/restock actions, edit only with permission |
| F25 Admin | Nghĩa | Done: opened from the profile of an administrator; user search `TextField`, lock/unlock `AlertDialog`, reported content queue, stats cards; every member reports a message, a post, a member or the room from a `ModalBottomSheet` |
| F26 Room deposit | Nghĩa | Opened from the Room tab. Member list with `StatusChip`; the owner sets the default and each amount in a `ModalBottomSheet`, confirms, or rejects with a reason in an `AlertDialog`. The member pays with the F17 VietQR image and account copy, proof photo via `PickVisualMedia` + multipart upload. Refreshed by the Socket.IO `deposit:changed` event. The leave screen (F6) asks "đã nhận lại cọc chưa?" with `RadioButton` |
