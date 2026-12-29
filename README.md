<div align="center">

# Hassle Kam (XPAN Mode)

**Android camera inspired by Hasselblad XPan (65:24) & X2D II (4:3 / 16:9)**  
Enhanced with AGC GCam-ported reliability, per-lens calibration, pure-Kotlin computational photography, and built-in on-device diagnostics.

[![Latest Release](https://img.shields.io/github/v/release/k4rtzzy/Hassle-Kam?style=for-the-badge&color=F47B20)](https://github.com/k4rtzzy/Hassle-Kam/releases/latest)
[![Build APK](https://img.shields.io/github/actions/workflow/status/k4rtzzy/Hassle-Kam/build.yml?branch=main&style=for-the-badge&label=CI%20Build)](https://github.com/k4rtzzy/Hassle-Kam/actions)
[![License: MIT](https://img.shields.io/badge/License-MIT-blue.svg?style=for-the-badge)](LICENSE)
[![Platform](https://img.shields.io/badge/Android-10%2B%20(API%2029–37)-3DDC84?style=for-the-badge&logo=android&logoColor=white)](https://github.com/k4rtzzy/Hassle-Kam/releases/latest)

**Language / Язык:** [Русский](#-русский) · [English](#-english)

</div>

---

## 🇷🇺 Русский

### О проекте

**Hassle Kam (XPAN Mode)** — модифицированная камера для Android в эстетике **Hasselblad XPan (65:24)** и **X2D II (4:3 / 16:9)** на базе `8.1 New Year beta 2`, дополненная чистыми Kotlin-портами ключевых механизмов стабильности и калибровки из **AGC GCam 11.1**.

Проект ориентирован на многомодульные флагманы — в первую очередь протестирован на **vivo X200 Ultra (`V2454A` / `V2454DA`, OriginOS 7 / Android 17)**.

> **Скачать свежий APK:** [GitHub Releases](https://github.com/k4rtzzy/Hassle-Kam/releases/latest)

---

### Основные возможности

| Категория | Что внутри |
| :--- | :--- |
| **Форматы камеры** | `XPAN` (панорама 65:24) и `X2D II` (4:3 / 16:9) |
| **Вычислительная фотография** | `NormalHdrPlus` (16-bit Bayer, 4-уровневая пирамида, 2D DCT-II Wiener merge, Sabre-lite, Hamilton-Adams demosaic, CCM), `RawHq`, `MultiFrame`, `LunaNight`, `LunaHdrEngine`, `LunaZoomSr`, `StarburstEngine` |
| **Многомодульные камеры** | Полный перебор скрытых ID `0..99`, 3-ступенчатое открытие (`direct` → `physicalCameraId` → `CONTROL_ZOOM_RATIO`), фильтр вспомогательных сенсоров |
| **Цвет и плёнка** | Встроенные профили (`Vivo Zeiss`, `Vivo FILM`), импорт `.cube` LUT с GPU-превью, `DoubleExp`, `LongExp`, `LiveArt` |
| **Диагностика без ПК/ADB** | Встроенный `SelfTestRunner` + кольцевой буфер `LastCaptureTrace` (последние 8 снимков), `GC + Heap`, SAF-экспорт `.txt` с автоматическим скрытием API-ключей |

---

### Улучшения поверх оригинала (`AGC 11.1` → pure Kotlin)

- **`SelfTestRunner` & `LastCaptureTrace`** — самодиагностика прямо в **Настройки → `THIẾT BỊ`** (память, `DeviceMarketName`, галерея, безопасность `Luna.FR`, сводка всех камер с прогнозом `UP(!upDeviceIsp) -> RAW_SENSOR / JPEG`, изолированный мини-самотест `QuadBayerTools`, `ApplicationExitInfo`, хвост logcat своего UID и логи обоих процессов).
- **`CrashLoopGuard` + `HassleKamApp`** — разделение процессов (`:luna_fr` и основной); защита от бесконечных вылетов на старте.
- **`CameraRouting`** — безопасная привязка `OutputConfiguration.setPhysicalCameraId(...)` через `WeakHashMap`/`WeakReference` + персистентный чёрный список `failedLensIds`, привязанный к `${Build.MODEL}|${Build.FINGERPRINT}` (автосброс при обновлении прошивки).
- **`LensCalibration`** — пообъективные профили **Noise Model**, **AWB** (включая импорт `.gawb` / `.txt`), **3×3 CCM + 5 каналов (R/G/B/Y/C)** и **Shading**.
- **`QuadBayerTools`** — статистический детектор 4×4 Quad-Bayer и редемозаика с `ThreadLocal`-буферами, учётом системной памяти (`ActivityManager.MemoryInfo`) и режимами `Auto / Off / Force`.
- **`MetadataFallback`** — кэширование `SENSOR_NEUTRAL_COLOR_POINT` и восстановление вырожденных `COLOR_CORRECTION_GAINS` / `CCM`.
- **`DeviceMarketName` & `ExifSanitizer`** — читаемые названия моделей (`V2454A` / `V2454DA` → **`vivo X200 Ultra`**) в интерфейсе, рамках/водяных знаках и EXIF.
- **`ConfigShare`** — переносимый экспорт/импорт настроек и калибровок (JSON через SAF) с валидацией и исключением секретов.
- **Чистый старт** — полностью вырезан экран «Вступить в группу» (Zalo / Telegram / QR поддержки / TikTok / Douyin) и кнопка в шапке Настроек.

---

### Поддержка vivo X200 Ultra (`V2454A` / `V2454DA`)

- **Кнопки фокусных расстояний:** ровно **14mm (`id=4`)**, **35mm (`id=3`)** и **85mm (`id=5`)** — вспомогательный `id=7` (28mm, f/2.2, `rawSize=1920x1080`, без OIS/RAW10) автоматически скрывается.
- **По умолчанию:** **35mm (`id=3`)**.
- **Имя устройства:** **`vivo X200 Ultra`** (мгновенно, даже до прогрева JSON-кэша, включая водяной знак и EXIF).
- **Безопасность OriginOS 7:** в `LunaCameraAccessibilityService` добавлена проверка `isXiaomiDevice()`, чтобы Xiaomi-оверлей не перехватывал стоковую камеру Vivo (`com.android.camera`); прямая видимость `com.vivo.gallery`.

---

### Сборка из исходников

Требуется **JDK 17**, **Android SDK (API 34)** и **Gradle 8.13**.

```bash
# 1. Создайте local.properties в корне проекта
echo "sdk.dir=C:\\path\\to\\Android\\Sdk" > local.properties

# 2. Запустите тесты, Lint и релизную сборку
gradle testDebugUnitTest lintRelease assembleRelease --no-daemon
```

Готовый APK появится в `app/build/outputs/apk/release/Hassle Kam. 8.1 New Year beta 2 (fix 4).apk`.  
Для подписи собственным ключом задайте `XPAN_STORE_FILE`, `XPAN_STORE_PASSWORD`, `XPAN_KEY_ALIAS` и `XPAN_KEY_PASSWORD` в переменных окружения или `local.properties`.

---

## 🇬🇧 English

### Overview

**Hassle Kam (XPAN Mode)** is an Android camera app styled after the **Hasselblad XPan (65:24)** and **X2D II (4:3 / 16:9)**, built on `8.1 New Year beta 2` and enhanced with pure-Kotlin reliability, calibration, and diagnostic modules ported from **AGC GCam 11.1**.

Primarily tuned and tested on **vivo X200 Ultra (`V2454A` / `V2454DA`, OriginOS 7 / Android 17)**.

> **Download latest APK:** [GitHub Releases](https://github.com/k4rtzzy/Hassle-Kam/releases/latest)

### Key Highlights
- **Dual Camera Formats:** `XPAN` (65:24 panoramic) and `X2D II` (4:3 / 16:9).
- **Pure-Kotlin Computational Photography:** `NormalHdrPlus` (16-bit Bayer, 4-level alignment pyramid, 2D DCT-II Wiener merge, Sabre-lite, Hamilton-Adams demosaic, CCM), `RawHq`, `MultiFrame`, `LunaNight`, `LunaHdrEngine`, `LunaZoomSr`, `StarburstEngine`.
- **On-Device Self-Test (no PC/ADB):** `SelfTestRunner` + persisted 8-shot `LastCaptureTrace` ring buffer, live `GC + Heap` button, Camera2/RAW summary with `UP(!upDeviceIsp)` branch prediction, `ApplicationExitInfo`, and secret-redacted `.txt` export via SAF.
- **AGC-Ported Stability Modules:** `CrashLoopGuard` (main-process only via `HassleKamApp`), firmware-scoped persistent `CameraRouting` blacklist, `LensCalibration` (Noise / AWB `.gawb` / 3×3 CCM / 5-channel / Shading), `QuadBayerTools` (isolated detection + RAM-aware `safeMaxBytes`), `MetadataFallback`, `ConfigShare`, `ExitReasonLogger`, `ExifSanitizer`, `DeviceMarketName`.
- **vivo X200 Ultra Ready:** clean **14mm / 35mm / 85mm** lens switcher (auxiliary `id=7` 28mm hidden), **35mm** default lens, instant **`vivo X200 Ultra`** naming in UI/watermark/EXIF, `isXiaomiDevice()` guard for OriginOS 7, and direct `com.vivo.gallery` visibility.
- **Clean UX:** startup community/group QR screen and Settings group button completely removed.

### Build from Source

Requires **JDK 17**, **Android SDK (API 34)**, and **Gradle 8.13**.

```bash
gradle testDebugUnitTest lintRelease assembleRelease --no-daemon
```

Release workflow rules are documented in [AGENTS.md](AGENTS.md), and version history is maintained in [CHANGELOG.md](CHANGELOG.md).

---

## 👥 Authors & Credits / Авторы и благодарности

- **Fork Maintainer & Enhancements (AGC ports, vivo X200 Ultra tuning, SelfTestRunner, CI):** [k4rtzzy](https://github.com/k4rtzzy)
- **Base App (Hassle Kam / Xpan-Mode):** Original Hassle Kam (`com.xpanmode.app`) author and contributors
- **Algorithmic Inspiration:** Concepts adapted cleanly into pure Kotlin from **AGC GCam 11.1** (no proprietary Google/AGC native blobs included)

---

## 📄 License / Лицензия

This project is licensed under the **MIT License** — see the [LICENSE](LICENSE) file for details.
