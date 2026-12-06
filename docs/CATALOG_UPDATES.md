# Механизм ежемесячных и 6-месячных обновлений каталога RuBooks

## 1. Архитектура релизов на GitHub (`SaidAuita/RuBooks`)

Релизы разделены на **три независимых потока**:

1. **Постоянный релиз `BASE` (тег `BASE`)**:
   - `rubooks_catalog.db` (полная базовая SQLite-база Catalog Schema v2, ~289 MiB / 303 МБ + `base_epoch` и `schema_version=2` в `catalog_meta`)
   - `covers.db` (обложки Стандарт: 240 px, WebP q=10, Covers Schema v2, ~277 MiB / 291 МБ)
   - `covers_400q25.db` (обложки HiRes: 400 px, WebP q=25, Covers Schema v2, ~753 MiB / 789 МБ)
   - `base_manifest.json` (метаданные эпохи, версии схем и времени сборки)
   - Публикуется/обновляется скриптом `.\scripts\build_release.ps1 -PublishBase`.
   - **Важно**: базы Schema v2 (каталог `v1.86+`, обложки `v1.88+`) поддерживаются **только в новых билдах `RuBooks v1.88+`** — старые версии APK (`v1.83` и ниже) не смогут их прочитать.
2. **Постоянный релиз `UPDATES` (тег `UPDATES`)**:
   - **`updates_manifest.json`** — индекс доступных ежемесячных и кумулятивных патчей;
   - **Ежемесячные дельты**: `catalog_delta_YYYY-MM.db`, `covers_delta_YYYY-MM.db`, `covers_400q25_delta_YYYY-MM.db` (только новые/изменённые книги и новые обложки за месяц в формате Schema v2);
   - **6-месячные кумулятивные пакеты**: раз в 6 месяцев (`cumulative_every = 6`) накопленные месячные дельты автоматически объединяются в 1 файл (`catalog_cumul_<from>_to_<to>.db`, `covers_cumul_...db`, `covers_400q25_cumul_...db`), а устаревшие помесячные файлы из `UPDATES` удаляются.
3. **Релизы самого приложения** (`v1.88`, ...):
   - Только `RuBooks-v<version>.apk` (~36.4 MiB) без повторной загрузки ~1.3 ГБ базовых файлов.

**Почему трёхуровневая схема `BASE` / `UPDATES` / `v1.xx` оптимальна:**
- Новые версии APK выходят быстро и легко без перезаливки баз.
- Базовая база `BASE` скачивается только при первичной установке (или ручной переустановке).
- После установки базы приложение проверяет **только `UPDATES`** (по расписанию: по умолчанию раз в месяц, настраивается от дня до 6 месяцев, с возможностью автообновления без нажатия кнопки).

---

## 2. Как работает слияние в приложении (APK v1.88+ для Schema v2)

При нажатии **Настройки -> База книг -> Проверить обновление**:
1. Приложение запрашивает релизы GitHub, находит полную базу и релиз **`UPDATES`** с `updates_manifest.json`.
2. `CatalogPatchPlanner` сравнивает `base_epoch` и список уже применённых патчей (`catalog_meta['applied_patches']`):
   - если доступен непоставленный **кумулятивный** пакет за 6 месяцев, приложение скачивает его одним файлом вместо 6 отдельных месяцев;
   - если пользователь уже обновлялся ежемесячно и все месяцы из кумулятива уже стоят, кумулятив пропускается.
3. Скачанная дельта транзакционно объединяется с локальной SQLite-базой через `ATTACH DATABASE ...` + `INSERT OR REPLACE INTO cached_topics / topic_details` и аналогично обновляет `covers.db` (или `covers_400q25.db`).

---

## 3. Автономная папка парсера (`Audiobook_base`) и миграция из `jabook`

Скрипт `scripts\setup_audiobook_base.ps1` переносит из `c:\_CODE\Android\jabook` в **`w:\_CODE_BIG\Audiobook_base`** только нужные для парсера файлы (без Android `src\build` ~1.8 ГБ и старых ZIP-архивов `exports/` ~6.4 ГБ):

- `src\rutracker_parser\` (~0.5 МБ)
- `chrome_extension\` (< 0.1 МБ)
- `scripts\build_monthly_update.py`, `scripts\package_catalog_release.py` и `scripts\publish_huggingface.py`
- `Update_New_Books.bat` (запускает `--stage update --no-zip`)
- `Publish_Monthly_Update.bat` (публикует дельты сразу в GitHub `UPDATES` и Hugging Face `updates/`)
- `Publish_BASE_Both.bat` (при необходимости полностью пересобирает и выгружает `BASE` на GitHub и Hugging Face `base/`)
- `catalog\rubooks_catalog.db` (~578 МБ) + `catalog\chrome_profile\` (~27 МБ) + `catalog\export_watermark.db`
- *(опционально `-IncludeRawCovers`)* `catalog\covers\` (~5.8 ГБ; на `w:\_CODE_BIG\Audiobook_base` свободно более 1 ТБ, копируются все исходники обложек).

### Ежемесячный цикл после переезда

1. Запустить **`Update_New_Books.bat`**, при необходимости войти в аккаунт RuTracker в открывшемся Chrome — парсер догрузит новинки и свежие обложки.
2. Запустить **`Publish_Monthly_Update.bat`** — скрипт вычислит разницу относительно `export_watermark.db`, соберёт месячные `.db`-дельты (а на каждом 6-м обновлении автоматически склеит 6 месяцев в кумулятивный пакет), обновит `updates_manifest.json` и выгрузит сразу в **GitHub `UPDATES`** и на резервное зеркало **Hugging Face** (`SaidAuitaKlg/RuBooks-Catalog/updates/`).

### Резервное зеркало (Hugging Face Datasets)

Копия `BASE` и всех дельт `UPDATES` хранится в [`SaidAuitaKlg/RuBooks-Catalog`](https://huggingface.co/datasets/SaidAuitaKlg/RuBooks-Catalog). В приложении начиная с **`v1.32`** по умолчанию включён режим **«Авто (GitHub + HF)»**: при недоступности GitHub загрузка автоматически переключается на Hugging Face (или источник можно выбрать вручную в **Настройки → Библиотека**).
