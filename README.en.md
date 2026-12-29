<p align="center">
  <img src="ico/rubooks2.png" width="96" alt="RuBooks" />
</p>

# RuBooks

[Русский](README.md) | **English**

A cross-platform **Android 8.0+** & **Windows 11 (x64)** application for searching, downloading, and listening to audiobooks featuring an offline catalog database, an embedded streaming torrent engine, a full-screen audio player, automatic cross-device playback history sync, multi-server torrent routing, and read-only SMB network libraries ("Shelves").

> [!NOTE]
> The offline catalog base `BASE` ([`rubooks_catalog.db`](https://github.com/SaidAuita/RuBooks/releases/tag/BASE), **104,330** entries / **104,264** cards / **103,615** with `magnet` links, `~289 MiB`) and **76,818** covers (`covers.db` 240 px `~277 MiB` / `covers_400q25.db` HiRes 400 px `~753 MiB`) receive incremental updates from [**`UPDATES`**](https://github.com/SaidAuita/RuBooks/releases/tag/UPDATES) directly inside the app. The **Catalog** header shows the real total record count in your local DB (by default ~715 older topics without a `magnet` link are filtered out). The app also works completely standalone without any remote server.

> [!IMPORTANT]
> **`BASE` / `UPDATES` Database Compatibility (Schema v2):** starting with the **2026-12-06** database release, both the book catalog and cover archives use **Schema v2** (`zlib`-compressed `topic_descriptions`, `page_size = 1024`, SHA-256 `cover_blobs + cover_map` deduplication). **The new databases are supported ONLY in `RuBooks v1.88+`!** Older builds (`v1.83` and earlier) cannot read the new table layout — update the APK first before downloading the new databases (`v1.88+` retains backward compatibility with existing Schema v1 local databases).

---

## Screenshots

<table>
  <tr>
    <td align="center"><img src="docs/screenshots/01_catalog.png" width="210" alt="Catalog"/><br/><sub><b>Catalog & Search</b></sub></td>
    <td align="center"><img src="docs/screenshots/15_categories_picker.png" width="210" alt="Category Picker"/><br/><sub><b>Genre Filter List</b></sub></td>
    <td align="center"><img src="docs/screenshots/16_categories_edit.png" width="210" alt="Genre Visibility Edit"/><br/><sub><b>Custom Genre Visibility</b></sub></td>
    <td align="center"><img src="docs/screenshots/02_book_detail.png" width="210" alt="Book details and server dispatch"/><br/><sub><b>Book Card & Server Dispatch</b></sub></td>
  </tr>
  <tr>
    <td align="center"><img src="docs/screenshots/11_book_managed_dispatch.png" width="210" alt="Live server seeding status"/><br/><sub><b>Live Seeding Status</b></sub></td>
    <td align="center"><img src="docs/screenshots/08_downloads_managed.png" width="210" alt="Downloads and SMB streaming"/><br/><sub><b>Downloads & SMB Streaming</b></sub></td>
    <td align="center"><img src="docs/screenshots/03_library.png" width="210" alt="My Books on Phone"/><br/><sub><b>My Books (Phone)</b></sub></td>
    <td align="center"><img src="docs/screenshots/13_library_smb.png" width="210" alt="Server library and linking"/><br/><sub><b>Server Library & ∞ Link</b></sub></td>
  </tr>
  <tr>
    <td align="center"><img src="docs/screenshots/12_link_torrent_dialog.png" width="210" alt="Link folder to catalog torrent"/><br/><sub><b>Link Folder to Torrent</b></sub></td>
    <td align="center"><img src="docs/screenshots/04_player.png" width="210" alt="Audio Player"/><br/><sub><b>Audio Player</b></sub></td>
    <td align="center"><img src="docs/screenshots/14_playback_history.png" width="210" alt="Playback History"/><br/><sub><b>Playback History</b></sub></td>
    <td align="center"><img src="docs/screenshots/05_settings_home.png" width="210" alt="Settings"/><br/><sub><b>Settings</b></sub></td>
  </tr>
  <tr>
    <td align="center"><img src="docs/screenshots/09_torrent_storage_servers.png" width="210" alt="qBittorrent and Synology locations"/><br/><sub><b>Locations & Seed Recovery</b></sub></td>
    <td align="center"><img src="docs/screenshots/10_torrent_storage_folders.png" width="210" alt="Folder template builder"/><br/><sub><b>Folder Template Builder</b></sub></td>
    <td align="center"><img src="docs/screenshots/19_book_ratings_catalog.png" width="210" alt="Star ratings below covers"/><br/><sub><b>Star Ratings Below Covers</b></sub></td>
    <td align="center"><img src="docs/screenshots/20_book_ratings_settings.png" width="210" alt="Book ratings & LLM export"/><br/><sub><b>Ratings & LLM Taste Export</b></sub></td>
  </tr>
  <tr>
    <td align="center" colspan="4"><img src="docs/screenshots/21_windows11_player.png" width="380" alt="RuBooks on Windows 11"/><br/><sub><b>Native Windows 11 (x64) Desktop Edition</b></sub></td>
  </tr>
</table>

---

## Quick Windows Setup (No Typing Long Paths on Phone)

A detailed step-by-step guide for configuring both locations (**Windows + qBittorrent** and **Synology NAS DSM 7.1+**) is available in:
👉 [**Connecting qBittorrent & Synology NAS (`docs/CONNECTION.md`)**](docs/CONNECTION.md)

To avoid typing IP addresses, UNC paths, and templates on a phone keyboard:
1. Open the offline configurator [**`tools/RuBooks-Configurator.html`**](tools/RuBooks-Configurator.html) in any browser on your PC (or load an exported `rubooks-settings-*.json` / clean sample [**`docs/examples/rubooks-settings.example.json`**](docs/examples/rubooks-settings.example.json)).
2. Configure **qBittorrent (Win) / Synology (DSM)** locations (username/password + 2 paths), pick the optimal folder scheme or build a custom one, and add read-only **"Shelves"** if needed.
3. Click **Download `rubooks-settings.json`** and copy it to the phone's `Download` folder (or drag-and-drop onto [`tools/push_settings_adb.bat`](tools/push_settings_adb.bat) over USB).
4. On the phone, open **Settings → General Settings → Import JSON**.

---

## Windows 11 (x64) Desktop Edition

A native **Kotlin / Compose Desktop** application with 1-to-1 feature parity with the Android app (bundled runtime — no separate Java installation required):

* **Release packages on [GitHub Releases](https://github.com/SaidAuita/RuBooks/releases/latest)**:
  * **`RuBooks-v*-Win11-Portable.zip`** — portable archive storing settings, databases, and cache in `.\data\` next to `RuBooks.exe`;
  * **`RuBooks-v*-Win11-Setup.exe`** & **`RuBooks-v*-Win11.msi`** — Windows 11 installers with directory picker and shortcuts (`%LOCALAPPDATA%\RuBooks`).
* **Hybrid Windows 11 Audio Engine**: hardware-accelerated `MP3 / M4B / M4A / AAC / WAV` via Windows Media Foundation, direct `Opus / Ogg / FLAC` decoding with pitch-preserving speech speed (`0.5x–3.0x`), and local HTTP Range SMB streaming.
* **Built-in Torrent Engine (`libtorrent4j-windows`)** + **qBittorrent / Synology** server control and native Windows SMB3 SSPI share access.
* **Windows 11 Integration**: DWM dark title bar & rounded corners, adaptive wide-screen navigation rail, system tray background mode, DPAPI password protection, and **global wireless headphone / media key support** (`Play/Pause`, `Stop`, `Next/Prev` even when minimized to tray).
* **Shared JSON Profile with Android**: full two-way compatibility for servers, folders, ratings, and playback history.

---

## What's New (v1.92 → v2.02)

* **Multi-Narrator & Multi-Edition Book Matching Fix (`v2.02`)**:
  * **Exact narrator & release matching in Book Detail Sheet**: having one downloaded recording of a book no longer blocks downloading other narrators or editions of the same title (the **Download** actions remain available for every other release, while **Play** appears strictly for the actually downloaded recording);
  * **Performer-aware folder indexing**: `LibraryScanner` and `CatalogRepository` folder matching now evaluate `performer` metadata and `[Narrator]` / `(Narrator)` folder suffixes instead of falling back to the highest-seeded release of the same title;
  * **Automatic on-disk folder disambiguation**: downloading a second narrator or edition when the target directory is already occupied automatically appends `[Narrator]` or `[topicId]` so audio chapters from different recordings never mix.
* **Seamless Windows 11 Auto-Update, Chapter Durations & Smart DB Status (`v1.98–v2.01`)**:
  * Telegram-style 1-click Windows 11 self-update (`.msi` / `Portable.zip` with automatic restart), chapter durations in the chapter picker, live yellow sync indicator badge, and automatic disabling of the 1-click DB update button when databases and covers are already up to date.

* **Smart Auto-Handling of Missing Synced Books (`v1.96`)**:
  * **Bidirectional Local ↔ SMB Auto-Matching**: opening a synced book that isn't stored locally automatically searches connected SMB shares (and vice versa) and starts streaming at the exact chapter & second;
  * **1-Click Targeted Chapter Download + Auto-Play**: if missing both locally and on SMB, a smart dialog offers *Download from chapter N & play* (downloads chapters `N` & `N+1` instead of starting from chapter 1, then auto-starts playback at the exact second), *Download full book*, or *Send to server*;
  * **Optional Background Auto-Prefetch (Wi-Fi only)**: toggleable **Auto-prefetch latest synced book (Wi-Fi)** switch inside Sync settings ([docs/SYNC_GUIDE.md](docs/SYNC_GUIDE.md)).
* **Cloud History Sync via WebDAV (Yandex.Disk / Synology / Nextcloud), Google Drive (`appDataFolder`) & Android 8.0+ Support (`v1.95`)**:
  * **3 automatic history & `1–5★` ratings sync transports** in **Settings → Playback History**:
    * **WebDAV** — works anywhere without VPN or Google Cloud setup, including a 1-click **Yandex.Disk** preset (`https://webdav.yandex.ru/RuBooks_Sync`), Synology WebDAV, and Nextcloud;
    * **Google Drive (`appDataFolder`)** — hidden app-private Drive storage via OAuth 2.0 PKCE (`127.0.0.1` loopback callback — a single Desktop Client ID works on both Windows 11 and Android 8.0+ without Play Services);
    * **SMB (LAN)** — primary & fallback shares (e.g. Work & Home);
    * 👉 [**Detailed Step-by-Step Sync Guide (`docs/SYNC_GUIDE.md`)**](docs/SYNC_GUIDE.md).
  * **Lowered minimum Android version to Android 8.0+ (`minSdk = 26`)**: `UserDatabase` migrated to SQLite 3.18+ compatible upserts with legacy storage support on Android 8–10.
* **Native Windows 11 Desktop Edition, Auto History Sync & Seamless Server Handoff (`v1.93–v1.94`)**:
  * **Windows 11 x64 Release** (`Portable.zip`, `Setup.exe`, `.msi`): full Schema v2 catalog/covers support, embedded torrent engine, hybrid audio player, system tray, and global Bluetooth headphone media keys (`Play/Pause/Stop/Next/Prev`);
  * **Automatic Cross-Device History & Ratings Sync (SMB)**: configure primary and fallback SMB sync folders (e.g. Work & Home) in **Settings → Playback History**; pausing playback or exiting automatically writes a conflict-free per-device state file (`state_<device>.json`), and launching on another device merges newer positions and `1–5★` ratings automatically;
  * **Upload / Send to Server directly from Downloads**: added a **Send to Server** button on local torrent cards (dispatch full torrent to server for partial previews, or upload completed files with rehash);
  * **Seamless Live Player Handoff to SMB**: when uploading a currently playing book to the server, the player automatically switches to the server SMB stream at the exact chapter, second, and speed while releasing the local file lock before cleanup;
  * **Dark Theme Card Contrast Fix**: all status cards now follow the active app theme (`isAppDarkTheme()`) consistently across Windows 11 and Android.

## What's New (v1.84 → v1.91)

* **Warm DHT Without VPN, 2-Chapter Preview & Selective Chapter Resume Fix (`v1.91`)**:
  * **Warm DHT & `.torrent` metadata cache**: the built-in `libtorrent4j` engine now persists its DHT routing table (`libtorrent_dht_state.bin`), uses 5 reliable bootstrap nodes + fast public `.torrent` cache lookup (`itorrents.org` / `torrage.info`) and a 45 s magnet timeout so audiobooks start downloading on mobile networks without VPN in seconds;
  * **Battery-friendly DHT control**: added a **Background Local DHT Warmup** toggle with a live node counter in **Settings → Phone Seeding**, plus automatic DHT sleep (`pause()`) whenever the app is backgrounded with no active transfers;
  * **First 2 chapters preview**: trial pre-download now fetches the **first 2 chapters** instead of 1 (since chapter 1 is often a short intro);
  * **Fixed selective chapter continuation**: selecting additional chapters after the initial trial pause now immediately resumes downloading those chapters without requiring a full-book download.

* **Personal Book Ratings (1–5★), Listened Dates & LLM Taste Profile Export (`v1.90`)**:
  * **5-star rating bar below covers across all sections** (Catalog, My Books on Phone & SMB Shelves, Downloads, Playback History, Book Card, and Full-Screen Audio Player): thin gray outlines when unrated, 1–5 yellow stars when rated;
  * in list views, short tap opens the book card while **long-press on the stars** opens the rating dialog (with automatic listened-date prefill from player history or manual calendar picker); one-tap rating in the Book Detail Sheet and Audio Player;
  * cross-section matching between Catalog topics, local folders, and unlinked SMB folders (`topicId` + normalized `author + title`);
  * dedicated **Settings → Book Ratings** screen: global visibility toggle, search, `5★..1★` filter chips, sort by rating / listened date / author, inline editing, and **2-format LLM taste export** (**compact `.md`** ready for ChatGPT / Claude / Gemini / DeepSeek chat upload with plot snippets, or **compressed `.json.gz`** archive);
  * full inclusion of book ratings and listened dates in profile JSON backups (**Settings → General Settings → Export / Import JSON**) and `tools/RuBooks-Configurator.html` for seamless device migration.

* **Catalog & Covers Schema v2 Size Optimization (`v1.86, v1.88` — requires `v1.88+`)**:
  * **`rubooks_catalog.db` reduced by 52.9% (`644 MB → 303 MB` / `289 MiB`)**: vertically split descriptions into a `zlib`-compressed `topic_descriptions` (`WITHOUT ROWID`) table, precomputed `origin_minutes` and `release_year`, stripped `&dn=` from magnet links, and removed redundant indexes, speeding up page-1 loading by up to **80×** (`213 ms → 2.7 ms`);
  * **`covers.db` (`383 MB → 290 MB`, `-24.2%`) and `covers_400q25.db` (`1,051 MB → 789 MB`, `-24.9%`)**: switched to `PRAGMA page_size = 1024` (eliminating ~26% SQLite page-tail slack), SHA-256 blob deduplication (`cover_blobs` + `cover_map WITHOUT ROWID` across ~3,885 duplicate covers), and `RGBA → RGB` flattening for transparent covers with zero visual loss.
  * **Compatibility note**: Schema v2 `BASE` / `UPDATES` databases require **`RuBooks v1.88+`** (older builds `<= v1.83` cannot open them; `v1.88+` remains backward-compatible with local Schema v1 databases).
* **1-Click Smart Sync Over Wi‑Fi SMB & Cloud (`v1.87, v1.89`)**:
  * added a one-tap **Update databases & covers (SMB / Cloud)** action in **Settings → Library**, syncing `rubooks_catalog.db`, the active cover preset (`240 px` or `400 px HiRes`), and delta patches across Wi‑Fi SMB, GitHub (`base_manifest.json` included), and Hugging Face using exact schema, epoch, and build timestamp checks.
* **Instant Two-Phase Local Library Scan & Cold-Start Indicator (`v1.85`)**:
  * **My Books → Phone** shows immediate folder cards and an explicit catalog-loading progress banner during startup instead of a misleading empty-state message;
  * replaced repeated `Regex` compilation inside `BookFolderMatcher.tokenize()` with a zero-regex single-pass scanner, eliminating the 8-second CPU spike on cold start.
* **61.8% Smaller APK & Core Refactoring (`v1.84`)**:
  * **Release APK reduced from `100.0 MB` (`v1.83`) to `38.2 MB` (`36.4 MiB`)** via safe R8 code/resource shrinking and dependency cleanup with the same signing key and full feature parity;
  * eliminated triple `onResume` catalog reloads/scroll resets, fixed a native `SQLiteStatement` leak, hardened 5-second position saving at high playback speeds, added transparent `MediaController` and SMB stream reconnection, and replaced `SubcomposeAsyncImage` in list cards.

## What's New (v1.72 → v1.83)

* **Reliable Background Torrent Downloads (`v1.72`)**:
  * added `PARTIAL_WAKE_LOCK` and `WifiLock` in `TorrentDownloadService`, Android 15/16 `onTimeout()` handling, state-transition grace period, foreground service start on torrent restore, and `NetworkCallback` socket reconnect/reannounce;
  * added a Doze / battery optimization check with one-tap permission prompt in **Downloads** and **Settings → Phone Seeding**.
* **Tab-Switch Crash Fix (`v1.73`)**:
  * deduplicated `LocalBook.id` when multiple local folders share the same `topicId`, preventing Compose `LazyColumn` duplicate key crashes.
* **Position Checkpoints, Reset Protection & Progress Buttons (`v1.74–v1.78`)**:
  * playing a book from **Downloads (Torrents)** now resumes saved progress instead of resetting to `00:00`;
  * added `book_position_history` checkpoints (auto-saved on chapter switches, >90s seeks, and backup imports) plus smart backup restoration when current progress was accidentally reset;
  * **long-press** any book in Playback History or open the new **Settings → Playback History** section (with persisted **1m / 3m / 6m / All** tabs, per-book checkpoint list, and cleanup older than **1–4 weeks / 1–12 months** or all with irreversible confirmation);
  * unified **Listen** buttons in Torrents with Server Books (gray outline, light-green text, warm yellow for partial downloads) and added a subtle left-to-right green progress fill on all **Listen / Listen Wi-Fi** buttons;
  * highlighted started books' chapter/time line in light green.
* **New Release Alerts by Author, Narrator & Genre (`v1.79`)**:
  * new **Settings → Alerts** section with live catalog suggestions, 30-day manual check, and JSON backup support;
  * automatic check of newly added books on `UPDATES` catalog patches;
  * book-icon alert indicator in the **Catalog** top bar (hidden when unconfigured, green with badge when unseen hits exist, gray after viewing; short tap toggles the new-releases filter, long tap opens **New Releases History**);
  * quick alert bell icon in the book detail sheet with checkboxes for author, narrator, and genre.
* **Full-Screen Catalog Update History & Compact Top Bar (`v1.80–v1.83`)**:
  * tapping the catalog book counter opens full-screen **Update History** with patch logs, expandable compact book lists (light-green authors, wrapped titles), latest catalog additions, and a **Check for updates** button;
  * highlighted **"Up-to-date catalog installed"** status in green with a checkmark;
  * made the Catalog top bar more compact for smaller screens and larger system font scales.

## What's New (v1.57 → v1.71)

* **"1 Chapter + Pause" Trial Mode & Selective Chapter Download (`v1.58–v1.65`)**:
  * added a compact **"1 глава + пауза"** toggle in the book detail sheet to fetch only the first chapter first, preview narration quality, and optionally download the rest afterwards;
  * added a full-screen chapter picker with checkboxes and quick presets (**All**, **Clear**, **First 5**), plus one-tap full-book continuation from **Downloads** and **My Books**;
  * hardened phone torrent start/pause state handling, peer wake-up reannounce, and partially downloaded chapter resumption.
* **Incomplete Book Badge in My Books (`v1.62–v1.63`)**:
  * partially downloaded books display an orange **`!`** badge on the top-left of the cover; tapping it shows downloaded vs. total chapter counts and actions to resume or edit selected chapters.
* **Expandable Titles & Cleaner Compact Cards (`v1.66–v1.70`)**:
  * in **My Books** and **Server Books** (**Downloads**), titles now span the full width beside the cover while action buttons sit cleanly on the author/metadata row;
  * tapping long titles expands/collapses them across **Catalog**, **Downloads**, **My Books**, and **Playback History**, paired with a persisted global expand-titles arrow toggle in the top bar;
  * made the **Phone Torrents** section collapsible in **Downloads**, and showed clean chapter filenames instead of full filesystem paths in chapter pickers and the player.
* **Global History Button (`v1.71`)**:
  * added the **Playback History** icon button to the top bar of **Catalog** and **Downloads** (matching **My Books**).

## What's New (v1.53 → v1.56)

* **Accurate Catalog Total Counter (`v1.55–v1.56`)**:
  * the **Catalog** top bar shows the real total number of entries in your local database (`stats.totalBooks`), keeping the clean `Найдено: N • показано K` summary line below filters;

* **Instant Catalog Startup & Recency Sorting (`v1.54`)**:
  * added indexed `origin_minutes` (`idx_rubooks_origin`, `idx_rubooks_cat_origin`) on `cached_topics` (upgraded once on writable DBs and updated incrementally on delta patches) plus reused `knownTotalCount`, speeding up **Recent** sorting from several seconds to milliseconds;
* **Minimal Dark Genre Picker & Custom Genre Visibility (`v1.54`)**:
  * redesigned the category picker as a centered flat dark list (`#242424` / `#343434` / `#414141`, ~81% width, `13 dp` radius, full line wrapping, full Android Accessibility font-scale compliance with no hardcoded `sp`);
  * header **`Все жанры <shown> (<total>)`** with an Edit icon lets you check/uncheck which genres appear in the list (persisted in settings and JSON backup).

* **Dynamic Torrent Age & Scrape-Time-Aware Recency Sorting (`v1.53`)**:
  * relative release age (**`Раздача: ...`**) and **Recent** sorting now compute actual elapsed time from each topic's scrape timestamp (`details_updated_at`) to the **current time**, so fresh torrents age dynamically instead of freezing at parse time;

* **Link Existing SMB Audiobooks to Torrents (`∞`) & Library Seed Recovery**:
  * unlinked books on a server SMB share display an **`∞`** ("Link to torrent") button — verifies size, narrator, and file list against the catalog and attaches the torrent on qBittorrent / Synology without re-downloading;
  * if a folder is named in transliteration or differently from the catalog, **«Уточнить книгу в каталоге»** (*Find matching book in catalog*) lets you search manually and optionally rename the server folder via SMB;
  * **Settings → Locations & Servers** includes batch **Seed Recovery across the library**.
* **Live Seeding Status, Persisted Catalog Filters & Folder Deduplication**:
  * book cards and the **Downloads** tab immediately reflect active seeding state (`Раздаётся • <path>`), while catalog filters and sort order persist across launches (defaulting to torrent date, newest first);
  * unified path-template target resolution prevents nested duplicate author/book folders when dispatching or uploading books to a server.

## Key Features

### Offline Catalog & Tracker Availability Checks
* **Local SQLite Catalog (`rubooks_catalog.db`)**: Cyrillic case-insensitive search (`е` = `ё`), scope filter (Everywhere / Narrator / Author / Title), genre filters, sorting by torrent date, seeds, narrator, size, bitrate, or title, clickable narrator/author chips, and expandable long titles.
* **Single & Bulk Live Peer Checks**: query trackers and DHT directly from the list or book detail card, with configurable freshness intervals and full `dd.MM.yyyy` timestamps.
* **Multi-Source Updates (`GitHub BASE/UPDATES` & Hugging Face Mirror)**: transactional SQLite delta merges (`ATTACH DATABASE`), optional automatic update checks, and HiRes 400 px WebP cover support (`covers_400q25.db`).

### Streaming Torrent Engine & Media3 Player
* **Listen While Downloading (`libtorrent4j`, `SEQUENTIAL_DOWNLOAD`)**: natural-order chapter prioritization lets playback begin right after the first chapter finishes downloading.
* **Full-Screen Audio Player (`Media3 ExoPlayer`)**: background playback, notification/lockscreen controls, auto-saved chapters & positions, playback history list with cleanup/export, speed selector (`1.0x`–`2.0x`), sleep timer, Wi-Fi SMB streaming buffer progress, and automatic cover capture into local `covers.db`.

### Multi-Server NAS / PC Integration (SMB + API)
* **Independent Server Profiles (e.g. Home / Work)** with encrypted credentials (`Android Keystore AES-256-GCM`), auto-switching by LAN reachability, and read-only **SMB Shelves** with gzip-cached recursive scanning and file-tree browser.
* **Direct Folder Dispatch & Local-to-Server Upload**:
  * native API adapters for **qBittorrent Web API v2** (`autoTMM=false`) and **Synology Download Station (DSM 6 / 7.1+)** (`X-SYNO-TOKEN`, `SYNO.FileStation.CreateFolder`) plus fallback SMB Watch Folder;
  * **13-variable Folder Template Builder** (`{author}`, `{title}`, `{series}`, `{sequence}`, `{reader}`, etc.);
  * upload local phone books back to the server with torrent metadata verification & `recheck` while migrating playback history seamlessly.

---

## Installation & Quick Start

1. Download **`RuBooks-v1.89.apk`** from [GitHub Releases](https://github.com/SaidAuita/RuBooks/releases) and install it on Android 8.0+ (built-in updater in **Settings → About** handles subsequent updates automatically; **`v1.88+` is required** for the Schema v2 catalog and cover databases).
2. Run the initial setup wizard to pick your download folder and optionally connect a server or use **Phone only** mode.
3. On the **Catalog** tab, download **`Catalog DB + Covers`** (or DB only) directly from Releases, or import `.db` files manually via USB/SMB.

---

## Tech Stack

* **Language & UI**: Kotlin, Jetpack Compose, Material 3
* **Audio**: AndroidX Media3 (`media3-exoplayer`, `media3-session`)
* **Torrents**: `org.libtorrent4j:libtorrent4j` (`arm64-v8a`, `armeabi-v7a`)
* **Networking & SMB**: `com.hierynomus:smbj` (SMB2/SMB3), OkHttp, custom NBNS/mDNS multi-interface resolver
* **Storage & Security**: SQLite (`SQLiteOpenHelper`), `covers.db` BLOB archive + custom Coil 3 `Fetcher`, Jetpack DataStore, Android Keystore (`AES-256-GCM`), WorkManager

---

## Build from Source

Requirements: Android SDK (`compileSdk 37`, `minSdk 30`, `targetSdk 36`), JDK 17+.

```powershell
# Run unit tests + assemble release APK + save to releases/
.\scripts\build_release.ps1

# Also publish GitHub Release via gh CLI
.\scripts\build_release.ps1 -Publish
```

---

## License

Licensed under the [MIT License](LICENSE).

---

### 🧩 Companion Browser Extension (Desktop & NAS)

**[TrackerPath](https://github.com/SaidAuita/TrackerPath/blob/main/README.md)** ([Русский](https://github.com/SaidAuita/TrackerPath/blob/main/README.ru.md))
* A browser extension (**Chrome / Edge / Brave / Vivaldi MV3**) that complements RuBooks on desktop: intercepts `.torrent` files and `magnet:` links on trackers and routes them **directly into the right destination folder** on **Synology Download Station** or **qBittorrent** using custom presets (compatible with RuBooks' folder hierarchy), alongside a full-screen **Torrent Organizer** for bulk sorting, moving without breaking seeding, and disk cleanup.

---

### 🛠️ Other Projects

**[AI-Clipboard-Paste](https://github.com/SaidAuita/AI-Clipboard-Paste)**
* Instant copy-and-paste of vector artwork in place across layers and documents in Adobe Illustrator bypassing the system clipboard.

**[CropMarksAI](https://github.com/SaidAuita/CropMarksAI)**
* High-speed native C++ Adobe Illustrator plugin for professional vector print trim/crop marks generation.

**[AI Dimension](https://github.com/SaidAuita/AI-Dimension)**
* Automated technical dimensioning, clearances, and extension lines for Adobe Illustrator.

**[ID Dimension](https://github.com/SaidAuita/ID-Dimension)**
* Engineering dimensioning and annotation tool for Adobe InDesign (CEP panel + ScriptUI).

**[ComfyUI Photoshop Plugin (PH-CU-S)](https://github.com/SaidAuita/ComfyUI_PH-CU-S)**
* Photoshop plugin powered by ComfyUI providing direct integration with local generative AI models with no subscriptions or cloud dependencies.

* **Author:** Said Auita ([GitHub: @SaidAuita](https://github.com/SaidAuita)) • [ph-cu-s.com/tools](https://ph-cu-s.com/tools)
