<div align="center">

# Hassle Kam New Year

**Android camera inspired by Hasselblad XPan (65:24) & X2D II (4:3 / 16:9)**  
Pure-Kotlin computational photography, AGC GCam-ported reliability, full portrait & landscape UI, in-app APK updater, and built-in on-device diagnostics.

[![Latest Release](https://img.shields.io/github/v/release/k4rtzzy/Hassle-Kam?style=for-the-badge&color=F47B20&label=Hassle%20Kam%20New%20Year)](https://github.com/k4rtzzy/Hassle-Kam/releases/latest)
[![Build APK](https://img.shields.io/github/actions/workflow/status/k4rtzzy/Hassle-Kam/build.yml?branch=main&style=for-the-badge&label=CI%20Build)](https://github.com/k4rtzzy/Hassle-Kam/actions)
[![License: MIT (fork additions)](https://img.shields.io/badge/License-MIT%20(fork%20additions)-blue.svg?style=for-the-badge)](LICENSE)
[![Platform](https://img.shields.io/badge/Android-10%2B%20(API%2029–37)-3DDC84?style=for-the-badge&logo=android&logoColor=white)](https://github.com/k4rtzzy/Hassle-Kam/releases/latest)

**Language / Язык:** [Русский](#-русский) · [English](#-english)

</div>

---

## 🇷🇺 Русский

### О проекте

**Hassle Kam New Year** — модифицированная камера для Android в эстетике **Hasselblad XPan (65:24)** и **X2D II (4:3 / 16:9)**, объединяющая чистые Kotlin-порты механизмов стабильности и калибровки из **AGC GCam 11.1**, полноценный вертикальный (портретный) и горизонтальный режимы интерфейса, встроенное обновление прямо из приложения и самодиагностику без ПК/ADB.

Оптимизирована для многомодульных флагманов, включая **vivo X200 Ultra (`V2454A` / `V2454DA`, OriginOS 7 / Android 17)**.

> **Скачать актуальный релиз (Hassle Kam New Year — `v8.3.2`):** [GitHub Releases](https://github.com/k4rtzzy/Hassle-Kam/releases/latest)

---

### Скриншоты

| Портрет `X2D II` — палитра Tone × Color | Портрет `X2D II` — фильтры | Портрет `X2D II` — ручные настройки |
| :---: | :---: | :---: |
| <img src="docs/screenshots/x2d-portrait-palette.jpg" width="240" alt="X2D II Portrait Palette"> | <img src="docs/screenshots/x2d-portrait-filters.jpg" width="240" alt="X2D II Portrait Filters"> | <img src="docs/screenshots/x2d-portrait-manual.jpg" width="240" alt="X2D II Portrait Manual"> |

| Альбомный `XPAN Classic` (65:24) | Альбомный `X2D II` (35 мм) |
| :---: | :---: |
| <img src="docs/screenshots/xpan-landscape.jpg" width="380" alt="XPAN Classic Landscape"> | <img src="docs/screenshots/x2d-landscape.jpg" width="380" alt="X2D II Landscape"> |

---

### Основные возможности

| Категория | Что внутри |
| :--- | :--- |
| **Форматы камеры** | `XPAN Classic` (панорама 65:24) и `X2D II` (4:3 / 16:9) |
| **Портретный и альбомный UI** | Полноценный вертикальный режим с переключателем блокировки ориентации (`portraitUi`), компактная нижняя дека управления в `XPAN Classic` и `X2D II` |
| **Палитра цвета `X2D II`** | Полноширинная **Tone × Color** палитра прямо в портретной деке с кнопкой блокировки от случайных касаний и повышенной плотностью точечной матрицы (19 колонок) |
| **Вычислительная фотография** | `NormalHdrPlus` (16-bit Bayer, 4-уровневая пирамида, 2D DCT-II Wiener merge, Sabre-lite, Hamilton-Adams demosaic, CCM), `RawHq`, `MultiFrame`, `LunaNight`, `LunaHdrEngine`, `LunaZoomSr`, `StarburstEngine` |
| **Многомодульные камеры** | Полный перебор скрытых ID `0..99`, 3-ступенчатое открытие (`direct` → `physicalCameraId` → `CONTROL_ZOOM_RATIO`), фильтр вспомогательных сенсоров |
| **Цвет и плёнка** | Встроенные профили (`Vivo Zeiss`, `Vivo FILM`), импорт `.cube` LUT с GPU-превью, `DoubleExp`, `LongExp`, `LiveArt` |
| **Встроенное обновление** | Скачивание APK прямо внутри диалога с прогресс-баром (% и МБ), установка через `FileProvider` и встроенный Markdown-рендерер списка изменений |
| **Диагностика без ПК/ADB** | `SelfTestRunner` + кольцевой буфер `LastCaptureTrace` (последние 8 снимков), кнопка `GC + Heap`, SAF-экспорт `.txt` с автоматическим скрытием API-ключей |

---

### Что добавлено поверх оригинала (`AGC 11.1` → pure Kotlin)

- **Портретный режим и полировка интерфейса (`8.2.x` – `8.3.2`)**
  - Полноценный вертикальный интерфейс (`portraitUi`) с переключателем блокировки ориентации в Настройках.
  - Перекомпонованный **X2D II** в портрете: горизонтальные подписи `HDR` / `X2D II`, всегда видимая полноширинная палитра **Tone × Color** с блокировкой случайных нажатий, увеличенной высотой и плотной сеткой точек (`19` колонок), ряд затвора прижат к низу.
  - Отполированный **XPAN Classic** в портрете: разделительная линия больше не пересекает кнопки **Starburst** и **HDR**, шкала **EV** аккуратно вписана в рамку 65:24 (`0.72f`, до `120dp`), нижний блок объединён в компактные ряды (**правка · 14 / 35 / 85 · фильтры** над **корпус · спуск · альбом**).
  - Компактные Настройки без лишних отступов.
- **Встроенный апдейтер (`8.3.0` – `8.3.1`)**
  - `UpdateChecker.kt`: прямое скачивание APK из GitHub Releases с живым прогресс-баром (% и МБ) и установкой через `FileProvider`.
  - Встроенный Markdown-декодер для раздела «Что нового» (заголовки, **жирный текст**, `` `код` ``, ссылки, вложенные списки, разделители).
- **`SelfTestRunner` & `LastCaptureTrace` (`8.1.2` – `8.1.4`)** — самодиагностика в **Настройки → УСТРОЙСТВО** (`DEVICE`) (память, `DeviceMarketName`, галерея, безопасность `Luna.FR`, сводка всех камер с прогнозом `UP(!upDeviceIsp) -> RAW_SENSOR / JPEG`, изолированный мини-самотест `QuadBayerTools`, `ApplicationExitInfo`, хвост logcat своего UID, история последних 8 снимков, `GC + Heap`).
- **Оптимизация памяти `NormalHdrPlus` (`8.1.3`)** — освобождение `wSum`, `refPlanes`, `altScratch` и `refPyr` до аллокации `linR/linG/linB`, заметное снижение пикового Java Heap.
- **`CrashLoopGuard` + `HassleKamApp`** — разделение процессов (`:luna_fr` и основной); защита от бесконечных вылетов на старте.
- **`CameraRouting`** — безопасная привязка `OutputConfiguration.setPhysicalCameraId(...)` через `WeakHashMap`/`WeakReference` + персистентный чёрный список `failedLensIds`, привязанный к `${Build.MODEL}|${Build.FINGERPRINT}`.
- **`LensCalibration`** — пообъективные профили **Noise Model**, **AWB** (включая импорт `.gawb` / `.txt`), **3×3 CCM + 5 каналов (R/G/B/Y/C)** и **Shading**.
- **`QuadBayerTools`** — статистический детектор 4×4 Quad-Bayer и редемозаика с `ThreadLocal`-буферами, учётом системной памяти (`ActivityManager.MemoryInfo`) и режимами `Auto / Off / Force`.
- **`MetadataFallback`** — кэширование `SENSOR_NEUTRAL_COLOR_POINT` и восстановление вырожденных `COLOR_CORRECTION_GAINS` / `CCM`.
- **`DeviceMarketName` & `ExifSanitizer`** — читаемые названия моделей (`V2454A` / `V2454DA` → **`vivo X200 Ultra`**) в интерфейсе, рамках/водяных знаках и EXIF.
- **`ConfigShare`** — переносимый экспорт/импорт настроек и калибровок (JSON через SAF) с валидацией и исключением секретов.
- **Чистый старт (`8.1.5`)** — полностью удалены экран «Вступить в группу» (Zalo / Telegram / QR поддержки / TikTok / Douyin) и кнопка в шапке Настроек (−311 КБ).

---

### Поддержка vivo X200 Ultra (`V2454A` / `V2454DA`)

- **Кнопки фокусных расстояний:** **14mm (`id=4`)**, **35mm (`id=3`)** и **85mm (`id=5`)** — вспомогательный `id=7` (28mm, f/2.2, `rawSize=1920x1080`, без OIS/RAW10) автоматически скрывается.
- **По умолчанию:** **35mm (`id=3`)**.
- **Имя устройства:** **`vivo X200 Ultra`** (синхронно, ещё до прогрева JSON-кэша, включая водяной знак и EXIF).
- **Безопасность OriginOS 7:** проверка `isXiaomiDevice()` в `LunaCameraAccessibilityService`, чтобы Xiaomi-оверлей не перехватывал стоковую камеру Vivo (`com.android.camera`); прямая видимость `com.vivo.gallery`.

---

### Линейка версий

| Версия | Тег | Основное изменение |
| :--- | :--- | :--- |
| **`8.3.2` — Hassle Kam New Year** | `v8.3.2-88` | **Главный релиз:** финальная полировка вертикального XPAN Classic (разделитель, EV, компактный нижний блок) |
| `8.3.1` | `v8.3.1-87` | Встроенный Markdown-рендерер для описания обновлений |
| `8.3.0` | `v8.3.0-86` | Встроенный APK-апдейтер с прогресс-баром и `FileProvider` |
| `8.2.4` | `v8.2.4-85` | Повышенная плотность точечной матрицы на широкой палитре цвета |
| `8.2.3` | `v8.2.3-84` | Увеличенная высота палитры X2D II и нижнее выравнивание ряда затвора |
| `8.2.2` | `v8.2.2-83` | Постоянная полноширинная палитра **Tone × Color** с блокировкой касаний |
| `8.2.1` | `v8.2.1-82` | Полировка портретного X2D II, горизонтальные подписи `HDR`/`X2D II`, компактные Настройки |
| `8.2.0` | `v8.2.0-81` | Полноценный вертикальный (портретный) режим с блокировкой ориентации |
| `8.1.6` | `v8.1.6-80` | Кнопки 14 / 35 / 85 мм, 35 мм по умолчанию, мгновенное имя `vivo X200 Ultra` |
| `8.1.5` | `v8.1.5-79` | Удалён стартовый экран сообщества, QR-коды и кнопка группы в Настройках |
| `8.1.4` | `v8.1.4-78` | Фильтр `id=7`, сброс `MultiFrame.lastUsed`, `inRes`, буфер истории 8 снимков |
| `8.1.3` | `v8.1.3-77` | Снижение пикового heap в `NormalHdrPlus`, персистентные trace/blacklist, `GC + Heap` |
| `8.1.2` | `v8.1.2-76` | `SelfTestRunner`, `LastCaptureTrace`, разделение процессов и защита OriginOS 7 |
| `8.1.1` | `v8.1.1` | `QuadBayerTools`, `MetadataFallback`, `DeviceMarketName` |
| `8.1.0` | `v8.1.0` | База Hassle Kam 8.1 + первые порты AGC Tools (`CrashLoopGuard`, `CameraRouting`, `LensCalibration`, `ExitReasonLogger`, `ExifSanitizer`, `ConfigShare`) |

---

### Сборка из исходников

Требуется **JDK 17** и **Android SDK (API 34)** (Gradle 8.13 подтягивается автоматически через `./gradlew`).

```properties
# 1. Создайте local.properties в корне проекта:
# Windows (двоеточие и обратные слэши экранируются):
sdk.dir=C\:\\path\\to\\Android\\Sdk

# macOS / Linux:
# sdk.dir=/path/to/Android/Sdk
```

```bash
# 2. Запустите тесты, Lint и релизную сборку
./gradlew testDebugUnitTest lintRelease assembleRelease --no-daemon
# (на Windows: .\gradlew.bat testDebugUnitTest lintRelease assembleRelease --no-daemon)
```

Готовый APK появится в `app/build/outputs/apk/release/Hassle Kam. <versionName>.apk`.  
Для подписи собственным ключом задайте `XPAN_STORE_FILE`, `XPAN_STORE_PASSWORD`, `XPAN_KEY_ALIAS` и `XPAN_KEY_PASSWORD` в переменных окружения или `local.properties`.

---

## 🇬🇧 English

### Overview

**Hassle Kam New Year** is an Android camera app styled after the **Hasselblad XPan (65:24)** and **X2D II (4:3 / 16:9)**. It combines pure-Kotlin reliability and calibration modules ported from **AGC GCam 11.1**, full portrait and landscape interfaces, an in-app APK updater with rich Markdown changelogs, and built-in on-device diagnostics.

Optimized for multi-camera flagships including **vivo X200 Ultra (`V2454A` / `V2454DA`, OriginOS 7 / Android 17)**.

> **Download latest release (Hassle Kam New Year — `v8.3.2`):** [GitHub Releases](https://github.com/k4rtzzy/Hassle-Kam/releases/latest)

### Key Highlights
- **Dual Camera Formats:** `XPAN Classic` (65:24 panoramic) and `X2D II` (4:3 / 16:9).
- **Full Portrait & Landscape UI (`8.2.x` – `8.3.2`):** Orientation lock toggle, always-on full-width **Tone × Color** palette with lock toggle and dense 19-column dot matrix in X2D II portrait deck, compact XPAN Classic lower deck, clean divider & scaled EV bar.
- **In-App APK Updater (`8.3.0` – `8.3.1`):** Direct APK download inside the update dialog with live progress (% / MB), `FileProvider` install handoff, and a built-in Markdown renderer for release notes.
- **Pure-Kotlin Computational Photography:** `NormalHdrPlus` (16-bit Bayer, 4-level alignment pyramid, 2D DCT-II Wiener merge, Sabre-lite, Hamilton-Adams demosaic, CCM), `RawHq`, `MultiFrame`, `LunaNight`, `LunaHdrEngine`, `LunaZoomSr`, `StarburstEngine`.
- **On-Device Self-Test (no PC/ADB):** `SelfTestRunner` + persisted 8-shot `LastCaptureTrace` ring buffer, live `GC + Heap` button, Camera2/RAW summary, `ApplicationExitInfo`, and secret-redacted `.txt` export via SAF.
- **AGC-Ported Stability Modules:** `CrashLoopGuard` (main-process only via `HassleKamApp`), firmware-scoped persistent `CameraRouting` blacklist, `LensCalibration` (Noise / AWB `.gawb` / 3×3 CCM / 5-channel / Shading), `QuadBayerTools`, `MetadataFallback`, `ConfigShare`, `ExitReasonLogger`, `ExifSanitizer`, `DeviceMarketName`.
- **vivo X200 Ultra Ready:** Clean **14mm / 35mm / 85mm** lens bar (auxiliary `id=7` 28mm hidden), **35mm** default lens, instant **`vivo X200 Ultra`** naming in UI/watermark/EXIF, `isXiaomiDevice()` guard for OriginOS 7, and direct `com.vivo.gallery` visibility.
- **Clean UX:** Startup community/group QR screen and Settings group button completely removed.

### Build from Source

Requires **JDK 17** and **Android SDK (API 34)** (Gradle 8.13 is bundled via `./gradlew`).

```bash
./gradlew testDebugUnitTest lintRelease assembleRelease --no-daemon
```

Release workflow rules are documented in [AGENTS.md](AGENTS.md), and full version history is maintained in [CHANGELOG.md](CHANGELOG.md).

---

## 👥 Authors & Credits / Авторы и благодарности

- **Fork Maintainer & Enhancements (AGC ports, portrait UI, updater, SelfTestRunner, CI):** [k4rtzzy](https://github.com/k4rtzzy)
- **Upstream Base App (XPAN-MODE / Hassle Kam, `com.xpanmode.app`):** Đỗ Đạt / Yume. System — [minhdat5122010-dev/XPAN-MODE.](https://github.com/minhdat5122010-dev/XPAN-MODE.)
- **Algorithmic Inspiration:** Concepts adapted cleanly into pure Kotlin from **AGC GCam 11.1** (no proprietary Google/AGC native blobs included)

---

## 📄 License / Лицензия

Новые модули и модификации этого форка распространяются по лицензии **MIT** (подробности в [LICENSE](LICENSE)).  
Исходная кодовая база **XPAN-MODE / Hassle Kam** (`minhdat5122010-dev/XPAN-MODE.`) распространяется на собственных условиях оригинального автора (личное/учебное использование).
