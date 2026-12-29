# RuBooks — Project Status

**Актуальная версия**: `v2.02` (`versionCode = 202`)  
**Платформы**: Android 11+ (`:app`) и Windows 11 x64 (`:desktop`, Compose Desktop / JDK 25)

---

## 1. Архитектура проекта

1. **Android-модуль (`:app`)**:
   - Автономный каталог аудиокниг (**Schema v2**: `rubooks_catalog.db` с `zlib`-описаниями `topic_descriptions`, `covers.db` 240 px / `covers_400q25.db` 400 px с дедупликацией `cover_blobs + cover_map` и инкрементальными патчами `UPDATES`).
   - Встроенный торрент-клиент (`libtorrent4j` arm64/arm) с тёплым DHT (`libtorrent_dht_state.bin`), предзагрузкой первых 2 глав и выборочной докачкой глав.
   - Интеграция с домашними торрент-серверами (**qBittorrent WebUI**, **Synology Download Station DSM 7.1+**, Watch-папки `.magnet`/`.torrent`) и сетевыми библиотеками («Полками») по **SMB2/SMB3 (`smbj`)**.
   - Полноэкранный аудиоплеер (`Media3 ExoPlayer`), история позиций (чекпоинты `book_position_history`), оповещения о новинках, личный рейтинг книг (`1–5★`) с экспортом профиля вкусов для LLM (`.md` / `.json.gz`) и полный JSON-бэкап настроек.

