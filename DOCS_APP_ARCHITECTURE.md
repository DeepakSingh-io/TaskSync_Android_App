# MediaChat — Complete Section-by-Section Feature & Architecture Guide

This document explains every section of the **MediaChat** Android application, how each feature works from a user perspective, and how data flows under the hood (cloud storage, local storage, encryption, calling, sharing, alarms, media playback, programs access, and security rules).

---

## 1. High-Level App Architecture & Navigation

MediaChat is built with **Kotlin**, **Jetpack Compose (Material 3)**, **Firebase Authentication (Google Sign-In via Jetpack Credential Manager)**, **Cloud Firestore (with offline persistent cache)**, **AndroidX Media3 (ExoPlayer)**, **WebRTC (`stream-webrtc-android`)**, **WorkManager / AlarmManager**, and **Android Storage Access Framework (SAF)**.

### Main Navigation (5 Tabs) & Auto-Scrolling Sign-In Showcase
Before signing in, **AuthScreen** presents the minimal geometric **MediaChat** brand mark, an **auto-scrolling 4-feature banner carousel** ordered **Chat → Media → Vault → Task** with OG-style visuals, synced feature summaries, pause-on-drag, and page indicators, plus a crisp **white Google Sign-In button with the 4-color Google "G" logo**.

On phones, the app uses a bottom `NavigationBar` defaulting directly to **Chats**; on tablets/foldables (`>= 600dp`), it adapts to a side `NavigationRail`:
1. **Chats** — End-to-end encrypted messaging with seamless chat wallpapers that extend all the way behind the typing input bar, decrypted **last text/emoji previews outside the chat profile** (while keeping Photo/Video/Audio/Document labels as is), **Active status capped at 7 days** (hidden after 7 days), strictly relative timestamps in **seconds/minutes/hours/days** (never Today/Yesterday/Tomorrow), clean Call History labels (`Missed` / `Received` with call duration beside the caller's name only if talked), per-chat Mute/Unmute beside Block, inline Unique ID finder, downward-animated Contact Profile, and 24-hour Statuses.
2. **Media** — App-made Media3 audio/video player with **all video playback controls and interactive Settings overlay directly on the video surface** (responsive in both portrait and horizontal fullscreen), plain-text bottom description with no container, **strict Documents-only reading** (PDF, PPT/PPTX, DOC/DOCX, XLS/XLSX, ODT/ODS/ODP, RTF, CSV, TXT/MD, EPUB), a dedicated **Programs** tab gated behind its own **Special Programs File Permission** (Android SAF folder/file access with instant Grant & Revoke), a **Call Recordings** tab, and `ACTION_VIEW` support.
3. **Vault** *(renamed from Storage)* — Zero-knowledge local encrypted file vault that **instantly locks whenever switching to any other app section**, clean unlocked header (Key + Lock icons only, task/select icon removed beside Key), per-item **Share, Rename, and Download** actions (Delete icon removed from cards), and opens every file in-app via MediaChat Media.
4. **Tasks** *(updated `AssignmentTurnedIn` Task logo)* — Unified single-container horizontally sliding **Task | Alarmed Task** switcher where **ONLY the top `Task | Alarmed Task` switcher stays fixed while everything below scrolls smoothly** across both modes, strict separation of non-alarmed vs. alarmed task creation, built-in Alarm Settings (`Alarm | Alarmed Task` cards), dual-mode Date Picker (`Calendar | Date Only` with live Day-Name card), clean "All Clear & Synced" empty card, and spacious Time Picker.
5. **Settings** — Static Profile banner with Copy/Share Unique ID (8-digit numeric string, e.g., `04829135`), **Local-Only Custom Font Upload** (stored strictly on-device, never uploaded to cloud), identical **smooth continuous Text Size line bars** across Appearance and Accessibility, **Storage & Vault**, upgraded **Account Delete** & **Logout** icons, one-tap **Reset All Settings**, and verified App Lock password reset.

---

## 2. Section-by-Section Feature Breakdown

### Section 1: Chats (`FriendsScreen`, `EncryptedChatScreen`, `StatusComponents`, `StatusViewerDialog`, `CallScreen`, `NotificationsSheet`)
The Chats tab is the default landing tab and is divided into three sub-tabs: **Chats**, **Status**, and **Calls**.

#### A. Adding Contacts (Smooth Inline Unique ID Finder & Redesigned Friend Request Card)
- Every user gets a server-allocated cryptographically random 8-digit numeric account ID (`00000000`–`99999999`, stored as a string preserving leading zeros) via the authenticated `allocateAccountId` Cloud Function, while Firebase Auth UID remains the permanent internal identity across all relationships.
- **Inline Unique ID Search:** Tapping the **Add Chat (`PersonAdd`)** icon in the Chats top bar smoothly expands a `12dp`-rounded Unique ID search bar directly to the left of the action icons (with the **Search icon inside the input field** and keyboard Search action) while keeping the **"Chats"** title and all header icons cleanly visible without layout jumps.
- **Redesigned Incoming Friend Request Card (`NotificationsSheet`):** Displays the sender's avatar, bold spaced display name, a `NEW` badge, a monospace Unique ID pill, clear context text, and balanced full-width **Decline** and **Accept** action buttons.
- Directory listing/scraping is blocked in Firestore rules; only exact ID lookup is permitted. Mutual acceptance unlocks messaging, presence, statuses, task sharing, and calls.

#### B. Chats Sub-Tab, Full-Bleed Chat Wallpapers, Steady Spaced Names & Inline Chat Profile
- **Steady Chat Name Letter Spacing:** Contact names across the Chats list render with consistent, slightly widened letter spacing (`0.65sp`) immediately on screen entry with no shifting or stretching when switching tabs.
- **Chat List Row:** Displays user avatar (with online dot and status ring), spacing between avatar and name, **last active time** beside the name (`Online` or `Active ...`, **strictly capped at 7 days** and hidden after 7 days), **decrypted last text/emoji message preview** directly outside the chat profile (while keeping `Photo`, `Video`, `Audio message`, `Document` labels as is), and **sent/received indicator + relative time strictly in seconds/minutes/hours/days** (never Today/Yesterday/Tomorrow), plus unread badge dot (no cluttering lock icon on user rows).
- **Inside a Chat:**
  - **Full-Bleed Chat Appearance Behind Composer:** Chosen chat background colors and patterns (`Solid`, `Gradient`, `Dot Grid`, `Stripes`) wrap the entire conversation canvas AND extend seamlessly behind the bottom typing input row.
  - Send encrypted text messages, photos, videos (played inline with MediaChat's **Media3** player), voice notes (recorded in-app), and documents.
  - **Custom Passphrase Mode:** Optional per-chat shared passphrase layer on top of automatic ECDH encryption.
  - **Delete Messages & Contextual Selection Bar:** Supports **Delete for Me** and **Delete for Everyone**; long-pressing chats in the Chats list or messages inside a chat displays a **Mute / Unmute Notifications** button directly beside the **Block** button (muted chats show a subtle muted bell indicator in the Chats list).
  - **Direct Call Buttons:** Audio Call and Video Call buttons sit right in the chat top bar.
- **Inline Downward-Animated Chat Profile View:**
  - Tapping a contact's name/avatar in the chat header animates **downward on the same screen** (no pop-up dialog).
  - Features a **green back arrow icon (`#16A34A`)** on the top-left to return to the chat.
  - Displays sections in exact order: **Profile Picture**, **Name** (with inline custom nickname editing), **Information** (Unique ID with copy, profile name, activity status, E2E encryption status), **Caller** (direct Audio & Video call buttons), and **Share Account** (shares the contact's name and 8-digit Profile ID via Android's share sheet).

#### C. Status Sub-Tab (24-Hour Stories)
- **Posting a Status:** Tapping My Status (`+`) or the bottom-right `+` button opens a **WhatsApp-style Bottom Sheet** with 5 options:
  1. **Gallery** — Pick photo or video with caption.
  2. **Document** — Pick a document to share its title/excerpt as a styled text status.
  3. **Suggestion** — Pick from curated quick-status prompts.
  4. **Text** — Full-screen WhatsApp-style text status editor with color backgrounds and mood emojis.
  5. **Audio** — Record or pick an audio clip status.
- **Full-Screen Status Viewer:**
  - **Hold to pause, release to play** (short tap left/right navigates slides).
  - **Swipe down to close** (no `X` cross button clutter).
  - **3-Dot Menu (`⋮`):** Edit (for your text statuses), Share (exports text or media via Android share sheet), Save (saves media/text to device via `CreateDocument`), and Delete (for your own statuses).
  - **Transparent Captions:** Status captions float cleanly with subtle drop shadow rather than heavy dark boxes.
  - **Views & Likes:** Friends can tap heart to like; on your own status, the bottom bar shows only the **eye icon + viewer count**, and swiping up opens the viewer list showing a heart icon next to people who liked it.
- Statuses automatically expire after **24 hours**.

#### D. Calls Sub-Tab (Audio & Video Calling)
- **Quick-Call Strip & Call History:** Displays missed calls clearly as **Missed** and answered calls as **Received** (never "Talked"), shows the **call duration right beside the caller's name only when talked**, formats call timestamps strictly in **seconds/minutes/hours/days**, and supports multi-select deletion.
- **Live Audio & Video Calls (`CallScreen`):**
  - Supports speakerphone toggle, mic mute, camera on/off, front/back camera flip, and **minimize to floating call bar** so you can use Chats/Media/Vault/Tasks while staying on the call.
  - **Clean Live Call Controls:** Noise Fix is configured centrally in **Settings → Chats & Communication → Call Settings** (removed from both live audio and video call screens), and call recording is available on **Audio Calls only** (removed from Video Calls).
  - **On-Device Audio Call Recording:** Records audio calls locally as `.wav` files saved inside app-private storage; all saved recordings appear automatically in **Media → Call Recordings** for playback, export, or deletion.

---

### Section 2: Media (`MediaScreen`, `MediaPlayerView`, `DocumentViewerScreen`)
- **App-Made Playable Hub & System `ACTION_VIEW` Integration:**
  - Plays audio, video, images, PDFs, Office documents, text files, and (when granted) program files inside MediaChat's own built-in player/viewers—used across **Media**, **Vault**, **Encrypted Chat video attachments**, and external files opened via Android's `ACTION_VIEW` intent filter (`video/*`, `audio/*`, `image/*`, `application/pdf`, `text/*`).
- **Category Filters & Strict Separation of Documents vs. Programs:**
  - Includes real-time search and 6 focused categories: **All**, **Audio**, **Video**, **Documents**, **Programs**, and **Call Recordings**.
  - **Documents Tab (Documents Only):** Strictly restricted to office and reading documents (`.pdf`, `.ppt`, `.pptx`, `.doc`, `.docx`, `.xls`, `.xlsx`, `.odt`, `.ods`, `.odp`, `.rtf`, `.csv`, `.txt`, `.md`, `.epub`). Program/code/executable/script files are strictly excluded from Documents and All.
  - **Dedicated Programs Tab (Special File Permission):** Code, script, config, and program files (`.kt`, `.java`, `.py`, `.js`, `.ts`, `.c`, `.cpp`, `.h`, `.cs`, `.go`, `.rs`, `.swift`, `.html`, `.css`, `.json`, `.xml`, `.yaml`, `.yml`, `.sql`, `.sh`, `.bat`, `.ps1`, `.gradle`, `.apk`, `.jar`, `.dex`, `.bin`, `.exe`, `.so`, etc.) live exclusively inside the **Programs** section and remain locked behind a dedicated **Programs Special File Permission** (`OpenDocumentTree` / `OpenDocument` SAF grant). Users can **Grant Folder Access**, **Pick Program File**, or **Revoke Access** anytime directly inside Programs.
- **Device Media Browser, Downloads/Files Query & SAF Folder Linking:**
  - Automatically scans device Audio, Video, and Documents via Android `MediaStore` (including `MediaStore.Downloads` on API 29+ and `MediaStore.Files` unconditionally).
  - Works even **without** broad storage permissions via **Open File** (`OpenDocument`) and **Link Documents Folder** (`OpenDocumentTree`), persisting read permissions for picked files and folders.
- **Integrated Audio & Video Player (AndroidX Media3 / ExoPlayer):**
  - Supports `.mp3`, `.wav`, `.m4a`, `.mp4`, `.mkv`, and standard Android codecs.
  - **All Video Controls Directly on Video:** Play/pause, `-10s`/`+10s`, previous/next track, interactive scrubber seekbar, mute, fullscreen toggle, and Settings live directly on top of the video surface in both portrait and horizontal fullscreen—with no separate control card container below the video.
  - **Responsive On-Video Settings Overlay (`Icons.Filled.Settings`):** Renders interactively inside both portrait and immersive horizontal video surfaces—controls **Playback Speed (`0.5x`–`2.0x`)**, **Video Fit Mode (`Fit` / `Zoom` / `Fill`)**, **Loop / Repeat One**, **Mute / Unmute**, and **Time Display (Elapsed vs. Remaining)**.
  - **Plain-Text Bottom Description (No Top Title/Description & No Container):** Video and audio titles/descriptions are removed from the top bar and rendered cleanly at the bottom as plain text with no card or bordered container.
  - **Tear-Free Horizontal / Landscape Playback:** Uses a single persistent `PlayerView` (via Compose `movableContentOf`) and `android:configChanges` so rotating into horizontal fullscreen never recreates the player or drops frames.
- **Built-In Image & Full Document/Program Reader:**
  - **Images:** Dedicated in-app `InAppImageViewerScreen` with zoomable viewing and Share support.
  - **PDF (`.pdf`):** Always copies `content://` PDFs into a seekable `cacheDir/media_docs` file before opening `PdfRenderer`, rendering reliably page-by-page with pinch/button zoom.
  - **Office & Rich Documents (`.docx`, `.xlsx`, `.pptx`, `.odt`, `.ods`, `.odp`, `.rtf`) + Text/Programs:** Natively extracts readable text right inside the app (with UTF-8/UTF-16 BOM support) and also offers external app handoff via `FileProvider` (`${packageName}.vaultprovider`).

---

### Section 3: Vault (`VaultScreen`, `VaultViewModel`, `VaultCryptoManager`, `SafVaultFileManager`)
- **Zero-Knowledge Local Encryption & Instant Auto-Lock on Section Switch:** Files you import into Vault are encrypted **100% locally on your device** before being written to disk (never uploaded to Firebase). Switching away from the Vault tab to **any other section** instantly locks the vault (`vaultViewModel.lockNow()`), clearing the in-memory master key and wiping preview caches immediately.
- **Clean Unlocked Header:** Displays only the **Recovery Key** and **Lock** icons (the task/checklist icon beside the Key icon is removed). Long-pressing any item card still enters multi-select mode when needed.
- **Import Flow (`+` Icon):** Tap the **plus (`+`)** button labeled **"Import Media and Documents"** to open a WhatsApp-style 2-option bottom sheet:
  1. **Gallery** — Pick multiple photos/videos (`PickVisualMedia`).
  2. **Documents** — Pick any files/documents (`OpenMultipleDocuments`).
- **Per-Item Actions (Share, Rename, Download — No Delete Icon on Cards):**
  - Each item's menu (`⋮`) offers ONLY **Share** (temporarily decrypts into cache for Android share sheet), **Rename** (renames the encrypted item inside the manifest while preserving its `.enc` file), and **Download** (exports a decrypted copy via SAF `CreateDocument` without deleting the vault entry).
- **Open Everything In-App via MediaChat Media:**
  - Tapping any encrypted file in Vault (video, audio, image, PDF, text, or document) decrypts it temporarily into `cacheDir/vault_preview` and opens it directly inside MediaChat's built-in **MediaPlayerScreen**, **InAppImageViewerScreen**, or **DocumentViewerScreen**—without leaving the app. Closing the viewer or locking the vault immediately wipes the temporary decrypted cache file.
- **Storage Modes:**
  - **Persistent SAF Folder (`Documents/TaskSyncData`):** Uses Android's Storage Access Framework with a `.nomedia` file so encrypted `.enc` blobs stay hidden from the system gallery and **survive app uninstall/reinstall**.
  - **App-Private Storage:** Stores encrypted files inside `filesDir/vault_data_<uid>`.
- **Access Security & Recovery:**
  - Protected by a user-chosen Access Password (minimum 6 chars) with brute-force attempt lockout.
  - Generates a one-time **24-character Recovery Key** (`XXXX-XXXX-XXXX-XXXX-XXXX-XXXX`) that can unwrap your master key if you forget your password.
  - Supports password change, recovery key regeneration, and emergency reset.

---

### Section 4: Tasks (`TasksScreen`, `ProjectsScreen`, `TaskEditorSheet`, `SyncSchedulerSection`, `AlarmsScreen`)
- **Unified Horizontally Sliding Switcher (`Task | Alarmed Task`) & Full Below-Switcher Scrolling:**
  - Both modes live inside a single unified container with a smooth horizontally sliding background pill (`SlidingTwoTabContainer`).
  - **Only the top `Task | Alarmed Task` switcher container remains fixed; EVERYTHING below it scrolls smoothly together** in both **Task** (Cloud Sync Hero Card, Search Bar, Projects, task list) and **Alarmed Task** (`Set Alarms` card, `Alarm | Alarmed Task` sliding cards, and alarm/task lists).
  - **Strict Separation:** Task mode strictly lists and creates non-alarmed tasks (`ringAlarm = false`), while Alarmed Tasks are created exclusively inside the Alarmed Task section (`New Alarmed Task` FAB pre-populates due date/time and enables alarm ringing).
- **Alarm & Alarmed Task Cards Below `Set Alarms`:** Directly beneath the inline `Set Alarms` card inside **Alarmed Task**, a matching `Alarm | Alarmed Task` sliding switcher lets you toggle between your active **Alarm** card and your **Alarmed Tasks** list directly.
- **Clean Summary Header:** Below the Cloud Sync Active badge, displays *"What's ready for your day"* with **Active %** shown first followed by **Completed %** on the same line.
- **Custom Repeating Alarm, Dual-Mode Date Picker & Spacious Time Picker:**
  - Supports `Daily`, `Custom`, and `Weekly`. Switching into **Custom** defaults to **1 Day** from the selected start date/time (editable across Minutes, Hours, or Days, and supports start times in the past).
  - **Dual-Mode Date Selection (`Calendar` | `Date Only`):** Pick dates visually on the Calendar or enter `DD` / `MM` / `YYYY` directly in **Date Only** mode, with a live **Day-Name Card** (e.g., *Thursday — 26 November 2026*) computed dynamically from the selected day, month, and year and also shown right on the Date card.
  - **Spacious Time Picker:** Uses wide, centered `Hour` & `Minute` numeric boxes paired with a matched-height uppercase `AM / PM` toggle and live formatted preview.
- **Rich Task Fields & Projects:** Title (up to 120 chars), notes (up to 1,000 chars), priority (`LOW`, `MEDIUM`, `HIGH`, `URGENT`), color/icon-coded projects (`TEAL`, `CORAL`, `AMBER`, `INDIGO`, `EMERALD`, `SLATE`), up to 8 tags, up to 20 checklist items, and optional due date/time.
- **Task Alarms & Offline-First Cloud Sync:** Enabling an alarm arms a local Android exact alarm (`AlarmManager`) that rings via foreground service even when the app is closed. All edits write immediately to Firestore's persistent offline cache and sync automatically when online.

---

### Section 5: Settings (`ProfileScreen`, `SettingsCategoryPagesA`, `SettingsCategoryPagesB`, `SettingsSubPages`, `AppLockOverlay`, `AppSettingsStore`)
Settings starts with a clean, non-clickable **Profile Banner** displaying the user avatar, display name, and 8-digit Unique ID with instant **Copy** and **Share** buttons (no arrow/navigation), followed by **10 streamlined, non-duplicated functional categories** plus **Reset All Settings**:
1. **Account & Profile:** Edit profile photo & display name, view Account Information (**Google email only**, no Account UID or duplicate Unique ID), switch Google Account, and Account Actions ordered as **Delete Account** (`DeleteForever` icon, 2-step verified deletion — *"Sign in within 7 days to cancel"*) followed by **Logout** (`Logout` icon).
2. **Chats & Communication:** Organized cleanly into **1. Contacts** (Blocked Users & unblock management), **2. Call Settings** (**Noise Fix** toggle, **Video Call Resolution** with `Data Saver`, `Standard`, `High Quality`, and `Auto` presets, **Vibration on Call**, and **Silence Unknown Calls**), and **3. Media Preferences** (Data Saver / Standard / High upload quality, auto-compress videos, preserve filenames).
3. **Tasks & Actions:** Configurable **Snooze Duration** (`3m`–`30m`, read live by `AlarmRingingService`), **Missed Alarm Handling** (auto-snooze / silence / keep ringing), Cloud Sync Center (`SyncCenterScreen`), Automatic/Manual Sync toggle, Force Sync Now, and live sync status & last sync timestamp.
4. **Storage & Vault:** Configurable **Vault Auto-Lock Timeout** (`30s`–`5m`) & Lock Now, read-only **Data Records** breakdown, and **Encrypted Backup & Restore** protected with both a user **Password** and a generated **24-character Auth Key** (`XXXX-XXXX-XXXX-XXXX-XXXX-XXXX`, AES-256-GCM dual-wrapped via PBKDF2-HMAC-SHA256).
5. **Notifications:** Independent toggles for **Message Notifications**, **Alarmed Task & Alarm Notifications**, **Assigned Alarmed Task Notifications**, and **Assigned Task Notifications**, plus **Notification Sounds** (with system Ringtone Picker), **Vibration**, **Notification Previews**, and Android Notification Channels shortcut. Per-chat mute/unmute lives directly inside **Chats selection mode** right beside the Block button.
6. **Appearance:**
   - Light/Dark/System theme and 6 Accent Colors.
   - **Smooth Font Size Line Bar (`85%`–`140%`):** Continuous smooth line bar (`steps = 0`) with animated typography scaling (`animateFloatAsState`) and live preview—identical in design and feel to Accessibility → Text Scaling.
   - **Custom Font (Local Device Only):** Import any local `.ttf` or `.otf` font file directly from your device; validated with Android's `Typeface.createFromFile`, stored strictly inside app-private `filesDir/custom_fonts/` (never uploaded to Firebase/cloud), applied live across the app, and resettable to default anytime.
   - **Chat Appearance:** 6 bubble styles, 10 background color swatches, and 4 background styles (`Solid`, `Gradient`, `Dot Grid`, `Stripes`) that cover both the message list and the typing input area.
7. **Accessibility:** Identical continuous smooth **Text Scaling Line Bar (`85%`–`140%`)** with animated scaling, **Screen Reader Compatibility** (live TalkBack detection + Android Accessibility shortcut), **Reduced Animations**, and live **High Contrast Mode**.
8. **Data & Networks:** Master **Data Saver**, Wi-Fi vs. Mobile Data sync preference, separate **Media Auto-Download** rules for Wi-Fi and Mobile Data, **Background Data Usage**, live **Network Usage Statistics** (`TrafficStats` RX/TX + active transport + reset), and **Call Data Usage** estimate + low-data call toggle.
- **Reset All Settings** *(placed directly after Data & Networks)*: One-tap confirmation dialog that resets Theme, Accent, Font Size, Custom Local Font, Chat Appearance, Accessibility, Notifications, Call & Media preferences, and Data & Network preferences back to factory defaults without deleting your account, tasks, projects, chats, or encrypted vault files.
9. **Privacy & Security:** Full-screen **App Lock** (`AppLockOverlay`) with **PIN/Password Authentication** (salted SHA-256) and **Biometric Authentication** (`KeyguardManager` device credentials), **Reset App Lock Password** available both inside Privacy & Security and directly on the **Main App Lock Screen**, **Last Seen & Online Visibility**, **Profile Visibility** (`Everyone`, `Mutual Friends`, or `Selected Contacts` with contact picker — while keeping Unique ID search working as usual), **Read Receipts**, concise **Encryption Overview**, **Active Sessions & Connected Devices**, live **App Permissions** inspector, and **Privacy Policy** at the bottom.
10. **App Updates:** **Check for Updates**, **Automatic Updates** & **Wi-Fi-Only Downloads** toggles, **Update History** log (capped at the **10 most recent updates**), and clean **Current Version & Build Information**.

---

## 3. Where Data Goes (Cloud vs. On-Device Map)

### A. Cloud Data (Google Cloud Firestore)
All cloud data is stored in **Firebase Firestore** (with local persistent offline caching enabled on device) and strictly guarded by `firestore.rules` (default-deny everything unless explicitly authorized):

| Firestore Path | What Is Stored | Who Can Read / Write |
|---|---|---|
| `users/{uid}` | Profile (`handle`, `displayName`, `avatarBase64`, `chatPublicKey`, `showOnlineStatus`, `themeAccent`, `deletionScheduledAtMillis`) | Owner (`uid`) only |
| `users/{uid}/tasks/{taskId}` | Personal tasks, checklists, priorities, due dates, tags | Owner only (or secondary Cloud Sync Google account if configured) |
| `users/{uid}/projects/{projectId}` | Personal project folders (name, color, icon) | Owner only |
| `users/{uid}/friends/{friendUid}` | Accepted friend records & local custom nicknames | Owner (created atomically on mutual acceptance; either user may remove) |
| `users/{uid}/blocked_users/{blockedUid}` | Blocked user IDs & timestamps | Owner only |
| `users/{uid}/chat_reads/{chatId}` | Last-read timestamp per chat for unread badge calculation | Owner only |
| `users/{uid}/chat_keys/primary` | Account-wrapped backup of your ECDH P-256 identity keypair (prevents losing chat history after reinstalls/updates) | Owner only |
| `users/{uid}/vault_config/primary` | Zero-knowledge wrapped Vault Master Key blobs (`pbkdf2Salt`, `wrappedMaster`, `recoverySalt`, `recoveryWrappedMaster`) — **NO actual vault files or plaintext passwords** | Owner only |
| `user_directory/{accountId}` | Server-managed PII-free exact-ID lookup entry (`uid`, `handle`, `displayName`, `chatPublicKey`) | Exact `get` by authenticated users only (`list` and client writes forbidden) |
| `account_id_aliases/{aliasId}` | Server-managed generic temporary compatibility alias mapping a migrated account ID to `uid` and canonical `currentHandle` | Exact `get` by authenticated users only (`list` and client writes forbidden) |
| `user_presence/{uid}` | Online boolean, `lastSeenMillis`, avatar/name, `viewerUids` | Owner + mutual friends in `viewerUids` |
| `friend_requests/{fromUid}_{toUid}` | Pending / Accepted / Rejected friend requests | Sender and recipient only (blocked users rejected by rules) |
| `friend_chats/{chatId}` | Thread summary (`lastMessageSenderUid`, `lastMessageAtMillis`, `lastMessageType`) — no plaintext message content | The 2 mutually accepted participants only |
| `friend_chats/{chatId}/messages/{msgId}` | **AES-256-GCM encrypted** message ciphertext, metadata, and inline encrypted media | The 2 participants only |
| `friend_chats/{chatId}/messages/{msgId}/chunks/{chunkId}` | Split encrypted binary chunks (up to 12 chunks) for larger chat attachments | The 2 participants only |
| `friend_statuses/{statusId}` | 24-hour status text, style, mood emoji, inline media/thumbnail, `viewerUids`, `expiresAtMillis` | Author + friends in `viewerUids` |
| `friend_statuses/{statusId}/chunks/{chunkId}` | Media chunks for larger video/audio/photo statuses | Author + friends in `viewerUids` |
| `friend_statuses/{statusId}/interactions/{viewerUid}` | View timestamp + `liked` boolean per viewer | Author (sees all viewers/likes) and the viewer themselves |
| `shared_items/{shareId}` | Tasks & alarm tasks assigned between mutual friends | Sender and recipient only |
| `friend_calls/{callId}` | Call session metadata (`RINGING`, `ACTIVE`, `ENDED`, `DECLINED`, `talkDurationSec`) | Caller and callee only |
| `friend_calls/{callId}/signals/{signalId}` | WebRTC SDP `OFFER`, `ANSWER`, and `ICE` candidates | Caller and callee only |
| `friend_calls/{callId}/video_frames/{uid}` | Low-bandwidth Base64 JPEG video frame relay fallback when P2P WebRTC video is blocked by strict NAT/firewalls | Caller and callee only |

### B. Strictly On-Device Data (Never Uploaded to Cloud)
1. **Encrypted Vault Files (`.enc`) & Encrypted Index (`vault_index_<uid>.enc`):** Stored strictly locally in either `Documents/TaskSyncData` (SAF) or app-private `filesDir/vault_data_<uid>`.
2. **Local Custom Fonts & Custom App Icons:** Stored exclusively on-device inside `filesDir/custom_fonts/` and `filesDir/custom_app_icon/` — never uploaded to Firebase or any external server.
3. **Temporary Preview Caches:** `cacheDir/vault_preview`, `cacheDir/chat_media`, `cacheDir/media_docs` (wiped automatically on vault lock/preview close).
4. **Call Audio Recordings:** Stored locally as `.wav` files in app-private storage (`call_recordings/`).
5. **Local Preferences (`SharedPreferences`):**
   - E2E chat keypair wrapped with Android Keystore (`tasksync_e2e_chat_<uid>`).
   - Custom per-chat passphrases (`pass_<chatId>`).
   - Vault lockout counters & local wrapped keys (`tasksync_vault_meta_<uid>`).
   - Armed task alarm IDs & sync schedule (`tasksync_task_alarms`, `SyncSchedulePrefs`).
   - Notification preferences, call resolution settings, manually picked Media document URIs, and SAF Special Programs Folder/File permissions (`tasksync_media_library_prefs`).
6. **Media & Program Library Files:** Played/read directly from device storage (`MediaStore` / SAF URIs) without copying to any server.

---

## 4. How Core Systems Work Under the Hood

### 1. Authentication & Dual-Account Cloud Sync
- **Main Account:** Signs in with Google via Jetpack `CredentialManager` (`GetSignInWithGoogleOption`), exchanging the Google ID token for a Firebase Auth session. Anonymous login is never used.
- **Secondary Sync Account (`CloudSyncAccountManager`):** Initializes a second named `FirebaseApp` instance (`"cloud_sync_account"`) with its own `FirebaseAuth` and `FirebaseFirestore` instances. Changing your sync account inside **Cloud Sync Center** switches only where `Tasks` & `Projects` read/write while leaving Chats, Calls, Profile, and Vault on your primary account.

### 2. End-to-End Encrypted (E2E) Chats & Attachments (`ChatCryptoManager`)
1. **Identity Keypair:** Each user generates an Elliptic Curve **ECDH P-256 (`secp256r1`)** keypair. The public key is published to `user_directory` and `users/{uid}`. The private key is stored locally wrapped by **Android Keystore (AES-256-GCM)** AND backed up in an account-bound AES-256-GCM envelope in `users/{uid}/chat_keys/primary` (derived via PBKDF2-HMAC-SHA256, 80,000 iterations) so reinstalls or APK updates never break old chat history.
2. **Shared Secret Derivation:** When User A messages User B, both compute the same 256-bit AES key using `SHA-256(ECDH(myPrivateKey, peerPublicKey) || "|TaskSync-E2E-v1|" || chatId)`.
3. **Message & File Encryption:** Every message and media attachment is encrypted on the sender's device using **AES-256-GCM** with a fresh random 12-byte IV and `chatId` as Additional Authenticated Data (AAD).
4. **Large Attachment Chunking:** Small attachments fit inline (`inlineMediaCiphertext`); larger images/videos/voice notes/documents are encrypted and split into up to 12 ordered Firestore chunks under `messages/{msgId}/chunks` and reassembled/decrypted into `cacheDir/chat_media` only when opened.
5. **Custom Passphrase Mode:** If both users enter an extra shared passphrase for a chat, the app switches to `PBKDF2-HMAC-SHA256` (60,000 iterations) + `AES-256-GCM` for that thread.

### 3. Real-Time Audio & Video Calls (`WebRtcCallManager`, `LiveCallController`, `OngoingCallService`)
1. **Call Initiation & Ringing:** Caller creates a `friend_calls/{callId}` document with `status = "RINGING"`. Both devices listen to `friend_calls` in real time via Firestore snapshot listeners; the callee's app triggers a ring notification and full-screen incoming call UI.
2. **WebRTC Peer-to-Peer Media Setup:**
   - Uses `org.webrtc` (`stream-webrtc-android`) with Unified Plan transceivers, hardware + software VP8/H.264 codec fallback, and hardware/software Acoustic Echo Cancellation (AEC) and Noise Suppression.
   - Caller generates an SDP **OFFER** and writes it to `friend_calls/{callId}/signals`.
   - When callee taps Answer (`status = "ACTIVE"`), callee sets the remote offer, creates an SDP **ANSWER**, and writes it to `signals`.
   - Both devices gather **STUN/TURN ICE candidates** (UDP/TCP/TLS) and exchange them via `signals` until a direct P2P (or TURN-relayed) DTLS-SRTP media stream connects.
   - Audio and video streams travel **directly peer-to-peer (or via TURN relay) encrypted with DTLS-SRTP**, not through Firestore.
3. **Cloud Video Frame Fallback:** If a restrictive corporate/carrier NAT blocks P2P video media, the app can seamlessly transmit throttled, compressed Base64 video frames through `friend_calls/{callId}/video_frames/{uid}` so video calling still works across tough networks.
4. **Foreground Service & Call Recording:** `OngoingCallService` keeps the microphone and network alive while minimized or screen-locked, displaying a persistent call notification. `CallAudioRecorder` captures audio locally into `.wav` files on device.

### 4. Encrypted Local Vault (`VaultCryptoManager`, `SafVaultFileManager`)
1. **Master Key Architecture:** On first setup, the app generates a random **256-bit Master Key**.
2. **Dual Wrapping:** That Master Key is encrypted (wrapped) twice using **PBKDF2-HMAC-SHA256 + AES-256-GCM**:
   - Once with a key derived from your **Access Password**.
   - Once with a key derived from your one-time **24-character Recovery Key**.
   - Only these wrapped blobs (and salts) are synced to `users/{uid}/vault_config/primary` so your key can survive reinstalls; your plaintext password and master key never leave memory.
3. **File Encryption:** Every imported file is streamed through AES-256-GCM encryption using the unlocked in-memory Master Key and written as an obfuscated `.enc` file alongside an encrypted manifest (`vault_index_<uid>.enc`). Locking the vault immediately zeroes/clears the in-memory Master Key and wipes temporary decrypted preview files.

### 5. Task & Sync Alarms (`SyncAlarmScheduler`, `SyncAlarmReceiver`, `AlarmRingingService`, `SyncWorker`)
1. **Scheduling:** `SyncAlarmScheduler` uses Android's `AlarmManager.setExactAndAllowWhileIdle` (falling back to `setAndAllowWhileIdle` if exact alarm permission isn't granted) so alarms fire reliably even in Doze mode.
2. **Triggering:** When the alarm time arrives, Android wakes `SyncAlarmReceiver` (a `BroadcastReceiver`).
   - For **Scheduled Sync Alarms**, it enqueues `SyncWorker` (`WorkManager`) to synchronize Firestore tasks/projects in the background and optionally starts ringing.
   - For **Task / Assigned Task Alarms**, it launches `AlarmRingingService` (a foreground service) which plays your selected ringtone, vibrates, and displays a high-priority notification with **Dismiss** and **Snooze** actions.

### 6. Task Sharing & Statuses
- **Task Sharing:** Creating a shared/assigned task writes a document to `shared_items/{shareId}` (verified by Firestore rules to ensure both users are mutual friends). The recipient receives a live notification and sees it in Tasks/Alarms immediately via Firestore snapshot listeners.
- **24-Hour Statuses:** Posting a status writes a `friend_statuses/{statusId}` document containing `viewerUids` (the author's UID + all current mutual friends' UIDs) and `expiresAtMillis = now + 24h`. Only users listed in `viewerUids` can read the status or its media chunks. Viewing or liking writes to `interactions/{viewerUid}`, giving the author live view counts and like indicators.

---

## 5. Security & Privacy Highlights
- **Zero-Trust Firestore Rules (`firestore.rules`):** Default-deny fallback; strict schema, field-type, length, and timestamp validation on every write; mutual friendship checks enforced server-side before allowing chat messages, calls, or task shares.
- **No Directory Enumeration:** `user_directory` and `account_id_aliases` forbid `list` queries and all client writes—other users can only find you if you explicitly share your 8-digit Profile ID.
- **Google Play Policy Compliance:** Uses zero-permission Android Photo Picker (`PickVisualMedia`) and Storage Access Framework (`OpenDocument` / `OpenDocumentTree`) for both Documents and the Special Programs File Permission rather than requesting broad all-files storage permissions (`MANAGE_EXTERNAL_STORAGE`).
