# RuBooks Project Rules

Родительский контекст: C:\_CODE\AGENTS.md  
Проект: RuBooks (Android — автономный каталог аудиокниг, торрент-клиент, аудиоплеер и SMB-синхронизация)

---

## 1. Общие правила
- Всегда отвечать пользователю **на русском языке**.
- Перед сборкой и установкой прогонять `.\gradlew.bat testDebugUnitTest assembleRelease --no-daemon`.

## 2. Правило папки `releases\` (`C:\_CODE\Android\RuBooks\releases`)
Папка `C:\_CODE\Android\RuBooks\releases` является единой точкой публикации актуальных релизных артефактов проекта и всегда должна содержать:
1. **Актуальный APK**: `RuBooks-v<versionName>.apk` (устаревшие `RuBooks-v*.apk` при обновлении удаляются).
2. **Актуальную базу книг**: `rubooks_catalog.db` (из `C:\_CODE\Android\jabook\catalog\jabook_catalog.db` с применением кэша описаний `test_data\llm_descriptions_cache.db`).
3. **Актуальную базу обложек**: `covers.db` (упакованная в WebP `240px`, `quality=10` из `C:\_CODE\Android\jabook\catalog\covers`).

- Для упаковки и публикации баз в `C:\_CODE\Android\RuBooks\releases` использовать скрипт [package_catalog_release.py](file:///C:/_CODE/Android/RuBooks/scripts/package_catalog_release.py).
- Для сборки APK и релиза на GitHub использовать [build_release.ps1](file:///C:/_CODE/Android/RuBooks/scripts/build_release.ps1) (с флагом `-PackageDatabases` / `-IncludeDatabases` при публикации баз вместе с релизом).
- При каждом обновлении релизного APK дополнительно записывать актуальную копию `RuBooks-v<versionName>.apk` в `Z:\0\RuBooks\releases` (удаляя там устаревшие `RuBooks-v*.apk`, если диск `Z:` доступен).

## 3. Версионирование
- При каждом новом билде синхронно поднимать **оба** поля в [app/build.gradle.kts](file:///C:/_CODE/Android/RuBooks/app/build.gradle.kts):
  - `versionCode` (например, `112`)
  - `versionName` (например, `"1.12"`)
- Имя итогового APK в `releases\` должно строго соответствовать `versionName`: `RuBooks-v<versionName>.apk`.