2. **Windows 11 Desktop-модуль (`:desktop`)**:
   - Нативное приложение для Windows 11 x64 на базе **Kotlin 2.3 + Compose Multiplatform Desktop 1.13**, напрямую переиспользующее общий слой моделей, `MainViewModel`, экраны Compose, `SmbWatchClient`, `TorrentEngine`, адаптеры `qBittorrent`/`Synology` и формат JSON-профиля 1-в-1 с Android `v1.92`.
   - **SQLite (`sqlite-jdbc`)**: полная совместимость с `CatalogRepository` (Schema v1/v2, `ATTACH DATABASE` для дельта-обновлений, кириллические функции `UPPER`/`LOWER`, WebP обложки через Skia) и `UserDatabase`.
   - **Безопасность и хранение**: шифрование паролей серверов через **Windows DPAPI (`Crypt32Util`)** с привязкой к учётной записи Windows (и AES-256-GCM fallback для Portable-режима). Поддержка стандартного режима (`%LOCALAPPDATA%\RuBooks`) и **Portable-режима** (маркер `.portable` рядом с `RuBooks.exe`, хранение в `.\data\`).
   - **Гибридный аудиодвижок Windows 11 (`DesktopAudioEngine`)**:
     - Аппаратное декодирование `.mp3`, `.m4b`, `.m4a`, `.aac`, `.mp4`, `.wav` через **Windows 11 Media Foundation (JavaFX Media)** с HTTP Range-стримингом напрямую с SMB-шары через локальный loopback-сервер `DesktopSmbStreamServer` (`127.0.0.1`, буфер 256 КБ, живая телеметрия скорости).
     - Прямое PCM-декодирование `.opus` (`opus-java` + `vorbis-java`), `.ogg` (`vorbisspi`), `.flac` (`jflac`) и fallback через `ffmpeg.exe` с алгоритмом растяжения речи без искажения тембра **`SonicTimeStretcher`** (`0.5x–3.0x`).
   - **Интеграция с Windows 11**: тёмный заголовок окна и скруглённые углы DWM (`dwmapi.dll`), адаптивная боковая навигация `NavigationRail` на широких экранах, сворачивание в системный трей при активной загрузке/прослушивании, клавиша `Esc` для навигации назад (`DesktopBackDispatcher`) и нативные диалоги проводника Windows.

---

## 2. Команды сборки релизов

- **Android Release APK**:
  ```powershell
  .\scripts\build_release.ps1
  ```
  Выход: `releases\RuBooks-v1.92.apk` (и зеркало `Z:\0\RuBooks\releases\RuBooks-v1.92.apk`).

- **Windows 11 PC Release (Setup EXE + MSI + Portable ZIP + App Folder)**:
  ```powershell
  .\scripts\build_windows_release.ps1
  ```
  Выходы в `releases\windows\` (и зеркало `Z:\0\RuBooks\releases\windows\`):
  - `RuBooks\RuBooks.exe` — готовая к запуску автономная сборка со встроенным runtime (автоматически подхватывает базы из `releases\`);
  - `RuBooks-v1.92-Win11-Portable.zip` — портативный архив (хранит все данные в `.\data\`);
  - `RuBooks-v1.92-Win11-Setup.exe` — установщик Windows 11 (с выбором папки и ярлыками);
  - `RuBooks-v1.92-Win11.msi` — MSI-пакет для Windows 11.

---

## 3. Development Log

- **2026-12-27**:
  - Создан и настроен модуль `:desktop` (`Compose Desktop 1.13`, `JDK 25`, `libtorrent4j-windows 2.1.0-39`, `sqlite-jdbc 3.55`, `javafx-media 25.0.5`, `jaudiotagger`, `jna-platform`) для нативной сборки PC-релиза под Windows 11 с полным функционалом `v1.92` 1-в-1 с Android.
  - Реализованы платформенные адаптеры SQLite, Windows DPAPI (`KeystoreServerSecretStore`), гибридный аудиоплеер (`DesktopAudioEngine` + `SonicTimeStretcher` + `DesktopSmbStreamServer`), автозагрузчик `libtorrent4j.dll` (`DesktopNativeLoader`), интеграция с Windows 11 DWM и системным треем (`DesktopMain.kt`, `Windows11WindowIntegration.kt`), а также сборочный скрипт `scripts/build_windows_release.ps1`.
  - Добавлен нативный мост `WindowsNativeUncBridge` для прямого доступа к SMB-шарам через авторизованную сессию Windows 11 SSPI (`\\host\share` без необходимости ввода пароля учётной записи Windows в SMBJ) и прямое HTTP Range-чтение UNC-файлов в `DesktopSmbStreamServer`.
  - Настроена автоматическая трансформация UI-текстов и иконок при сборке `:desktop` (все склонения «телефон» → «компьютер», иконки `PhoneAndroid` / `Smartphone` → `Computer`) без изменения исходников Android-модуля `:app`.
  - Локальный профиль Windows-копии (`%LOCALAPPDATA%\RuBooks`) привязан и синхронизирован с сервером `192.168.0.3:8888` (`Работа (0.3)`, `qBittorrent v5.3.1`, шара `\\192.168.0.3\toorent_ready\_AudioBook`), сохранён эталонный конфиг `tools/rubooks-settings-win11-0.3.json`, пересобраны все дистрибутивы Windows 11.
  - **v1.93 (Windows 11 + Android APK)**:
    - Исправлен контраст карточек в тёмной теме (`isAppDarkTheme()` вместо `isSystemInDarkTheme()` в 13 UI-файлах).
    - Добавлена кнопка переноса/отправки на сервер прямо на карточке торрента в «Загрузках» (`DownloadCard` + `MainViewModel.moveTorrentBookToServer`: отправка раздачи на сервер для неполных книг или перенос файлов + рехеш для полных).
    - Реализована автоматическая двусторонняя синхронизация истории прослушивания и оценок (`HistorySyncManager`) через общую SMB-папку с поддержкой 2 адресов (Работа `\\192.168.0.22\Exchange\_Sync` + Дом `\\192.168.1.4\Exchange\_Sync`), авто-отправкой при паузе и авто-подхватом при запуске/возврате в окно.
    - Реализован глобальный перехват медиа-кнопок беспроводных наушников и клавиатур на Windows 11 (`WindowsMediaKeyListener`, `WH_KEYBOARD_LL`: `Play/Pause`, `Stop`, `Next/Prev`).
    - Собраны и проверены оба релиза `v1.93`: `releases\RuBooks-v1.93.apk` (`36.85 МБ`) и Windows 11 (`releases\windows\RuBooks-v1.93\`, Portable ZIP, Setup EXE, MSI) с зеркалированием на `Z:\0\RuBooks\releases\`.
  - **v1.94 (Windows 11 + Android APK)**:
    - Реализовано бесшовное автопереключение активного плеера на серверный SMB-поток (`seamlessSwitchActivePlayerToSmb` + `onBeforeDeleteLocal` в `BookToServerUploader`) прямо во время переноса играющей книги на сервер — сохраняются глава, секунда и скорость, а локальный файл освобождается перед удалением без блокировки Windows.
    - Собраны релизы `v1.94`: `releases\RuBooks-v1.94.apk` (`36.86 МБ`) и Windows 11 (`releases\windows\RuBooks-v1.94*`, зеркало `Z:\0\RuBooks\releases\`).
- **2026-12-29**:
  - **v2.02 (Android APK + Windows 11)**:
    - Исправлен баг ложного сопоставления разных озвучек и раздач одной книги в карточке каталога (`BookDetailSheet` / `LocalBookMatcher`): ранее при наличии любой скачанной озвучки книги fallback по совпадающему `book.title` привязывал уже скачанную версию ко всем остальным раздачам этой книги в каталоге, скрывая кнопку скачивания и запуская старую озвучку по кнопке «Воспроизвести».
    - В `LocalBookMatcher.findMatchForCatalogBook` запрещено сопоставление по названию для локальных книг с известным `topicId` / `matchedTopicId`, отличным от открытой карточки, а для внешних неразмеченных папок добавлена обязательная проверка совместимости чтеца (`performer` и суффиксов `[Чтец]` / `(Чтец)` в пути).
    - В `CatalogRepository.findBestMatchByFolderName` (`FolderIndexRow`) и `LibraryScanner.scanBooks` добавлен учёт чтеца (`d.performer`) и суффикса `[topicId]`, а также защита от ложного связывания локальных папок вида `Книга [Чтец]` с серверными задачами `managedTasks` другого исполнения.
    - В `PhoneBookPathHelper.disambiguateExistingDirectoryIfNeeded`, `TorrentEngine.startBookDownload` и `HomeServerManager.copyRemoteBookToPhone` добавлено автоматическое разведение папок (`[Чтец]` / `[topicId]`), если целевая папка на устройстве уже занята другой озвучкой или редакцией той же книги.
    - Добавлены unit-тесты в `RuBooksUnitTest.kt`, собраны релизы `v2.02` для Android (`releases\RuBooks-v2.02.apk` + зеркало `Z:\0\RuBooks\releases\`) и Windows 11 (`releases\windows\*`).
